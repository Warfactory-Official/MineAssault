"""Drawn third-person skeleton (`harness.SkeletonDump` via mc-harness `ma_skeleton.mjs`) vs the Arma 3 source move
(`tools/a3_dump`, FK as `a3_pose.fk`, no retarget).

Frame both sides: (right, up, forward) m, forward = look (MA) / model +Z (A3), origin = feet.
Proportions differ => angles raw, heights / neck height standing, hand offsets / arm length, feet / leg length.
Report per situation and metric: mean + peak-to-peak over the window (MA) / clip (A3).

| metric | meaning (deg unless noted) |
|---|---|
| pelvis_h, neck_h, head_h | height / standing neck height |
| torso_pitch, torso_roll | pelvis -> neck vs vertical; + forward, + right |
| chest_yaw, chest_roll | shoulder line; + right shoulder back, + right shoulder up |
| hip_yaw, hip_roll | hip line, same signs |
| twist | chest_yaw - hip_yaw |
| head_yaw, head_pitch, head_roll | head vs look; + right, + up, + right ear down |
| knee_r/l, elbow_r/l | flexion, 0 = straight |
| thigh_r/l | hip flexion, + knee forward |
| hand_r/l_(x,y,z) | hand - shoulder midpoint, / arm length |
| foot_r/l_(x,z) | ankle - pelvis, / leg length |
| barrel_yaw, barrel_pitch, gun_roll | drawn gun vs look (MA only: A3 `weapon` bone holds no constant barrel axis, fit residual <= 43 deg over the aimed static moves; engine aims at runtime) |
| grip_gap_r/l | drawn wrist - hand goal on the drawn gun, m (MA only) |
| socket_r/l | arm shoulder pivot - its socket on the chest, m (MA only; 0 = attached) |
"""
from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np

from malib import a3_pose as a
from malib import pose_core as sp
from malib.rig import ROOT

HARNESS = ROOT.parent / 'mc-harness/instances'
TOKEN = {'rifle': ('rfl', 'Sras', 'rifle'), 'pistol': ('pst', 'Sras', 'pistol'), 'unarmed': ('non', 'Snon', 'unarmed')}
# situation -> (stance, motion, direction | Aadj suffix); P / N = bot strafe sign, resolved from the dump velocity
MOVES = {
    'Hip': ('Perc', 'stp', 'Dnon'), 'Ads': ('Perc', 'stp', 'Dnon'),
    'StandMid': ('Perc', 'adj', 'down'), 'StandLow': ('Perc', 'adj', 'down'),
    'StepP': ('Perc', 'adj', 'P'), 'StepN': ('Perc', 'adj', 'N'), 'StepPHip': ('Perc', 'adj', 'P'),
    'StepNHip': ('Perc', 'adj', 'N'),
    'Kneel': ('Pknl', 'stp', 'Dnon'), 'KneelAds': ('Pknl', 'stp', 'Dnon'), 'KneelLow': ('Pknl', 'adj', 'down'),
    'KneelHigh': ('Pknl', 'adj', 'up'), 'KneelStepP': ('Pknl', 'adj', 'P'), 'KneelStepN': ('Pknl', 'adj', 'N'),
    'Prone': ('Ppne', 'stp', 'Dnon'), 'ProneAds': ('Ppne', 'stp', 'Dnon'), 'ProneHigh': ('Ppne', 'adj', 'up'),
    'ProneHighHip': ('Ppne', 'adj', 'up'), 'ProneSideP': ('Ppne', 'adj', 'P'), 'ProneSideN': ('Ppne', 'adj', 'N'),
    'Sneak': ('Pknl', 'stp', 'Dnon'),
    'WalkF': ('Perc', 'run', 'Df'), 'WalkB': ('Perc', 'run', 'Db'), 'WalkP': ('Perc', 'run', 'P'),
    'WalkN': ('Perc', 'run', 'N'),
    'WalkAdsF': ('Perc', 'wlk', 'Df'), 'WalkAdsB': ('Perc', 'wlk', 'Db'), 'WalkAdsP': ('Perc', 'wlk', 'P'),
    'WalkAdsN': ('Perc', 'wlk', 'N'),
    'WalkMirF': ('Perc', 'wlk', 'Df'), 'WalkMirN': ('Perc', 'wlk', 'N'),
    'Sprint': ('Perc', 'eva', 'Df'),
    'KneelF': ('Pknl', 'wlk', 'Df'), 'KneelP': ('Pknl', 'wlk', 'P'), 'KneelN': ('Pknl', 'wlk', 'N'),
    'SneakF': ('Pknl', 'wlk', 'Df'),
    'CrawlF': ('Ppne', 'run', 'Df'), 'CrawlB': ('Ppne', 'run', 'Db'), 'CrawlP': ('Ppne', 'run', 'P'),
    'CrawlN': ('Ppne', 'run', 'N'),
}
# MA situation drawn on the left shoulder: its right-shoulder twin (mirror check)
MIRROR_OF = {'StepN': 'StepP', 'StepNHip': 'StepPHip', 'KneelStepN': 'KneelStepP'}
SWAP = {'r': 'l', 'l': 'r'}
DEG = 180 / math.pi


def a3_name(cls, sit, strafe):
    """A3 move of a situation; None => no source. `strafe`: {'P': 'left'|'right'}"""
    tok, level, cat = TOKEN[cls]
    stance, motion, d = MOVES[sit]
    side = {'P': strafe['P'], 'N': 'right' if strafe['P'] == 'left' else 'left'}
    if motion == 'adj':
        # stance side + = right (AHF `StancePose.shift`); bot strafe + = left
        d = {'P': 'right', 'N': 'left'}.get(d, d)
        names = [f'Aadj{stance}MstpSrasW{tok}D{d}']
    else:
        d = {'P': 'D' + side['P'][0], 'N': 'D' + side['N'][0]}.get(d, d)
        levels = [level, 'Slow', 'Sras'] if cls != 'unarmed' else [level]
        motions = [motion] + {'wlk': ['run', 'tac'], 'run': ['tac', 'wlk'], 'eva': ['spr', 'run']}.get(motion, [])
        names = [f'Amov{stance}M{m}{lv}W{tok}{d}' for m in motions for lv in levels]
    for n in names:
        if a.exists(n, cat):
            return n
    return None


def a3_points(name, cat):
    """canonical landmarks (n, 3) of every 20 Hz sample of an A3 move + axes"""
    mv = a.load(name, cat)
    n = max(1, round(mv.seconds * a.TICK)) if mv.seconds and len(mv.times) > 1 else len(mv.times)
    rot, pos = a.sample(mv, [k / max(n, 1) for k in range(n)] if len(mv.times) > 1 else [0.0], mv.looped)
    out = {}
    idx = a.IDX
    src = {'pelvis': 'pelvis', 'neck': 'neck', 'headp': 'head', 'shoulder_r': 'rightarm', 'shoulder_l': 'leftarm',
           'elbow_r': 'rightforearm', 'elbow_l': 'leftforearm', 'hand_r': 'righthand', 'hand_l': 'lefthand',
           'hip_r': 'rightupleg', 'hip_l': 'leftupleg', 'knee_r': 'rightleg', 'knee_l': 'leftleg',
           'ankle_r': 'rightfoot', 'ankle_l': 'leftfoot'}
    W, P = zip(*(a.fk(r, p) for r, p in zip(rot, pos)))
    W, P = np.array(W), np.array(P)
    for k, b in src.items():
        out[k] = P[:, idx[b]]
    out['head_fwd'] = W[:, idx['head'], :, 2]
    out['head_up'] = W[:, idx['head'], :, 1]
    out['ground'] = np.zeros(len(P))
    out['seconds'] = mv.seconds
    out['frames'] = len(mv.times)
    return out


def load_dump(path):
    """(points names, marks [t], {player: [rows]})"""
    names, marks, rows = None, [], {}
    for line in Path(path).read_text().splitlines():
        r = json.loads(line)
        if r.get('event') == 'meta':
            names = r['points']
        elif r.get('event') == 'mark':
            marks.append(r['t'])
        else:
            rows.setdefault(r['p'], []).append(r)
    return names, marks, rows


def ma_points(names, rows):
    """canonical landmarks of dump rows (one player, one window)"""
    n = len(rows)
    j = np.array([r['j'] for r in rows], float).reshape(n, len(names), 3)
    yaw = np.radians([r['look'] for r in rows])
    fwd = np.stack([-np.sin(yaw), np.zeros(n), np.cos(yaw)], -1)
    right = np.stack([-np.cos(yaw), np.zeros(n), -np.sin(yaw)], -1)

    def canon(v):
        return np.stack([np.sum(v * right, -1), v[..., 1], np.sum(v * fwd, -1)], -1)

    out = {k: canon(j[:, i]) for i, k in enumerate(names)}
    out['head_fwd'] = out['face'] - out['head']
    out['head_up'] = out['crown'] - out['head']
    out['headp'] = out['neck']
    out['ground'] = np.zeros(n)
    if all('gun' in r for r in rows):
        g = np.array([r['gun'] for r in rows], float)
        out['gun_o'] = canon(g[:, 0:3])
        out['gun_axes'] = np.stack([canon(g[:, 3 + 3 * k:6 + 3 * k]) for k in range(3)], 1)
    for s in 'rl':
        if all(f'goal_{s}' in r for r in rows):
            g = np.array([r[f'goal_{s}'] for r in rows], float)
            out[f'grip_gap_{s}'] = np.linalg.norm(g[:, 1:4] - g[:, 4:7], axis=-1)
            out[f'grip_state_{s}'] = g[:, 0]
    pos = np.array([r['pos'] for r in rows], float)
    t = np.array([r['t'] for r in rows], float)
    if n > 1 and t[-1] > t[0]:
        d = pos[-1] - pos[0]
        out['velocity'] = np.array([d @ right[0], d[1], d @ fwd[0]]) / (t[-1] - t[0]) * 20
    return out


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-9)


def flex(p0, p1, p2):
    u, v = unit(p1 - p0), unit(p2 - p1)
    return np.degrees(np.arccos(np.clip(np.sum(u * v, -1), -1, 1)))


def metrics(p, neck_ref, gun_axes=None):
    """metric -> (n,) series"""
    m = {}
    g = p['ground']
    for k, src in (('pelvis_h', 'pelvis'), ('neck_h', 'neck'), ('head_h', 'headp')):
        m[k] = (p[src][:, 1] - g) / neck_ref
    t = p['neck'] - p['pelvis']
    m['torso_pitch'] = np.degrees(np.arctan2(t[:, 2], t[:, 1]))
    m['torso_roll'] = np.degrees(np.arctan2(t[:, 0], t[:, 1]))
    for k, r, l in (('chest', 'shoulder_r', 'shoulder_l'), ('hip', 'hip_r', 'hip_l')):
        s = p[r] - p[l]
        m[k + '_yaw'] = np.degrees(np.arctan2(-s[:, 2], s[:, 0]))
        m[k + '_roll'] = np.degrees(np.arcsin(np.clip(unit(s)[:, 1], -1, 1)))
    m['twist'] = (m['chest_yaw'] - m['hip_yaw'] + 180) % 360 - 180
    hf, hu = unit(p['head_fwd']), unit(p['head_up'])
    m['head_yaw'] = np.degrees(np.arctan2(hf[:, 0], hf[:, 2]))
    m['head_pitch'] = np.degrees(np.arcsin(np.clip(hf[:, 1], -1, 1)))
    m['head_roll'] = np.degrees(np.arctan2(hu[:, 0], hu[:, 1]))
    mid = (p['shoulder_r'] + p['shoulder_l']) / 2
    for s in 'rl':
        m['knee_' + s] = flex(p['hip_' + s], p['knee_' + s], p['ankle_' + s])
        m['elbow_' + s] = flex(p['shoulder_' + s], p['elbow_' + s], p['hand_' + s])
        d = p['knee_' + s] - p['hip_' + s]
        m['thigh_' + s] = np.degrees(np.arctan2(d[:, 2], -d[:, 1]))
        arm = (np.linalg.norm(p['elbow_' + s] - p['shoulder_' + s], axis=-1)
               + np.linalg.norm(p['hand_' + s] - p['elbow_' + s], axis=-1)).mean()
        leg = (np.linalg.norm(p['knee_' + s] - p['hip_' + s], axis=-1)
               + np.linalg.norm(p['ankle_' + s] - p['knee_' + s], axis=-1)).mean()
        h = (p['hand_' + s] - mid) / arm
        f = (p['ankle_' + s] - p['pelvis']) / leg
        for i, ax in enumerate('xyz'):
            m[f'hand_{s}_{ax}'] = h[:, i]
        m[f'foot_{s}_x'], m[f'foot_{s}_z'] = f[:, 0], f[:, 2]
        if 'chest_' + s in p:
            m['socket_' + s] = np.linalg.norm(p['shoulder_' + s] - p['chest_' + s], axis=-1)
        if f'grip_gap_{s}' in p:
            m[f'grip_gap_{s}'] = p[f'grip_gap_{s}']
    if 'gun_axes' in p and gun_axes is not None:
        (bi, bs), (ui, us) = gun_axes
        b, u = bs * p['gun_axes'][:, bi], us * p['gun_axes'][:, ui]
        m['barrel_yaw'] = np.degrees(np.arctan2(b[:, 0], b[:, 2]))
        m['barrel_pitch'] = np.degrees(np.arcsin(np.clip(b[:, 1], -1, 1)))
        side = unit(np.cross(np.array([0, 1.0, 0]), b))
        m['gun_roll'] = np.degrees(np.arctan2(np.sum(u * side, -1), np.sum(u * np.cross(b, side), -1)))
    return m


ANGULAR = ('torso_pitch', 'torso_roll', 'chest_yaw', 'chest_roll', 'hip_yaw', 'hip_roll', 'twist', 'head_yaw',
           'head_pitch', 'head_roll', 'thigh_r', 'thigh_l', 'barrel_yaw', 'barrel_pitch', 'gun_roll')


def stat(series, angular):
    """(mean, peak-to-peak); angular series unwrapped about their circular mean"""
    s = np.asarray(series, float)
    if angular:
        c = math.degrees(math.atan2(np.sin(np.radians(s)).mean(), np.cos(np.radians(s)).mean()))
        s = c + (s - c + 180) % 360 - 180
    return float(s.mean()), float(s.max() - s.min())


def detect_gun_axes(p):
    """(barrel (axis, sign), up (axis, sign)) of the drawn gun model frame from an aimed standing window"""
    ax = p['gun_axes'].mean(0)
    bi = int(np.argmax(np.abs(ax[:, 2])))
    rest = [i for i in range(3) if i != bi]
    ui = max(rest, key=lambda i: abs(ax[i, 1]))
    return (bi, float(np.sign(ax[bi, 2]))), (ui, float(np.sign(ax[ui, 1])))


def window(rows, t0, t1):
    return [r for r in rows if t0 <= r['t'] < t1]


def mirror_points(p):
    """landmarks reflected across the sagittal plane, sides swapped"""
    out = {}
    for k, v in p.items():
        if not isinstance(v, np.ndarray) or v.ndim != 2 or v.shape[1] != 3:
            continue
        name = k[:-1] + SWAP[k[-1]] if k[-2:] in ('_r', '_l') else k
        out[name] = v * np.array([-1.0, 1, 1])
    return out


TRACKED = ('pelvis', 'neck', 'crown', 'elbow_r', 'elbow_l', 'hand_r', 'hand_l', 'knee_r', 'knee_l', 'ankle_r',
           'ankle_l')


def sequence(names, rows, marks, steps):
    """per step: settle ticks, max landmark step per frame (m), end-pose error vs the same stance's first visit (m)"""
    out = []
    first = {}
    bounds = [marks[0]] + marks[1:]
    for k, stance in enumerate(steps):
        t0, t1 = (bounds[0], bounds[1]) if k == 0 else (bounds[k], bounds[k + 1])
        w = window(rows, t0, t1)
        if len(w) < 4:
            out.append({'stance': stance, 'frames': len(w)})
            continue
        p = ma_points(names, w)
        t = np.array([r['t'] for r in w])
        X = np.stack([p[n] for n in TRACKED], 1)
        step = np.linalg.norm(np.diff(X, axis=0), axis=-1) / np.maximum(np.diff(t)[:, None], 1e-3)
        end = X[t >= t1 - 5].mean(0)
        moving = np.where(np.linalg.norm(X - end, axis=-1).max(1) > 0.02)[0]
        row = {'stance': stance, 'frames': len(w), 'settle_ticks': float(t[moving[-1]] - t0) if len(moving) else 0.0,
               'max_speed_m_per_tick': float(step.max()), 'fastest': TRACKED[int(np.argmax(step.max(0)))],
               'upper': w[-1].get('upper'), 'lower': w[-1].get('lower'), 'posture': w[-1].get('posture')}
        if 'gun_o' in p:
            row['gun_end'] = p['gun_o'][t >= t1 - 5].mean(0).tolist()
        if stance in first:
            d = np.linalg.norm(end - first[stance][0], axis=-1)
            row['return_err_m'] = {n: float(x) for n, x in zip(TRACKED, d) if x > 0.01}
            if 'gun_end' in row and first[stance][1] is not None:
                row['gun_return_err_m'] = float(np.linalg.norm(np.array(row['gun_end']) - first[stance][1]))
        else:
            first[stance] = (end, np.array(row['gun_end']) if 'gun_end' in row else None)
        out.append(row)
    return out


def compare(cls, folder):
    """{situation: {a3, state, metrics: {metric: [ma_mean, ma_ptp, a3_mean, a3_ptp]}}, _seq, _mirror, _meta}"""
    folder = Path(folder)
    names, marks, rows = load_dump(folder / f'skeleton-{cls}.jsonl')
    info = json.loads((folder / f'skeleton-{cls}.marks.json').read_text())
    t0, t1 = marks[0], marks[1]
    cat = TOKEN[cls][2]
    neck_ma = 1.5
    stand = a3_points(f'AmovPercMstp{TOKEN[cls][1]}W{TOKEN[cls][0]}Dnon', cat)
    neck_a3 = float(stand['neck'][:, 1].mean())
    pts = {n: ma_points(names, window(rows.get(n, []), t0, t1)) for n in info['steady'] if window(rows.get(n, []), t0, t1)}
    gun_axes = detect_gun_axes(pts['Ads']) if 'Ads' in pts and 'gun_axes' in pts['Ads'] else None
    strafe = {'P': 'left'}
    if 'WalkP' in pts and 'velocity' in pts['WalkP']:
        strafe = {'P': 'right' if pts['WalkP']['velocity'][0] > 0 else 'left'}
    out = {'_meta': {'cls': cls, 'gun': info['gun'], 'strafe_P': strafe['P'], 'neck_a3': neck_a3, 'gun_axes': gun_axes,
                     'refused': info['refused'], 'missing': [n for n in info['steady'] if n not in pts]}}
    for sit, p in pts.items():
        w = window(rows[sit], t0, t1)
        mm = metrics(p, neck_ma, gun_axes)
        name = a3_name(cls, sit, strafe) if sit in MOVES else None
        am = metrics(a3_points(name, cat), neck_a3) if name else {}
        last = w[-1]
        row = {'a3': name, 'frames': len(w),
               'state': {k: last.get(k) for k in ('posture', 'level', 'side', 'lean', 'pose', 'ads', 'lie', 'upper',
                                                    'lower', 'mirror', 'leftShoulder', 'shoulder', 'eye', 'walkDir')},
               'speed': None if 'velocity' not in p else [float(x) for x in p['velocity']], 'metrics': {}}
        for k, s in mm.items():
            ma_mean, ma_ptp = stat(s, k in ANGULAR)
            a3 = stat(am[k], k in ANGULAR) if k in am else (None, None)
            row['metrics'][k] = [ma_mean, ma_ptp, a3[0], a3[1]]
        out[sit] = row
    out['_mirror'] = {}
    for left, right in MIRROR_OF.items():
        if left in pts and right in pts:
            pm = mirror_points(pts[right])
            out['_mirror'][left] = {n: float(np.linalg.norm(pts[left][n].mean(0) - pm[n].mean(0)))
                                    for n in ('pelvis', 'neck', 'crown', 'elbow_r', 'elbow_l', 'hand_r', 'hand_l',
                                              'knee_r', 'knee_l', 'ankle_r', 'ankle_l')}
    out['_seq'] = {n: sequence(names, rows[n], marks, steps) for n, steps in info['seq'].items() if n in rows}
    return out


# |MA - A3| mean past this => flagged
TOL = {'_h': 0.08, 'hand_': 0.2, 'foot_': 0.2, 'grip_gap': 0.03, 'socket': 0.02}
TOL_DEG = 12.0
# dynamics: flagged when one side moves > this and the other less than a third / more than triple
PTP_DEG = 6.0
PTP_LEN = 0.06


def tol_of(metric):
    for k, v in TOL.items():
        if k in metric:
            return v
    return TOL_DEG


def flags(report):
    """[(situation, metric, kind, ma, a3)] sorted by excess"""
    out = []
    for sit, row in report.items():
        if sit.startswith('_'):
            continue
        for k, (mm, mp, am, ap) in row['metrics'].items():
            tol = tol_of(k)
            if k.startswith(('grip_gap', 'socket')):
                if mm > tol:
                    out.append((mm / tol, sit, k, 'gap', mm, None))
                continue
            if am is None:
                continue
            d = abs(mm - am)
            if tol == TOL_DEG:
                d = abs((mm - am + 180) % 360 - 180)
            if d > tol:
                out.append((d / tol, sit, k, 'mean', mm, am))
            lim = PTP_DEG if tol == TOL_DEG else PTP_LEN
            if max(mp, ap) > lim and (mp > 3 * ap or ap > 3 * mp):
                out.append((max(mp, ap) / lim / 2, sit, k, 'ptp', mp, ap))
    return sorted(out, reverse=True)


def text(report, top=60):
    meta = report['_meta']
    lines = [f"# {meta['cls']} ({meta['gun']}): strafe + = {meta['strafe_P']}, refused {meta['refused']}, "
             f"not drawn {meta['missing']}"]
    for sit, row in report.items():
        if sit.startswith('_'):
            continue
        st = row['state']
        lines.append(f"\n## {sit} <- {row['a3']} | {st['posture']} L{st['level']} side {st['side']} pose {st['pose']} "
                     f"upper {st['upper']} lower {st['lower']} mirror {st['mirror']} eye {st['eye']:.2f} "
                     f"v {None if row['speed'] is None else [round(x, 2) for x in row['speed']]}")
        lines.append(f"{'metric':<14}{'MA':>8}{'MA ptp':>8}{'A3':>8}{'A3 ptp':>8}")
        for k, (mm, mp, am, ap) in row['metrics'].items():
            f = lambda v: '-' if v is None else f'{v:.2f}'
            lines.append(f'{k:<14}{f(mm):>8}{f(mp):>8}{f(am):>8}{f(ap):>8}')
    lines.append('\n# mirror: left-shoulder situation vs reflected right twin, m')
    for k, v in report['_mirror'].items():
        lines.append(f'{k}: ' + ', '.join(f'{n} {x:.3f}' for n, x in v.items()))
    lines.append('\n# sequences')
    for k, steps in report['_seq'].items():
        for s in steps:
            lines.append(f'{k}: {json.dumps(s)}')
    lines.append(f'\n# flags (top {top})')
    for x, sit, k, kind, mm, am in flags(report)[:top]:
        lines.append(f"{sit:<14}{k:<14}{kind:<5} MA {mm:8.2f}  A3 {'-' if am is None else f'{am:8.2f}'}  x{x:.1f}")
    return '\n'.join(lines)


def command(folder, classes=('rifle', 'pistol', 'unarmed'), out=None):
    folder = Path(folder)
    out = Path(out) if out else folder
    for cls in classes:
        if not (folder / f'skeleton-{cls}.jsonl').exists():
            continue
        r = compare(cls, folder)
        (out / f'skeleton-{cls}.report.json').write_text(json.dumps(r, indent=1))
        (out / f'skeleton-{cls}.report.txt').write_text(text(r) + '\n')
        print(out / f'skeleton-{cls}.report.txt')
    return 0
