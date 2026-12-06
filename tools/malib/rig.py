"""Gun-geometry probes shared by motion extraction, target preparation and comparison (canonical metres)."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib.gltf import Gltf

THIRD_PERSON_UNIT = 0.09375
# Hand frame = arm-model node x ARM_BASIS at its fist end: +Y forearm -> fist, X/Z vanilla arm cube axes. ARM_BASIS =
# rotation of the MW / TACZ converters' ARM_MAP (vanilla arm px -> arm-model local); fist end = vanilla (0, 10, 0) px.
ARM_BASIS = np.array([[0.0, 1.0, 0.0], [-1.0, 0.0, 0.0], [0.0, 0.0, 1.0]])
FIST_LOCAL = (10.0, 0.0, 0.0)
FEED_SLAB = 0.02
ROOT = Path(__file__).resolve().parents[2]


def swing(a, b) -> np.ndarray:
    """Minimal rotation unit `a` -> unit `b`."""
    axis, c = np.cross(a, b), float(np.clip(a @ b, -1, 1))
    if np.linalg.norm(axis) < 1e-9:
        if c > 0:
            return np.eye(3)
        axis = np.cross(a, (1, 0, 0) if abs(a[0]) < 0.9 else (0, 1, 0))
    k = axis / np.linalg.norm(axis)
    k = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
    return np.eye(3) + np.sqrt(1 - c * c) * k + (1 - c) * k @ k


def standard_grip(source, target) -> np.ndarray:
    """Grip hand frame `target` (3x3, orthonormal) at the roll of motion contact `source`: `source` swung minimally
    onto `target` +Y."""
    return swing(source[:, 1], target[:, 1]) @ source


def grip_frames(gltf: Gltf, key: str) -> dict:
    """grip_right / grip_left -> rest global rotation (3x3, columns normalized); `key`: role extras key (gun
    `mineassaultRole`, motion `mineassaultMotionContact`)."""
    world, out = gltf.world(), {}
    for slot, node in enumerate(gltf.nodes):
        role = (node.get('extras') or {}).get(key)
        if role in ('grip_right', 'grip_left'):
            out[role] = world[slot][:3, :3] / np.linalg.norm(world[slot][:3, :3], axis=0)
    return out


def grip_roll(source, target) -> float:
    """deg: `target` about its +Y from {@link #standard_grip}. Grip standard 0: binding turns every authored hand by
    it (MotionBinding gripOffset) => forearm corkscrew at rest, past ArmLimits.twist => whole-arm roll."""
    x = standard_grip(source, target)[:, 0]
    return float(np.degrees(np.arctan2(np.cross(x, target[:, 0]) @ target[:, 1], x @ target[:, 0])))


def metres_per_unit(definition: dict) -> float:
    scale = definition['display']['thirdPerson']['scale']
    if len(set(scale)) != 1:
        raise ValueError('display.thirdPerson.scale must be uniform')
    return THIRD_PERSON_UNIT * scale[0]


def segment(definition: dict, action: str) -> dict:
    value = definition['animations'][action]
    if isinstance(value, list):
        if len(value) != 1:
            raise ValueError(f'animations.{action}: expected one segment, found {len(value)}')
        value = value[0]
    return value


def load_def(path) -> dict:
    return json.loads(Path(path).read_text())


class Pose:
    """One sampled scene: node matrices in canonical axes, source units ({@code canonical @ world})."""

    def __init__(self, gltf: Gltf, canonical: np.ndarray, animation, time):
        self.gltf = gltf
        self.clip = animation
        self.time = time
        self.world = [canonical @ m for m in gltf.world(animation, time)]

    def node(self, name):
        return self.world[self.gltf.slot(name)]

    def point(self, name, offset=(0, 0, 0)):
        return (self.node(name) @ np.r_[offset, 1])[:3]

    def mesh_points(self, roots, exclude=()):
        """Vertices of meshes under {@code roots}, skipping subtrees named in {@code exclude}."""
        gltf = self.gltf
        hidden = {s for name in exclude for s in gltf.by_name.get(name, [])}
        result = []
        for root in roots:
            for slot in gltf.descendants(gltf.slot(root)):
                if 'mesh' not in gltf.nodes[slot] or any(a in hidden for a in gltf.ancestors(slot)):
                    continue
                points = gltf.mesh_points(gltf.nodes[slot]['mesh'])
                result.append((np.c_[points, np.ones(len(points))] @ self.world[slot].T)[:, :3])
        if not result:
            raise ValueError(f'{gltf.path}: no meshes under {roots}')
        return np.concatenate(result)

    def triangles(self, roots, exclude=()) -> np.ndarray:
        """(T, 3, 3) triangles of {@link #mesh_points}' meshes."""
        gltf = self.gltf
        hidden = {s for name in exclude for s in gltf.by_name.get(name, [])}
        result = []
        for root in roots:
            for slot in gltf.descendants(gltf.slot(root)):
                if 'mesh' not in gltf.nodes[slot] or any(a in hidden for a in gltf.ancestors(slot)):
                    continue
                for prim in gltf.doc['meshes'][gltf.nodes[slot]['mesh']]['primitives']:
                    points = gltf.accessor(prim['attributes']['POSITION'])
                    points = (np.c_[points, np.ones(len(points))] @ self.world[slot].T)[:, :3]
                    index = gltf.accessor(prim['indices'])[:, 0].astype(np.int64) if 'indices' in prim \
                        else np.arange(len(points) - len(points) % 3)
                    result.append(points[index.reshape(-1, 3)])
        return np.concatenate(result)

    def hand(self, arm):
        """Hand frame of arm-model node {@code arm}: orthonormal (+Y exact, sheared arm nodes), origin at the fist end."""
        node = self.node(arm)
        m = node[:3, :3] / np.linalg.norm(node[:3, :3], axis=0) @ ARM_BASIS
        y = m[:, 1] / np.linalg.norm(m[:, 1])
        x = m[:, 0] - (m[:, 0] @ y) * y
        x /= np.linalg.norm(x)
        frame = np.eye(4)
        frame[:3, :3] = np.column_stack((x, y, np.cross(x, y)))
        frame[:3, 3] = (node @ np.r_[FIST_LOCAL, 1])[:3]
        return frame

    def feature(self, spec, metres=None):
        """Contact point from a spec: hand fist end ({@code arm}), node origin (+offset) or a mesh feature;
        {@code feed_lips} needs {@code metres} (per source unit), spec `insert` axis (default +Y)."""
        if 'arm' in spec:
            return self.hand(spec['arm'])[:3, 3]
        if 'node' in spec:
            return self.point(spec['node'], spec.get('offset', (0, 0, 0)))
        points = self.mesh_points(spec['meshes'], spec.get('exclude', ()))
        if spec['feature'] == 'feed_lips':
            return feed_lips(points, metres, spec.get('insert', '+Y'))
        if spec['feature'] == 'right_end':
            return right_end(points)
        if spec['feature'] == 'left_end':
            return left_end(points)
        if spec['feature'] == 'knob_end':
            return knob_end(points)
        if spec['feature'] == 'rear_end':
            return rear_end(points)
        if spec['feature'] == 'front_end':
            return front_end(points)
        raise ValueError(f'unknown feature {spec["feature"]!r}')


def insert_axis(axis: str) -> np.ndarray:
    """`+Y` / `-X` ... -> unit vector."""
    out = np.zeros(3)
    out['XYZ'.index(axis[1])] = 1.0 if axis[0] == '+' else -1.0
    return out


def feed_lips(points: np.ndarray, metres: float, axis: str = '+Y') -> np.ndarray:
    """Magazine leading FEED_SLAB along its insertion `axis` (`+Y` up into a bottom well, `+X` left side, `-Y` from
    the top): slab bounds centre across, leading extreme along: MAG_SOCKET / mount / motion `mag_socket` pivot.
    Bounds corners FORBIDDEN: curved mag => min z far ahead of the lips, part rotation about a different point per gun."""
    k, sign = 'XYZ'.index(axis[1]), 1.0 if axis[0] == '+' else -1.0
    lead = points[:, k] * sign
    top = points[lead > lead.max() - FEED_SLAB / metres]
    out = (top.min(0) + top.max(0)) / 2
    out[k] = lead.max() * sign
    return out


def mag_base(points: np.ndarray, axis: str = '+Y', share: float = 0.05) -> np.ndarray:
    """Floor plate centre: mean of `points` within `share` of the extent from the far end of insertion `axis` (insert
    `+Y` => base at min y); curved magazines => off the lips' axis."""
    k = 'XYZ'.index(axis[1])
    v = points[:, k] if axis[0] == '+' else -points[:, k]
    return points[v <= v.min() + share * (v.max() - v.min())].mean(0)


def right_end(points: np.ndarray) -> np.ndarray:
    """Centre of the outermost +X fifth of {@code points} (AK charging-handle knob on its carrier)."""
    lo, hi = points.min(0), points.max(0)
    knob = points[points[:, 0] >= hi[0] - 0.2 * (hi[0] - lo[0])]
    return (knob.min(0) + knob.max(0)) / 2


def knob_end(points: np.ndarray) -> np.ndarray:
    """Outermost fifth on the side reaching farther from the bore plane x = 0: handle knob, either side (SCAR)."""
    lo, hi = points.min(0), points.max(0)
    return right_end(points) if hi[0] > -lo[0] else left_end(points)


def left_end(points: np.ndarray) -> np.ndarray:
    """Centre of the outermost -X fifth of {@code points} (SCAR charging-handle knob on its bolt)."""
    lo, hi = points.min(0), points.max(0)
    knob = points[points[:, 0] <= lo[0] + 0.2 * (hi[0] - lo[0])]
    return (knob.min(0) + knob.max(0)) / 2


def rear_end(points: np.ndarray) -> np.ndarray:
    """Centre of the rearmost (+Z, canonical) fifth of {@code points} (AR charging-handle T)."""
    lo, hi = points.min(0), points.max(0)
    latch = points[points[:, 2] >= hi[2] - 0.2 * (hi[2] - lo[2])]
    return (latch.min(0) + latch.max(0)) / 2


def front_end(points: np.ndarray) -> np.ndarray:
    """Centre of the frontmost (-Z, canonical) fifth of {@code points} (AUG charging-handle knob)."""
    lo, hi = points.min(0), points.max(0)
    knob = points[points[:, 2] <= lo[2] + 0.2 * (hi[2] - lo[2])]
    return (knob.min(0) + knob.max(0)) / 2


# stock probes, metres: bottom = lowest section y within BORE_BAND of the bore; faces = section x extent within
# FACE_BAND of the height, FACE_REACH of the bore (bolt knob, sling excluded)
BORE_BAND = 0.01
FACE_BAND = 0.015
FACE_REACH = 0.06


def section(tris: np.ndarray, z: float) -> np.ndarray:
    """(S, 2, 3) segments of {@code tris} cut by the plane at {@code z}."""
    d = tris[:, :, 2] - z
    segments = []
    for a, b in ((0, 1), (1, 2), (2, 0)):
        cross = (d[:, a] < 0) != (d[:, b] < 0)
        f = d[cross, a] / (d[cross, a] - d[cross, b])
        segments.append((np.flatnonzero(cross), tris[cross, a] + (tris[cross, b] - tris[cross, a]) * f[:, None]))
    by_tri = {}
    for rows, points in segments:
        for row, point in zip(rows, points):
            by_tri.setdefault(row, []).append(point)
    return np.array([p for p in by_tri.values() if len(p) == 2]).reshape(-1, 2, 3)


def band_extent(segments: np.ndarray, axis: int, lo: float, hi: float, measure: int):
    """(min, max) of coordinate {@code measure} over the segment parts with coordinate {@code axis} in [lo, hi];
    none => None."""
    a, b = segments[:, 0], segments[:, 1]
    da = b[:, axis] - a[:, axis]
    flat = np.abs(da) < 1e-12
    safe = np.where(flat, 1, da)
    t0 = np.where(flat, 0, (lo - a[:, axis]) / safe)
    t1 = np.where(flat, 1, (hi - a[:, axis]) / safe)
    t_lo, t_hi = np.clip(np.minimum(t0, t1), 0, 1), np.clip(np.maximum(t0, t1), 0, 1)
    inside = np.where(flat, (a[:, axis] >= lo) & (a[:, axis] <= hi), t_hi > t_lo)
    if not inside.any():
        return None
    values = np.concatenate([(a + (b - a) * t[:, None])[inside, measure] for t in (t_lo, t_hi)])
    return float(values.min()), float(values.max())


def stock_probe(tris: np.ndarray, bore_x: float, z: float, y: float | None = None):
    """Stock section at {@code z}: bottom y, and at height {@code y} (default: bottom) the (left, right) faces."""
    segments = section(tris, z)
    if not len(segments):
        raise ValueError(f'no stock section at z {z:.3f}')
    bottom = band_extent(segments, 0, bore_x - BORE_BAND, bore_x + BORE_BAND, 1)
    if bottom is None:
        raise ValueError(f'no stock under the bore at z {z:.3f}')
    y = bottom[0] if y is None else y
    near = segments[np.all(np.abs(segments[:, :, 0] - bore_x) < FACE_REACH, axis=1)]
    faces = band_extent(near, 1, y - FACE_BAND, y + FACE_BAND, 0) if len(near) else None
    if faces is None and len(near) and y < bottom[0] + FACE_BAND:  # hand at the section floor (TACZ Enlisted Garand)
        faces = band_extent(near, 1, bottom[0], bottom[0] + 2 * FACE_BAND, 0)
    if faces is None:
        raise ValueError(f'no stock faces at z {z:.3f} y {y:.3f}')
    return bottom[0], faces


def loops(segments: np.ndarray, snap: float) -> list[np.ndarray]:
    """Section segments joined at endpoints within {@code snap} -> (points) per connected outline."""
    keys = [tuple(np.round(p / snap).astype(np.int64)) for p in segments.reshape(-1, 3)]
    parent = list(range(len(keys)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i
    first = {}
    for i, key in enumerate(keys):
        parent[root(i)] = root(first.setdefault(key, i))
        if i % 2:
            parent[root(i)] = root(i - 1)
    groups = {}
    for i, p in enumerate(segments.reshape(-1, 3)):
        groups.setdefault(root(i), []).append(p)
    return [np.array(g) for g in groups.values()]


def proportions(pose: Pose, metres: float, body: dict, contacts: dict) -> dict:
    """Body length (m) + extents and contact positions as fractions of it, measured from the muzzle end."""
    points = pose.mesh_points(body['meshes'], body.get('exclude', ())) * metres
    lo, hi = points.min(0), points.max(0)
    length = hi[2] - lo[2]
    result = {'length': float(length), 'heightToLength': float((hi[1] - lo[1]) / length),
              'widthToLength': float((hi[0] - lo[0]) / length)}
    for name, spec in body.get('parts', {}).items():
        part = pose.mesh_points(spec['meshes'], spec.get('exclude', ())) * metres
        result[f'{name}.front'] = float((part.min(0)[2] - lo[2]) / length)
        result[f'{name}.rear'] = float((part.max(0)[2] - lo[2]) / length)
    for role, point in contacts.items():
        result[f'{role}.along'] = float((point[2] * metres - lo[2]) / length)
        result[f'{role}.below'] = float((hi[1] - point[1] * metres) / length)
    return result
