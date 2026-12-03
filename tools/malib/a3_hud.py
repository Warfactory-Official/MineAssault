"""Arma 3 first-person clips (`tools/a3_dump`) -> one motion source glTF + def per family for {@link malib.motion.extract}.

Spec `families.<name>`: motion-spec keys (`actions`, `motion`, `commits`, `reversed`, `contactRotations`) + `a3`:
`reference` {animation, time}, `animations` {name: {clip, from?, to?, hold?, align?, events?}}, `actions`,
`source_contacts`, `contacts`, `parts`.
FK: non-root bones = rest offset (pivots) x stored rotation, stored translation IGNORED (RTM noise; measured: hands
land on the launcher grip only without it); pelvis = stored translation.
Handedness: A3 (+X right +Y up +Z forward, left-handed) -> glTF by S = diag(1, 1, -1) conjugation (forward -Z).
View frame = eye midpoint x head orientation of the SAME frame (`camera` is not rigid to the head: eye - camera spans
0.22 m in moves, -0.30 m in a gesture).
Gun frame = RIGHT HAND frame, never the `weapon` / `launcher` bone: that bone slides 0.2-0.4 m off the right hand
between clips (run, sprint, kneel gestures; |right - left hand| constant 0.21 m) and its stored y is not kneel-corrected
(0.5 m low in the kneel gestures) => bone-relative hands leave the contacts in holds.
Hand frame: origin = wrist + `FIST` m along the forearm, +Y forearm -> fist, X/Z fixed by the rest pose; roll constant
`E` cancels in the binding (q_src q_k^-1).
Clip time: gesture / move duration = 1 / speed (loops per second); speed 0 = held pose.
Animation `align` {fade s}: both hands' gun-relative pose at the first / last key re-seated on the family reference
hold (rigid correction, smoothstep to 0 over `fade`): gesture / move holds differ from the reference hold by 0.04-0.2 m.
Parts: `slide` / `hinge` (synthetic keys on animation `events`), `carry` (rides a hand from `pick` to `insert`).
Amplitudes of synthetic parts = donor TACZ / STALKER travel (rocket pouch->socket, 52 deg chamber, 0.118 m pump);
timing = A3 hand events: open at the hand's arrival, close at its departure.
"""
from __future__ import annotations

import gzip
import json
from functools import lru_cache
from pathlib import Path

import numpy as np

from malib.gltf import Writer, decompose, quaternion_from_rotation, quaternion_matrix
from malib.rig import ROOT, THIRD_PERSON_UNIT
from malib.stalker_hud import arm_node

DUMP = ROOT / 'tools/a3_dump'
FIST = 0.085
FLIP = np.diag([1.0, 1.0, -1.0, 1.0])
HAND = {'right': ('righthand', 'rightforearmroll'), 'left': ('lefthand', 'leftforearmroll')}


@lru_cache(maxsize=None)
def skeleton() -> dict:
    sk = json.loads((DUMP / 'skeleton.json').read_text())
    return {'parents': sk['parents'], 'pivots': {k: np.array(v, float) for k, v in sk['pivots'].items()}}


@lru_cache(maxsize=None)
def clip(name: str) -> dict:
    """`moves/launcher/X` | `gestures/X` -> dump dict with rot (F, B, 4), pos (F, B, 3)."""
    data = json.loads(gzip.open(DUMP / f'{name}.json.gz').read())
    data['rot'] = np.array(data['rot'], float).reshape(len(data['rot']), -1, 4)
    data['pos'] = np.array(data['pos'], float).reshape(len(data['pos']), -1, 3)
    return data


def duration(data: dict) -> float:
    """Clip length s; held pose (speed 0) = 0."""
    return 1.0 / data['speed'] if data['speed'] else 0.0


def fk(data: dict, frame: int) -> dict:
    """Bone -> 4x4 world (A3 axes, feet space)."""
    sk = skeleton()
    world = {}
    for i, bone in enumerate(data['bones']):
        if bone not in sk['pivots']:
            continue
        m = np.eye(4)
        m[:3, :3] = quaternion_matrix(data['rot'][frame, i])
        parent = sk['parents'][bone]
        if not parent:
            m[:3, 3] = data['pos'][frame, i]
        else:
            m[:3, 3] = sk['pivots'][bone] - sk['pivots'][parent]
            m = world[parent] @ m
        world[bone] = m
    return world


def rest_frame(side: str) -> np.ndarray:
    """Hand frame at the bone rest orientation (columns X, Y = forearm direction, Z), A3 axes."""
    sk = skeleton()
    wrist, forearm = HAND[side]
    y = sk['pivots'][wrist] - sk['pivots'][forearm]
    y /= np.linalg.norm(y)
    x = np.cross(y, (0.0, 0.0, 1.0))
    x /= np.linalg.norm(x)
    z = np.cross(x, y)
    frame = np.eye(4)
    frame[:3, :3] = np.column_stack((x, y, z))
    return frame


def to_gltf(m: np.ndarray) -> np.ndarray:
    return FLIP @ m @ FLIP


def view(world: dict) -> np.ndarray:
    """Eye midpoint x head orientation, A3 axes."""
    frame = world['head'].copy()
    frame[:3, :3] = frame[:3, :3] / np.linalg.norm(frame[:3, :3], axis=0)
    frame[:3, 3] = (world['eyeleft'][:3, 3] + world['eyeright'][:3, 3]) / 2
    return frame


def hand(world: dict, side: str) -> np.ndarray:
    """Hand frame, A3 axes, world."""
    rest = rest_frame(side)
    bone = world[HAND[side][0]].copy()
    bone[:3, :3] = bone[:3, :3] / np.linalg.norm(bone[:3, :3], axis=0)
    frame = bone @ rest
    frame[:3, 3] = bone[:3, 3] + bone[:3, :3] @ (rest[:3, 1] * FIST)
    return frame


def slerp(a, b, f):
    b = -b if np.dot(a, b) < 0 else b
    angle = np.arccos(np.clip(np.dot(a, b), -1, 1))
    if angle < 1e-6:
        return a + (b - a) * f
    return (np.sin((1 - f) * angle) * a + np.sin(f * angle) * b) / np.sin(angle)


def frame_at(data: dict, time: float) -> dict:
    """One-frame dump at clip second `time`: quaternions slerped, translations lerped."""
    times = np.asarray(data['times'], float) * duration(data)
    if len(times) == 1 or not duration(data):
        k, f = 0, 0.0
    else:
        k = int(np.clip(np.searchsorted(times, time, side='right') - 1, 0, len(times) - 2))
        f = float(np.clip((time - times[k]) / (times[k + 1] - times[k]), 0, 1))
    rot = np.array([slerp(a, b, f) for a, b in zip(data['rot'][k], data['rot'][min(k + 1, len(times) - 1)])])
    pos = data['pos'][k] + (data['pos'][min(k + 1, len(times) - 1)] - data['pos'][k]) * f
    return {**data, 'rot': rot[None], 'pos': pos[None]}


def smoothstep(x: float) -> float:
    x = float(np.clip(x, 0, 1))
    return x * x * (3 - 2 * x)


def blend(a: np.ndarray, b: np.ndarray, f: float) -> np.ndarray:
    """Rigid blend a -> b."""
    out = np.eye(4)
    out[:3, :3] = quaternion_matrix(slerp(quaternion_of(a), quaternion_of(b), f))
    out[:3, 3] = a[:3, 3] + (b[:3, 3] - a[:3, 3]) * f
    return out


def quaternion_of(m: np.ndarray) -> np.ndarray:
    return quaternion_from_rotation(m[:3, :3] / np.linalg.norm(m[:3, :3], axis=0))


class Family:
    """One family's `a3` block: sampled animations, contacts, parts."""

    def __init__(self, spec: dict, name: str):
        self.name = name
        self.fam = spec['families'][name]
        self.a3 = self.fam['a3']
        ref = self.a3['reference']
        self.ref_gun, self.ref_hands = self.pose(ref['animation'], ref['time'], aligned=False)

    def entry(self, name: str) -> dict:
        return self.a3['animations'][name]

    def span(self, name: str) -> tuple[float, float]:
        e = self.entry(name)
        if 'hold' in e:
            return 0.0, e['hold']
        return e.get('from', 0.0), e.get('to', duration(clip(e['clip'])))

    def length(self, name: str) -> float:
        lo, hi = self.span(name)
        return hi - lo

    def event(self, name: str, at) -> float:
        """Number s, or an event name of animation `name` (animation-local s)."""
        return float(self.entry(name)['events'][at] if isinstance(at, str) else at)

    def pose(self, name: str, time: float, aligned: bool = True) -> tuple[np.ndarray, dict]:
        """(gun = right hand, {side: hand}) in the view frame, A3 axes, at animation-local `time`."""
        e = self.entry(name)
        data = clip(e['clip'])
        frame = frame_at(data, time + self.span(name)[0]) if duration(data) else frame_at(data, 0.0)
        world = fk(frame, 0)
        v = np.linalg.inv(view(world))
        hands = {side: v @ hand(world, side) for side in HAND}
        gun = hands['right']
        if aligned and 'align' in e:
            hands = self.align(name, time, gun, hands)
        return gun, hands

    def align(self, name: str, time: float, gun: np.ndarray, hands: dict) -> dict:
        fade = self.entry(name)['align']['fade']
        end = self.length(name)
        out = {}
        for side in HAND:
            ends = []
            for t in (0.0, end):
                g, h = self.pose(name, t, aligned=False)
                ends.append(np.linalg.inv(self.ref_gun) @ self.ref_hands[side] @ np.linalg.inv(np.linalg.inv(g) @ h[side]))
            c = blend(np.eye(4), ends[0], 1 - smoothstep(time / fade)) if time < end / 2 \
                else blend(np.eye(4), ends[1], 1 - smoothstep((end - time) / fade))
            out[side] = gun @ c @ np.linalg.inv(gun) @ hands[side]
        return out

    def keys(self, name: str) -> list[float]:
        e, end = self.entry(name), self.length(name)
        data = clip(e['clip'])
        if not duration(data):
            return [0.0, end]
        lo = self.span(name)[0]
        times = np.asarray(data['times'], float) * duration(data)
        return [0.0, *[float(t - lo) for t in times if lo + 1e-6 < t < lo + end - 1e-6], end]

    def gun_hand(self, name: str, time: float, side: str) -> np.ndarray:
        """Hand frame in the gun frame."""
        g, h = self.pose(name, time)
        return np.linalg.inv(g) @ h[side]

    def contact(self, c: dict) -> np.ndarray:
        """Contact spec {hand, animation, time | event, point?} -> frame at the reference gun, glTF axes."""
        frame = self.ref_gun @ self.gun_hand(c['animation'], self.event(c['animation'], c['time']), c['hand'])
        if c.get('point'):
            frame[:3, :3] = np.eye(3)
        return to_gltf(frame)

    def part_nodes(self, name: str, time: float, parts: dict) -> dict:
        """Part -> (node local frame, scale) in glTF axes at animation-local `time` of animation `name`; parts of
        other animations rest."""
        out = {}
        for part, p in parts.items():
            own = name if 'slide' in p and name in p['slide']['byAnimation'] else p.get('animation')
            t = time if own == name else None
            if 'slide' in p:
                keys = [(self.event(name, e), f) for e, f in p['slide']['byAnimation'][name]['keys']] if t is not None else []
                f = 0.0 if t is None else float(np.interp(t, [k[0] for k in keys], [k[1] for k in keys]))
                local = np.eye(4)
                local[:3, 3] = (FLIP[:3, :3] @ self.ref_hands['right'][:3, 3]) + np.asarray(p['slide']['origin'], float) \
                    + np.asarray(p['slide']['travel'], float) * f
                out[part] = (local, 1.0)
            elif 'hinge' in p:
                keys = [(self.event(own, e), a) for e, a in p['hinge']['keys']]
                angle = 0.0 if t is None else np.radians(np.interp(t, [k[0] for k in keys], [k[1] for k in keys]))
                axis = np.asarray(p['hinge']['axis'], float)
                k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
                local = np.eye(4)
                local[:3, :3] = np.eye(3) + np.sin(angle) * k + (1 - np.cos(angle)) * k @ k
                local[:3, 3] = (FLIP[:3, :3] @ self.ref_hands['right'][:3, 3]) + np.asarray(p['hinge']['origin'], float)
                out[part] = (local, 1.0)
            else:
                c = p['carry']
                pick, insert = self.event(own, c['pick']), self.event(own, c['insert'])
                socket = self.ref_gun @ self.gun_hand(own, insert, c['hand'])
                rest = np.eye(4)
                rest[:3, 3] = socket[:3, 3]
                if t is None or t >= insert:
                    local, visible = rest, 1.0
                else:
                    local = self.ref_gun @ self.gun_hand(own, t, c['hand']) @ np.linalg.inv(
                        self.gun_hand(own, insert, c['hand'])) @ np.linalg.inv(self.ref_gun) @ rest
                    visible = 1.0 if t >= pick else 0.0
                out[part] = (to_gltf(local), visible)
        return out



def build_source(spec: dict, name: str) -> list[Path]:
    """Family `name` -> source glTF + def under spec `out`."""
    fam = Family(spec, name)
    a3 = fam.a3
    weapon = a3.get('weapon', 'weapon')
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py a3-hud'}, 'scene': 0,
           'nodes': [{'name': weapon, 'children': []}]}
    slots = {weapon: 0}

    def node(label, local=None, parent=0):
        slots[label] = len(doc['nodes'])
        entry = {'name': label}
        if local is not None:
            t, r, sc = decompose(local)
            entry.update(translation=[float(v) for v in t], rotation=[float(v) for v in r], scale=[float(v) for v in sc])
        doc['nodes'].append(entry)
        if parent is not None:
            doc['nodes'][parent]['children'].append(slots[label])

    parts = {p: v for p, v in a3.get('parts', {}).items() if 'hinge' in v or 'carry' in v or 'slide' in v}
    for part, p in parts.items():
        node(part, fam.part_nodes('', 0.0, {part: p})[part][0])
    for label, c in a3.get('contacts', {}).items():
        node(label, fam.contact(c))
    node('arm_right', parent=None)
    node('arm_left', parent=None)
    doc['scenes'] = [{'nodes': [0, slots['arm_right'], slots['arm_left']]}]
    writer = Writer(doc)
    animations = []
    ref_inverse = np.linalg.inv(fam.ref_gun)
    for name_, entry in a3['animations'].items():
        times = fam.keys(name_)
        posed = [fam.part_nodes(name_, t, parts) for t in times]
        samples = []
        for t in times:
            gun, hands = fam.pose(name_, t)
            samples.append({weapon: to_gltf(gun @ ref_inverse),
                            **{f'arm_{s}': arm_node(to_gltf(hands[s])) for s in HAND},
                            **{p: m for p, (m, _) in posed[len(samples)].items()}})
        hidden = {p: [x[p][1] for x in posed] for p in parts}
        time_accessor = writer.accessor(np.array([[t] for t in times]), 'SCALAR', [times[0]], [times[-1]])
        samplers, channels = [], []
        for target in [weapon, 'arm_right', 'arm_left', *parts]:
            trs = [decompose(s[target]) for s in samples]
            for path, column, kind in (('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')):
                values = [v[column] * hidden[target][i] if path == 'scale' and target in parts else v[column]
                          for i, v in enumerate(trs)]
                channels.append({'sampler': len(samplers), 'target': {'node': slots[target], 'path': path}})
                samplers.append({'input': time_accessor, 'output': writer.accessor(values, kind), 'interpolation': 'LINEAR'})
        animations.append({'name': name_, 'samplers': samplers, 'channels': channels})
    doc['animations'] = animations
    model, definition = ROOT / source_paths(spec, name)[0], ROOT / source_paths(spec, name)[1]
    model.parent.mkdir(parents=True, exist_ok=True)
    model.write_bytes(writer.encode())
    definition.write_text(json.dumps({'display': {'thirdPerson': {'scale': [1 / THIRD_PERSON_UNIT] * 3}}}, indent=2) + '\n')
    return [model, definition]


def source_paths(spec: dict, name: str) -> tuple[str, str]:
    return f"{spec['out']}/{name}.glb", f"{spec['out']}/{name}.json"


def family_spec(spec: dict, name: str) -> dict:
    """Family block -> {@link malib.motion.extract} spec."""
    fam = spec['families'][name]
    f = Family(spec, name)
    model, definition = source_paths(spec, name)
    a3 = fam['a3']
    actions = {}
    for action, a in a3['actions'].items():
        actions[action] = []
        for run in a['animations']:
            segment = {'clip': run['animation'], 'start': 0.0, 'end': round(f.length(run['animation']), 6)}
            if 'rate' in run:
                segment['rate'] = run['rate']
            actions[action].append(segment)
    parts = {}
    for part, p in a3.get('parts', {}).items():
        entry = {k: v for k, v in p.items() if k in ('actions', 'origin')}
        entry['node'] = part
        if 'hinge' in p:
            entry.update(turn=p['hinge']['turn'], gain=1.0)
        out_part = entry
        parts[part] = out_part
    out = {'actions': actions, 'motion': fam['motion'], 'realLengthM': fam.get('realLengthM', 1.0),
           'source': {'model': model, 'def': definition, 'forward': '-Z', 'up': '+Y', 'weapon': a3.get('weapon', 'weapon'),
                      'reference': {'clip': a3['reference']['animation'], 'time': a3['reference']['time']},
                      'hands': {'hand_right': 'arm_right', 'hand_left': 'arm_left'},
                      'contacts': a3['source_contacts'], 'parts': parts}}
    for key in ('reversed', 'commits', 'tails', 'contactRotations'):
        if key in fam:
            out[key] = fam[key]
    return out


def build(spec: dict, only: list[str] | None = None, extract: bool = True) -> list[Path]:
    from malib import motion
    paths = []
    for name in only or spec['families']:
        paths += build_source(spec, name)
        if extract:
            paths += motion.write(family_spec(spec, name))
    return paths
