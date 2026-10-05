"""Contact-relative motion assets (canonicalFrame mineassault-v2) and their source trajectories."""
from __future__ import annotations

import json
from pathlib import Path
import re

import numpy as np

from malib.axes import source_to_canonical_basis
from malib.gltf import Gltf, Writer, decompose, translation
from malib.rig import ROOT, Pose, load_def, metres_per_unit

CANONICAL_FRAME = 'mineassault-v2'
PIVOT = 'grip_right'
HANDS = ('hand_right', 'hand_left')


def canonical_matrix(forward, up):
    result = np.eye(4)
    result[:3, :3] = source_to_canonical_basis(forward, up)
    return result


def window(segments: list) -> dict:
    """Action segments -> one source window; one clip, contiguous, forward, one speed."""
    clips = {s['clip'] for s in segments}
    speeds = {s.get('speed', 1.0) for s in segments}
    if (len(clips) != 1 or len(speeds) != 1 or any(s.get('reverse') for s in segments)
            or any(a['end'] != b['start'] for a, b in zip(segments, segments[1:]))):
        raise ValueError(f'motion window {segments}: needs one clip, contiguous, forward, one speed')
    return {'clip': clips.pop(), 'start': segments[0]['start'], 'end': segments[-1]['end'], 'speed': speeds.pop()}


class Source:
    """Authoritative gun + hands animation of one spec action, sampled at its own key times inside the window.

    Reference pose = {@code source.reference} ({clip, time}; default window start): contacts + pivot measured there,
    weapon motion relative to it => a window starting mid-action (gun turned, hands off the grips) still starts from
    idle contacts and keeps its start offset.
    """

    def __init__(self, spec: dict, action: str):
        self.spec = spec
        self.action = action
        source = spec['source']
        self.gltf = Gltf(ROOT / source['model'])
        self.definition = load_def(ROOT / source['def'])
        self.metres = metres_per_unit(self.definition)
        self.segment = window(spec['actions'][action])
        self.canonical = canonical_matrix(source['forward'], source['up'])
        self.animation = self.segment['clip']
        self.times = self.gltf.key_times(self.animation, self.segment['start'], self.segment['end'])
        if abs(self.times[0] - self.segment['start']) > 1e-4 or abs(self.times[-1] - self.segment['end']) > 1e-4:
            raise ValueError(f'action window {self.segment["start"]}..{self.segment["end"]} is not keyed at both ends')
        self.first = self.pose(self.times[0])
        reference = source.get('reference')
        self.reference = self.first if reference is None else Pose(self.gltf, self.canonical, reference['clip'],
                                                                   reference['time'])
        self.carry = self.first.node(source['weapon']) @ np.linalg.inv(self.reference.node(source['weapon']))

    def pose(self, time) -> Pose:
        return Pose(self.gltf, self.canonical, self.animation, time)

    def pivot(self):
        """Reference pivot frame: {@code grip_right} point, canonical axes."""
        return translation(*self.reference_contact(PIVOT)[:3, 3])

    def frames(self):
        """Per key: (time, F(t) pivot frame, hand frames, posed scene); source units."""
        source = self.spec['source']
        gun_inverse = np.linalg.inv(self.reference.node(source['weapon']))
        pivot = self.pivot()
        for time in self.times:
            pose = self.first if time == self.times[0] else self.pose(time)
            delta = pose.node(source['weapon']) @ gun_inverse
            hands = {channel: pose.hand(arm) for channel, arm in source['hands'].items()}
            yield time, delta @ pivot, hands, pose

    def reference_contact(self, role):
        """Contact frame at the reference pose: hand frame for a hand contact (grip roles carry hand orientation)."""
        spec = self.spec['source']['contacts'][role]
        if 'hand' in spec:
            return self.reference.hand(self.spec['source']['hands'][spec['hand']])
        return translation(*self.reference.feature(spec))

    def contact(self, role):
        """{@link #reference_contact} carried by the weapon to the window start."""
        return self.carry @ self.reference_contact(role)

    def contact_point(self, role):
        return self.contact(role)[:3, 3]


def extract(spec: dict, action: str) -> tuple[bytes, dict]:
    """Motion GLB + motion def for {@code action} of {@code spec}; translations in metres, pivot-relative."""
    source = Source(spec, action)
    metres = source.metres
    frames = list(source.frames())
    pivot_inverse = np.linalg.inv(source.pivot())
    contacts = {}
    for role in spec['source']['contacts']:
        frame = pivot_inverse @ source.reference_contact(role)
        frame[:3, 3] *= metres
        contacts[role] = frame
    if np.linalg.norm(contacts[PIVOT][:3, 3]) > 1e-6:
        raise ValueError(f'{PIVOT} contact must be the pivot')
    weapon, hands = [], {channel: [] for channel in spec['source']['hands']}
    for _, frame, hand_frames, _ in frames:
        w = pivot_inverse @ frame
        w[:3, 3] *= metres
        weapon.append(decompose(w))
        frame_inverse = np.linalg.inv(frame)
        for channel, hand in hand_frames.items():
            h = frame_inverse @ hand
            h[:3, 3] *= metres
            hands[channel].append(decompose(h))

    channels = ['weapon', *spec['source']['hands']]
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py motion extract'}, 'scene': 0,
           'nodes': [{'name': 'motion_weapon', 'extras': {'mineassaultMotionChannel': 'weapon'}, 'children': []}]}
    for channel in channels[1:]:
        doc['nodes'][0]['children'].append(len(doc['nodes']))
        doc['nodes'].append({'name': f'motion_{channel}', 'extras': {'mineassaultMotionChannel': channel}})
    for role, frame in contacts.items():
        doc['nodes'][0]['children'].append(len(doc['nodes']))
        node = {'name': f'contact_{role}', 'extras': {'mineassaultMotionContact': role}}
        t, r, _ = decompose(frame)
        if np.linalg.norm(t) > 0:
            node['translation'] = [float(v) for v in t]
        if abs(r[3]) < 1 - 1e-12:
            node['rotation'] = [float(v) for v in r]
        doc['nodes'].append(node)
    doc['scenes'] = [{'nodes': [0, len(doc['nodes'])]}]
    doc['nodes'].append({'name': 'motion_asset_marker', 'mesh': 0, 'scale': [0, 0, 0]})
    doc['extras'] = {
        'mineassaultMotionNormalization': {
            'canonicalFrame': CANONICAL_FRAME, 'sourceForwardAxis': spec['source']['forward'],
            'sourceUpAxis': spec['source']['up'],
            'sourceToCanonicalMatrix': source.canonical[:3, :3].reshape(-1).tolist()},
        'mineassaultMotionSource': {
            'model': spec['source']['model'], 'def': spec['source']['def'], 'action': action,
            'animation': source.animation, 'start': source.segment['start'], 'end': source.segment['end'],
            'sourceMetresPerUnit': metres, 'keys': len(frames)},
    }
    writer = Writer(doc)
    times = source.times - source.times[0]
    time_accessor = writer.accessor(times[:, None], 'SCALAR', [0], [float(times[-1])])
    samplers, animation_channels = [], []
    for slot, samples in enumerate([weapon, *[hands[c] for c in channels[1:]]]):
        for path, column, kind in (('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')):
            output = writer.accessor([s[column] for s in samples], kind)
            animation_channels.append({'sampler': len(samplers), 'target': {'node': slot, 'path': path}})
            samplers.append({'input': time_accessor, 'output': output, 'interpolation': 'LINEAR'})
    positions = writer.accessor([[-0.001, 0, 0], [0.001, 0, 0], [0, 0.001, 0]], 'VEC3',
                                [-0.001, 0, 0], [0.001, 0.001, 0])
    normals = writer.accessor([[0, 0, 1]] * 3, 'VEC3')
    doc['meshes'] = [{'name': 'motion_asset_marker', 'primitives': [
        {'attributes': {'POSITION': positions, 'NORMAL': normals}}]}]
    doc['animations'] = [{'name': action, 'samplers': samplers, 'channels': animation_channels}]
    motion = spec['motion']
    namespace, family = motion['family'].split(':')
    definition = {'family': motion['family'], 'action': action,
                  'model': f'{namespace}:models/motions/{family}/{stem(action)}.glb', 'clip': action,
                  'start': 0.0, 'end': round(float(times[-1]), 6), 'speed': source.segment.get('speed', 1.0)}
    return writer.encode(), definition


def stem(action: str) -> str:
    """Action key -> resource path segment (lower case only): {@code loadStart -> load_start}."""
    return re.sub('([A-Z])', r'_\1', action).lower()


def motion_paths(spec: dict, action: str) -> tuple[Path, Path]:
    motion = spec['motion']
    namespace, family = motion['family'].split(':')
    pack = ROOT / motion['pack']
    return (pack / f'assets/{namespace}/models/motions/{family}/{stem(action)}.glb',
            pack / f'mineassault/{namespace}/motions/{family}/{stem(action)}.json')


def write(spec: dict) -> list[Path]:
    """Every spec action -> its motion GLB + def."""
    paths = []
    for action in spec['actions']:
        glb, definition = extract(spec, action)
        glb_path, def_path = motion_paths(spec, action)
        glb_path.parent.mkdir(parents=True, exist_ok=True)
        def_path.parent.mkdir(parents=True, exist_ok=True)
        glb_path.write_bytes(glb)
        def_path.write_text(json.dumps(definition, indent=2) + '\n')
        paths += [glb_path, def_path]
    return paths


def load_spec(path) -> dict:
    return json.loads(Path(path).read_text())
