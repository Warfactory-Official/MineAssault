"""Third-person pose audit: MA rifle set (offline, `a3_pose.gun_set` Blender-frame poses) vs Igblon reference dumps
(`tools/a3_ref/*.json`, `MaProbeTests` in the Igblon `ma-probe` worktree: per-tick evaluated Arma motion set).

Proportions differ: lengths divided by a body length (hip / shoulder height), angles and signs compared raw.
Canonical frame (right, up, forward) m; MA Blender (x left, y back, z up) -> (-x, z, -y).
Status: |MA - ref| <= tol pass, <= 2 tol warn, else FAIL; tol per metric (`TOL`).

| id | what | ref situation |
|---|---|---|
| stride_h | MC stride per cycle (`STRIDE`/4 walk units = 2.36 m, / `stride_rate`) / hip height | walk_*, crouch_walk_* (speed / gait rate) |
| slide | foot travel per cycle along the move / (stride / 2); 1 = planted foot does not slide | same |
| knee_max / knee_min | knee flexion deg over the cycle (thigh vs shin) | same |
| (crouch_* knees: `info` when off = the Igblon crouch is a deeper stance, not a clip defect) | | |
| ads_barrel_yaw / _pitch | barrel vs look, deg | stand_ads |
| ads_head_yaw / _pitch | head forward vs look, deg | stand_ads |
| hold_barrel_yaw / _pitch, walk_barrel_yaw | barrel vs look, hip-fire hold / walk upper | stand_hold / walk_fwd |
| hip_ratio | hip height / shoulder height, aimed | stand_ads |
| hold_side / ads_side | grip lateral from the shoulder midline / half shoulder width (+ right) | stand_hold / stand_ads |
| left_side | same with the gun on the left shoulder (`mirror_frame`), < 0 | sidestep_stand_left |
| grip_fwd / grip_up | grip from the right shoulder / shoulder height, aimed | stand_ads |
| butt_in / butt_down / butt_fwd | butt pocket from the right shoulder: inward / half shoulder width (MC shoulders 0.31 m out, Igblon 0.21), down / forward / shoulder height: ref = Igblon `gun.pocket` (stand_hold); MA = `ThirdPersonArmAdapter` `POCKET_*`. butt_fwd warns by design: MC chest half depth 0.125 m => pocket on the chest front | stand_hold |
| lean_roll | eye roll deg of a left sidestep vs the hold (< 0 = tilts left; MA: `AhfStance.cameraRoll` right lean +, so left lean < 0: sign only) | sidestep_stand_left |
| strafe_roll_ptp | eye roll peak-to-peak deg walking left: MA `strafe_camera.json` left roll (means removed) | walk_left |
| peek_x / peek_y | Igblon sidestep (lean) eye shift / eye height; ref only (MA strafe camera is a walking camera) | sidestep_stand_left |
"""
from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np

from malib import a3_pose as a
from malib.rig import ROOT

REF = ROOT / 'tools/a3_ref'
STRIDE_M = (2 * math.pi / 0.6662) / 4
FWD = np.array([0, 0, 1.0])
ADAPTER = ROOT / 'src/main/java/com/wf/mineassault/view/ThirdPersonArmAdapter.java'
STRAFE_CAMERA = ROOT / 'src/main/resources/assets/mineassault/view/strafe_camera.json'
SHOULDER_H = 1.375
TOL = {'pocket': 0.03, 'pocket_in': 0.1, 'roll': 3.0, 'stride_h': 0.5, 'slide': 0.35, 'knee_max': 12.0, 'knee_min': 8.0, 'yaw': 6.0, 'pitch': 6.0, 'side': 0.35,
       'grip': 0.12, 'peek': 0.1, 'ratio': 0.05}
GAITS = {'walk_fwd': ('walk_lower', (0, 1)), 'walk_back': ('walk_back_lower', (0, -1)),
         'walk_left': ('walk_left_lower', (-1, 0)), 'walk_right': ('walk_right_lower', (1, 0)),
         'crouch_walk_fwd': ('crouch_walk_lower', (0, 1)), 'crouch_walk_left': ('crouch_walk_left_lower', (-1, 0)),
         'crouch_walk_right': ('crouch_walk_right_lower', (1, 0))}


def canon(v):
    """Blender (x left, y back, z up) -> (right, up, forward)"""
    v = np.asarray(v, float)
    return np.stack([-v[..., 0], v[..., 2], -v[..., 1]], axis=-1)


def quat_rot(q, v):
    x, y, z, w = q
    u = np.array([x, y, z])
    return 2 * u.dot(v) * u + (w * w - u.dot(u)) * v + 2 * w * np.cross(u, v)


def flexion(hip, knee, ankle):
    """knee flexion deg: angle between thigh (hip -> knee) and shin (knee -> ankle)"""
    t, s = knee - hip, ankle - knee
    c = t @ s / (np.linalg.norm(t) * np.linalg.norm(s))
    return math.degrees(math.acos(float(np.clip(c, -1, 1))))


def yaw_pitch(v):
    """deg of direction `v` against forward: yaw + right, pitch + up"""
    v = np.asarray(v, float)
    v = v / np.linalg.norm(v)
    return math.degrees(math.atan2(v[0], v[2])), math.degrees(math.asin(float(np.clip(v[1], -1, 1))))


def status(ma, ref, tol):
    if ma is None or ref is None:
        return 'n/a'
    d = abs(ma - ref)
    return 'pass' if d <= tol else 'warn' if d <= 2 * tol else 'FAIL'


def ref_load(name, folder=REF):
    return json.loads((Path(folder) / f'{name}.json').read_text())


def _pt(f, j):
    return np.array(f['joints'][j]['p'])


def ref_pose(d, k=-1):
    """normalised pose quantities of frame k of a reference dump"""
    f = d['frames'][k]
    sole = min(f['soleL'][1], f['soleR'][1])
    sl, sr = _pt(f, 'upperarm_l'), _pt(f, 'upperarm_r')
    mid = (sl + sr) / 2
    half = abs(sr[0] - sl[0]) / 2
    grip = np.array(f['gun']['primary'])
    return {'hip': _pt(f, 'pelvis')[1] - sole, 'shoulder': mid[1] - sole, 'side': (grip[0] - mid[0]) / half,
            'grip': (grip - sr) / (mid[1] - sole), 'barrel': yaw_pitch(quat_rot(f['gun']['q'], FWD)),
            'head': yaw_pitch(quat_rot(f['joints']['head']['q'], FWD))}


def ref_gait(d):
    """stride per cycle (m) = speed / gait rate, knee flexion range, slide ratio of a walking dump"""
    speed = float(np.linalg.norm(d['frames'][0]['velocity']))
    stride = speed / d['gaitRate']
    dirv = np.array(d['frames'][0]['velocity']) / speed
    flex, rng = [], []
    for side in ('l', 'r'):
        flex += [flexion(_pt(f, f'thigh_{side}'), _pt(f, f'calf_{side}'), _pt(f, f'foot_{side}')) for f in d['frames']]
        rel = [(np.array(f['soleL' if side == 'l' else 'soleR']) - np.array(f['body']) - _pt(f, 'pelvis')) @ dirv
               for f in d['frames']]
        rng.append(max(rel) - min(rel))
    return {'stride': stride, 'knee_min': min(flex), 'knee_max': max(flex), 'slide': float(np.mean(rng)) / (stride / 2)}


def ref_eye(folder=REF, base='stand_hold', moved='sidestep_stand_left'):
    f0, f1 = ref_load(base, folder)['frames'][-1], ref_load(moved, folder)['frames'][-1]
    return (np.array(f1['eye']) - np.array(f0['eye'])) / f0['eye'][1]


def eye_roll(f):
    """eye roll deg about the view axis from the socket's up vector: + = tilts right"""
    up = quat_rot(f['eyeQ'], np.array([0, 1.0, 0]))
    return math.degrees(math.asin(float(np.clip(up[0], -1, 1))))


def ref_roll(name, folder=REF):
    return float(np.mean([eye_roll(f) for f in ref_load(name, folder)['frames']]))


def ma_pocket():
    """POCKET_IN / DOWN / FWD of the third-person adapter as (inward, down, forward) / shoulder height"""
    import re
    src = ADAPTER.read_text()
    v = {k: float(re.search(rf'{k} = (-?[0-9.]+)F', src).group(1)) for k in ('POCKET_IN', 'POCKET_DOWN', 'POCKET_FWD')}
    return np.array([v['POCKET_IN'] / a.SHOULDER['left'][0], v['POCKET_DOWN'] / SHOULDER_H, -v['POCKET_FWD'] / SHOULDER_H])


def ref_pocket(folder=REF):
    f = ref_load('stand_hold', folder)['frames'][-1]
    sr = _pt(f, 'upperarm_r')
    sl = _pt(f, 'upperarm_l')
    p = np.array(f['gun']['pocket'])
    d = (p - sr) / ((sr[1] + sl[1]) / 2 - min(f['soleL'][1], f['soleR'][1]))
    across = (sr - sl) / np.linalg.norm(sr - sl)
    return np.array([(sr - p) @ across / (np.linalg.norm(sr - sl) / 2), -d[1], d[2]])


def ma_pose(G):
    """the same quantities of one MA pose dict (Blender frame)"""
    sr = canon((G['chest'] @ np.r_[a.SHOULDER['right'], 1])[:3])
    sl = canon((G['chest'] @ np.r_[a.SHOULDER['left'], 1])[:3])
    mid = (sl + sr) / 2
    foot = min(canon((G[s + '_shin'] @ np.r_[a.ANK[s], 1])[:3])[1] for s in ('right', 'left'))
    half = abs(sr[0] - sl[0]) / 2
    grip = canon(G['gun'][:3, 3])
    return {'hip': canon((G['body'] @ np.r_[a.HIP, 1])[:3])[1] - foot, 'shoulder': mid[1] - foot,
            'side': (grip[0] - mid[0]) / half, 'grip': (grip - sr) / (mid[1] - foot),
            'barrel': yaw_pitch(canon(G['gun'][:3, 0])), 'head': yaw_pitch(canon(G['head'][:3, :3] @ a.FWD))}


def ma_gait(frames, direction, rate=1.0):
    """stride per cycle (MC: constant), knee flexion range, slide ratio of a lower clip; `direction` = (right, forward)"""
    dirv = np.array([direction[0], 0, direction[1]], float)
    flex, rng = [], []
    for s in ('right', 'left'):
        rel = []
        for G in frames:
            hip = canon((G[s + '_leg'] @ np.r_[a.LEG_HIP[s], 1])[:3])
            knee = canon((G[s + '_shin'] @ np.r_[a.KNEE[s], 1])[:3])
            ank = canon((G[s + '_shin'] @ np.r_[a.ANK[s], 1])[:3])
            flex.append(flexion(hip, knee, ank))
            rel.append((ank - canon((G['body'] @ np.r_[a.HIP, 1])[:3])) @ dirv)
        rng.append(max(rel) - min(rel))
    stride = STRIDE_M / rate
    return {'stride': stride, 'knee_min': min(flex), 'knee_max': max(flex), 'slide': float(np.mean(rng)) / (stride / 2)}


def audit(set_name='rifle_default', folder=REF):
    """rows (metric, situation, MA, ref, tol, status)"""
    clips = a.gun_set(set_name)
    rows = []

    def add(metric, sit, ma, ref, tol, info=False):
        st = status(ma, ref, tol)
        rows.append((metric, sit, None if ma is None else float(ma), None if ref is None else float(ref), tol,
                     'info' if info and st != 'pass' else st))

    hold = ma_pose(clips['hold_upper']['frames'][0])
    aim = ma_pose(clips['aim_upper']['frames'][0])
    left = ma_pose(a.mirror_frame(clips['aim_upper']['frames'][0]))
    rh, ra = ref_pose(ref_load('stand_hold', folder)), ref_pose(ref_load('stand_ads', folder))
    rl = ref_pose(ref_load('sidestep_stand_left', folder))
    walk = ma_pose(clips['walk_upper']['frames'][0])
    rw = ref_pose(ref_load('walk_fwd', folder))
    add('hold_barrel_yaw', 'stand_hold', hold['barrel'][0], rh['barrel'][0], TOL['yaw'])
    add('hold_barrel_pitch', 'stand_hold', hold['barrel'][1], rh['barrel'][1], TOL['pitch'])
    add('walk_barrel_yaw', 'walk_fwd', walk['barrel'][0], rw['barrel'][0], TOL['yaw'])
    add('hip_ratio', 'stand_ads', aim['hip'] / aim['shoulder'], ra['hip'] / ra['shoulder'], TOL['ratio'])
    add('hold_side', 'stand_hold', hold['side'], rh['side'], TOL['side'])
    add('ads_side', 'stand_ads', aim['side'], ra['side'], TOL['side'])
    add('left_side', 'sidestep_stand_left', left['side'], rl['side'], TOL['side'])
    add('grip_fwd', 'stand_ads', aim['grip'][2], ra['grip'][2], TOL['grip'])
    add('grip_up', 'stand_ads', aim['grip'][1], ra['grip'][1], TOL['grip'])
    add('ads_barrel_yaw', 'stand_ads', aim['barrel'][0], ra['barrel'][0], TOL['yaw'])
    add('ads_barrel_pitch', 'stand_ads', aim['barrel'][1], ra['barrel'][1], TOL['pitch'])
    add('ads_head_yaw', 'stand_ads', aim['head'][0], ra['head'][0], TOL['yaw'])
    add('ads_head_pitch', 'stand_ads', aim['head'][1], ra['head'][1], TOL['pitch'], True)
    for sit, (clip, direction) in GAITS.items():
        r = ref_gait(ref_load(sit, folder))
        m = ma_gait(clips[clip]['frames'], direction, a.STRIDE_RATE.get(clip, 1.0))
        add('stride_h', sit, m['stride'] / hold['hip'], r['stride'] / rh['hip'], TOL['stride_h'])
        add('slide', sit, m['slide'], r['slide'], TOL['slide'])
        crouch = sit.startswith('crouch')
        add('knee_max', sit, m['knee_max'], r['knee_max'], TOL['knee_max'], crouch)
        add('knee_min', sit, m['knee_min'], r['knee_min'], TOL['knee_min'], crouch)
    mp, rp = ma_pocket(), ref_pocket(folder)
    for i, k in enumerate(('butt_in', 'butt_down', 'butt_fwd')):
        add(k, 'stand_hold', mp[i], rp[i], TOL['pocket_in'] if k == 'butt_in' else TOL['pocket'])
    hold_roll = ref_roll('stand_hold', folder)
    add('lean_roll', 'sidestep_stand_left', -1.0, math.copysign(1.0, ref_roll('sidestep_stand_left', folder) - hold_roll),
        0.5)
    left = json.loads(STRAFE_CAMERA.read_text())['moves']['left']['roll']
    rolls = [eye_roll(f) for f in ref_load('walk_left', folder)['frames']]
    add('strafe_roll_ptp', 'walk_left', float(np.ptp(left)), float(np.ptp(rolls)), TOL['roll'])
    eye = ref_eye(folder)
    add('peek_x', 'sidestep_stand_left', None, eye[0], TOL['peek'])
    add('peek_y', 'sidestep_stand_left', None, eye[1], TOL['peek'])
    return rows


def table(rows):
    def f(v):
        return '-' if v is None else f'{v:.3f}'

    out = [f'{"metric":<18}{"situation":<24}{"MA":>9}{"ref":>9}{"tol":>7}  status']
    out += [f'{m:<18}{s:<24}{f(ma):>9}{f(ref):>9}{tol:>7.2f}  {st}' for m, s, ma, ref, tol, st in rows]
    return '\n'.join(out)


def command(set_name='rifle_default'):
    if not (REF / '_index.json').exists():
        raise SystemExit(f'no reference dumps in {REF}: run MaProbeTests in the Igblon ma-probe worktree (tools/README.md)')
    rows = audit(set_name)
    print(table(rows))
    return 1 if any(r[5] == 'FAIL' for r in rows) else 0
