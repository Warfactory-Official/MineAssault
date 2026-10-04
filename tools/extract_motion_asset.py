#!/usr/bin/env python3
"""Extract a weapon animation window into metric MineAssault-canonical motion channels."""
import argparse
import json
from pathlib import Path
import struct

import numpy as np

from glb_format import BIN, JSON, chunks, encode
from motion_axes import AXIS_VECTORS, canonicalize_delta, source_to_canonical_basis


TYPE_COMPONENTS = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT4': 16}
COMPONENT_FORMAT = {5120: ('b', 1), 5121: ('B', 1), 5122: ('h', 2), 5123: ('H', 2),
                    5125: ('I', 4), 5126: ('f', 4)}


def read_glb(path):
    parts = chunks(path)
    doc = json.loads(parts[0][1].decode('utf-8'))
    binary = next((data for kind, data in parts if kind == BIN), None)
    if binary is None:
        raise ValueError(f'{path}: missing BIN chunk')
    return doc, binary


def accessor(doc, binary, index):
    spec = doc['accessors'][index]
    if 'sparse' in spec or 'bufferView' not in spec:
        raise ValueError(f'accessor {index}: sparse and implicit accessors are unsupported')
    view = doc['bufferViews'][spec['bufferView']]
    fmt, size = COMPONENT_FORMAT[spec['componentType']]
    count = spec['count']
    components = TYPE_COMPONENTS[spec['type']]
    stride = view.get('byteStride', size * components)
    start = view.get('byteOffset', 0) + spec.get('byteOffset', 0)
    values = []
    for row in range(count):
        offset = start + row * stride
        values.append(struct.unpack_from('<' + fmt * components, binary, offset))
    return np.asarray(values, dtype=np.float64), spec


def quaternion_matrix(q):
    x, y, z, w = q / np.linalg.norm(q)
    return np.array([
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ])


def compose(translation, rotation, scale):
    result = np.eye(4, dtype=np.float64)
    result[:3, :3] = quaternion_matrix(rotation) @ np.diag(scale)
    result[:3, 3] = translation
    return result


def quaternion_from_matrix(matrix):
    m = matrix[:3, :3]
    trace = np.trace(m)
    if trace > 0:
        s = np.sqrt(trace + 1.0) * 2
        q = np.array([(m[2, 1] - m[1, 2]) / s, (m[0, 2] - m[2, 0]) / s,
                      (m[1, 0] - m[0, 1]) / s, 0.25 * s])
    else:
        i = int(np.argmax(np.diag(m)))
        if i == 0:
            s = np.sqrt(1 + m[0, 0] - m[1, 1] - m[2, 2]) * 2
            q = np.array([0.25 * s, (m[0, 1] + m[1, 0]) / s,
                          (m[0, 2] + m[2, 0]) / s, (m[2, 1] - m[1, 2]) / s])
        elif i == 1:
            s = np.sqrt(1 + m[1, 1] - m[0, 0] - m[2, 2]) * 2
            q = np.array([(m[0, 1] + m[1, 0]) / s, 0.25 * s,
                          (m[1, 2] + m[2, 1]) / s, (m[0, 2] - m[2, 0]) / s])
        else:
            s = np.sqrt(1 + m[2, 2] - m[0, 0] - m[1, 1]) * 2
            q = np.array([(m[0, 2] + m[2, 0]) / s, (m[1, 2] + m[2, 1]) / s,
                          0.25 * s, (m[1, 0] - m[0, 1]) / s])
    return q / np.linalg.norm(q)


def sample_track(times, values, t, interpolation):
    if len(times) == 1 or t <= times[0]:
        return values[0]
    if t >= times[-1]:
        return values[-1]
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
        return ((2 * f3 - 3 * f2 + 1) * p0 + (f3 - 2 * f2 + f) * duration * m0
                + (-2 * f3 + 3 * f2) * p1 + (f3 - f2) * duration * m1)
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


def animation_channels(doc, binary, animation):
    channels = {}
    for channel in animation.get('channels', []):
        target = channel.get('target', {})
        if target.get('node') is None:
            continue
        sampler = animation['samplers'][channel['sampler']]
        times, _ = accessor(doc, binary, sampler['input'])
        values, _ = accessor(doc, binary, sampler['output'])
        interpolation = sampler.get('interpolation', 'LINEAR')
        if interpolation == 'CUBICSPLINE':
            values = values.reshape(len(times), 3, -1)
        channels[(target['node'], target['path'])] = (times[:, 0], values, interpolation)
    return channels


def rest_transforms(nodes):
    result = []
    for node in nodes:
        if 'matrix' in node:
            matrix = np.asarray(node['matrix'], dtype=np.float64).reshape((4, 4), order='F')
            translation = matrix[:3, 3]
            scale = np.linalg.norm(matrix[:3, :3], axis=0)
            rotation_matrix = matrix[:3, :3] @ np.diag(1 / scale)
            rotation = quaternion_from_matrix(np.block([[rotation_matrix, np.zeros((3, 1))],
                                                        [np.zeros((1, 3)), np.ones((1, 1))]]))
        else:
            translation = np.asarray(node.get('translation', [0, 0, 0]), dtype=np.float64)
            rotation = np.asarray(node.get('rotation', [0, 0, 0, 1]), dtype=np.float64)
            scale = np.asarray(node.get('scale', [1, 1, 1]), dtype=np.float64)
        result.append([translation, rotation, scale])
    return result


def sample_world(nodes, parents, rest, channels, time):
    local = []
    for slot, (translation, rotation, scale) in enumerate(rest):
        translation, rotation, scale = translation.copy(), rotation.copy(), scale.copy()
        for path, target in (('translation', translation), ('rotation', rotation), ('scale', scale)):
            track = channels.get((slot, path))
            if track is not None:
                target[:] = sample_track(*track[:2], time, track[2])
        local.append(compose(translation, rotation, scale))
    world = [None] * len(nodes)
    def resolve(slot):
        if world[slot] is None:
            parent = parents[slot]
            world[slot] = local[slot] if parent < 0 else resolve(parent) @ local[slot]
        return world[slot]
    return [resolve(slot) for slot in range(len(nodes))]


def add_accessor(doc, binary, values, type_name, minimum=None, maximum=None):
    values = np.asarray(values, dtype='<f4')
    while len(binary) % 4:
        binary.append(0)
    offset = len(binary)
    raw = values.tobytes(order='C')
    binary.extend(raw)
    view = len(doc.setdefault('bufferViews', []))
    doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': len(raw)})
    access = {'bufferView': view, 'componentType': 5126, 'count': len(values), 'type': type_name}
    if minimum is not None: access['min'] = list(map(float, minimum))
    if maximum is not None: access['max'] = list(map(float, maximum))
    index = len(doc.setdefault('accessors', []))
    doc['accessors'].append(access)
    return index


def extract(source, animation_name, start, end, source_metres_per_unit, weapon_node, left_hand_node,
            right_hand_node, fps=30.0, source_ref=None, *, source_forward_axis, source_up_axis):
    source_to_canonical = source_to_canonical_basis(source_forward_axis, source_up_axis)
    parts = chunks(source)
    doc = json.loads(parts[0][1].decode('utf-8'))
    binary = bytearray(next(data for kind, data in parts if kind == BIN))
    animations = [a for a in doc.get('animations', []) if a.get('name') == animation_name]
    if len(animations) != 1:
        raise ValueError(f'{source}: expected one animation named {animation_name!r}, found {len(animations)}')
    animation = animations[0]
    nodes = doc.get('nodes', [])
    by_name = {}
    parents = [-1] * len(nodes)
    for slot, node in enumerate(nodes):
        name = node.get('name')
        if name:
            if name in by_name: raise ValueError(f'{source}: duplicate node name {name!r}')
            by_name[name] = slot
        for child in node.get('children', []):
            if parents[child] != -1: raise ValueError(f'{source}: node {child} has multiple parents')
            parents[child] = slot
    indexes = {key: by_name.get(name) for key, name in [('weapon', weapon_node),
              ('hand_left', left_hand_node), ('hand_right', right_hand_node)]}
    if any(index is None for index in indexes.values()):
        missing = [k for k, v in indexes.items() if v is None]
        raise ValueError(f'{source}: source nodes missing for {missing}')
    tracks = animation_channels(doc, binary, animation)
    rest = rest_transforms(nodes)
    frame_count = int(np.ceil((end - start) * fps)) + 1
    sample_times = np.linspace(0, end - start, frame_count)
    source_times = start + sample_times
    motion_samples = {key: [] for key in indexes}
    first = None
    for source_time in source_times:
        world = sample_world(nodes, parents, rest, tracks, float(source_time))
        weapon = world[indexes['weapon']]
        if first is None:
            first = {'weapon': weapon.copy(), 'hand_left_world': world[indexes['hand_left']].copy(),
                     'hand_right_world': world[indexes['hand_right']].copy()}
        deltas = {
            # Build global source-model deltas first. After this loop, each delta
            # is converted from the explicitly declared source basis to canonical
            # MineAssault axes; bone-local rotations are never treated as model axes.
            'weapon': weapon @ np.linalg.inv(first['weapon']),
            # Hand targets are viewmodel-space deltas from their starting contact.
            # The target runtime applies them to the grip under WeaponPose, but
            # excludes weapon-root animation so released hands do not follow the gun.
            'hand_left': world[indexes['hand_left']] @ np.linalg.inv(first['hand_left_world']),
            'hand_right': world[indexes['hand_right']] @ np.linalg.inv(first['hand_right_world']),
        }
        for key, matrix in deltas.items():
            matrix = canonicalize_delta(matrix, source_to_canonical)
            matrix[:3, 3] *= source_metres_per_unit
            translation = matrix[:3, 3]
            scale = np.linalg.norm(matrix[:3, :3], axis=0)
            rotation_matrix = matrix[:3, :3] @ np.diag(1 / scale)
            rotation = quaternion_from_matrix(np.block([[rotation_matrix, np.zeros((3, 1))],
                                                        [np.zeros((1, 3)), np.ones((1, 1))]]))
            motion_samples[key].append((translation, rotation, scale))

    out = {'asset': {'version': '2.0', 'generator': 'MineAssault motion extractor'},
           'scene': 0, 'scenes': [{'nodes': [0, 1, 2, 3]}],
           'nodes': [{'name': f'motion_{key}', 'extras': {'mineassaultMotionChannel': key}}
                     for key in ('weapon', 'hand_left', 'hand_right')],
           'buffers': [{'byteLength': 0}], 'bufferViews': [], 'accessors': []}
    out['extras'] = {
        'mineassaultMotionNormalization': {
            'canonicalFrame': 'mineassault-v1',
            'sourceForwardAxis': source_forward_axis,
            'sourceUpAxis': source_up_axis,
            'sourceToCanonicalMatrix': source_to_canonical.reshape(-1).tolist(),
        },
    }
    if source_ref is not None:
        out['extras']['mineassaultMotionSource'] = {
            'model': source_ref, 'animation': animation_name, 'start': start, 'end': end,
            'sourceMetresPerUnit': source_metres_per_unit, 'fps': fps,
        }
    output_binary = bytearray()
    time_accessor = add_accessor(out, output_binary, sample_times[:, None], 'SCALAR', [0], [float(sample_times[-1])])
    samplers, channels_out = [], []
    for node_slot, key in enumerate(('weapon', 'hand_left', 'hand_right')):
        samples = motion_samples[key]
        for path, row, accessor_type in [('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')]:
            values = [frame[row] for frame in samples]
            accessor_index = add_accessor(out, output_binary, values, accessor_type)
            sampler_index = len(samplers)
            samplers.append({'input': time_accessor, 'output': accessor_index, 'interpolation': 'LINEAR'})
            channels_out.append({'sampler': sampler_index, 'target': {'node': node_slot, 'path': path}})
    positions = add_accessor(out, output_binary, [[-0.001, 0, 0], [0.001, 0, 0], [0, 0.001, 0]], 'VEC3')
    normals = add_accessor(out, output_binary, [[0, 0, 1]] * 3, 'VEC3')
    out['nodes'].append({'name': 'motion_asset_marker', 'mesh': 0, 'scale': [0, 0, 0]})
    out['meshes'] = [{'name': 'motion_asset_marker', 'primitives': [
        {'attributes': {'POSITION': positions, 'NORMAL': normals}}]}]
    out['animations'] = [{'name': 'inspect', 'samplers': samplers, 'channels': channels_out}]
    out['buffers'][0]['byteLength'] = len(output_binary)
    return encode(out, output_binary)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--animation', default='animations')
    parser.add_argument('--start', type=float, default=6.541667)
    parser.add_argument('--end', type=float, default=12.95833)
    parser.add_argument('--source-metres-per-unit', type=float, default=0.02277125625)
    parser.add_argument('--source-ref', help='pack RL retained as provenance metadata in the output GLB')
    parser.add_argument('--source-forward-axis', required=True, choices=tuple(AXIS_VECTORS),
                        help='source model axis pointing toward the muzzle; motion output is normalized to -Z')
    parser.add_argument('--source-up-axis', required=True, choices=tuple(AXIS_VECTORS),
                        help='source model axis pointing up; motion output is normalized to +Y')
    parser.add_argument('--weapon-node', default='j_gun')
    parser.add_argument('--left-hand-node', default='ValveBiped.Bip01_L_Hand')
    parser.add_argument('--right-hand-node', default='ValveBiped.Bip01_R_Hand')
    parser.add_argument('--fps', type=float, default=30)
    args = parser.parse_args()
    if args.start < 0 or args.end <= args.start or args.fps <= 0 or args.source_metres_per_unit <= 0:
        parser.error('start/end, fps, and source-metres-per-unit must be positive and ordered')
    result = extract(args.source, args.animation, args.start, args.end, args.source_metres_per_unit,
                     args.weapon_node, args.left_hand_node, args.right_hand_node, args.fps, args.source_ref,
                     source_forward_axis=args.source_forward_axis, source_up_axis=args.source_up_axis)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(result)
    print(f'wrote {args.out} ({len(result)} bytes, {args.end - args.start:.3f}s inspection)')


if __name__ == '__main__':
    main()
