"""Hand-keyed motion family (no donor clip: Lahti top magazine + crank) -> source glTF + def on the target gun's own
geometry (metres, -Z forward), then {@link malib.motion.write} of the same spec.

Spec `keyed`: `gun` {model, def}; `hold` {right, left: [x, y, z, w]} reference hand rotations (donor family contacts:
grip frames stay as shipped); `points` {name: {role, offset m}}; `orient` {name: {forearm, palm}} (gun axes; palm =
hand +X right, -X left); `parts` {channel: {role, axis | travel}}; `clips` {clip: {end, <channel>: keys}}.
Keys `[t, value]` (+ `"linear"`: segment to the next key linear, else smoothstep); every key a stop.
- weapon {turn deg xyz about `pivot` point, move m}; part {turn, move, about point, hidden}; crank deg; bolt travel x.
- hand {at point, orient, on part}: `on` => rides that part (key evaluated at the sample time, so two `on` keys blend
  along the moving part).
Spec `reuse` {action: donor def RL}: def copied under this family (donor glb kept).
"""
from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np

from malib import motion
from malib.gltf import Gltf, Writer, decompose, quaternion_matrix
from malib.rig import ROOT, THIRD_PERSON_UNIT, Pose, load_def, metres_per_unit
from malib.stalker_hud import arm_node

RATE = 60


def rotation(deg) -> np.ndarray:
    """Rx Ry Rz (deg) about the gun axes."""
    x, y, z = np.radians(np.asarray(deg, float))
    rx = np.array([[1, 0, 0], [0, math.cos(x), -math.sin(x)], [0, math.sin(x), math.cos(x)]])
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rz = np.array([[math.cos(z), -math.sin(z), 0], [math.sin(z), math.cos(z), 0], [0, 0, 1]])
    return rx @ ry @ rz


def about(r: np.ndarray, point, move=(0, 0, 0)) -> np.ndarray:
    m = np.eye(4)
    m[:3, :3] = r
    m[:3, 3] = np.asarray(point) - r @ np.asarray(point) + np.asarray(move, float)
    return m


def axis_turn(axis, deg) -> np.ndarray:
    a = np.asarray(axis, float) / np.linalg.norm(axis)
    k = np.array([[0, -a[2], a[1]], [a[2], 0, -a[0]], [-a[1], a[0], 0]])
    t = math.radians(deg)
    return np.eye(3) + math.sin(t) * k + (1 - math.cos(t)) * k @ k


def ease(keys: list, t: float):
    """(a, b, f): bracketing key values + eased fraction."""
    if t <= keys[0][0]:
        return keys[0][1], keys[0][1], 0.0
    for k0, k1 in zip(keys, keys[1:]):
        if t <= k1[0]:
            f = (t - k0[0]) / (k1[0] - k0[0])
            return k0[1], k1[1], f if len(k0) > 2 and k0[2] == 'linear' else f * f * (3 - 2 * f)
    return keys[-1][1], keys[-1][1], 0.0


def blend(a: np.ndarray, b: np.ndarray, f: float) -> np.ndarray:
    """Rigid frames: position lerp, rotation slerp."""
    from malib.gltf import quaternion_from_rotation
    qa, qb = quaternion_from_rotation(a[:3, :3]), quaternion_from_rotation(b[:3, :3])
    out = np.eye(4)
    out[:3, :3] = quaternion_matrix(motion.slerp(qa, qb, f))[:3, :3]
    out[:3, 3] = a[:3, 3] + (b[:3, 3] - a[:3, 3]) * f
    return out


class Keyed:
    def __init__(self, spec: dict):
        self.spec = spec
        k = spec['keyed']
        self.k = k
        gun = Gltf(ROOT / k['gun']['model'])
        self.metres = metres_per_unit(load_def(ROOT / k['gun']['def']))
        pose = Pose(gun, np.eye(4), None, 0)
        self.roles = {}
        for slot, node in enumerate(gun.nodes):
            role = (node.get('extras') or {}).get('mineassaultRole')
            if role and role not in self.roles:
                frame = pose.world[slot].copy()
                frame[:3, :3] /= np.linalg.norm(frame[:3, :3], axis=0)
                frame[:3, 3] *= self.metres
                self.roles[role] = frame

    def point(self, name: str) -> np.ndarray:
        if name in self.roles:
            return self.roles[name][:3, 3]
        p = self.k['points'][name]
        return self.roles[p['role']][:3, 3] + np.asarray(p.get('offset', (0, 0, 0)), float)

    def orient(self, name: str, side: str) -> np.ndarray:
        if name == 'grip':
            return quaternion_matrix(self.k['hold'][side])[:3, :3]
        o = self.k['orient'][name]
        y = np.asarray(o['forearm'], float)
        y /= np.linalg.norm(y)
        x = np.asarray(o['palm'], float) * (1 if side == 'right' else -1)
        x = x - (x @ y) * y
        x /= np.linalg.norm(x)
        return np.column_stack((x, y, np.cross(x, y)))

    def part(self, clip: dict, channel: str, t: float) -> tuple[np.ndarray, float]:
        """Part transform in the gun frame (rest = identity) + visibility."""
        spec = self.k['parts'][channel]
        keys = clip.get(channel)
        if not keys:
            return np.eye(4), 1.0
        a, b, f = ease(keys, t)
        if 'axis' in spec:
            deg = a + (b - a) * f
            return about(axis_turn(spec['axis'], deg), self.point(spec['role'])), 1.0
        if 'travel' in spec:
            m = np.eye(4)
            m[:3, 3] = np.asarray(spec['travel'], float) * (a + (b - a) * f)
            return m, 1.0
        pivot = self.point(a.get('about', spec['role']))
        (ta, ma), (tb, mb) = (self.rigid(key, pivot) for key in (a, b))
        hidden = (a if f < 1 else b).get('hidden', False)
        return about(rotation(ta + (tb - ta) * f), pivot, ma + (mb - ma) * f), 0.0 if hidden else 1.0

    def rigid(self, key: dict, pivot: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
        """Part key -> (turn deg, move m); `put` [part point, target point] => move lands the turned part point there."""
        turn = np.asarray(key.get('turn', (0, 0, 0)), float)
        if 'put' not in key:
            return turn, np.asarray(key.get('move', (0, 0, 0)), float)
        held, target = (self.point(name) for name in key['put'])
        return turn, target - (rotation(turn) @ (held - pivot) + pivot)

    def hand_key(self, clip: dict, value: dict, side: str, t: float) -> np.ndarray:
        frame = np.eye(4)
        frame[:3, :3] = self.orient(value.get('orient', 'grip'), side)
        frame[:3, 3] = self.point(value['at'])
        if 'on' in value:
            frame = self.part(clip, value['on'], t)[0] @ frame
        return frame

    def hand(self, clip: dict, side: str, t: float) -> np.ndarray:
        keys = clip.get(f'hand_{side}') or [[0.0, {'at': f'grip_{side}'}]]
        a, b, f = ease(keys, t)
        return blend(self.hand_key(clip, a, side, t), self.hand_key(clip, b, side, t), f)

    def weapon(self, clip: dict, t: float) -> np.ndarray:
        keys = clip.get('weapon')
        if not keys:
            return np.eye(4)
        a, b, f = ease(keys, t)
        lerp = {key: np.asarray(a.get(key, (0, 0, 0)), float)
                + (np.asarray(b.get(key, (0, 0, 0)), float) - np.asarray(a.get(key, (0, 0, 0)), float)) * f
                for key in ('turn', 'move')}
        return about(rotation(lerp['turn']), self.point(self.k.get('pivot', 'grip_right')), lerp['move'])


def build_source(spec: dict) -> list[Path]:
    keyed = Keyed(spec)
    k = spec['keyed']
    parts = list(k['parts'])
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py keyed'}, 'scene': 0,
           'nodes': [{'name': 'weapon', 'children': []}]}
    slots = {'weapon': 0}

    def node(label, local=None, parent=0):
        slots[label] = len(doc['nodes'])
        entry = {'name': label}
        if local is not None:
            t, r, _ = decompose(local)
            entry.update(translation=[float(v) for v in t], rotation=[float(v) for v in r])
        doc['nodes'].append(entry)
        if parent is not None:
            doc['nodes'][parent]['children'].append(slots[label])

    rests = {}
    for channel, p in k['parts'].items():
        rests[channel] = np.eye(4)
        rests[channel][:3, 3] = keyed.point(p['role'])
        node(channel, rests[channel])
    for label, c in spec['source']['contacts'].items():
        if 'node' in c and c['node'] not in slots:
            node(c['node'], keyed.roles[label])
    node('arm_right', parent=None)
    node('arm_left', parent=None)
    doc['scenes'] = [{'nodes': [0, slots['arm_right'], slots['arm_left']]}]
    writer = Writer(doc)
    animations = []
    for name, clip in k['clips'].items():
        end = clip['end']
        times = sorted({round(i / RATE, 6) for i in range(int(round(end * RATE)) + 1)} | {float(end)})
        samples = {target: [] for target in ['weapon', 'arm_right', 'arm_left', *parts]}
        for t in times:
            samples['weapon'].append(decompose(keyed.weapon(clip, t)))
            for side in ('right', 'left'):
                samples[f'arm_{side}'].append(decompose(arm_node(keyed.weapon(clip, t) @ keyed.hand(clip, side, t))))
            for channel in parts:
                m, visible = keyed.part(clip, channel, t)
                tr, r, _ = decompose(m @ rests[channel])
                samples[channel].append((tr, r, np.full(3, visible)))
        time_accessor = writer.accessor(np.array([[t] for t in times]), 'SCALAR', [times[0]], [times[-1]])
        samplers, channels = [], []
        for target, values in samples.items():
            for path, column, kind in (('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')):
                channels.append({'sampler': len(samplers), 'target': {'node': slots[target], 'path': path}})
                samplers.append({'input': time_accessor, 'output': writer.accessor([v[column] for v in values], kind),
                                 'interpolation': 'LINEAR'})
        animations.append({'name': name, 'samplers': samplers, 'channels': channels})
    doc['animations'] = animations
    model, definition = ROOT / spec['source']['model'], ROOT / spec['source']['def']
    model.parent.mkdir(parents=True, exist_ok=True)
    model.write_bytes(writer.encode())
    definition.write_text(json.dumps({'display': {'thirdPerson': {'scale': [1 / THIRD_PERSON_UNIT] * 3}}}, indent=2) + '\n')
    return [model, definition]


def write_reuse(spec: dict) -> list[Path]:
    paths = []
    for action, donor in spec.get('reuse', {}).items():
        namespace, family = donor.split(':')
        stem = motion.stem(action)
        source = ROOT / 'content/packs' / f'{namespace}' / f'mineassault/{namespace}/motions/{family}/{stem}.json'
        definition = json.loads(source.read_text())
        definition['family'] = spec['motion']['family']
        _, path = motion.motion_paths(spec, action)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(definition, indent=2) + '\n')
        paths.append(path)
    return paths


def build(spec: dict, extract: bool = True) -> list[Path]:
    paths = build_source(spec)
    if extract:
        paths += motion.write(spec) + write_reuse(spec)
    return paths
