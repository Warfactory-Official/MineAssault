"""Strafe camera curves from the Arma 3 `camera` root bone (`tools/a3_dump`, schema `tools/a3/README.md`) of the rifle
run moves Dl / Dr / Db -> `assets/mineassault/view/strafe_camera.json`, played by `view/StrafeCamera.java`.

Per direction: `N` knots over one gait cycle (`a3_pose.gait_cycles`, closed); `x` right m, `y` up m (camera - standing
idle camera, mean kept: the stance dip), `roll` deg clockwise, `pitch` deg up (rotation about the forward / right axis,
Blender frame of `a3_pose`; rotation means removed: the look is the player's). Deterministic.
Raw bone = A3 camera before its head stabilisation: roll / pitch +-4 deg per stride, harmonics 3-5 up to 0.7 deg
(read as jitter, user 2026-11-26) => harmonics <= `HARMONICS`, rotation x `ROT_SCALE`.
"""
from __future__ import annotations

import json
import math

import numpy as np

from malib import a3_pose as a
from malib.rig import ROOT

OUT = ROOT / 'src/main/resources/assets/mineassault/view/strafe_camera.json'
N = 20
MOVES = {'left': 'AmovPercMrunSlowWrflDl', 'right': 'AmovPercMrunSlowWrflDr', 'back': 'AmovPercMrunSlowWrflDb'}
IDLE = 'AmovPercMstpSlowWrflDnon'
FWD = np.array([0, -1.0, 0])
RIGHT = np.array([-1.0, 0, 0])
HARMONICS = 2
ROT_SCALE = 0.25


def smooth(v, scale=1.0):
    """closed knots low-passed to `HARMONICS`, mean kept, deviation x `scale`"""
    f = np.fft.rfft(np.asarray(v, float))
    f[HARMONICS + 1:] = 0
    f[1:] *= scale
    return np.fft.irfft(f, len(v)).tolist()


def rotvec(q):
    """xyzw quaternion -> rotation vector (rad)"""
    q = q / np.linalg.norm(q)
    if q[3] < 0:
        q = -q
    ang = 2 * math.atan2(np.linalg.norm(q[:3]), q[3])
    n = np.linalg.norm(q[:3])
    return np.zeros(3) if n < 1e-12 else q[:3] / n * ang


def camera(mv: a.Move):
    """camera (pos Arma m, rot xyzw) at tick phases of one cycle"""
    cyc = a.gait_cycles(mv)
    ph = [j / (N * cyc) for j in range(N + 1)]
    rot, pos = a.sample(mv, ph, True)
    rot, pos = a.close_cycle(rot, pos)
    b = mv.bones.index('camera')
    return pos[:, b], rot[:, b]


def curves():
    idle = a.load(IDLE, 'rifle')
    ib = idle.bones.index('camera')
    p0, q0 = idle.pos[0, ib], idle.rot[0, ib]
    W0 = a.M @ a.sp.mat(np.r_[q0[3], q0[:3]]) @ a.M.T
    out = {}
    for name, move in MOVES.items():
        p, q = camera(a.load(move, 'rifle'))
        x, y, roll, pitch = [], [], [], []
        for pos, rot in zip(p, q):
            x.append(pos[0] - p0[0])
            y.append(pos[1] - p0[1])
            W = a.M @ a.sp.mat(np.r_[rot[3], rot[:3]]) @ a.M.T
            d = W @ W0.T
            qd = _quat(d)
            rv = rotvec(qd)
            roll.append(math.degrees(rv @ FWD))
            pitch.append(math.degrees(rv @ RIGHT))
        roll = smooth([v - float(np.mean(roll)) for v in roll], ROT_SCALE)
        pitch = smooth([v - float(np.mean(pitch)) for v in pitch], ROT_SCALE)
        x, y = smooth(x), smooth(y)
        out[name] = {'x': [round(v, 5) for v in x], 'y': [round(v, 5) for v in y],
                     'roll': [round(v, 4) for v in roll], 'pitch': [round(v, 4) for v in pitch]}
    return out


def _quat(R):
    """3x3 rotation -> xyzw"""
    t = np.trace(R)
    if t > 0:
        s = math.sqrt(t + 1) * 2
        return np.array([(R[2, 1] - R[1, 2]) / s, (R[0, 2] - R[2, 0]) / s, (R[1, 0] - R[0, 1]) / s, s / 4])
    i = int(np.argmax(np.diag(R)))
    j, k = (i + 1) % 3, (i + 2) % 3
    s = math.sqrt(R[i, i] - R[j, j] - R[k, k] + 1) * 2
    q = np.zeros(4)
    q[i] = s / 4
    q[j] = (R[j, i] + R[i, j]) / s
    q[k] = (R[k, i] + R[i, k]) / s
    q[3] = (R[k, j] - R[j, k]) / s
    return q


def write(path=OUT):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps({'knots': N, 'moves': curves()}, indent=1) + '\n')
    return path
