"""Headless glTF scene evaluation: accessors, rest/animated node transforms, rigid mesh bounds."""
from __future__ import annotations

import json
from pathlib import Path
import struct

import numpy as np

from glb_format import BIN, chunks, encode

TYPE_COMPONENTS = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT4': 16}
COMPONENT_FORMAT = {5120: ('b', 1), 5121: ('B', 1), 5122: ('h', 2), 5123: ('H', 2),
                    5125: ('I', 4), 5126: ('f', 4)}


def quaternion_matrix(q):
    x, y, z, w = np.asarray(q, dtype=np.float64) / np.linalg.norm(q)
    return np.array([
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ])


def quaternion_from_rotation(m):
    m = np.asarray(m, dtype=np.float64)[:3, :3]
    trace = np.trace(m)
    if trace > 0:
        s = np.sqrt(trace + 1.0) * 2
        q = np.array([(m[2, 1] - m[1, 2]) / s, (m[0, 2] - m[2, 0]) / s, (m[1, 0] - m[0, 1]) / s, 0.25 * s])
    else:
        i = int(np.argmax(np.diag(m)))
        if i == 0:
            s = np.sqrt(1 + m[0, 0] - m[1, 1] - m[2, 2]) * 2
            q = np.array([0.25 * s, (m[0, 1] + m[1, 0]) / s, (m[0, 2] + m[2, 0]) / s, (m[2, 1] - m[1, 2]) / s])
        elif i == 1:
            s = np.sqrt(1 + m[1, 1] - m[0, 0] - m[2, 2]) * 2
            q = np.array([(m[0, 1] + m[1, 0]) / s, 0.25 * s, (m[1, 2] + m[2, 1]) / s, (m[0, 2] - m[2, 0]) / s])
        else:
            s = np.sqrt(1 + m[2, 2] - m[0, 0] - m[1, 1]) * 2
            q = np.array([(m[0, 2] + m[2, 0]) / s, (m[1, 2] + m[2, 1]) / s, 0.25 * s, (m[1, 0] - m[0, 1]) / s])
    return q / np.linalg.norm(q)


def compose(translation, rotation, scale):
    result = np.eye(4)
    result[:3, :3] = quaternion_matrix(rotation) @ np.diag(scale)
    result[:3, 3] = translation
    return result


def decompose(matrix):
    """TRS of an affine matrix without shear: (translation, quaternion xyzw, scale); mirrored => scale x < 0."""
    scale = np.linalg.norm(matrix[:3, :3], axis=0)
    if np.linalg.det(matrix[:3, :3]) < 0:
        scale[0] = -scale[0]
    return matrix[:3, 3].copy(), quaternion_from_rotation(matrix[:3, :3] @ np.diag(1 / scale)), scale


def rotation_angle(matrix):
    """Radians of the rotation part (scale removed)."""
    r = matrix[:3, :3] @ np.diag(1 / np.linalg.norm(matrix[:3, :3], axis=0))
    return float(np.arccos(np.clip((np.trace(r) - 1) / 2, -1, 1)))


def translation(x, y, z):
    m = np.eye(4)
    m[:3, 3] = (x, y, z)
    return m


class Gltf:
    """One GLB document plus its binary chunk; node slots are glTF indices."""

    def __init__(self, path, doc=None, binary=b''):
        """doc + binary given (a .gltf's resolved buffer): path only names it."""
        self.path = Path(path)
        if doc is None:
            parts = chunks(self.path)
            doc = json.loads(parts[0][1].decode('utf-8'))
            binary = next((data for kind, data in parts if kind == BIN), b'')
        self.doc, self.binary = doc, binary
        self.nodes = self.doc.get('nodes', [])
        self.parents = [-1] * len(self.nodes)
        for slot, node in enumerate(self.nodes):
            for child in node.get('children', []):
                if self.parents[child] != -1:
                    raise ValueError(f'{path}: node {child} has multiple parents')
                self.parents[child] = slot
        self.by_name = {}
        for slot, node in enumerate(self.nodes):
            name = node.get('name')
            if name is not None:
                self.by_name.setdefault(name, []).append(slot)
        self.rest = [self._rest_trs(node) for node in self.nodes]
        self._tracks = {}

    def slot(self, name):
        slots = self.by_name.get(name, [])
        if len(slots) != 1:
            raise ValueError(f'{self.path}: expected one node {name!r}, found {len(slots)}')
        return slots[0]

    def ancestors(self, slot):
        while slot >= 0:
            yield slot
            slot = self.parents[slot]

    def descendants(self, slot):
        stack = [slot]
        while stack:
            current = stack.pop()
            yield current
            stack.extend(self.nodes[current].get('children', []))

    def extras(self, slot):
        return self.nodes[slot].get('extras') or {}

    def accessor(self, index):
        spec = self.doc['accessors'][index]
        if 'sparse' in spec or 'bufferView' not in spec:
            raise ValueError(f'accessor {index}: sparse and implicit accessors are unsupported')
        view = self.doc['bufferViews'][spec['bufferView']]
        fmt, size = COMPONENT_FORMAT[spec['componentType']]
        components = TYPE_COMPONENTS[spec['type']]
        stride = view.get('byteStride', size * components)
        start = view.get('byteOffset', 0) + spec.get('byteOffset', 0)
        dtype = np.dtype('<' + fmt)
        if stride == size * components:
            values = np.frombuffer(self.binary, dtype=dtype, count=spec['count'] * components, offset=start)
        else:
            values = np.concatenate([np.frombuffer(self.binary, dtype=dtype, count=components,
                                                   offset=start + row * stride) for row in range(spec['count'])])
        values = values.reshape(spec['count'], components).astype(np.float64)
        if spec.get('normalized') and spec['componentType'] != 5126:
            values /= float(np.iinfo(dtype).max)
        return values

    @staticmethod
    def _rest_trs(node):
        if 'matrix' in node:
            return decompose(np.asarray(node['matrix'], dtype=np.float64).reshape((4, 4), order='F'))
        return (np.asarray(node.get('translation', [0, 0, 0]), dtype=np.float64),
                np.asarray(node.get('rotation', [0, 0, 0, 1]), dtype=np.float64),
                np.asarray(node.get('scale', [1, 1, 1]), dtype=np.float64))

    def animation(self, name):
        """By name (duplicates: the last, as GemRender's clip map keeps it) or by index."""
        animations = self.doc.get('animations', [])
        if isinstance(name, int):
            found = [animations[name]]
        else:
            found = [a for a in animations if a.get('name') == name][-1:]
        if not found:
            raise ValueError(f'{self.path}: no animation {name!r}')
        if name not in self._tracks:
            tracks = {}
            for channel in found[0].get('channels', []):
                target = channel.get('target', {})
                if target.get('node') is None:
                    continue
                sampler = found[0]['samplers'][channel['sampler']]
                times = self.accessor(sampler['input'])[:, 0]
                values = self.accessor(sampler['output'])
                interpolation = sampler.get('interpolation', 'LINEAR')
                if interpolation == 'CUBICSPLINE':
                    values = values.reshape(len(times), 3, -1)
                tracks[(target['node'], target['path'])] = (times, values, interpolation)
            self._tracks[name] = tracks
        return self._tracks[name]

    def key_times(self, animation, start, end):
        """Union of authored key times inside [start, end] +- 1e-4 (defs round window ends)."""
        times = set()
        for track_times, _, _ in self.animation(animation).values():
            times.update(float(t) for t in track_times if start - 1e-4 <= t <= end + 1e-4)
        return np.array(sorted(times))

    def world(self, animation=None, time=0.0):
        """Scene-space matrices for every node at {@code time}; rest pose when no animation."""
        tracks = self.animation(animation) if animation is not None else {}
        local = []
        for slot, (t, r, s) in enumerate(self.rest):
            if 'matrix' in self.nodes[slot]:  # not animatable; TRS decompose drops a mirror (det < 0)
                local.append(np.asarray(self.nodes[slot]['matrix'], dtype=np.float64).reshape((4, 4), order='F'))
                continue
            t, r, s = t.copy(), r.copy(), s.copy()
            for path, target in (('translation', t), ('rotation', r), ('scale', s)):
                track = tracks.get((slot, path))
                if track is not None:
                    target[:] = sample_track(track[0], track[1], time, track[2])
            local.append(compose(t, r, s))
        world = [None] * len(self.nodes)

        def resolve(slot):
            if world[slot] is None:
                parent = self.parents[slot]
                world[slot] = local[slot] if parent < 0 else resolve(parent) @ local[slot]
            return world[slot]

        return [resolve(slot) for slot in range(len(self.nodes))]

    def mesh_bounds(self, mesh_index):
        lo, hi = np.full(3, np.inf), np.full(3, -np.inf)
        for primitive in self.doc['meshes'][mesh_index]['primitives']:
            spec = self.doc['accessors'][primitive['attributes']['POSITION']]
            lo = np.minimum(lo, spec['min'])
            hi = np.maximum(hi, spec['max'])
        return lo, hi

    def mesh_points(self, mesh_index, used=False):
        """Vertex buffers; `used`: only vertices the indices reference (split `pieces` keep the source's whole buffer)."""
        return np.concatenate([self.accessor(p['attributes']['POSITION'])[np.unique(self.accessor(p['indices']))
                                                                          .astype(np.int64)]
                               if used and 'indices' in p else self.accessor(p['attributes']['POSITION'])
                               for p in self.doc['meshes'][mesh_index]['primitives']])

    def subtree_points(self, root, world, exclude=frozenset(), frame=None, used=False):
        """Mesh vertices under {@code root} (skipping excluded subtrees) in {@code frame}'s space."""
        inverse = np.linalg.inv(frame) if frame is not None else np.eye(4)
        result = []
        stack = [root]
        while stack:
            slot = stack.pop()
            if slot in exclude:
                continue
            stack.extend(self.nodes[slot].get('children', []))
            if 'mesh' in self.nodes[slot]:
                points = self.mesh_points(self.nodes[slot]['mesh'], used)
                homogeneous = np.c_[points, np.ones(len(points))]
                result.append((homogeneous @ (inverse @ world[slot]).T)[:, :3])
        return np.concatenate(result) if result else np.zeros((0, 3))


def sample_track(times, values, t, interpolation):
    if len(times) == 1 or t <= times[0]:
        return values[0] if interpolation != 'CUBICSPLINE' else values[0, 1]
    if t >= times[-1]:
        return values[-1] if interpolation != 'CUBICSPLINE' else values[-1, 1]
    hi = int(np.searchsorted(times, t, side='right'))
    lo = hi - 1
    duration = times[hi] - times[lo]
    f = (t - times[lo]) / duration
    if interpolation == 'STEP':
        return values[lo]
    if interpolation == 'CUBICSPLINE':
        p0, m0 = values[lo, 1], values[lo, 2]
        p1, m1 = values[hi, 1], values[hi, 0]
        f2, f3 = f * f, f * f * f
        v = ((2 * f3 - 3 * f2 + 1) * p0 + (f3 - 2 * f2 + f) * duration * m0
             + (-2 * f3 + 3 * f2) * p1 + (f3 - f2) * duration * m1)
        return v / np.linalg.norm(v) if len(v) == 4 else v
    a, b = values[lo], values[hi]
    if len(a) == 4:
        dot = np.dot(a, b)
        if dot < 0:
            b, dot = -b, -dot
        if dot > 0.9995:
            q = a + f * (b - a)
            return q / np.linalg.norm(q)
        theta = np.arccos(np.clip(dot, -1, 1))
        return (np.sin((1 - f) * theta) * a + np.sin(f * theta) * b) / np.sin(theta)
    return a + f * (b - a)


class Writer:
    """Accumulates float accessors into one BIN chunk."""

    def __init__(self, doc):
        self.doc = doc
        self.binary = bytearray()
        doc.setdefault('buffers', [{'byteLength': 0}])
        doc.setdefault('bufferViews', [])
        doc.setdefault('accessors', [])

    def accessor(self, values, type_name, minimum=None, maximum=None, component=5126):
        values = np.asarray(values, dtype={5126: '<f4', 5123: '<u2', 5125: '<u4'}[component])
        while len(self.binary) % 4:
            self.binary.append(0)
        offset = len(self.binary)
        raw = values.tobytes(order='C')
        self.binary.extend(raw)
        view = len(self.doc['bufferViews'])
        self.doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': len(raw)})
        access = {'bufferView': view, 'componentType': component, 'count': len(values), 'type': type_name}
        if minimum is not None:
            access['min'] = [float(v) for v in minimum]
        if maximum is not None:
            access['max'] = [float(v) for v in maximum]
        self.doc['accessors'].append(access)
        return len(self.doc['accessors']) - 1

    def encode(self):
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        return encode(self.doc, self.binary)
