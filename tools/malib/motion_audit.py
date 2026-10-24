"""Motion audit: every gun of `content/client/ma_defaults_*` x its family actions, bound by the game's own code
(MotionTraceTest batch, 60 Hz) -> worst-first reports:
- elbow jumps: elbow step > JUMP m in one frame and > 4x the wrist's (IK side flip);
- retarget speed: hand speed (weapon-local, 33 ms windows) past the source's at the same clip time;
- step gaps: hand gap where a GunActions sequence switches steps (crossfaded over GunAnimator.FADE_S at runtime);
- corkscrew: max |forearm roll - arm turn| (ForearmTwist);
- swing: forearm vs authored hand +Y, per frame; elbow height: elbow - shoulder y;
- tucked: frames whose elbow bends > TUCK m off the shoulder -> wrist line, > TUCK_DEG inward of straight down about it
  (across the chest).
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

FPS = 60.0
JUMP = 0.05
TUCK, TUCK_DEG = 0.05, 45
# GunActions.magazineSteps / GunAnimator.load step pairs; reload* -> charge only without reloadEmpty
SEQUENCES = [('loadStart', 'charge'), ('loadStart', 'loadLoop'), ('loadLoop', 'loadLoop'), ('loadLoop', 'loadEnd'),
             ('loadStart', 'loadEnd'), ('reloadEmpty', 'beltFeed'), ('reloadTactical', 'beltFeed'),
             ('loadStart', 'beltFeed'), ('reloadTactical', 'charge')]


def guns(root: Path, only=None):
    for pack in sorted((root / 'content/client').glob('ma_defaults_*')):
        for f in sorted(pack.glob('mineassault/*/guns/*.json')):
            d = json.loads(f.read_text())
            if 'animationFamily' in d and 'model' in d and (not only or any(o in str(f) for o in only)):
                yield f'{f.parts[-3]}:{f.stem}', Path(assetcheck.resolve(pack, d['model'])), d


def build(root: Path, out: Path, only=None) -> Path:
    batch, meta = [], []
    for gun, model, d in guns(root, only):
        for action in sorted(preview.motions(model, d)):
            trace = out / f"{gun.replace(':', '__')}__{action}.json"
            request = json.loads(preview.request(root, model, action, 0.0, FPS, trace, out).read_text())
            batch.append(request)
            meta.append({'gun': gun, 'action': action, 'out': str(trace), 'motion': request['motion'],
                         'mpu': request['target']['metresPerUnit']})
    (out / 'meta.json').write_text(json.dumps(meta))
    path = out / 'batch.request.json'
    path.write_text(json.dumps({'batch': batch}))
    return path


def run(root: Path, request: Path):
    """Traces the batch could not place (e.g. a gun without `cheek`) are printed and skipped."""
    done = subprocess.run([str(root / 'gradlew'), 'test', '--tests', '*MotionTraceTest', '--offline', '-q',
                           f'-PmotionTrace={request}'], cwd=root, env=assetcheck.java_env(), capture_output=True)
    if done.returncode:
        result = root / 'build/test-results/test/TEST-com.wf.mineassault.client.view.MotionTraceTest.xml'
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
            out.update({f'{side}_retarget': (0.0, 0.0), f'{side}_jumps': [], f'{side}_cork': 0.0,
                        f'{side}_cork_t': 0.0, f'{side}_swing': [], f'{side}_drop': [], f'{side}_tuck': (0.0, 0.0)})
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
    view = [matrix(f['view']) for f in (frames[0], frames[-1])]
    out['ends'] = [[(v @ hand(f, s))[:3].tolist() for s in ('right', 'left')]
                   for v, f in zip(view, (frames[0], frames[-1]))]
    return out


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
    cork = sorted(r[f'{s}_cork'] for r in rows for s in ('right', 'left'))
    print(f'corkscrew deg: p50 {cork[len(cork) // 2]:.0f} p90 {cork[int(len(cork) * 0.9)]:.0f} max {cork[-1]:.0f}')
    for s in ('right', 'left'):
        swing = np.concatenate([r[f'{s}_swing'] for r in rows] or [[0.0]])
        drop = np.concatenate([r[f'{s}_drop'] for r in rows] or [[0.0]])
        print(f'{s} swing deg: p50 {np.percentile(swing, 50):.0f} p90 {np.percentile(swing, 90):.0f}; '
              f'elbow - shoulder y m: p10 {np.percentile(drop, 10):.2f} p50 {np.percentile(drop, 50):.2f}')


def command(root: Path, out: Path, only, top: int, reuse: bool):
    out.mkdir(parents=True, exist_ok=True)
    if not reuse:
        run(root, build(root, out, only))
    rows = [analyse(m) for m in json.loads((out / 'meta.json').read_text()) if os.path.exists(m['out'])]
    report(rows, top)
