"""STALKER (X-Ray) first-person HUD clips -> one motion source glTF + def for {@link malib.motion.extract}.

Frames: `tools/blender/stalker_hud_dump.py` (hands + weapon bone frames, armature space, metres) trimmed into spec
`stalker.frames` (gzip, in repo). Gun body = hands `attach` bone x root^-1(rest) x root(t) x root^-1(rest): X-Ray HUD
weapon root keys carry a constant model offset (0.03, 0.19, -0.17 m on the 3DSS FN2000) the engine never shows; its
change inside a clip (kick) kept. Scene = gun body at the reference (gun model axes: +Y forward, +Z up, 1 unit = 1 m).
Hand frame: knuckle mean (fingers 1-4 bases), +Y wrist -> knuckles, X = palm normal (right) / -palm normal (left).
Animation `leftHand` {from, to, window}: left hand replaced by the body-relative hold of `from` -> `to` (frame 0 of
each): FN2000 left hand never leaves its GL handguard; a host's rifle hold != the launcher hold.
Animation `segments` [{animation, from, to (s; to < from = reversed), gap (s, linear bridge)}]: keys spliced from
other animations (X-Ray FN2000 has no GL unload: reload open + carry reversed + close).
Spec `sounds` {files: {name: path}, events: {event: [{file, from, to, at}]}}: pieces (s) mixed at `at` -> family pack
`<ns>:fn2000.<event>` (`fn_mis` timing != its clip => unjam / unload = reload transients placed on the clip).
"""
from __future__ import annotations

import gzip
import json
import subprocess
from pathlib import Path

import numpy as np

from malib.gltf import Writer, decompose, quaternion_from_rotation, quaternion_matrix
from malib.motion import slerp
from malib.rig import ARM_BASIS, FIST_LOCAL, ROOT, THIRD_PERSON_UNIT

FPS = 30.0
FINGERS = {side: [f'bip01_{side}_finger{i}' for i in range(1, 5)] for side in 'rl'}
HAND_BONES = ['r_hand', 'l_hand', *FINGERS['r'], *FINGERS['l']]
SYNTHETIC_HOLD = 0.1


def trim(spec: dict, dump: Path) -> Path:
    """Full Blender dump -> spec `stalker.frames`: referenced clips, the attach / hand / gun bones, 1e-6 m."""
    s = spec['stalker']
    full = json.loads(dump.read_text())
    clips = [a for a in s['animations'].values() if 'segments' not in a]
    hand_clips = {a['hands'] for a in clips}
    gun_clips = {a['gun'] for a in clips} | {s['rootRest']['gun']}
    hand_bones = [s['attach'], *HAND_BONES]
    round6 = lambda m: [[round(v, 6) for v in row] for row in m]
    out = {'hands': {name: {'speed': c['speed'], 'frames': [{b: round6(f[b]) for b in hand_bones} for f in c['frames']]}
                     for name, c in full['hands']['clips'].items() if name in hand_clips},
           'gun': {name: {'speed': c['speed'], 'frames': [{b: round6(m) for b, m in f.items()} for f in c['frames']]}
                   for name, c in full['gun']['clips'].items() if name in gun_clips},
           'gunRest': {b: round6(r['matrix']) for b, r in full['gun']['rest'].items()},
           'gunVertices': {b: [[round(v, 6) for v in p] for p in full['gun']['vertices'][b]]
                           for c in s['contacts'].values() for b in c.get('roundBase', [])}}
    missing = (hand_clips - out['hands'].keys()) | (gun_clips - out['gun'].keys())
    if missing:
        raise ValueError(f'clips not in the dump: {sorted(missing)}')
    path = ROOT / s['frames']
    with gzip.GzipFile(path, 'wb', mtime=0) as fh:
        fh.write(json.dumps(out, separators=(',', ':')).encode())
    return path


class Hud:
    def __init__(self, spec: dict):
        self.s = spec['stalker']
        with gzip.open(ROOT / self.s['frames'], 'rt') as fh:
            self.data = json.load(fh)
        rest = self.data['gun'][self.s['rootRest']['gun']]['frames'][self.s['rootRest']['frame']]
        self.root_rest_inverse = np.linalg.inv(np.array(rest[self.s['root']]))

    def frames(self, name):
        """Animation `name` -> [(time s, hands frame, gun frame)] on the hands clip's keys; gun clip held at its end."""
        a = self.s['animations'][name]
        if 'segments' in a:
            out = []
            for seg in a['segments']:
                lo, hi = sorted((seg['from'], seg['to']))
                keys = [k for k in self.frames(seg['animation']) if lo - 1e-6 <= k[0] <= hi + 1e-6]
                keys = keys[::-1] if seg['to'] < seg['from'] else keys
                t0 = out[-1][0] + seg.get('gap', 0) if out else 0
                out += [(t0 + abs(t - keys[0][0]), hf, gf) for t, hf, gf in keys]
            return out
        hands, gun = self.data['hands'][a['hands']], self.data['gun'][a['gun']]
        out = []
        for k, hf in enumerate(hands['frames']):
            t = k / (FPS * hands['speed'])
            g = min(int(round(t * FPS * gun['speed'])), len(gun['frames']) - 1)
            out.append((t, hf, gun['frames'][g]))
        return out

    def body(self, hf, gf):
        """Gun body frame, hands space."""
        return np.array(hf[self.s['attach']]) @ self.root_rest_inverse @ np.array(gf[self.s['root']]) \
            @ self.root_rest_inverse

    def part(self, gf, bone):
        """Part bone frame, gun body coords."""
        return np.linalg.inv(self.root_rest_inverse @ np.array(gf[self.s['root']])) @ np.array(gf[bone])

    @staticmethod
    def hand(hf, side):
        wrist = np.array(hf[f'{side}_hand'])[:3, 3]
        knuckles = [np.array(hf[f])[:3, 3] for f in FINGERS[side]]
        k = np.mean(knuckles, axis=0)
        y = (k - wrist) / np.linalg.norm(k - wrist)
        spread = knuckles[3] - knuckles[0]
        x = np.cross(y, spread) if side == 'r' else -np.cross(spread, y)
        x -= (x @ y) * y
        x /= np.linalg.norm(x)
        frame = np.eye(4)
        frame[:3, :3] = np.column_stack((x, y, np.cross(x, y)))
        frame[:3, 3] = k
        return frame

    def round_base(self, bones):
        """Body coords: centre of the rear (-Y) face of `bones`' vertices at the root rest pose."""
        gf = self.data['gun'][self.s['rootRest']['gun']]['frames'][self.s['rootRest']['frame']]
        points = []
        for b in bones:
            posed = self.part(gf, b) @ np.linalg.inv(np.array(self.data['gunRest'][b]))
            v = np.array(self.data['gunVertices'][b])
            points.append((np.c_[v, np.ones(len(v))] @ posed.T)[:, :3])
        p = np.concatenate(points)
        lo, hi = p.min(0), p.max(0)
        return np.array([(lo[0] + hi[0]) / 2, lo[1], (lo[2] + hi[2]) / 2])


def arm_node(hand_frame):
    """Arm-model node whose {@link malib.rig.Pose#hand} is `hand_frame` (unit scale)."""
    node = np.eye(4)
    node[:3, :3] = hand_frame[:3, :3] @ ARM_BASIS.T
    node[:3, 3] = hand_frame[:3, 3] - node[:3, :3] @ np.asarray(FIST_LOCAL)
    return node


def write_sounds(spec: dict) -> list[Path]:
    sounds = spec['stalker']['sounds']
    namespace = spec['motion']['family'].split(':')[0]
    root = ROOT / spec['motion']['pack'] / 'assets' / namespace
    out, paths = {}, []
    for event, pieces in sounds['events'].items():
        args, chains = [], []
        for i, piece in enumerate(pieces):
            args += ['-i', str(Path(sounds['files'][piece['file']]).expanduser())]
            trim = ':'.join(f'{k}={piece[key]}' for k, key in (('start', 'from'), ('end', 'to')) if key in piece)
            delay = round(piece.get('at', 0) * 1000)
            chains.append(f'[{i}:a]{"atrim=" + trim + "," if trim else ""}asetpts=PTS-STARTPTS,'
                          f'adelay=delays={delay}:all=1[p{i}]')
        mix = ''.join(f'[p{i}]' for i in range(len(pieces))) + f'amix=inputs={len(pieces)}:normalize=0:duration=longest'
        dst = root / 'sounds' / 'fn2000' / f'{event}.ogg'
        dst.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(['ffmpeg', '-v', 'error', '-y', *args, '-filter_complex', ';'.join(chains) + ';' + mix,
                        '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', '-c:a', 'libvorbis',
                        '-q:a', '6', str(dst)], check=True)
        paths.append(dst)
        out[f'fn2000.{event}'] = {'sounds': [{'name': f'{namespace}:fn2000/{event}'}]}
    (root / 'sounds.json').write_text(json.dumps(out, indent=1) + '\n')
    return paths + [root / 'sounds.json']


def build(spec: dict) -> list[Path]:
    hud = Hud(spec)
    s, source = hud.s, spec['source']
    ref = s['reference']
    _, hf, gf = hud.frames(ref['animation'])[ref['frame']]
    scene = np.linalg.inv(hud.body(hf, gf))
    parts = s['parts']

    def keys(name):
        """Per key: (t, weapon world, {part: local}, {arm node: world}) in scene coords."""
        a = s['animations'][name]
        if 'from' in a:  # synthetic ADS end: `from` frame 0, then the gun at the reference holding these hands
            t0, hf0, gf0 = hud.frames(a['from'])[0]
            _, hf1, gf1 = hud.frames(name)[0]
            out = [pose(t0, hf0, gf0)]
            body = hud.body(hf1, gf1)
            out.append((SYNTHETIC_HOLD, np.eye(4), {p: hud.part(gf1, p) for p in parts},
                        {f'arm_{side}': arm_node(np.linalg.inv(body) @ hud.hand(hf1, side[0]))
                         for side in ('right', 'left')}))
            return out
        return [pose(t, h, g, a.get('leftHand')) for t, h, g in hud.frames(name)]

    def held(animation, side):
        """Hand frame at `animation` frame 0, gun body coords."""
        _, h, g = hud.frames(animation)[0]
        return np.linalg.inv(hud.body(h, g)) @ hud.hand(h, side)

    def pose(t, h, g, swap=None):
        body = hud.body(h, g)
        hands = {side: hud.hand(h, side[0]) for side in ('right', 'left')}
        if swap:  # `leftHand`: body-relative left hold `from` -> `to` (smoothstep over `window` s)
            a, b = held(swap['from'], 'l'), held(swap['to'], 'l')
            f = np.clip((t - swap['window'][0]) / (swap['window'][1] - swap['window'][0]), 0, 1)
            f = f * f * (3 - 2 * f)
            local = np.eye(4)
            local[:3, :3] = quaternion_matrix(slerp(quaternion_from_rotation(a), quaternion_from_rotation(b), f))
            local[:3, 3] = a[:3, 3] + (b[:3, 3] - a[:3, 3]) * f
            hands['left'] = body @ local
        return (t, scene @ body, {p: hud.part(g, p) for p in parts},
                {f'arm_{side}': arm_node(scene @ frame) for side, frame in hands.items()})

    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py stalker-hud'}, 'scene': 0,
           'nodes': [{'name': source['weapon'], 'children': []}]}
    slots = {source['weapon']: 0}

    def node(name, local=None, parent=0):
        slots[name] = len(doc['nodes'])
        entry = {'name': name}
        if local is not None:
            t, r, sc = decompose(local)
            entry.update(translation=[float(v) for v in t], rotation=[float(v) for v in r],
                         scale=[float(v) for v in sc])
        doc['nodes'].append(entry)
        if parent is not None:
            doc['nodes'][parent]['children'].append(slots[name])

    for p in parts:
        node(p)
    for name, c in s['contacts'].items():
        if 'roundBase' in c:
            local = np.eye(4)
            local[:3, 3] = hud.round_base(c['roundBase'])
        else:
            _, h, g = hud.frames(c['animation'])[c['frame']]
            local = np.linalg.inv(hud.body(h, g)) @ hud.hand(h, c['hand'])
            if 'riding' in c:
                local[:3, 3] -= hud.part(g, c['riding'])[:3, 3] - hud.part(gf, c['riding'])[:3, 3]
            if c.get('point'):
                local[:3, :3] = np.eye(3)
        node(name, local)
    node('arm_right', parent=None)
    node('arm_left', parent=None)
    doc['scenes'] = [{'nodes': [0, slots['arm_right'], slots['arm_left']]}]
    writer = Writer(doc)
    animations = []
    for name in s['animations']:
        k = keys(name)
        times = writer.accessor(np.array([[t] for t, *_ in k]), 'SCALAR', [k[0][0]], [k[-1][0]])
        samplers, channels = [], []
        tracks = {source['weapon']: [w for _, w, _, _ in k], **{p: [ps[p] for _, _, ps, _ in k] for p in parts},
                  **{a: [arms[a] for _, _, _, arms in k] for a in ('arm_right', 'arm_left')}}
        for target, mats in tracks.items():
            trs = [decompose(m) for m in mats]
            for path, column, kind in (('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')):
                output = writer.accessor([v[column] for v in trs], kind)
                channels.append({'sampler': len(samplers), 'target': {'node': slots[target], 'path': path}})
                samplers.append({'input': times, 'output': output, 'interpolation': 'LINEAR'})
        animations.append({'name': name, 'samplers': samplers, 'channels': channels})
    doc['animations'] = animations
    model, definition = ROOT / source['model'], ROOT / source['def']
    model.parent.mkdir(parents=True, exist_ok=True)
    model.write_bytes(writer.encode())
    scale = 1 / THIRD_PERSON_UNIT
    definition.write_text(json.dumps({'display': {'thirdPerson': {'scale': [scale] * 3}}}, indent=2) + '\n')
    return [model, definition, *(write_sounds(spec) if 'sounds' in s else [])]
