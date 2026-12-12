"""Motion audit: every gun of `content/packs/ma_defaults_*` x its family actions, bound by the game's own code
(MotionTraceTest batch, 60 Hz) -> worst-first reports:
- elbow jumps: elbow step > JUMP m in one frame and > 4x the wrist's (IK side flip);
- retarget speed: hand speed (weapon-local, 33 ms windows) past the source's at the same clip time;
- step gaps: hand gap where a GunActions sequence switches steps (crossfaded over GunAnimator.FADE_S at runtime);
- corkscrew: max |forearm roll - arm roll| (ForearmTwist); whole-arm roll: max |arm roll| mod 360 (twist past ArmLimits);
- ads sweep: per gun, `inspect` held at t 0 while ADS 0 -> 1 -> 0 (action `adsSweep`);
- swing: forearm vs authored hand +Y, per frame; elbow height: elbow - shoulder y;
- tucked: frames whose elbow bends > TUCK m off the shoulder -> wrist line, > TUCK_DEG inward of straight down about it
  (across the chest);
- mag through the wall: along the family's insertion axis (`mag_socket` contact `insert`, default +Y): frames whose
  first accepted magazine's lips (mount) sit inside the well (past the seated leading face - WELL, across within the
  seated footprint + MARGIN; beside the gun = held, not entering) -> max excursion (m) past the seated footprint (across) of its vertices within the leading face +-
  WELL; actions keying `magazine` / `magazine_drop`.
- through the camera: min distance eye (view origin) -> upper arm / forearm segment (< EYE_CLEAR => arm through the face).
`--pitch`: every trace again at camera pitch PITCH_DOWN (body shoulder weight 1, `ArmGoals.bodyShoulder`) -> vs the
level trace: fist / elbow off, fist turn (deg), upper arm end off the drawn body shoulder; per gun `pitchSweep` /
`pitchSweepAds` (`inspect` t 0 held, SETTLE frames level, pitch 0 -> 90 -> -90 -> 0 at PITCH_RATE) vs a level twin:
fist turn, elbow jumps.
`--shoulder`: every trace again on the left shoulder (`ShoulderSwap`, w = 1) and with the swap mid-clip (w ramps 0 -> 1
-> 0 over SWAP_FRAMES) -> left vs right: fist / elbow off the exact mirror of the right-shoulder arm, new elbow jumps,
tuck, whole-arm roll, fist step per frame, hand off the (motion-mirrored) part it holds; swap traces: elbow jumps,
whole-arm roll spin after the arms change sides (switch frame excluded).
"""
from __future__ import annotations

import functools
import json
import os
from pathlib import Path
import subprocess
from xml.etree import ElementTree

import numpy as np

from malib import assetcheck, preview
from malib.gltf import Gltf
from malib.rig import THIRD_PERSON_UNIT, metres_per_unit

FPS = 60.0
JUMP = 0.05
SWEEP_S = 0.25  # one way, ~ GunState ADS ease
SWEEP_HOLD = 30
TUCK, TUCK_DEG = 0.05, 45
WELL, MARGIN = 0.025, 0.01
# GunActions.magazineSteps / GunAnimator.load step pairs; reload* -> charge only without reloadEmpty
PITCH_DOWN = 80.0
PITCH_RATE = 180.0  # deg/s
EYE_CLEAR = 0.06
SETTLE = int(6 * FPS)  # pitch sweep lead-in: Bend seed (frame 0) settles ~5 s
ON_SCREEN = 55.0  # deg off the view axis: FOV 110 / 16:9 half-diagonal ~ 62
SWAP_FRAMES = 24  # AhfStance shoulder: 8 ticks linear
SWAP_SETTLE = 36  # frames after the switch judged as the swap's
STEP = 0.01
SEQUENCES = [('loadStart', 'charge'), ('loadStart', 'loadLoop'), ('loadLoop', 'loadLoop'), ('loadLoop', 'loadEnd'),
             ('loadStart', 'loadEnd'), ('reloadEmpty', 'beltFeed'), ('reloadTactical', 'beltFeed'),
             ('loadStart', 'beltFeed'), ('reloadTactical', 'charge')]


def guns(root: Path, only=None):
    for pack in sorted((root / 'content/packs').glob('ma_defaults_*')):
        for f in sorted(pack.glob('mineassault/*/guns/*.json')):
            d = json.loads(f.read_text())
            if 'animationFamily' in d and 'model' in d and (not only or any(o in str(f) for o in only)):
                yield f'{f.parts[-3]}:{f.stem}', Path(assetcheck.resolve(pack, d['model'])), d, pack


def magazine(pack: Path, d: dict):
    """First accepted magazine -> (model, metres per unit); None => no box magazine / unresolved."""
    accepts = d.get('feed', {}).get('magazine', {}).get('accepts', [])
    if not accepts:
        return None
    ns, rel = accepts[0].split(':', 1)
    for candidate in assetcheck.closure(pack) + assetcheck.sibling_packs(pack):
        path = candidate / 'mineassault' / ns / 'magazines' / f'{rel}.json'
        if path.is_file():
            m = json.loads(path.read_text())
            model = assetcheck.resolve(candidate, m.get('model'))
            return (str(model), metres_per_unit(m) if 'display' in m else THIRD_PERSON_UNIT) if model else None
    return None


def shoulder_variants(request: dict, entry: dict, batch: list, meta: list):
    """Left-shoulder (`L`) and mid-clip swap (`swap`) copies of one request."""
    n = len(request['clipTimes'])
    variants = [('L', 1.0)]
    if n >= 2 * SWAP_FRAMES + 20:
        up, down = n // 4, max(n // 4 + SWAP_FRAMES + 10, 3 * n // 4 - SWAP_FRAMES)
        ramp = [(i + 1) / SWAP_FRAMES for i in range(SWAP_FRAMES)]
        w = [0.0] * up + ramp + [1.0] * max(down - up - SWAP_FRAMES, 0)
        w = (w + ramp[::-1][1:] + [0.0] * n)[:n]
        variants.append(('swap', w))
    for kind, w in variants:
        trace = entry['out'].replace('.json', f'__{kind}.json')
        batch.append(dict(request, out=trace, view=dict(request['view'], shoulder=w)))
        meta.append(dict(entry, out=trace, shoulder=kind, right=entry['out']))


def pitch_variant(request: dict, entry: dict, batch: list, meta: list):
    """`p80` copy of one request: camera pitch PITCH_DOWN throughout."""
    trace = entry['out'].replace('.json', '__p80.json')
    batch.append(dict(request, out=trace, view=dict(request['view'], pitch=PITCH_DOWN)))
    meta.append(dict(entry, out=trace, pitch='p80', level=entry['out']))


def pitch_sweeps(request: dict, gun: str, out: Path, entry: dict, batch: list, meta: list):
    """Per gun: `inspect` t 0 held, pitch 0 -> 90 -> -90 -> 0 at PITCH_RATE, hip / ADS."""
    def ramp(a, b):
        n = max(int(abs(b - a) / PITCH_RATE * FPS), 1)
        return [a + (b - a) * (i + 1) / n for i in range(n)]
    hold = int(0.5 * FPS)
    pitch = [0.0] * SETTLE + ramp(0, 90) + [90.0] * hold + ramp(90, -90) + [-90.0] * hold + ramp(-90, 0) + [0.0] * hold
    for ads, action in ((0.0, 'pitchSweep'), (1.0, 'pitchSweepAds')):
        trace = str(out / f"{gun.replace(':', '__')}__{action}.json")
        level = trace.replace('.json', '__level.json')
        for path, series in ((trace, pitch), (level, 0.0)):
            batch.append(dict(request, out=path, clipTimes=[request['clipTimes'][0]] * len(pitch),
                              view=dict(request['view'], ads=ads, pitch=series, dt=1 / FPS)))
        meta.append(dict(entry, out=trace, action=action, pitch='sweep', level=level))


def build(root: Path, out: Path, only=None, shoulder=False, actions=None, per_family=False, pitch=False) -> Path:
    batch, meta, families = [], [], set()
    for gun, model, d, pack in guns(root, only):
        if per_family and d['animationFamily'] in families:
            continue
        families.add(d['animationFamily'])
        mag = magazine(pack, d)
        for action in sorted(preview.motions(model, d)):
            if actions and action not in actions:
                continue
            trace = out / f"{gun.replace(':', '__')}__{action}.json"
            request = json.loads(preview.request(root, model, action, 0.0, FPS, trace, out).read_text())
            batch.append(request)
            meta.append({'gun': gun, 'action': action, 'out': str(trace), 'motion': request['motion'],
                         'mpu': request['target']['metresPerUnit'], 'model': str(model), 'mag': mag})
            entry = meta[-1]
            if shoulder:
                shoulder_variants(request, entry, batch, meta)
            if pitch:
                pitch_variant(request, entry, batch, meta)
                if action == 'inspect':
                    pitch_sweeps(request, gun, out, entry, batch, meta)
            if action == 'inspect':
                sweep = dict(request, out=str(out / f"{gun.replace(':', '__')}__adsSweep.json"))
                n = int(SWEEP_S * FPS)
                ramp = [i / n for i in range(n + 1)]
                ads = [0.0] * SWEEP_HOLD + ramp + [1.0] * SWEEP_HOLD + ramp[::-1] + [0.0] * SWEEP_HOLD
                sweep['view'] = dict(request['view'], ads=ads, dt=1 / FPS)
                sweep['clipTimes'] = [request['clipTimes'][0]] * len(ads)
                batch.append(sweep)
                meta.append({'gun': gun, 'action': 'adsSweep', 'out': sweep['out'], 'motion': request['motion'],
                             'mpu': request['target']['metresPerUnit'], 'model': str(model), 'mag': mag})
                entry = meta[-1]
                if shoulder:
                    shoulder_variants(sweep, entry, batch, meta)
                if pitch:
                    pitch_variant(sweep, entry, batch, meta)
    (out / 'meta.json').write_text(json.dumps(meta))
    path = out / 'batch.request.json'
    path.write_text(json.dumps({'batch': batch}))
    return path


def run(root: Path, request: Path):
    """Traces the batch could not place (e.g. a gun without `cheek`) are printed and skipped."""
    done = subprocess.run([str(root / 'gradlew'), 'test', '--tests', '*MotionTraceTest', '--offline', '-q',
                           f'-PmotionTrace={request}'], cwd=root, env=assetcheck.java_env(), capture_output=True)
    if done.returncode:
        result = root / 'build/test-results/test/TEST-com.wf.mineassault.view.MotionTraceTest.xml'
        failure = ElementTree.parse(result).find('.//failure')
        if failure is None:
            raise RuntimeError(done.stdout.decode() + done.stderr.decode())
        print('skipped:', failure.get('message'))


def matrix(values) -> np.ndarray:
    return np.asarray(values, dtype=np.float64).reshape(4, 4).T


def hand(frame, side) -> np.ndarray:
    """Hand target position, model units, homogeneous."""
    return np.r_[frame['hands'][('right', 'left').index(side)], 1.0]


@functools.lru_cache(maxsize=64)
def source_hands(glb: str, clip: str, times: tuple) -> dict:
    """side -> source hand positions in the weapon frame at {@code times} (shared by every gun of the family);
    parts-only motions (fire) have no hands."""
    source = Gltf(glb)
    weapon = next(i for i, n in enumerate(source.nodes) if (n.get('extras') or {}).get('mineassaultMotionChannel')
                  == 'weapon')
    slots = {side: source.slot(f'motion_hand_{side}') for side in ('right', 'left')
             if any(n.get('name') == f'motion_hand_{side}' for n in source.nodes)}
    worlds = [source.world(clip, t) for t in times] if slots else []
    return {side: np.array([(np.linalg.inv(w[weapon]) @ w[slot])[:3, 3] for w in worlds]) for side, slot in
            slots.items()}


def analyse(meta: dict) -> dict:
    trace = json.loads(Path(meta['out']).read_text())
    frames = trace['frames']
    times = np.array([f['clipTime'] for f in frames])
    dt = np.maximum(np.abs(np.diff(times)) / meta['motion']['speed'], 1e-4)
    hands = source_hands(meta['motion']['glb'], meta['motion']['clip'], tuple(times.tolist()))
    out = {'gun': meta['gun'], 'action': meta['action']}
    for side in ('right', 'left'):
        if side not in hands:
            out.update({f'{side}_retarget': (0.0, 0.0), f'{side}_jumps': [], f'{side}_cork': 0.0, f'{side}_eye': (1.0, 0.0),
                        f'{side}_cork_t': 0.0, f'{side}_roll': (0.0, 0.0), f'{side}_swing': [], f'{side}_drop': [], f'{side}_tuck': (0.0, 0.0)})
            continue
        local = np.array([(np.linalg.inv(matrix(f['nodes'][0])) @ hand(f, side))[:3] for f in frames]) * meta['mpu']
        src = hands[side]
        span = dt[1:] + dt[:-1]
        excess = (np.linalg.norm(local[2:] - local[:-2], axis=1) - np.linalg.norm(src[2:] - src[:-2], axis=1)) / span
        k = int(np.argmax(excess)) if len(excess) else 0
        out[f'{side}_retarget'] = (float(excess[k]) if len(excess) else 0.0, float(times[k + 1]) if len(excess) else 0)
        arms = [f['arms'] for f in frames]
        elbow = np.array([a[f'{side}Twist']['elbow'] for a in arms])
        wrist = np.array([matrix(a[side][f'arm_{side}_fist'])[:3, 3] for a in arms])
        de, dw = np.linalg.norm(np.diff(elbow, axis=0), axis=1), np.linalg.norm(np.diff(wrist, axis=0), axis=1)
        jumps = np.where((de > JUMP) & (de > 4 * dw))[0]
        out[f'{side}_jumps'] = [(float(times[i + 1]), float(de[i])) for i in jumps]
        cork = np.abs([a[f'{side}Twist']['roll'] - a[f'{side}Twist']['base'] for a in arms])
        out[f'{side}_cork'] = float(cork.max())
        out[f'{side}_cork_t'] = float(times[int(np.argmax(cork))])
        roll = np.abs(np.remainder(np.array([a[f'{side}Twist']['base'] for a in arms]) + 180, 360) - 180)
        out[f'{side}_roll'] = (float(roll.max()), float(times[int(np.argmax(roll))]))
        out[f'{side}_swing'] = [a[f'{side}Twist']['swing'] for a in arms]
        shoulder = np.array([matrix(a[side][f'arm_{side}_upper'])[:3, 3] for a in arms])
        out[f'{side}_drop'] = (elbow[:, 1] - shoulder[:, 1]).tolist()
        line = wrist - shoulder
        line /= np.linalg.norm(line, axis=1, keepdims=True)
        bend = elbow - shoulder
        bend -= line * np.sum(bend * line, axis=1, keepdims=True)
        down = np.array([0.0, -1.0, 0.0]) - line * -line[:, 1:2]
        out_ = np.cross(down, line) * np.sign(shoulder[:, 0:1])
        inward = np.degrees(np.arctan2(-np.sum(bend * out_, axis=1), np.sum(bend * down, axis=1)))
        tucked = np.where((np.linalg.norm(bend, axis=1) > TUCK) & (inward > TUCK_DEG))[0]
        out[f'{side}_tuck'] = (len(tucked) / len(frames), float(times[tucked[0]]) if len(tucked) else 0.0)
        eye = np.minimum(segment_origin(shoulder, elbow), segment_origin(elbow, wrist))
        k = int(np.argmin(eye))
        out[f'{side}_eye'] = (float(eye[k]), float(times[k]))
    out['well'] = well(meta, trace)
    view = [matrix(f['view']) for f in (frames[0], frames[-1])]
    out['ends'] = [[(v @ hand(f, s))[:3].tolist() for s in ('right', 'left')]
                   for v, f in zip(view, (frames[0], frames[-1]))]
    return out


def segment_origin(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Per frame distance from the view origin (eye) to segment a -> b."""
    d = b - a
    t = np.clip(-np.sum(a * d, axis=1) / np.maximum(np.sum(d * d, axis=1), 1e-12), 0, 1)
    return np.linalg.norm(a + d * t[:, None], axis=1)


def rotation_deg(a: np.ndarray, b: np.ndarray) -> float:
    """Angle between the rotations of two 4x4 frames (columns normalized), deg."""
    ra, rb = (m[:3, :3] / np.linalg.norm(m[:3, :3], axis=0) for m in (a, b))
    return float(np.degrees(np.arccos(np.clip((np.trace(ra.T @ rb) - 1) / 2, -1, 1))))


def pitched(meta: dict) -> dict:
    """`p80` trace vs its level one, per arm: fist off (m), fist turn (deg), elbow off (m), upper arm end off the
    body shoulder (m, t, shoulder view z), new elbow jumps."""
    a, b = json.loads(Path(meta['level']).read_text()), json.loads(Path(meta['out']).read_text())
    times = [f['clipTime'] for f in b['frames']]
    out = {}
    for arm in ('right', 'left'):
        fa, ea = joints(a, arm)
        fb, eb = joints(b, arm)
        turn = [rotation_deg(matrix(x['arms'][arm][f'arm_{arm}_fist']), matrix(y['arms'][arm][f'arm_{arm}_fist']))
                for x, y in zip(a['frames'], b['frames'])]
        shoulder = np.array([matrix(f['arms'][arm][f'arm_{arm}_upper'])[:3, 3] for f in b['frames']])
        body = np.array([f['arms'][f'{arm}Twist'].get('body', [np.nan] * 3) for f in b['frames']])
        gap = np.linalg.norm(shoulder - body, axis=1)
        g = int(np.nanargmax(gap)) if not np.isnan(gap).all() else 0
        de, dw = np.linalg.norm(np.diff(eb, axis=0), axis=1), np.linalg.norm(np.diff(fb, axis=0), axis=1)
        k = int(np.argmax(turn))
        off = np.degrees(np.arctan2(np.hypot(shoulder[g, 0], shoulder[g, 1]), -shoulder[g, 2]))
        out[arm] = {'fist': float(np.linalg.norm(fb - fa, axis=1).max()), 'turn': (turn[k], times[k]),
                    'elbow': float(np.linalg.norm(eb - ea, axis=1).max()),
                    'gap': (float(gap[g]), times[g], float(off)),
                    'jumps': int(((de > JUMP) & (de > 4 * dw)).sum())}
    return out


def sweep_pitch(meta: dict) -> dict:
    """Pitch sweep vs its level twin, per arm: fist turn (deg, at pitch), elbow jumps (count, worst m, at pitch)."""
    trace = json.loads(Path(meta['out']).read_text())
    frames, level = trace['frames'], json.loads(Path(meta['level']).read_text())['frames']
    pitch = [f['pitch'] for f in frames]
    out = {}
    for arm in ('right', 'left'):
        turn = [rotation_deg(matrix(f['arms'][arm][f'arm_{arm}_fist']), matrix(g['arms'][arm][f'arm_{arm}_fist']))
                for f, g in zip(frames, level)]
        fist, elbow = joints(trace, arm)
        de, dw = np.linalg.norm(np.diff(elbow, axis=0), axis=1), np.linalg.norm(np.diff(fist, axis=0), axis=1)
        jumps = np.where((de > JUMP) & (de > 4 * dw))[0]
        k = int(np.argmax(turn))
        out[arm] = {'turn': (turn[k], pitch[k]), 'jumps': (len(jumps), float(de[jumps].max()) if len(jumps) else 0.0,
                                                           pitch[jumps[0] + 1] if len(jumps) else 0.0)}
    return out


def pitch_report(metas: list, top: int):
    pairs = [(m, pitched(m)) for m in metas if m.get('pitch') == 'p80' and os.path.exists(m['level'])]
    flat = [(m, a, v) for m, d in pairs for a, v in d.items()]
    for key, label, val in (('fist', 'fist off the level trace m', lambda v: v['fist']),
                            ('turn', 'fist turn vs the level trace deg', lambda v: v['turn'][0]),
                            ('elbow', 'elbow off the level trace m', lambda v: v['elbow'])):
        x = np.array([val(v) for _, _, v in flat] or [0.0])
        print(f'pitch {PITCH_DOWN:.0f}: {label}: p50 {np.percentile(x, 50):.3f} p90 {np.percentile(x, 90):.3f} '
              f'max {x.max():.3f} ({len(pairs)} traces)')
    gap = np.array([v['gap'][0] for _, _, v in flat] or [0.0])
    print(f'pitch {PITCH_DOWN:.0f}: upper arm end off the drawn body shoulder m: p50 {np.percentile(gap, 50):.3f} '
          f'p90 {np.percentile(gap, 90):.3f}; on screen (end within {ON_SCREEN:.0f} deg of the view axis): '
          f'(m, gun, action, arm, t, off-axis deg)')
    for m, a, v in sorted((e for e in flat if e[2]['gap'][2] < ON_SCREEN), key=lambda e: -e[2]['gap'][0])[:top]:
        print(f'  {v["gap"][0]:.3f} {m["gun"]:30s} {m["action"]:16s} {a:5s} {v["gap"][1]:.2f} {v["gap"][2]:4.0f}')
    jumps = sorted(((v['jumps'], m['gun'], m['action'], a) for m, a, v in flat if v['jumps']), reverse=True)
    print(f'pitch {PITCH_DOWN:.0f}: elbow jump frames: {len(jumps)} arm traces (frames, gun, action, arm)')
    for j in jumps[:top]:
        print(f'  {j[0]:3d} {j[1]:30s} {j[2]:16s} {j[3]}')
    sweeps = [(m, sweep_pitch(m)) for m in metas if m.get('pitch') == 'sweep' and os.path.exists(m['out'])
              and os.path.exists(m['level'])]
    turn = sorted(((d[a]['turn'][0], m['gun'], m['action'], a, d[a]['turn'][1]) for m, d in sweeps for a in d),
                  reverse=True)
    print(f'pitch sweep: fist turn vs level twin deg: {len(sweeps)} traces (deg, gun, sweep, arm, at pitch)')
    for t in turn[:top]:
        print(f'  {t[0]:6.1f} {t[1]:30s} {t[2]:14s} {t[3]:5s} {t[4]:+.0f}')
    sj = sorted(((d[a]['jumps'][1], d[a]['jumps'][0], m['gun'], m['action'], a, d[a]['jumps'][2]) for m, d in sweeps
                 for a in d if d[a]['jumps'][0]), reverse=True)
    print(f'pitch sweep: elbow jumps: {len(sj)} arm traces (worst m, frames, gun, sweep, arm, first pitch)')
    for j in sj[:top]:
        print(f'  {j[0]:.2f} {j[1]:3d} {j[2]:30s} {j[3]:14s} {j[4]:5s} {j[5]:+.0f}')


@functools.lru_cache(maxsize=1)
def family_specs() -> dict:
    """Motion family id -> its motion spec path."""
    return {json.loads(path.read_text())['motion']['family']: path
            for path in (Path(__file__).parent / 'specs').glob('*_family.json')}


def insert(family: str) -> str:
    """Magazine insertion axis of a motion family."""
    path = family_specs().get(family)
    if path is None:  # no generator spec (hand-built family, e.g. scar_nrch)
        return '+Y'
    return json.loads(path.read_text())['source']['contacts'].get('mag_socket', {}).get('insert', '+Y')


def excursion(seated: np.ndarray, lips: np.ndarray, deltas, axis: str, mpu: float) -> tuple:
    """Seated magazine vertices + lips (one frame), `deltas` [(t, D: seated -> posed)] -> (max m past the footprint
    across `axis` within the leading face +- WELL, frames whose lips entered the footprint + MARGIN; t)."""
    k, sign = 'XYZ'.index(axis[1]), 1.0 if axis[0] == '+' else -1.0
    across = [i for i in range(3) if i != k]
    lo, hi = seated[:, across].min(0), seated[:, across].max(0)
    face = (seated[:, k] * sign).max()
    band, margin = (face - WELL / mpu, face + WELL / mpu), MARGIN / mpu
    points = np.c_[seated, np.ones(len(seated))]
    worst = (0.0, 0.0)
    for t, delta in deltas:
        at = (delta @ np.r_[lips, 1])[:3]
        if at[k] * sign < band[0] or (at[across] < lo - margin).any() or (at[across] > hi + margin).any():
            continue
        q = (points @ delta.T)[:, :3]
        q = q[(q[:, k] * sign > band[0]) & (q[:, k] * sign < band[1])][:, across]
        past = np.maximum(np.maximum(lo - q, q - hi), 0).max(initial=0) * mpu
        if past > worst[0]:
            worst = (float(past), float(t))
    return worst


@functools.lru_cache(maxsize=256)
def source_well(family: str, action: str) -> float:
    """{@link #excursion} of the motion source's own magazine through its own clip: authored (TACZ pan swing)."""
    from malib.motion import Source, load_spec
    from malib.rig import feed_lips
    if family not in family_specs():
        return 0.0
    spec = load_spec(family_specs()[family])
    source = spec['source']
    if action not in spec['actions'] or 'mag_socket' not in source['contacts'] or 'magazine' not in source['parts']:
        return 0.0
    contact, node = source['contacts']['mag_socket'], source['parts']['magazine']['node']
    if 'meshes' not in contact:  # socket without source mag meshes: no source excursion to subtract
        return 0.0
    s = Source(spec, action)
    weapon = np.linalg.inv(s.reference.node(source['weapon']))
    points = s.reference.mesh_points(contact['meshes'])
    seated = (np.c_[points, np.ones(len(points))] @ weapon.T)[:, :3]
    rest = np.linalg.inv(weapon @ s.reference.node(node))
    deltas = []
    for t, clip in zip(s.times, s.clips):
        pose = s.pose(t, clip)
        delta = np.linalg.inv(pose.node(source['weapon'])) @ pose.node(node) @ rest
        if np.linalg.norm(delta[:3, 0]) > 1e-3:  # hidden (scale 0)
            deltas.append((t, delta))
    return excursion(seated, feed_lips(seated, s.metres, contact.get('insert', '+Y')), deltas,
                     contact.get('insert', '+Y'), s.metres)[0]


@functools.lru_cache(maxsize=256)
def roles(glb: str) -> dict:
    return {(n.get('extras') or {}).get('mineassaultRole'): i for i, n in enumerate(Gltf(glb).nodes)}


@functools.lru_cache(maxsize=256)
def channels(glb: str) -> set:
    return {(n.get('extras') or {}).get('mineassaultMotionChannel') for n in Gltf(glb).nodes}


@functools.lru_cache(maxsize=8)
def magazine_points(glb: str) -> np.ndarray:
    """Vertices in its mount frame, homogeneous."""
    mag = Gltf(glb)
    world = mag.world()
    mount = world[roles(glb)['mount']]
    p = np.concatenate([mag.subtree_points(r, world, frame=mount) for r, parent in enumerate(mag.parents)
                        if parent < 0])
    return np.c_[p, np.ones(len(p))]


def well(meta: dict, trace: dict) -> tuple:
    """{@link #excursion} of the seated `magazine` / outgoing `magazine_drop` (both rest at mag_socket) -> (m, t,
    source m)."""
    rig = roles(meta['model'])
    keyed = channels(meta['motion']['glb'])
    slots = [rig[role] for channel, role in (('magazine', 'mag_socket'), ('magazine_drop', 'mag_drop'))
             if channel in keyed and role in rig]
    if not meta.get('mag') or not slots:
        return 0.0, 0.0, 0.0
    points = magazine_points(meta['mag'][0])
    scale = np.diag([meta['mag'][1] / meta['mpu']] * 3 + [1.0])
    rest = np.linalg.inv(matrix(trace['base'][0])) @ matrix(trace['base'][rig['mag_socket']])
    seated = (points @ (rest @ scale).T)[:, :3]
    back = np.linalg.inv(rest)
    deltas = ((f['clipTime'], np.linalg.inv(matrix(f['nodes'][0])) @ matrix(f['nodes'][slot]) @ back)
              for f in trace['frames'] for slot in slots)
    family = meta['motion']['family']
    worst = excursion(seated, rest[:3, 3], deltas, insert(family), meta['mpu'])
    return worst + (source_well(family, meta['action']) if worst[0] else 0.0,)


def report(rows: list[dict], top: int):
    jumps = sorted(((max(j[1] for j in r[f'{s}_jumps']), len(r[f'{s}_jumps']), r['gun'], r['action'], s,
                     r[f'{s}_jumps'][0][0]) for r in rows for s in ('right', 'left') if r[f'{s}_jumps']), reverse=True)
    print(f'elbow jumps: {len(jumps)} arm traces of {2 * len(rows)} (m, frames, gun, action, side, first t)')
    for j in jumps[:top]:
        print(f'  {j[0]:.2f} {j[1]:3d} {j[2]:30s} {j[3]:16s} {j[4]:5s} {j[5]:.2f}')
    speed = sorted(((r[f'{s}_retarget'][0], r['gun'], r['action'], s, r[f'{s}_retarget'][1]) for r in rows
                    for s in ('right', 'left')), reverse=True)
    print('retarget speed past the source (m/s, gun, action, side, t)')
    for v in speed[:top]:
        print(f'  {v[0]:5.2f} {v[1]:30s} {v[2]:16s} {v[3]:5s} {v[4]:.2f}')
    by = {}
    for r in rows:
        by.setdefault(r['gun'], {})[r['action']] = r
    gaps = []
    for gun, actions in by.items():
        for a, b in SEQUENCES:
            if a in actions and b in actions and not (b == 'charge' and a != 'loadStart' and 'reloadEmpty' in actions):
                gap = np.linalg.norm(np.array(actions[a]['ends'][1]) - np.array(actions[b]['ends'][0]), axis=1)
                gaps.append((float(gap.max()), gun, a, b, (gap * 1000).round().astype(int).tolist()))
    gaps.sort(reverse=True)
    print('step gaps (m, gun, step -> step, right/left mm)')
    for g in gaps[:top]:
        print(f'  {g[0]:.3f} {g[1]:30s} {g[2]:>15s} -> {g[3]:10s} {g[4]}')
    tuck = sorted(((r[f'{s}_tuck'][0], r['gun'], r['action'], s, r[f'{s}_tuck'][1]) for r in rows
                   for s in ('right', 'left') if r[f'{s}_tuck'][0]), reverse=True)
    print(f'elbow tucked across the chest: {len(tuck)} arm traces of {2 * len(rows)} (frame share, gun, action, side, '
          f'first t)')
    for t in tuck[:top]:
        print(f'  {t[0]:.2f} {t[1]:30s} {t[2]:16s} {t[3]:5s} {t[4]:.2f}')
    roll = sorted(((r[f'{s}_roll'][0], r['gun'], r['action'], s, r[f'{s}_roll'][1]) for r in rows
                   for s in ('right', 'left') if r[f'{s}_roll'][0] > 0.5), reverse=True)
    print(f'whole-arm roll: {len(roll)} arm traces of {2 * len(rows)} (max deg, gun, action, side, t)')
    for v in roll[:top]:
        print(f'  {v[0]:5.0f} {v[1]:30s} {v[2]:16s} {v[3]:5s} {v[4]:.2f}')
    walls = sorted(((r['well'][0] - r['well'][2], r['well'][0], r['well'][2], r['gun'], r['action'], r['well'][1])
                    for r in rows if r['well'][0] - r['well'][2] > 0.002), reverse=True)
    print(f'mag through the well wall, past its source > 2 mm: {len(walls)} traces of {len(rows)} '
          f'(excess m, target, source, gun, action, t)')
    for v in walls[:top]:
        print(f'  {v[0]:.3f} {v[1]:.3f} {v[2]:.3f} {v[3]:30s} {v[4]:16s} {v[5]:.2f}')
    eye = sorted(((r[f'{s}_eye'][0], r['gun'], r['action'], s, r[f'{s}_eye'][1]) for r in rows
                  for s in ('right', 'left') if r[f'{s}_eye'][0] < EYE_CLEAR))
    print(f'arm through the camera (< {EYE_CLEAR} m from the eye): {len(eye)} arm traces of {2 * len(rows)} '
          f'(m, gun, action, side, t)')
    for v in eye[:top]:
        print(f'  {v[0]:.3f} {v[1]:30s} {v[2]:16s} {v[3]:5s} {v[4]:.2f}')
    cork = sorted(r[f'{s}_cork'] for r in rows for s in ('right', 'left'))
    print(f'corkscrew deg: p50 {cork[len(cork) // 2]:.0f} p90 {cork[int(len(cork) * 0.9)]:.0f} max {cork[-1]:.0f}')
    for s in ('right', 'left'):
        swing = np.concatenate([r[f'{s}_swing'] for r in rows] or [[0.0]])
        drop = np.concatenate([r[f'{s}_drop'] for r in rows] or [[0.0]])
        print(f'{s} swing deg: p50 {np.percentile(swing, 50):.0f} p90 {np.percentile(swing, 90):.0f}; '
              f'elbow - shoulder y m: p10 {np.percentile(drop, 10):.2f} p50 {np.percentile(drop, 50):.2f}')


OTHER = {'right': 'left', 'left': 'right'}


def joints(trace: dict, arm: str) -> tuple:
    """Fist end, elbow per frame, view m."""
    arms = [f['arms'] for f in trace['frames']]
    return (np.array([matrix(a[arm][f'arm_{arm}_fist'])[:3, 3] for a in arms]),
            np.array([a[f'{arm}Twist']['elbow'] for a in arms]))


def mirrored(right: dict, left: dict, meta: dict) -> dict:
    """Left-shoulder trace vs the exact mirror of the right one, per grip side (left: other arm)."""
    a, b = json.loads(Path(meta['right']).read_text()), json.loads(Path(meta['out']).read_text())
    times = [f['clipTime'] for f in a['frames']]
    out = {}
    flip = np.array([-1.0, 1.0, 1.0])
    for side in ('right', 'left'):
        fr, er = joints(a, side)
        fl, el = joints(b, OTHER[side])
        fist, elbow = np.linalg.norm(fl - fr * flip, axis=1), np.linalg.norm(el - er * flip, axis=1)
        k, j = int(np.argmax(fist)), int(np.argmax(elbow - fist))
        step = np.linalg.norm(np.diff(fl, axis=0), axis=1) - np.linalg.norm(np.diff(fr, axis=0), axis=1)
        h = int(np.argmax(step)) if len(step) else 0
        gap = np.array([f['arms'][f'{OTHER[side]}Twist']['partGap'] for f in b['frames']])
        g = int(np.argmax(gap))
        out[side] = {'fist': (float(fist[k]), times[k]), 'elbow': (float((elbow - fist)[j]), times[j]),
                     'part': (float(gap[g]), times[g]),
                     'step': (float(step[h]) if len(step) else 0.0, times[min(h + 1, len(times) - 1)]),
                     'jumps': (len(left[f'{OTHER[side]}_jumps']), len(right[f'{side}_jumps'])),
                     'tuck': (left[f'{OTHER[side]}_tuck'][0], right[f'{side}_tuck'][0]),
                     'roll': (left[f'{OTHER[side]}_roll'][0], right[f'{side}_roll'][0])}
    return out


def swapped(meta: dict) -> dict:
    """Swap trace: frames after each switch (arms change sides) -> elbow jumps, whole-arm roll."""
    trace = json.loads(Path(meta['out']).read_text())
    frames = trace['frames']
    w = np.array([f['shoulder'] for f in frames]) > 0.5
    switches = np.where(w[1:] != w[:-1])[0] + 1
    out = {}
    for arm in ('right', 'left'):
        fist, elbow = joints(trace, arm)
        de, dw = np.linalg.norm(np.diff(elbow, axis=0), axis=1), np.linalg.norm(np.diff(fist, axis=0), axis=1)
        base = np.array([f['arms'][f'{arm}Twist']['base'] for f in frames])
        jumps, worst = [], 0.0
        for k in switches:
            span = range(k, min(k + SWAP_SETTLE, len(frames) - 1))  # de[k - 1] = the switch itself
            jumps += [(frames[i + 1]['clipTime'], float(de[i])) for i in span if de[i] > JUMP and de[i] > 4 * dw[i]]
            worst = max(worst, float(np.abs(base[k:k + SWAP_SETTLE] - base[k]).max(initial=0)))
        out[arm] = {'jumps': jumps, 'roll': worst}
    return out


def shoulder_report(metas: list, rows: dict, top: int):
    pairs = [(m, mirrored(rows[m['right']], rows[m['out']], m)) for m in metas if m.get('shoulder') == 'L'
             and m['right'] in rows and m['out'] in rows]
    flat = [(m, s, v) for m, d in pairs for s, v in d.items()]
    fist = np.array([v['fist'][0] for _, _, v in flat] or [0.0])
    print(f'left shoulder vs right: {len(pairs)} traces; fist off the exact mirror m: p50 {np.percentile(fist, 50):.3f} '
          f'p90 {np.percentile(fist, 90):.3f} max {fist.max():.3f} (gun, action, grip side, t)')
    for m, s, v in sorted(flat, key=lambda e: -e[2]['fist'][0])[:top]:
        print(f'  {v["fist"][0]:.3f} {m["gun"]:30s} {m["action"]:16s} {s:5s} {v["fist"][1]:.2f}')
    print('elbow off the exact mirror past the fist > 0.03 m (m, gun, action, grip side, t)')
    for m, s, v in sorted((e for e in flat if e[2]['elbow'][0] > 0.03), key=lambda e: -e[2]['elbow'][0])[:top]:
        print(f'  {v["elbow"][0]:.3f} {m["gun"]:30s} {m["action"]:16s} {s:5s} {v["elbow"][1]:.2f}')
    for key, label, worse in (('jumps', 'elbow jump frames', lambda l, r: l > r),
                              ('tuck', 'tucked frame share', lambda l, r: l > r + 0.02),
                              ('roll', 'whole-arm roll deg', lambda l, r: l > r + 5)):
        bad = [(m, s, v[key]) for m, s, v in flat if worse(*v[key])]
        print(f'{label} worse on the left: {len(bad)} (left, right, gun, action, grip side)')
        for m, s, (l, r) in sorted(bad, key=lambda e: -(e[2][0] - e[2][1]))[:top]:
            print(f'  {l:6.2f} {r:6.2f} {m["gun"]:30s} {m["action"]:16s} {s}')
    steps = sorted((e for e in flat if e[2]['step'][0] > STEP), key=lambda e: -e[2]['step'][0])
    print(f'fist step per frame past the right one > {STEP} m: {len(steps)} (m, gun, action, grip side, t)')
    for m, s, v in steps[:top]:
        print(f'  {v["step"][0]:.3f} {m["gun"]:30s} {m["action"]:16s} {s:5s} {v["step"][1]:.2f}')
    print('hand off the part it holds, left - right m (gun unreflected: part rest x) (gun, action, grip side, t)')
    for m, s, v in sorted(flat, key=lambda e: -e[2]['part'][0])[:top]:
        print(f'  {v["part"][0]:.3f} {m["gun"]:30s} {m["action"]:16s} {s:5s} {v["part"][1]:.2f}')
    swaps = [(m, swapped(m)) for m in metas if m.get('shoulder') == 'swap' and os.path.exists(m['out'])]
    jumps = sorted(((max(j[1] for j in d[a]['jumps']), len(d[a]['jumps']), m['gun'], m['action'], a, d[a]['jumps'][0][0])
                    for m, d in swaps for a in d if d[a]['jumps']), reverse=True)
    print(f'swap: elbow jumps after the switch: {len(jumps)} arm traces of {2 * len(swaps)} (m, frames, gun, action, '
          f'arm, first t)')
    for j in jumps[:top]:
        print(f'  {j[0]:.2f} {j[1]:3d} {j[2]:30s} {j[3]:16s} {j[4]:5s} {j[5]:.2f}')
    roll = sorted(((d[a]['roll'], m['gun'], m['action'], a) for m, d in swaps for a in d if d[a]['roll'] > 0.5),
                  reverse=True)
    print(f'swap: whole-arm roll spin after the switch: {len(roll)} arm traces (max deg off the switch frame, gun, action, arm)')
    for r in roll[:top]:
        print(f'  {r[0]:5.0f} {r[1]:30s} {r[2]:16s} {r[3]}')


def command(root: Path, out: Path, only, top: int, reuse: bool, shoulder=False, actions=None, per_family=False,
            pitch=False):
    out.mkdir(parents=True, exist_ok=True)
    if not reuse:
        run(root, build(root, out, only, shoulder, actions, per_family, pitch))
    metas = [m for m in json.loads((out / 'meta.json').read_text()) if os.path.exists(m['out'])]
    rows = {m['out']: analyse(m) for m in metas if m.get('shoulder') in (None, 'L') and 'pitch' not in m}
    if not rows:
        raise SystemExit(f'motion audit: no traces (only={only})')
    report([rows[m['out']] for m in metas if m['out'] in rows and 'shoulder' not in m], top)
    if pitch:
        pitch_report(metas, top)
    if shoulder:
        shoulder_report(metas, rows, top)
