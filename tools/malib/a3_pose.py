"""Built-in third-person gun / grenade pose sets + AHF transitions / ladder from Arma 3 RTM moves (`tools/a3_dump`,
schema `tools/a3/README.md`) retargeted onto the AHF jointed body. `clip_json` channels as `pose_core` (PA `body` = hip,
torso = pelvis + chest twist, `*_bend` swings).

Retarget (A3 `pos` ignored except pelvis: not rigid pivots):
- FK over rest pivots; Blender `Wb = M W M^T`, `M`: Arma (x, y, z) -> (-x, -z, y) (reflection).
- MC bone rotation = A3 source bone `Wb Q`; `Q` = minimal turn MC rest axis -> A3 rest segment; MC lengths kept.
- Frame = A3 model frame, +Z = look / travel reference. Heading by mean pelvis yaw FORBIDDEN: stance blade (33 deg) and
  strafe pelvis turn (-41 / +52 deg) lost.
- Looped travel moves: one gait cycle only (`gait_cycles`; A3 run / walk loops hold 2-4, MC plays one loop per stride);
  `stride_rate` fixed (`RATE`, `RATE_SLOW`).
- Hip height = max(feet at A3 ankle height - `ANKLE`, `FLOOR_POINTS` >= 0); pelvis xy = A3 - clip mean.
- Gun sets = body only. Gun + both arms: runtime (`ThirdPersonArmAdapter` seat + IK); clip arms unused by gun sets.
  A3 `weapon` bone FORBIDDEN as barrel: no constant axis fits (residual <= 43 deg over the aimed static moves, engine
  aims at runtime); whole-body yaw by it lay prone bodies 68 deg off the look.
- Heads level on the look (`face_head`); runtime adds look pitch + cheek weld.
- Fire = base pose + chest pitch (`KICK`); A3 has no fire move.
- Loop sources closing > 0.5 deg (pistol Ppne Mrun 14 deg): gap spread linearly (`Move.close`).

Source map; move = `Amov<P stance>M<motion><S level>W<weapon><D dir>`, W rfl / pst / lnr / non, Slow lowered, Sras
raised, Perc stand, Pknl crouch, Ppne prone; first existing of Sras / Slow x motion fallbacks (`gun_sources`).
| clip | A3 |
|---|---|
| hold_upper, aim_upper, hold_lower | Perc Mstp Sras Dnon |
| walk(_dir)_upper, aim_walk(_dir)_upper (sway x `AIM_SWAY`), walk(_dir)_lower | Perc Mrun Sras Df / Db / Dl / Dr |
| run_upper, run_lower | Perc Meva Slow Df |
| crouch_upper, crouch_aim_upper, crouch_lower | Pknl Mstp Sras Dnon |
| crouch_walk(_dir)_upper, crouch_walk(_dir)_lower | Pknl Mwlk Sras D* |
| lie, lie_aim | Ppne Mstp Sras Dnon |
| lie_move(_dir) | Ppne Mrun Slow D* |
| sit (PRONE level 1) | `AadjPpne Mstp Sras Dup`; unarmed `AmovPsit .. _ground` |
| sit_move(_dir) | `AadjPpne Mwlk Sras Dup_f / b / l / r`; unarmed: rifle body, arms of its `sit` on the chest |
| lie_to_sit, sit_to_lie | `<lie>_<sit>`, `<sit>_<lie>`; hip travel between the ends off |
| normal_fire / aim_fire (+ crouch_, lie_) | base + kick |
| grenade hold / walk / run / crouch / lowers | unarmed Snon Wnon, same motions |
| grenade aim_upper, crouch_aim_upper | `GestureThrowGrenadeUna` frame, right hand furthest back |
| grenade (crouch_)(normal, aim)_fire_upper | `GestureThrowGrenadeUna`, last ticks eased into hold / crouch idle |
| AHF transitions (6) | unarmed `AmovP<a>MstpSnonWnonDnon_AmovP<b>MstpSnonWnonDnon` |
| AHF ladder `climb` | `LadderCivilUpLoop` |
Mirror: every `*_upper` + `_mirror` = the pose reflected across x = 0 (`mirror_frame`), played with the gun on the left
shoulder (AHF `GunPoses.MIRROR`, `StanceState.shoulder`); launcher none.
Kept / hand-made (no A3 source): grenade `reload_upper` (pin pull: fists to the chest, `pin_pull`), `grenade_lying.json`,
`ride_lower` / `empty` (TACZ), AHF `downed.json` + `stand_to_downed` / `downed_to_stand` (DOWNED = upright kneel,
1.05 m; A3 injured moves lie flat), `minigun.json` (TACZ).
"""
from __future__ import annotations

import gzip
import json
import math
import re
from functools import lru_cache
from pathlib import Path

import numpy as np

from malib import pose_core as sp
from malib.pose_blade import blade
from malib.rig import ROOT

DUMP = ROOT / 'tools/a3_dump'
TICK = sp.TICK
M = np.array([[-1.0, 0, 0], [0, 0, -1], [0, 1, 0]])
# A3 flat-foot ankle height
ANKLE = 0.1176
S_H = 1.1

BODY = ['pelvis', 'spine', 'spine1', 'spine2', 'spine3', 'neck', 'neck1', 'head', 'leftshoulder', 'leftarm',
        'leftarmroll', 'leftforearm', 'leftforearmroll', 'lefthand', 'rightshoulder', 'rightarm', 'rightarmroll',
        'rightforearm', 'rightforearmroll', 'righthand', 'leftupleg', 'leftuplegroll', 'leftleg', 'leftlegroll',
        'leftfoot', 'lefttoebase', 'rightupleg', 'rightuplegroll', 'rightleg', 'rightlegroll', 'rightfoot',
        'righttoebase']
IDX = {n: i for i, n in enumerate(BODY)}


@lru_cache(None)
def skeleton():
    s = json.loads((DUMP / 'skeleton.json').read_text())
    par = [IDX[s['parents'][n]] if s['parents'][n] else -1 for n in BODY]
    piv = np.array([s['pivots'][n] for n in BODY])
    rel = np.array([piv[i] - (piv[par[i]] if par[i] >= 0 else 0) for i in range(len(BODY))])
    return par, piv, rel


class Move:
    """A3 clip, per frame local quaternions (xyzw) + pelvis position, phase `times`."""

    def __init__(self, path: Path):
        d = json.loads(gzip.decompress(path.read_bytes()))
        self.name = d['name']
        self.speed = d['speed']
        self.looped = d.get('looped') == '1'
        assert d['bones'][:len(BODY)] == BODY
        nb = len(d['bones'])
        self.times = np.array(d['times'], float)
        self.rot = np.array(d['rot'], float).reshape(len(self.times), nb, 4)
        self.pos = np.array(d['pos'], float).reshape(len(self.times), nb, 3)
        self.bones = d['bones']

    def close(self, tol_deg=0.5):
        """last frame != first (A3 loops closing at up to 14 deg): the gap spread linearly over the clip"""
        d = np.abs(np.sum(self.rot[0, :len(BODY)] * self.rot[-1, :len(BODY)], axis=-1))
        if self.times[-1] < 1 - 1e-6 or np.degrees(2 * np.arccos(np.clip(d, 0, 1))).max() <= tol_deg:
            return self
        r0, rn = self.rot[0], self.rot[-1]
        conj = rn * np.array([-1, -1, -1, 1])
        delta = quat_mul(conj, r0)
        ident = np.zeros_like(delta)
        ident[..., 3] = 1
        for i, t in enumerate(self.times):
            self.rot[i] = quat_mul(self.rot[i], slerp(ident, delta, t))
            self.pos[i] = self.pos[i] + (self.pos[0] - self.pos[-1]) * t
        return self

    @property
    def seconds(self):
        return 1.0 / self.speed if self.speed else 0.0


def load(name: str, cat: str | None = None) -> Move:
    cats = [cat] if cat else ['rifle', 'pistol', 'launcher', 'unarmed', 'ladder', '../gestures']
    for c in cats:
        for base in (DUMP / 'moves' / c, DUMP / c):
            p = base / f'{name}.json.gz'
            if p.exists():
                return Move(p)
    raise FileNotFoundError(name)


def quat_mul(a, b):
    """Hamilton a * b (xyzw), broadcast over leading axes"""
    ax, ay, az, aw = np.moveaxis(a, -1, 0)
    bx, by, bz, bw = np.moveaxis(b, -1, 0)
    return np.stack([aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx,
                     aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz], axis=-1)


def slerp(a, b, f):
    d = np.sum(a * b, axis=-1, keepdims=True)
    b = np.where(d < 0, -b, b)
    d = np.abs(d)
    out = a * (1 - f) + b * f
    theta = np.arccos(np.clip(d, -1, 1))
    s = np.sin(theta)
    ok = s > 1e-6
    wa = np.where(ok, np.sin((1 - f) * theta) / np.where(ok, s, 1), 1 - f)
    wb = np.where(ok, np.sin(f * theta) / np.where(ok, s, 1), f)
    out = a * wa + b * wb
    return out / np.linalg.norm(out, axis=-1, keepdims=True)


def sample(mv: Move, phases, loop):
    """local rotations (n, nb, 4) + positions (n, nb, 3) at `phases` in [0, 1] of the clip."""
    t, r, p = mv.times, mv.rot, mv.pos
    if loop and t[-1] < 1 - 1e-6:
        t = np.r_[t, 1.0]
        r = np.concatenate([r, r[:1]])
        p = np.concatenate([p, p[:1]])
    rr, pp = [], []
    for ph in phases:
        ph = min(max(ph, t[0]), t[-1])
        i = int(np.clip(np.searchsorted(t, ph, side='right') - 1, 0, len(t) - 2)) if len(t) > 1 else 0
        if len(t) == 1:
            rr.append(r[0])
            pp.append(p[0])
            continue
        f = (ph - t[i]) / (t[i + 1] - t[i]) if t[i + 1] > t[i] else 0.0
        rr.append(slerp(r[i], r[i + 1], f))
        pp.append(p[i] * (1 - f) + p[i + 1] * f)
    return np.array(rr), np.array(pp)


LEG_BONES = [IDX[n] for n in ('leftupleg', 'leftleg', 'leftfoot', 'rightupleg', 'rightleg', 'rightfoot')]
# gait cycle: leg poses repeat within this many degrees
CYCLE_TOL = 15.0
# irregular A3 loops: cycles by hand (leg residual 19.6 deg at 5)
CYCLES = {'AmovPercMwlkSlowWrflDr': 5}
CYCLE_MIN_S = 0.45


def gait_cycles(mv: Move) -> int:
    """whole identical gait cycles in a looped travel move (A3 run / walk loops hold 2-4); the loop plays once per MC
    stride, so only one cycle may be kept or the legs run 2-4x fast"""
    if len(mv.times) < 2 or not mv.seconds:
        return 1
    if mv.name in CYCLES:
        return CYCLES[mv.name]
    for k in (4, 3, 2):
        if mv.seconds / k < CYCLE_MIN_S:
            continue
        r, _ = sample(mv, [j / k for j in range(k)], True)
        d = np.abs(np.sum(r[0][LEG_BONES] * r[1:, LEG_BONES], axis=-1))
        if np.degrees(2 * np.arccos(np.clip(d, 0, 1))).max() <= CYCLE_TOL:
            return k
    return 1


def close_cycle(rot, pos):
    """frames 0..n of one cycle -> n frames closing on frame 0: the end gap spread linearly"""
    n = len(rot) - 1
    delta = quat_mul(rot[n] * np.array([-1, -1, -1, 1]), rot[0])
    ident = np.zeros_like(delta)
    ident[..., 3] = 1
    out = np.array([quat_mul(rot[i], slerp(ident, delta, i / n)) for i in range(n)])
    return out, np.array([pos[i] + (pos[0] - pos[n]) * i / n for i in range(n)])


def fk(rot, pos):
    """rotation-only FK, Arma frame: W (nb, 3, 3), P (nb, 3); the pelvis position is absolute."""
    par, piv, rel = skeleton()
    n = len(BODY)
    W = np.zeros((n, 3, 3))
    P = np.zeros((n, 3))
    for i in range(n):
        R = sp.mat(np.r_[rot[i][3], rot[i][:3]])
        if par[i] < 0:
            W[i], P[i] = R, pos[i]
        else:
            W[i] = W[par[i]] @ R
            P[i] = P[par[i]] + W[par[i]] @ rel[i]
    return W, P


def to_blender(W, P):
    return np.einsum('ij,njk,lk->nil', M, W, M), P @ M.T


# --- MC rest geometry (Blender m, unscaled)
HIP = sp.HIP
WAIST = sp.CHEST_ROOT
NECK = sp.REST_HEAD
SIDE = {'right': -1.0, 'left': 1.0}
LEG_HIP = {s: np.array([k * 1.9 / 16, 0.1 / 16, 0.75]) for s, k in SIDE.items()}
KNEE = {s: np.array([k * 1.9 / 16, 0.1 / 16, 0.375]) for s, k in SIDE.items()}
ANK = {s: np.array([k * 1.9 / 16, 0.1 / 16, 0.0]) for s, k in SIDE.items()}
DOWN = np.array([0, 0, -1.0])
UP = np.array([0, 0, 1.0])


def turn(u, v):
    return sp.turn_onto(u, v)


def hom(r, t=(0, 0, 0)):
    m = np.eye(4)
    m[:3, :3] = r
    m[:3, 3] = t
    return m


def about(p, r):
    return sp.tr(p) @ hom(r) @ sp.tr(-np.asarray(p))


# A3 source bone, A3 child (rest segment), MC rest axis
SOURCES = {
    'body': ('pelvis', 'spine1', UP), 'chest': ('spine3', 'neck', UP), 'head': ('head', None, UP),
    'right_arm': ('rightarmroll', 'rightforearm', DOWN), 'right_forearm': ('rightforearmroll', 'righthand', DOWN),
    'left_arm': ('leftarmroll', 'leftforearm', DOWN), 'left_forearm': ('leftforearmroll', 'lefthand', DOWN),
    'right_leg': ('rightuplegroll', 'rightleg', DOWN), 'right_shin': ('rightlegroll', 'rightfoot', DOWN),
    'left_leg': ('leftuplegroll', 'leftleg', DOWN), 'left_shin': ('leftlegroll', 'leftfoot', DOWN),
}


@lru_cache(None)
def rest_fix():
    """Q per MC bone: MC rest axis -> A3 rest segment (Blender)."""
    par, piv, rel = skeleton()
    out = {}
    for bone, (src, child, axis) in SOURCES.items():
        if child is None:
            out[bone] = np.eye(3)
            continue
        d = M @ (piv[IDX[child]] - piv[IDX[src]])
        out[bone] = turn(axis, d)
    return out


Z = np.array([0, 0, 1.0])
FWD = np.array([0, -1.0, 0])
K_Z = 0.85
SHOULDER = {s: sp.ARM_POINTS[s][0] for s in SIDE}
WRIST = {s: sp.ARM_POINTS[s][2] for s in SIDE}


def chain(R, xy):
    """MC rest-to-posed matrices from per-bone world rotations `R`, pelvis at (xy, 0)."""
    G = {'body': sp.tr((xy[0], xy[1], 0)) @ about(HIP, R['body'])}

    def hang(parent, joint, rot):
        return sp.tr((G[parent] @ np.r_[joint, 1])[:3]) @ hom(rot) @ sp.tr(-joint)

    G['chest'] = hang('body', WAIST, R['chest'])
    G['head'] = hang('chest', NECK, R['head'])
    for s in SIDE:
        G[s + '_arm'] = hang('chest', SHOULDER[s], R[s + '_arm'])
        G[s + '_forearm'] = hang(s + '_arm', sp.ARM_POINTS[s][1], R[s + '_forearm'])
        G[s + '_leg'] = hang('body', LEG_HIP[s], R[s + '_leg'])
        G[s + '_shin'] = hang(s + '_leg', KNEE[s], R[s + '_shin'])
    return G


def lowest(G):
    """lowest model-cube corner (FLOOR_POINTS) in the world, Blender z"""
    return min((G[b] @ sp.F @ np.r_[p, 1])[2] for b, p in sp.FLOOR_POINTS)


def lift(G, h):
    t = sp.tr((0, 0, h))
    return {k: t @ v for k, v in G.items()}


class Source:
    """One A3 move sampled at 20 ticks/s, FK'd to Blender; model +Z (look / travel reference) = Blender -Y."""

    def __init__(self, mv: Move, loop: bool, travel=False, ticks=None, gait=False):
        self.mv, self.loop = mv, loop
        cyc = gait_cycles(mv) if gait and loop else 1
        if loop and len(mv.times) > 1 and cyc == 1:
            mv.close()
        secs = mv.seconds
        n = ticks or (max(1, round(secs * TICK / cyc)) if secs and len(mv.times) > 1 else 1)
        self.n = n
        if cyc > 1:
            rot, pos = sample(mv, [k / (n * cyc) for k in range(n + 1)], True)
            rot, pos = close_cycle(rot, pos)
        else:
            phases = [k / n for k in range(n if loop else n + 1)]
            rot, pos = sample(mv, phases, loop)
        Wb, Pb = zip(*(to_blender(*fk(r, p)) for r, p in zip(rot, pos)))
        self.Wb, self.Pb = np.array(Wb), np.array(Pb)
        p = self.Pb[:, IDX['pelvis'], :2]
        self.xy = p - (p[0] if travel else p.mean(0))
        self.floor = np.array([[max(0.0, self.Pb[k, IDX[s + 'foot'], 2] - ANKLE) * K_Z for s in ('right', 'left')]
                               for k in range(len(self.Pb))])

    def pose(self, k, spine=1.0):
        """(MC G dict with the hip on the ground plane) of tick k; `spine`: share of the chest's turn off the pelvis"""
        q = rest_fix()
        Wb = self.Wb[k]
        R = {b: Wb[IDX[SOURCES[b][0]]] @ q[b] for b in SOURCES}
        rel = sp.quat(R['body'].T @ R['chest'])
        n = np.linalg.norm(rel[1:])
        if spine != 1.0 and n > 1e-9:
            R['chest'] = R['body'] @ sp.axis_angle(rel[1:], spine * 2 * math.atan2(n, rel[0]))
        return chain(R, S_H * self.xy[k])

    def grounded(self, k, G, lying):
        """G lifted: stance foot on its A3 height, torso / shin / head cubes above the floor"""
        h = -lowest(G)
        if not lying:
            for j, s in enumerate(('right', 'left')):
                h = max(h, self.floor[k][j] - (G[s + '_shin'] @ np.r_[ANK[s], 1])[2])
        return lift(G, h)


# upright: chest turn off the pelvis kept. A3 spine curves over 4 bones (pelvis 4 deg, chest 42 deg); one waist hinge at
# the full angle reads hunched (user 2026-12-05)
SPINE = 0.5


# MC leg = thigh + shin, no foot: the shin end is the sole => A3 shin tilt (knee ahead of a flat foot) draws a planted
# foot on its toe edge (user 2026-12-05: "walking on toes, the legs do not properly settle down"). Hip 5 cm under
# full leg length = 42 deg knee, 21 deg sole => planted foot (A3 foot height < PLANT_H, shin tilt < PLANT_TILT): hip
# raised to STRAIGHT of the leg, ankle on the floor, leg re-solved (`settle`).
LEG_L = 0.375
PLANT_H = 0.05
PLANT_TILT = (50.0, 70.0)
STRAIGHT = 0.99
REACH = 2 * LEG_L * STRAIGHT
# idle (single-frame) clips: planted foot at most this far from under its hip, m (A3 combat stance 0.15 - 0.2:
# rear shin 30 deg)
STANCE = 0.1


def leg_points(G, s):
    return ((G[s + '_leg'] @ np.r_[LEG_HIP[s], 1])[:3], (G[s + '_shin'] @ np.r_[KNEE[s], 1])[:3],
            (G[s + '_shin'] @ np.r_[ANK[s], 1])[:3])


def set_leg(G, s, hip, knee, ank):
    """thigh / shin of side `s` onto the segments hip -> knee -> ankle, twist kept (minimal turn)"""
    for bone, a, b, joint in ((s + '_leg', hip, knee, LEG_HIP[s]), (s + '_shin', knee, ank, KNEE[s])):
        r = G[bone][:3, :3]
        G[bone] = sp.tr(a) @ hom(turn(r @ DOWN, (b - a) / np.linalg.norm(b - a)) @ r) @ sp.tr(-joint)


def solve_leg(hip, target, pole):
    """(knee, ankle): ankle at `target` (pulled inside reach), knee on the side of `pole`"""
    v = target - hip
    n = np.linalg.norm(v)
    reach = 2 * LEG_L * 0.999
    if n > reach:
        v, n = v * reach / n, reach
    p = pole - hip
    p = p - (p @ v) / (n * n) * v
    if np.linalg.norm(p) < 1e-6:
        p = FWD - (FWD @ v) / (n * n) * v
    return hip + v / 2 + math.sqrt(LEG_L ** 2 - (n / 2) ** 2) * p / np.linalg.norm(p), hip + v


def plant(src: Source, k, G):
    """plant weight of the right, left foot of grounded `G`"""
    out = []
    for j, s in enumerate(('right', 'left')):
        _, knee, ank = leg_points(G, s)
        tilt = math.degrees(math.acos(np.clip((knee - ank)[2] / np.linalg.norm(knee - ank), -1, 1)))
        out.append(sp.smooth(1 - np.clip(src.floor[k][j] / PLANT_H, 0, 1))
                   * sp.smooth(np.clip((PLANT_TILT[1] - tilt) / (PLANT_TILT[1] - PLANT_TILT[0]), 0, 1)))
    return out


def settle(G, weights, idle):
    """grounded `G`: hip raised until a planted leg reaches STRAIGHT of its length, planted ankles on the
    floor; the other planted foot slid toward the hip into that reach (wide A3 stance: rear knee 60 deg)"""
    legs = {}
    dh = 0.0
    for s, w in zip(('right', 'left'), weights):
        hip, knee, ank = leg_points(G, s)
        flat = np.linalg.norm((hip - ank)[:2])
        if idle:
            flat = min(flat, STANCE)
        legs[s] = (w, hip, knee, ank)
        dh = max(dh, w * (math.sqrt(max(REACH ** 2 - flat * flat, 0.0)) - hip[2]))
    G = lift(G, dh)
    up = np.array([0, 0, dh])
    for s, (w, hip, knee, ank) in legs.items():
        if w < 1e-3:
            continue
        hip = hip + up
        at = np.array([ank[0], ank[1], 0.0])
        off = (at - hip)[:2]
        far = math.sqrt(max(REACH ** 2 - hip[2] ** 2, 0.0))
        if idle:
            far = min(far, STANCE)
        if np.linalg.norm(off) > far:
            at[:2] = hip[:2] + off * far / np.linalg.norm(off)
        set_leg(G, s, hip, *solve_leg(hip, ank + up + (at - ank - up) * w, knee + up))
    # tilted sole's corner under the floor: whole body up (ankle up instead = 2 cm shorter leg = 16 deg more knee)
    return lift(G, max(0.0, -lowest(G)))


def build_frames(src: Source, lying=False, ground=True, flat=False):
    """per-tick pose dicts; `ground` False: hip bob only (ladder); `flat`: `settle`"""
    bob = src.Pb[:, IDX['pelvis'], 2] - src.Pb[:, IDX['pelvis'], 2].mean()
    spine = 1.0 if lying else SPINE
    if flat:
        gs = [src.grounded(k, src.pose(k, spine), False) for k in range(len(src.Pb))]
        w = np.array([plant(src, k, g) for k, g in enumerate(gs)])
        if len(gs) > 2 and src.loop:
            # landing / lift-off over 3 ticks
            w = (np.roll(w, 1, 0) + 2 * w + np.roll(w, -1, 0)) / 4
        return [settle(g, wk, len(gs) == 1) for g, wk in zip(gs, w)]
    return [src.grounded(k, src.pose(k, spine), lying) if ground else lift(src.pose(k, spine), K_Z * bob[k])
            for k in range(len(src.Pb))]


# chest pitch back per tick of a shot, deg (muzzle climb: the runtime seat keeps the barrel on the look)
KICK = {'rifle': [0, 1.5, 0.9, 0.5, 0.25, 0.1, 0], 'pistol': [0, 1.0, 0.6, 0.3, 0.15, 0.05, 0],
        'rpg': [0, 0.9, 1.5, 1.35, 0.9, 0.55, 0.3, 0.1, 0]}
UPPER_KEYS = ('chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm')


def shoulder_mid(G):
    return sum((G['chest'] @ np.r_[SHOULDER[s], 1])[:3] for s in SIDE) / 2


def kicked(base, deg):
    """`base` frame, chest group pitched back `deg` about the waist"""
    g = {k: v.copy() for k, v in base.items()}
    waist = (g['body'] @ np.r_[WAIST, 1])[:3]
    top = about(waist, sp.axis_angle(g['chest'][:3, :3] @ np.array([1.0, 0, 0]), math.radians(deg)))
    for k in UPPER_KEYS:
        g[k] = top @ g[k]
    return g


FIRE_BASE = {'normal_fire_upper': 'hold_upper', 'aim_fire_upper': 'aim_upper',
             'crouch_normal_fire_upper': 'crouch_upper', 'crouch_aim_fire_upper': 'crouch_aim_upper',
             'lie_normal_fire': 'lie', 'lie_aim_fire': 'lie_aim'}
LOWER_DIRS = {'': 'Df', '_back': 'Db', '_left': 'Dl', '_right': 'Dr'}


def move_name(stance, motion, level, tok, d='Dnon'):
    return f'Amov{stance}M{motion}{level}W{tok}{d}'


def exists(name, cat):
    return (DUMP / 'moves' / cat / f'{name}.json.gz').exists()


def pick(cat, *names):
    for n in names:
        if exists(n, cat):
            return n
    raise FileNotFoundError(names)


def gun_sources(cat, tok):
    """clip name -> A3 move of one set; first existing of level Sras / Slow (unarmed: Snon) x the motion fallbacks"""
    raised, lowered = (('Snon',), ('Snon',)) if tok == 'non' else (('Sras', 'Slow'), ('Slow', 'Sras'))

    def mv(stance, motion, d='Dnon', levels=raised):
        motions = (motion,) + {'run': ('tac', 'wlk'), 'wlk': ('tac', 'run'), 'eva': ('spr', 'run')}.get(motion, ())
        return pick(cat, *(move_name(stance, m, lv, tok, d) for m in motions for lv in levels))

    stand, kneel, prone = mv('Perc', 'stp'), mv('Pknl', 'stp'), mv('Ppne', 'stp')
    out = {'hold_upper': stand, 'aim_upper': stand, 'hold_lower': stand,
           'crouch_upper': kneel, 'crouch_aim_upper': kneel, 'crouch_lower': kneel,
           'run_upper': mv('Perc', 'eva', 'Df', lowered), 'run_lower': mv('Perc', 'eva', 'Df', lowered),
           'lie': prone, 'lie_aim': prone}
    for sfx, d in LOWER_DIRS.items():
        out[f'walk{sfx}_upper'] = out[f'aim_walk{sfx}_upper'] = out[f'walk{sfx}_lower'] = mv('Perc', 'run', d)
        out[f'crouch_walk{sfx}_upper'] = out[f'crouch_walk{sfx}_lower'] = mv('Pknl', 'wlk', d)
        out[f'lie_move{sfx}'] = mv('Ppne', 'run', d, lowered)
    # launcher, unarmed: no A3 stance adjust, rifle body (unarmed: arms of its own sit, `gun_set`)
    t = tok if tok == 'pst' else 'rfl'
    for sfx, d in SIT_DIRS.items():
        out[f'sit_move{sfx}'] = f'AadjPpneMwlkSrasW{t}Dup_{d}'
    if tok == 'non':
        sit, lie = 'AmovPsitMstpSnonWnonDnon_ground', prone
    else:
        sit, lie = f'AadjPpneMstpSrasW{t}Dup', f'AmovPpneMstpSrasW{t}Dnon'
    out.update({'sit': sit, 'lie_to_sit': f'{lie}_{sit}', 'sit_to_lie': f'{sit}_{lie}'})
    return out


SIT_DIRS = {'': 'f', '_back': 'b', '_left': 'l', '_right': 'r'}
# PRONE level transitions, scrubbed by the eased level (AHF `GunPoses.level`)
LEVEL_TRANSITIONS = ('lie_to_sit', 'sit_to_lie')


def lying_name(name):
    return name.startswith(('lie', 'sit'))


# loops per vanilla limb cycle. Foot-plant-exact rates (A3 stride 1.5 m vs MC 4.3 m/s) = 1.6 - 2.5: reads sped up
# (user 2026-12-05) => cadence fixed, planted foot slides.
RATE = 1.0
RATE_SLOW = 0.72


def stride_rate(name):
    """None: crawl (AHF default)"""
    if lying_name(name):
        return None
    return RATE if name.split('_')[0] in ('walk', 'run', 'aim') and not re.search('back|left|right', name) else RATE_SLOW


# AHF built-in set of players without a consumer set (`GunPoses.UNARMED`, `fullOverride`): no fire, no mirror
UNARMED = 'unarmed'
GUN_SETS = {'rifle_default': ('rifle', 'rfl', 'rifle'), 'pistol_default': ('pistol', 'pst', 'pistol'),
            'rpg': ('rpg', 'lnr', 'launcher'), UNARMED: (None, 'non', 'unarmed')}
# share of the gait chest swing kept on the aimed walking uppers
AIM_SWAY = 0.5


def pack(frames, kind, once):
    return {'kind': kind, 'once': once, 'fps': TICK, 'frames': frames}


def face_head(frames):
    """head level on the look (A3 heads carry the sighting tilt; the runtime adds look + cheek weld), neck kept"""
    for G in frames:
        G['head'] = sp.tr((G['chest'] @ np.r_[NECK, 1])[:3] - NECK)


def damp_sway(frames, keep):
    """upper bones turned about the waist: chest rotation off its clip mean (quaternion average) scaled by `keep`"""
    qs = np.array([sp.quat(G['chest'][:3, :3]) for G in frames])
    qs *= np.sign(qs @ qs[0])[:, None]
    mean = sp.mat(qs.mean(0))
    for G in frames:
        q = sp.quat(G['chest'][:3, :3] @ mean.T)
        n = np.linalg.norm(q[1:])
        if n < 1e-9:
            continue
        ang = 2 * math.atan2(n, q[0])
        waist = (G['body'] @ np.r_[WAIST, 1])[:3]
        t = about(waist, sp.axis_angle(q[1:], -(1 - keep) * ang))
        for k in UPPER_KEYS:
            G[k] = t @ G[k]


def flat_name(name):
    """standing clips: `settle` (kneeling shins lie on the floor)"""
    return not lying_name(name) and not name.startswith('crouch')


def gait_name(name):
    return 'walk' in name or name.startswith(('run', 'lie_move', 'sit_move'))


def gun_set(set_name):
    """clip name -> clip dict (frames in Blender rest-to-posed) of a gun set. Body only: gun + both arms are placed at
    runtime (`ThirdPersonArmAdapter` seat + IK), clip arms unused by gun sets."""
    gun, tok, cat = GUN_SETS[set_name]
    src = gun_sources(cat, tok)
    cache = {}
    clips = {}

    def frames(name):
        move = src[name]
        lying = lying_name(name)
        if (move, lying, flat_name(name)) not in cache:
            mv = load(move, cat if exists(move, cat) else None)
            if name in LEVEL_TRANSITIONS:
                s = Source(mv, False)
                # hips of both ends on the posture's spot
                u = np.linspace(0, 1, len(s.xy))[:, None]
                s.xy = s.xy - (s.xy[0] + (s.xy[-1] - s.xy[0]) * u * u * (3 - 2 * u))
            else:
                # idle loops (sit: 12 s): AHF plays the rest frame
                s = Source(mv, True, ticks=None if gait_name(name) else 1, gait=gait_name(name))
            cache[(move, lying, flat_name(name))] = build_frames(s, lying, flat=flat_name(name))
        return [{k: v.copy() for k, v in g.items()} for g in cache[(move, lying, flat_name(name))]]

    for name in src:
        if gun is None and 'aim' in name:
            continue
        kind = 'lower' if name.endswith('_lower') else 'full' if lying_name(name) else 'upper'
        fr = frames(name)
        if gun is None and name.startswith('sit_move'):
            sit = frames('sit')[0]
            for g in fr:
                hang = g['chest'] @ np.linalg.inv(sit['chest'])
                for k in ('right_arm', 'right_forearm', 'left_arm', 'left_forearm'):
                    g[k] = hang @ sit[k]
        if kind != 'lower':
            if name.startswith('aim_walk'):
                damp_sway(fr, AIM_SWAY)
            face_head(fr)
        clips[name] = pack(fr, kind, name in LEVEL_TRANSITIONS)
    for name, base in FIRE_BASE.items() if gun else ():
        fr = clips[base]['frames']
        clips[name] = pack([kicked(fr[0], d) for d in KICK[gun]], clips[base]['kind'], True)
    for name in [n for n in clips if n.endswith('_upper')] if gun in ('rifle', 'pistol') else ():
        clips[name + MIRROR] = dict(clips[name], frames=[mirror_frame(g) for g in clips[name]['frames']])
    return clips


REST = {b: np.eye(4).tolist() for b in SOURCES}


MIRROR_SX = np.diag([-1.0, 1, 1, 1])
# `_mirror` uppers: gun on the left shoulder (`GunPoses.MIRROR`). Launcher none: right shoulder only (backblast,
# left-side optic)
MIRROR = '_mirror'


def mirror_frame(G):
    """pose `G` reflected across the sagittal plane (x = 0): left <-> right bones `S G S`"""
    S = MIRROR_SX
    return {('left_' + k[6:] if k.startswith('right_') else 'right_' + k[5:] if k.startswith('left_') else k): S @ m @ S
            for k, m in G.items()}


def gun_doc(set_name, clips):
    anims = {}
    if set_name != UNARMED:
        old = json.loads((sp.TACZ / f"{sp.SET_TACZ.get(set_name, set_name)}.json").read_text())['animations']
        anims = {k: old[k] for k in sp.KEEP if k in old}
    for name, clip in clips.items():
        lower = clip['kind'] == 'lower'
        anims[name] = sp.clip_json(clip, None, REST, False,
                                   sp.CROUCH_LIFT if lower and name.startswith('crouch') else 0.0)
        rate = stride_rate(name) if gait_name(name) and not clip['once'] else None
        if rate is not None:
            anims[name]['stride_rate'] = round(rate, 3)
    sp.canon_bends(anims)
    return {'format_version': '1.8.0', 'animations': anims}


GRENADE_SRC = {
    'hold_upper': ('Perc', 'stp', 'Dnon'), 'walk_upper': ('Perc', 'run', 'Df'), 'run_upper': ('Perc', 'eva', 'Df'),
    'crouch_upper': ('Pknl', 'stp', 'Dnon'), 'crouch_walk_upper': ('Pknl', 'wlk', 'Df'),
    'hold_lower': ('Perc', 'stp', 'Dnon'), 'run_lower': ('Perc', 'eva', 'Df'), 'crouch_lower': ('Pknl', 'stp', 'Dnon'),
}
for _sfx, _d in LOWER_DIRS.items():
    GRENADE_SRC[f'walk{_sfx}_lower'] = ('Perc', 'run', _d)
    GRENADE_SRC[f'crouch_walk{_sfx}_lower'] = ('Pknl', 'wlk', _d)
THROW = 'GestureThrowGrenadeUna'
GRENADE_ONCE = {'reload_upper': 'hold_upper', 'crouch_reload_upper': 'crouch_upper',
                'normal_fire_upper': 'hold_upper', 'aim_fire_upper': 'hold_upper',
                'crouch_normal_fire_upper': 'crouch_upper', 'crouch_aim_fire_upper': 'crouch_upper'}


def windup(src: Source):
    """tick of the throw with the right hand furthest back"""
    return int(np.argmax(src.Pb[:, IDX['righthand'], 1] - src.Pb[:, IDX['pelvis'], 1]))


# no A3 pin pull: both fists to the chest (chest frame from the shoulder midpoint, m; right = -x), left pulls out and back
PIN_FIST = {'right': np.array([-0.10, -0.28, -0.25]), 'left': np.array([0.02, -0.30, -0.27])}
PIN_PULL = np.array([0.14, -0.10, 0.0])
PIN_RIGHT = [(0, 0), (3, 1), (9, 1), (13, 0)]
PIN_LEFT = [(0, 0), (3, 1), (6, 1), (8, 2), (10, 2), (13, 0)]


def ease(keys, t):
    for (t0, v0), (t1, v1) in zip(keys, keys[1:]):
        if t0 <= t <= t1:
            u = (t - t0) / (t1 - t0)
            return v0 + (v1 - v0) * u * u * (3 - 2 * u)
    return keys[-1][1]


def pin_pull(base):
    """hold pose with both hands brought to the chest, left pulling away (pin) and back, 13 ticks"""
    r = base['chest'][:3, :3]
    out = []
    for t in range(14):
        G = {k: v.copy() for k, v in base.items()}
        sh = shoulder_mid(G)
        for side, keys in (('right', PIN_RIGHT), ('left', PIN_LEFT)):
            u = ease(keys, t)
            if u == 0:
                continue
            goal = sh + r @ PIN_FIST[side]
            if side == 'left' and u > 1:
                goal = goal + r @ (PIN_PULL * (u - 1))
            w = (G[side + '_forearm'] @ np.r_[WRIST[side], 1])[:3]
            sp.two_bone(G, side, w + (goal - w) * min(u, 1.0))
        out.append(G)
    return out


def grenade_set():
    clips = {}
    for name, (stance, motion, d) in GRENADE_SRC.items():
        s = Source(load(pick('unarmed', move_name(stance, motion, 'Snon', 'non', d))), True, gait=gait_name(name))
        kind = 'lower' if name.endswith('_lower') else 'upper'
        clips[name] = pack(build_frames(s, flat=flat_name(name)), kind, False)
    throw = Source(load(THROW), False)
    tf = build_frames(throw)
    cocked = [tf[windup(throw)]]
    clips['aim_upper'] = clips['crouch_aim_upper'] = pack(cocked, 'upper', False)
    for name in GRENADE_ONCE:
        clips[name] = pack(pin_pull(clips[GRENADE_ONCE[name]]['frames'][0]) if 'reload' in name else tf, 'upper', True)
    return clips


LIMIT_DEG = 176.0
PART_G = {'right_arm': ('right_arm', 'right_forearm'), 'left_arm': ('left_arm', 'left_forearm')}


def keys_of(track):
    items = sorted(((float(t), v) for t, v in track.items() if t not in ('vector', 'easing')))
    return [v['vector'] if isinstance(v, dict) else v for _, v in items]


def tame(clip, ref, **kw):
    """PA blends Euler angles numerically: a component past +-180 swings the long way. Arm poses of `clip` blended toward
    `ref` (frame dict) per tick, smoothly, until every arm angle is within LIMIT_DEG; (clip_json dict, clip)"""
    n = len(clip['frames'])
    w = np.zeros(n)
    base = [{b: np.array(m) for b, m in f.items()} for f in clip['frames']]
    for _ in range(40):
        frames = []
        for f, wk in zip(base, w):
            g = dict(f)
            for bones in PART_G.values():
                for b in bones:
                    g[b] = sp.interp([f[b], ref[b]], wk, False)
            frames.append(g)
        out = dict(clip, frames=frames)
        anim = sp.clip_json(out, None, REST, False, **kw)
        bad = np.zeros(n, bool)
        for part in PART_G:
            for k, v in enumerate(keys_of(anim['bones'][part]['rotation'])):
                bad[k * n // len(keys_of(anim['bones'][part]['rotation']))] |= max(abs(x) for x in v) > LIMIT_DEG
        if not bad.any():
            return anim
        w = np.minimum(1.0, w + 0.05 * bad)
        w = np.maximum(w, np.convolve(w, [0.5, 1, 0.5], 'same') / 2)
    raise RuntimeError('arm angles stay past +-180')


def grenade_doc(clips):
    """one-shots end eased into their loop (hold / crouch idle); lying / ride / empty from the hand-made spec"""
    keep = json.loads(sp.GRENADE_KEEP.read_text())['animations']
    anims = dict(keep)
    for name, clip in sorted(clips.items(), key=lambda kv: kv[1]['once']):
        lift_ = sp.CROUCH_LIFT if clip['kind'] == 'lower' and name.startswith('crouch') else 0.0
        kw = {}
        if clip['once']:
            hold = clips[GRENADE_ONCE[name]]
            kw = dict(settle={b: np.array(m) for b, m in hold['frames'][0].items()}, end=anims[GRENADE_ONCE[name]]['bones'])
        if clip['kind'] == 'upper' and name != 'hold_upper' and 'walk' not in name:
            anims[name] = tame(clip, clips['hold_upper']['frames'][0], lift=lift_, **kw)
        else:
            anims[name] = sp.clip_json(clip, None, REST, False, lift_, **kw)
    sp.canon_bends(anims)
    return {'format_version': '1.8.0', 'animations': anims}


# AHF transitions: unarmed Amov moves; downed pairs kept (no A3 upright wounded kneel)
TRANSITIONS = {'stand_to_kneel': 'AmovPercMstpSnonWnonDnon_AmovPknlMstpSnonWnonDnon',
               'kneel_to_stand': 'AmovPknlMstpSnonWnonDnon_AmovPercMstpSnonWnonDnon',
               'kneel_to_prone': 'AmovPknlMstpSnonWnonDnon_AmovPpneMstpSnonWnonDnon',
               'prone_to_kneel': 'AmovPpneMstpSnonWnonDnon_AmovPknlMstpSnonWnonDnon',
               'stand_to_prone': 'AmovPercMstpSnonWnonDnon_AmovPpneMstpSnonWnonDnon',
               'prone_to_stand': 'AmovPpneMstpSnonWnonDnon_AmovPercMstpSnonWnonDnon',
               # KNEEL <-> PRONE level 1 (AHF `StanceClips.transition`); no unarmed move: rifle body
               'kneel_to_sit': 'AadjPknlMstpSrasWrflDdown_AadjPpneMstpSrasWrflDup',
               'sit_to_kneel': 'AadjPpneMstpSrasWrflDup_AadjPknlMstpSrasWrflDdown'}
LADDER = 'LadderCivilUpLoop'


def ahf_docs(folder: Path | None = None):
    out = {}
    anims = {}
    for name, move in TRANSITIONS.items():
        s = Source(load(move), False, travel=True)
        clip = pack(build_frames(s), 'stance', True)
        anims[name] = sp.clip_json(clip, None, REST, False, lie=sp.transition_lie(name))
    path = folder / 'transitions.json' if folder else sp.AHF_SETS['transitions']
    old = json.loads((path if path.exists() else sp.AHF_SETS['transitions']).read_text())['animations']
    for name in old:
        anims.setdefault(name, old[name])
    sp.canon_bends(anims)
    out['transitions'] = {'format_version': '1.8.0', 'animations': anims}
    s = Source(load(LADDER), True)
    clip = pack(build_frames(s, ground=False), 'stance', False)
    ladder = {'climb': sp.clip_json(clip, None, REST, False)}
    sp.canon_bends(ladder)
    out['ladder'] = {'format_version': '1.8.0', 'animations': ladder}
    return out


# AHF stance clips rebuilt from A3 stance-adjust moves: (clip, A3 target, A3 reference, lying, bones). Stance clips are
# deltas over the layers below (`StanceClips.add`): channel delta target - reference (rotation `R_t R_r^T`,
# premultiplied at runtime), so the reference pose under them becomes the target. `body` (drop, side shift, prone
# roll = eye / camera) kept from the hand-made clip (`stance_base.json`); step clips keep its legs too (feet planted,
# step timeline: AHF `StanceMathTest.sideStepKeepsTheFeetPlanted`) and take the A3 lean.
LIMBS = ('right_arm', 'left_arm', 'right_leg', 'left_leg')
STANCE_DELTA = [
    ('prone_side_right_library', 'AadjPpneMstpSrasWrflDright', 'AmovPpneMstpSrasWrflDnon', True,
     ('head', 'torso') + LIMBS),
    # own clip: a mirrored delta over the asymmetric rifle `lie` is not the left pose
    ('prone_side_left_library', 'AadjPpneMstpSrasWrflDleft', 'AmovPpneMstpSrasWrflDnon', True,
     ('head', 'torso') + LIMBS),
    # over the AHF unarmed `lie`; A3 has no unarmed stance adjust: the rifle pose
    ('prone_side_right_unarmed', 'AadjPpneMstpSrasWrflDright', 'AmovPpneMstpSnonWnonDnon', True,
     ('head', 'torso') + LIMBS),
    ('prone_side_left_unarmed', 'AadjPpneMstpSrasWrflDleft', 'AmovPpneMstpSnonWnonDnon', True,
     ('head', 'torso') + LIMBS),
    ('step_right', 'AadjPercMstpSrasWrflDright', 'AmovPercMstpSrasWrflDnon', False, ('head', 'torso')),
    ('kneel_step_right', 'AadjPknlMstpSrasWrflDright', 'AmovPknlMstpSrasWrflDnon', False, ('head', 'torso')),
]
# hand-made clip whose `body` track + length a rebuilt clip keeps; True: x-mirrored
STANCE_BODY = {'prone_side_right_library': ('prone_side_right', False),
               'prone_side_left_library': ('prone_side_right', True),
               'prone_side_right_unarmed': ('prone_side_right', False),
               'prone_side_left_unarmed': ('prone_side_right', True)}


def stance_pose(move, lying):
    fr = build_frames(Source(load(move), True), lying)[:1]
    face_head(fr)
    return fr[0]


def stance_delta(target, ref, lying, bones, body):
    """PA JSON bone values (deg / px) of pose `target` over `ref`; `body`: whole-player transform (4x4, Blender) the
    hand-made `body` track applies on top (prone roll), taken out of the target"""
    t = {k: np.linalg.inv(body) @ v for k, v in target.items()}
    pt, pr = sp.Pose(t, None, float(lying), False), sp.Pose(ref, None, float(lying), False)
    out = {}
    for b in bones:
        rot = [math.degrees(x) for x in sp.euler_zyx(pt.ch[b][0] @ pr.ch[b][0].T)]
        out[b] = (rot, list(pt.ch[b][1] - pr.ch[b][1]))
        if b == 'head':
            continue
        name = 'torso_bend' if b == 'torso' else b + '_bend'
        kt, kr = sp.bend_key(*pt.ch[name], sp.BEND_REF[name]), sp.bend_key(*pr.ch[name], sp.BEND_REF[name])
        # (a, x) == (-a, x + 180): the target form nearest the reference axis; straight target => axis kept
        if abs(kt[0]) < 1e-3:
            kt = [0.0, kr[1]]
        elif abs(kt[1] - kr[1]) > 90:
            kt = [-kt[0], kt[1] - math.copysign(180, kt[1] - kr[1])]
        out[name] = ([kt[0] - kr[0], kt[1] - kr[1], 0], None)
    hip = (pt.body - pr.body) * 16
    return out, [-hip[0], hip[1], hip[2]]


def stance_doc():
    """hand-made `stance_base.json` with the STANCE_DELTA clips rebuilt"""
    doc = json.loads((sp.AHF_CLIPS / 'stance_base.json').read_text())
    anims = doc['animations']
    for name, target, ref, lying, bones in STANCE_DELTA:
        base, flip = STANCE_BODY.get(name, (name, False))
        keep = json.loads(json.dumps(anims[base]))
        if flip:
            body = keep['bones']['body']
            body['rotation'] = [a * b for a, b in zip(sp_vec(body['rotation']), (1, -1, -1))]
            body['position'] = [a * b for a, b in zip(sp_vec(body['position']), (-1, 1, 1))]
        roll = np.eye(4)
        rot = keep['bones'].get('body', {}).get('rotation')
        if lying and rot is not None:
            # PA body yaw under the lying tilt = roll about the body's long axis through the hip
            hip = (stance_pose(ref, lying)['body'] @ np.r_[HIP, 1])[:3]
            roll = about(hip, sp.axis_angle((0, 1.0, 0), math.radians(sp_vec(rot)[1])))
        delta, hip = stance_delta(stance_pose(target, lying), stance_pose(ref, lying), lying, bones, roll)
        end = keep['animation_length']
        static = keep.get('loop') is True
        bones_out = {b: json.loads(json.dumps(ch)) for b, ch in keep['bones'].items() if b == 'body' or not lying}
        if lying:
            # hips: floor contact is the runtime's (`StancePose.ground`); sideways / fore-aft travel from the target
            pos = bones_out.setdefault('body', {}).get('position', [0, 0, 0])
            bones_out['body']['position'] = [round(a + b, 4) for a, b in zip(sp_vec(pos), (hip[0], 0.0, hip[2]))]
            if rot is not None:
                bones_out['body']['rotation'] = [0, sp_vec(rot)[1], 0]
        for b, (rot, pos) in delta.items():
            ch = {'rotation': [round(x, 4) for x in rot]}
            if pos is not None:
                ch['position'] = [round(float(x), 4) for x in pos]
            if not static:
                ch = {k: {'0': [0, 0, 0], f'{end}': v} for k, v in ch.items()}
            bones_out[b] = ch
        anims[name] = dict({k: v for k, v in keep.items() if k != 'bones'}, bones=bones_out)
    return doc


def sp_vec(v):
    """PA JSON channel value (vector | {vector} | {time: ..}) -> its last key's vector"""
    if isinstance(v, dict) and 'vector' not in v:
        v = v[max(v, key=float)]
    return v['vector'] if isinstance(v, dict) else v


SETS = tuple(GUN_SETS) + ('grenade', 'transitions', 'ladder', 'stance')


def write(out: Path = sp.OUT, ahf: Path | None = None, sets=SETS, glb: Path | None = None,
          ahf_glb: Path | None = None):
    """sets -> Bedrock JSON `out` (MA) / `ahf` (default: this repo's AHF sources) + baked GLBs `glb` (default: MA
    resources, or next to custom `out`) / `ahf_glb` (default: AHF repo animations); [(set, clip names)]"""
    report = []
    glb = glb or (sp.GLB_OUT if out == sp.OUT else out)
    ahf_glb = ahf_glb or (sp.AHF_GLB if ahf is None else ahf)

    def emit(name, doc, folder, glb_folder):
        folder.mkdir(parents=True, exist_ok=True)
        (folder / f'{name}.json').write_text(json.dumps(doc, indent=1) + '\n')
        sp.bake(folder / f'{name}.json', glb_folder / f'{name}.glb')
        if name == 'rifle_default':
            blade(glb_folder / f'{name}.glb')
        report.append((name, sorted(doc['animations'])))

    for name in sets:
        if name == UNARMED:
            emit(name, gun_doc(name, gun_set(name)), ahf or sp.AHF_CLIPS, ahf_glb)
        elif name in GUN_SETS:
            emit(name, gun_doc(name, gun_set(name)), out, glb)
        elif name == 'grenade':
            emit(name, grenade_doc(grenade_set()), out, glb)
    if 'stance' in sets:
        folder = ahf or sp.AHF_CLIPS
        emit('stance', stance_doc(), folder, ahf_glb)
    ahf_sets = [n for n in sets if n in ('transitions', 'ladder')]
    if ahf_sets:
        docs = ahf_docs(ahf)
        for name in ahf_sets:
            emit(name, docs[name], ahf or sp.AHF_CLIPS, ahf_glb)
    return report
