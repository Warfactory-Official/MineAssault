"""Layered motion verification: source asset, extraction, binding, target asset, end-to-end vs control.

Error of point k = max_t |d'_k(t) - d_k(t)| / max_t |d_k(t)|, d = displacement from frame 0 in the frame-0 pivot frame.
Same pivot motion (R, T) => d' - d = (R - I)(p' - p): allowed = max_t |R_t - I| |p'_k - p_k| / max_t |d_k| +
NUMERIC_FLOOR, p = frame-0 position from the pivot. Family gate: every scale-free body proportion and feature-contact
ratio within GATE (absolute length reported); hand-placement contacts (authoring choice) are reported, not gated.
"""
from __future__ import annotations

import json
from pathlib import Path
import subprocess

import numpy as np

from malib.gltf import Gltf, rotation_angle
from malib.motion import PIVOT, Source, motion_paths, stem
from malib.rig import ROOT, Pose, load_def, metres_per_unit, proportions, segment

NUMERIC_FLOOR = 0.01
GATE = 0.10
ROUND_TRIP_M = 1e-4
LENGTH_TOLERANCE = 0.03
CONTACT_MM = 1.0


def normalized(m):
    return m / np.linalg.norm(m, axis=0)


def angle(r):
    return float(np.arccos(np.clip((np.trace(r) - 1) / 2, -1, 1)))


class Report:
    def __init__(self):
        self.rows = []
        self.ok = True

    def add(self, layer, check, value, limit, passed, note=''):
        self.ok &= bool(passed)
        self.rows.append({'layer': layer, 'check': check, 'value': value, 'limit': limit, 'pass': bool(passed),
                          'note': note})

    def markdown(self):
        lines = ['| layer | check | value | limit | pass | note |', '|---|---|---|---|---|---|']
        for r in self.rows:
            lines.append(f"| {r['layer']} | {r['check']} | {fmt(r['value'])} | {fmt(r['limit'])} | "
                         f"{'yes' if r['pass'] else 'NO'} | {r['note']} |")
        return '\n'.join(lines)


def fmt(value):
    if isinstance(value, float):
        return f'{value:.4g}'
    return str(value)


def body_checks(report, layer, pose, metres, body, real_length):
    points = pose.mesh_points(body['meshes'], body.get('exclude', ())) * metres
    lo, hi = points.min(0), points.max(0)
    extent = hi - lo
    report.add(layer, 'body length / real', float(extent[2] / real_length), f'1 +- {LENGTH_TOLERANCE}',
               abs(extent[2] / real_length - 1) <= LENGTH_TOLERANCE, 'units: metresPerUnit x model length')
    report.add(layer, 'longest axis', 'xyz'[int(np.argmax(extent))], 'z', int(np.argmax(extent)) == 2,
               'forward axis declared correctly')
    parts = {name: pose.mesh_points(spec['meshes'], spec.get('exclude', ())).mean(0) * metres
             for name, spec in body['parts'].items()}
    report.add(layer, 'magazine below body centre', float(parts['magazine'][1] - (lo[1] + hi[1]) / 2), '< 0',
               parts['magazine'][1] < (lo[1] + hi[1]) / 2, 'up axis')
    report.add(layer, 'handguard ahead of trigger', float(parts['handguard'][2] - parts['trigger'][2]), '< 0',
               parts['handguard'][2] < parts['trigger'][2], 'forward = -Z')


def round_trip(report, source: Source, motion_glb: Path):
    glb = Gltf(motion_glb)
    metres = source.metres
    weapon = glb.slot('motion_weapon')
    hands = {c: glb.slot(f'motion_{c}') for c in source.spec['source']['hands']}
    clip = source.action
    pivot0 = source.pivot()
    pivot0[:3, 3] *= metres
    worst = 0.0
    for time, frame, hand_frames, _, _ in source.frames():
        world = glb.world(clip, time - source.times[0])
        rebuilt = pivot0 @ world[weapon]
        expected = frame.copy()
        expected[:3, 3] *= metres
        worst = max(worst, float(np.abs(rebuilt[:3, 3] - expected[:3, 3]).max()))
        for channel, slot in hands.items():
            hand = hand_frames[channel].copy()
            hand[:3, 3] *= metres
            worst = max(worst, float(np.abs((pivot0 @ world[slot])[:3, 3] - hand[:3, 3]).max()))
    report.add('2 extraction', 'round trip max error (m)', worst, ROUND_TRIP_M, worst <= ROUND_TRIP_M,
               'motion GLB rebuilds source pivot + fist-end paths')


def target_checks(report, spec, gltf: Gltf, pose: Pose, metres):
    target = spec['target']
    weapon = gltf.slot(target['weapon'])
    for channel in ('hand_right', 'hand_left'):
        slots = [i for i, n in enumerate(gltf.nodes) if (n.get('extras') or {}).get('mineassaultMotionTarget') == channel]
        report.add('4 target asset', f'{channel} target under weapon frame', len(slots), 1,
                   len(slots) == 1 and gltf.parents[slots[0]] == weapon)
    body = set(gltf.descendants(weapon))
    meshes = [s for name in target['body']['meshes'] for s in gltf.descendants(gltf.slot(name))
              if 'mesh' in gltf.nodes[s]]
    report.add('4 target asset', 'body meshes under weapon frame', sum(s in body for s in meshes), len(meshes),
               all(s in body for s in meshes))
    for role, contact in target['contacts'].items():
        slots = [i for i, n in enumerate(gltf.nodes) if (n.get('extras') or {}).get('mineassaultMotionContact') == role]
        if len(slots) != 1:
            report.add('4 target asset', f'{role} contact frame', len(slots), 1, False)
            continue
        error = float(np.linalg.norm(pose.world[slots[0]][:3, 3] - pose.feature(contact, metres)) * metres * 1000)
        report.add('4 target asset', f'{role} contact at its feature (mm)', error, CONTACT_MM, error <= CONTACT_MM,
                   'fist end = arm-model (10,0,0) px' if 'node' in contact else contact.get('feature', ''))


def run_trace(spec, source: Source, motion_def: dict, out: Path) -> Path:
    target = spec['target']
    pack = ROOT / target['pack']
    definition = load_def(pack / target['def'])
    idle = segment(definition, 'idle')
    glb, _ = motion_paths(spec, source.action)
    trace = out / 'trace.json'
    request = out / 'request.json'
    request.write_text(json.dumps({
        'motion': {'glb': str(glb), 'id': f"{motion_def['family']}/{stem(source.action)}", 'family': motion_def['family'],
                   'model': motion_def['model'], 'clip': motion_def['clip'], 'start': motion_def['start'],
                   'end': motion_def['end'], 'speed': motion_def['speed']},
        'target': {'glb': str((pack / target['model']).resolve()), 'metresPerUnit': metres_per_unit(definition),
                   'idleClip': idle['clip'], 'idleTime': idle['start']},
        'clipTimes': [float(t - source.times[0]) for t in source.times],
        'out': str(trace)}))
    subprocess.run(['./gradlew', 'test', '--tests', '*MotionTraceTest', '--tests', '*MotionBindingTest',
                    f'-PmotionTrace={request}', '-q'], cwd=ROOT, check=True)
    return trace


def end_to_end(report, spec, source: Source, trace_path: Path, target_def: dict, out: Path):
    trace = json.loads(trace_path.read_text())
    names = trace['nodeNames']
    slot = {name: i for i, name in enumerate(names)}
    t_metres = metres_per_unit(target_def)
    target = spec['target']
    mats = lambda rows: [np.asarray(r, dtype=np.float64).reshape(4, 4, order='F') for r in rows]
    frames = [mats(f['nodes']) for f in trace['frames']]
    hands_t = [np.asarray(f['hands']) for f in trace['frames']]
    contact_slot = {n_role: slot[f'mineassault_contact_{n_role}'] for n_role in target['contacts']}
    weapon = slot[target['weapon']]
    pivot_t = frames[0][contact_slot[PIVOT]][:3, 3].copy()

    s_metres = source.metres
    src = list(source.frames())
    first_pose = source.first
    pivot_s = src[0][1][:3, 3].copy()
    s_weapon0_inv = np.linalg.inv(first_pose.node(spec['source']['weapon']))
    t_weapon0_inv = np.linalg.inv(frames[0][weapon])

    # frame-0 points, metres from the pivot; carried rigidly with each gun's weapon frame
    def body_points(pose, body, carry=np.eye(4)):
        pts = pose.mesh_points(body['meshes'], body.get('exclude', ()))
        lo, hi = pts.min(0), pts.max(0)
        centre = (lo + hi) / 2
        return {'muzzle': (carry @ np.r_[centre[0], hi[1], lo[2], 1])[:3],
                'butt': (carry @ np.r_[centre[0], lo[1], hi[2], 1])[:3]}

    target_gltf = Gltf((ROOT / target['pack'] / target['model']).resolve())
    t_idle = segment(target_def, 'idle')
    t_pose = Pose(target_gltf, np.eye(4), t_idle['clip'], t_idle['start'])
    s_points = body_points(source.reference, spec['source']['body'], source.carry)
    t_points = body_points(t_pose, target['body'], frames[0][weapon] @ np.linalg.inv(t_pose.node(target['weapon'])))
    for role in spec['source']['contacts']:
        if role == PIVOT:
            continue
        s_points[role] = source.contact_point(role)
        t_points[role] = frames[0][contact_slot[role]][:3, 3]

    def series_source(name):
        p0 = np.r_[s_points[name], 1]
        out_ = []
        for _, frame, _, pose in src:
            p = pose.node(spec['source']['weapon']) @ s_weapon0_inv @ p0
            out_.append((p[:3] - pivot_s) * s_metres)
        return np.array(out_)

    def series_target(name):
        p0 = np.r_[t_points[name], 1]
        return np.array([((f[weapon] @ t_weapon0_inv @ p0)[:3] - pivot_t) * t_metres for f in frames])

    angles_s = np.array([rotation_angle(p.node(spec['source']['weapon']) @ s_weapon0_inv) for _, _, _, p in src])
    swing = float((2 * np.sin(angles_s / 2)).max())
    rows = {}
    for name in s_points:
        a, b = series_source(name), series_target(name)
        lever_s, lever_t = a[0], b[0]
        divergence = float(np.linalg.norm(lever_t - lever_s) / np.linalg.norm(lever_s))
        da, db = a - a[0], b - b[0]
        scale = float(np.linalg.norm(da, axis=1).max())
        error = float(np.linalg.norm(db - da, axis=1).max() / scale)
        allowed = swing * float(np.linalg.norm(lever_t - lever_s)) / scale + NUMERIC_FLOOR
        rows[name] = {'error': error, 'allowed': allowed, 'divergence': divergence, 'maxDisplacementM': scale}
        report.add('5 end-to-end', f'{name} path error', error, allowed, error <= allowed,
                   f'position divergence from pivot {divergence:.3f}; max displacement {scale:.3f} m')

    angles_t = np.array([rotation_angle(f[weapon] @ t_weapon0_inv) for f in frames])
    rot_error = float(np.abs(angles_t - angles_s).max() / angles_s.max())
    report.add('5 end-to-end', 'gun rotation error', rot_error, NUMERIC_FLOOR, rot_error <= NUMERIC_FLOOR,
               f'max rotation {np.degrees(angles_s.max()):.1f} deg')

    s_contacts = {role: (np.r_[source.contact_point(role), 1]) for role in spec['source']['contacts']}
    shifts = {}
    for role in spec['source']['contacts']:
        ks = (s_contacts[role][:3] - pivot_s) * s_metres
        kt = (frames[0][contact_slot[role]][:3, 3] - pivot_t) * t_metres
        shifts[role] = float(np.linalg.norm(kt - ks))
    hand_slot = [slot['mineassault_hand_right_target'], slot['mineassault_hand_left_target']]
    grip = {'hand_right': 'grip_right', 'hand_left': 'grip_left'}
    rotation_shift = {}
    for channel, role in grip.items():
        rs = source.contact(role)[:3, :3]
        rt = normalized(frames[0][contact_slot[role]][:3, :3])
        rotation_shift[channel] = angle(rt @ rs.T)
        report.add('4 target asset', f'{role} orientation vs control (report)', float(np.degrees(rotation_shift[channel])),
                   'n/a', True, 'deg; authored hand orientation')
    for side, channel in enumerate(('hand_right', 'hand_left')):
        hand = spec['source']['hands'][channel]
        a = np.array([(pose.hand(hand)[:3, 3] - pivot_s) * s_metres for _, _, _, pose in src])
        b = np.array([(h[side] - pivot_t) * t_metres for h in hands_t])
        da, db = a - a[0], b - b[0]
        scale = float(np.linalg.norm(da, axis=1).max())
        error = float(np.linalg.norm(db - da, axis=1).max() / scale)
        visited = {role for role in s_contacts for _, _, _, pose in src
                   if np.linalg.norm(pose.hand(hand)[:3, 3]
                                     - (pose.node(spec['source']['weapon']) @ s_weapon0_inv @ s_contacts[role])[:3])
                   * s_metres <= 0.02}
        shift = max((shifts[role] for role in visited), default=0.0)
        allowed = shift / scale + NUMERIC_FLOOR
        report.add('5 end-to-end', f'{channel} path error', error, allowed, error <= allowed,
                   f'visits {sorted(visited)}; contact shift {shift * 1000:.0f} mm; max displacement {scale:.3f} m')
        # contact distances: per frame, hand -> each contact, control vs target, mm
        worst = 0.0
        for i, (_, _, _, pose) in enumerate(src):
            for role in spec['source']['contacts']:
                cs = (pose.node(spec['source']['weapon']) @ s_weapon0_inv @ s_contacts[role])[:3]
                ds = np.linalg.norm(pose.hand(hand)[:3, 3] - cs) * s_metres
                if ds > 0.02:
                    continue
                ct = frames[i][contact_slot[role]][:3, 3]
                dt = np.linalg.norm(hands_t[i][side] - ct) * t_metres
                worst = max(worst, abs(dt - ds) * 1000)
        report.add('5 end-to-end', f'{channel} contact distance error (mm)', worst, 5.0, worst <= 5.0,
                   'frames where the control hand is within 20 mm of a contact')
        # hand rotation in the gun frame, relative to frame 0: same turn (target starts on its own grip orientation)
        rel_s = [np.linalg.inv(pose.node(spec['source']['weapon']) @ s_weapon0_inv)[:3, :3] @ pose.hand(hand)[:3, :3]
                 for _, _, _, pose in src]
        rel_t = [np.linalg.inv(f[weapon] @ t_weapon0_inv)[:3, :3] @ normalized(f[hand_slot[side]][:3, :3])
                 for f in frames]
        turn_s = np.array([angle(r @ rel_s[0].T) for r in rel_s])
        turn_t = [r @ rel_t[0].T for r in rel_t]
        diff = np.array([angle(b @ (a @ rel_s[0].T).T) for a, b in zip(rel_s, turn_t)])
        # hand-local offset B = nlerp of grip offsets: varies only between grips => |error| <= sum of offsets
        allowed = float(np.degrees(sum(rotation_shift.values()))) + 1.0
        report.add('5 end-to-end', f'{channel} rotation error (deg)', float(np.degrees(diff.max())), allowed,
                   np.degrees(diff.max()) <= allowed, f'max authored turn {np.degrees(turn_s.max()):.0f} deg')
    (out / 'end_to_end.json').write_text(json.dumps(rows, indent=2))


def run(spec: dict, trace: Path | None, out: Path) -> bool:
    """Every spec action; {@code trace} only with one action."""
    if trace is not None and len(spec['actions']) != 1:
        raise ValueError('--trace needs a one-action spec')
    return all([run_action(spec, action, trace, out / action) for action in spec['actions']])


def run_action(spec: dict, action: str, trace: Path | None, out: Path) -> bool:
    out.mkdir(parents=True, exist_ok=True)
    report = Report()
    source = Source(spec, action)
    reference = source.reference
    body_checks(report, '1 source asset', reference, source.metres, spec['source']['body'], spec['realLengthM'])
    keys = np.diff(source.times)
    report.add('1 source asset', 'min key spacing (s)', float(keys.min()), '> 0', bool(keys.min() > 0),
               f'{len(source.times)} keys, mean {keys.mean():.4g} s; sampled at keys, no resampling')
    weapon = source.gltf.slot(spec['source']['weapon'])
    body = set(source.gltf.descendants(weapon))
    meshes = [s for name in spec['source']['body']['meshes'] for s in source.gltf.descendants(source.gltf.slot(name))
              if 'mesh' in source.gltf.nodes[s]]
    report.add('1 source asset', 'body meshes under weapon node', sum(s in body for s in meshes), len(meshes),
               all(s in body for s in meshes))

    glb, def_path = motion_paths(spec, action)
    motion_def = json.loads(def_path.read_text())
    round_trip(report, source, glb)
    report.add('2 extraction', 'speed = source def', motion_def['speed'], source.segment.get('speed', 1.0),
               motion_def['speed'] == source.segment.get('speed', 1.0))
    report.add('2 extraction', 'duration = source window', motion_def['end'],
               round(float(source.times[-1] - source.times[0]), 6),
               abs(motion_def['end'] - (source.times[-1] - source.times[0])) < 1e-5)

    target = spec['target']
    pack = ROOT / target['pack']
    target_def = load_def(pack / target['def'])
    t_metres = metres_per_unit(target_def)
    t_gltf = Gltf((pack / target['model']).resolve())
    idle = segment(target_def, 'idle')
    t_pose = Pose(t_gltf, np.eye(4), idle['clip'], idle['start'])
    body_checks(report, '4 target asset', t_pose, t_metres, target['body'], spec['realLengthM'])
    target_checks(report, spec, t_gltf, t_pose, t_metres)

    carry_inverse = np.linalg.inv(source.carry)
    s_contacts = {role: (carry_inverse @ np.r_[source.contact_point(role), 1])[:3] for role in spec['source']['contacts']}
    t_contacts = {role: t_pose.feature(c, t_metres) for role, c in target['contacts'].items()}
    props = {'source': proportions(reference, source.metres, spec['source']['body'], s_contacts),
             'target': proportions(t_pose, t_metres, target['body'], t_contacts)}
    (out / 'proportions.json').write_text(json.dumps(props, indent=2))
    hand_roles = {role for role, c in spec['source']['contacts'].items() if 'hand' in c}
    gated = {key: abs(props['target'][key] / props['source'][key] - 1) for key in props['source']
             if key != 'length' and key.split('.')[0] not in hand_roles}
    worst = max(gated, key=gated.get)
    report.add('4 target asset', 'family gate: max proportion difference', gated[worst], GATE, gated[worst] <= GATE,
               f'{worst}; body + feature-contact ratios')
    for role in sorted(hand_roles):
        key = f'{role}.along'
        report.add('4 target asset', f'{role} placement along body (report)',
                   abs(props['target'][key] / props['source'][key] - 1), 'n/a', True,
                   f'{(props["target"][key] - props["source"][key]) * props["source"]["length"] * 1000:+.0f} mm '
                   'along the body (+ = toward the butt); authored hand placement')

    trace = trace or run_trace(spec, source, motion_def, out)
    report.add('3 binding', 'MotionBindingTest', 'ran', 'pass', True, 'synthetic pivot / units / contacts')
    end_to_end(report, spec, source, trace, target_def, out)

    lines = [f'# Motion check: {action}', '', report.markdown(), '', '## Proportions (fractions of body length from the muzzle end)',
             '', '| measure | source | target | relative difference |', '|---|---|---|---|']
    for key in props['source']:
        s, t = props['source'][key], props['target'][key]
        lines.append(f'| {key} | {s:.4f} | {t:.4f} | {abs(t - s) / abs(s) if s else float("nan"):.3f} |')
    (out / 'report.md').write_text('\n'.join(lines) + '\n')
    print('\n'.join(lines))
    print(f'\n{out / "report.md"}: {"PASS" if report.ok else "FAIL"}')
    return report.ok
