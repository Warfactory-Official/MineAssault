"""Built-in third-person gun / grenade pose sets + AHF transitions / ladder from Arma 3 RTM moves (`tools/a3_dump`,
schema `tools/a3/README.md`) retargeted onto the AHF jointed body. Same files, clip names, `clip_json` channels as
`pose_core` (PA `body` = hip, torso = pelvis + chest twist, `*_bend` swings, `right_item` = gun).

Retarget (A3 `pos` ignored except pelvis: not rigid pivots):
- FK over rest pivots; Blender `Wb = M W M^T`, `M`: Arma (x, y, z) -> (-x, -z, y) (reflection).
- MC bone rotation = A3 source bone `Wb Q`; `Q` = minimal turn MC rest axis -> A3 rest segment; MC lengths kept.
- Looped travel moves: one gait cycle only (`gait_cycles`; A3 run / walk loops hold 2-4, MC plays one loop per stride).
- Hip height = max(feet at A3 ankle height - `ANKLE`, `FLOOR_POINTS` >= 0); pelvis xy = A3 - clip mean.
- Clip heading = mean pelvis yaw -> forward. Aimed clips: `level_barrel` (barrel onto the look).
- Gun frame = A3 `weapon` / `launcher` bone (+Z barrel, +Y up), origin = right wrist + `PALM`. Grip + left hand mapped
  from the shoulder midpoint in the chest frame (`S_LAT`, `S_ARM`), pulled in until reachable (`reach_fit`); arms
  `two_bone`. Left hand free when its mean distance to the barrel > `SUPPORT_MAX`. Gun + hands out of the head cube.
- Upright uppers except sprint (`hold_gun`): chest `AIM_CHEST_YAW[gun]` right of the barrel, lean <= `AIM_LEAN_MAX`
  (`shoulder_aim`), head level on the look (`face_head`), gun seated in the chest frame (`seat_of`: rifle butt -> chest-front
  pocket, pistol grip at the game arm's reach, launcher tube on the shoulder, rigid), frame 0's arms carried by the chest
  (`carry_arms`), clip arms <= `CLIP_STRETCH` (elbow = game solve pole). A3 proportions: butt 0.05-0.22 m inside the MC
  chest, pistol grip 0.37 m off the shoulder.
- Unaimed uppers (`LEVELED`): barrel turned level onto the look about the right shoulder (A3 low ready aims 60-95 deg
  across the body). Gait uppers: chest sway scaled `SWAY_KEEP` (`damp_sway`).
- Fire = aim / hold pose + pitch kick (`KICK`); A3 has no fire move.
- lie_move = crawl hips + legs, the propped aimed `lie_aim` upper (chest on the elbows, head up) riding the hips: A3 crawl wrist bend ~80 deg => Euler gimbal,
  `right_item` x / z wind a turn per loop.
- Loop sources closing > 0.5 deg (pistol Ppne Mrun 14 deg): gap spread linearly (`Move.close`).

Source map; move = `Amov<P stance>M<motion><S level>W<weapon><D dir>`, W rfl / pst / lnr (`launcher` bone) / non,
Slow lowered, Sras raised, Perc stand, Pknl crouch, Ppne prone; Slow -> Sras where A3 has no lowered move
(launcher crouch / prone). MC walk 4.3 m/s ~ A3 run, MC sprint ~ A3 eva.
| clip | A3 |
|---|---|
| hold_upper, hold_lower | Perc Mstp Slow Dnon |
| aim_upper | Perc Mstp Sras Dnon |
| walk_upper, walk(_dir)_lower | Perc Mrun Slow Df / Db / Dl / Dr |
| run_upper, run_lower | Perc Meva Slow Df |
| crouch_upper, crouch_lower | Pknl Mstp Slow Dnon |
| crouch_aim_upper | Pknl Mstp Sras Dnon |
| crouch_walk_upper, crouch_walk(_dir)_lower | Pknl Mwlk Slow Df / Db / Dl / Dr |
| lie, lie_aim | Ppne Mstp Sras Dnon |
| lie_move(_back / _left / _right) | Ppne Mrun Slow Df / Db / Dl / Dr hips + legs under the propped `lie_aim` upper (not read by AHF `GunPoses` yet: lying picks `lie_move` only) |
| normal_fire (+ crouch_, lie_) | hold / crouch_upper / lie + kick |
| aim_fire (+ crouch_, lie_) | aim / crouch_aim_upper / lie_aim + kick |
| grenade hold / walk / run / crouch / lowers | unarmed Snon Wnon, same motions |
| grenade aim_upper, crouch_aim_upper | `GestureThrowGrenadeUna` frame, right hand furthest back |
| grenade (crouch_)(normal, aim)_fire_upper | `GestureThrowGrenadeUna`, last ticks eased into hold / crouch idle |
| AHF transitions (6) | unarmed `AmovP<a>MstpSnonWnonDnon_AmovP<b>MstpSnonWnonDnon` |
| AHF ladder `climb` | `LadderCivilUpLoop` |
Mirror: `MIRRORED` upper clips + `_mirror` = the same pose reflected across x = 0 (`mirror_frame`: bones swapped `S G S`, gun frame
keeps its handedness) = gun on the left shoulder, played while leaning / stepping left (AHF `GunPoses.MIRROR`, `StanceState.shoulder`).
Gait: one A3 cycle per loop (`gait_cycles`); rifle `walk_lower` = Perc Mrun Sras Df, `walk_(back|left|right)_lower` = Perc Mwlk Slow D* (knee ranges of the Igblon reference); `STRIDE_RATE` -> clip key `stride_rate`.
Kept / hand-made (no A3 source): grenade `reload_upper` (pin pull: fists to the chest, `pin_pull`), `grenade_lying.json`,
`ride_lower` / `empty` (TACZ), AHF `downed.json` + `stand_to_downed` / `downed_to_stand` (DOWNED = upright kneel,
1.05 m; A3 injured moves lie flat), `stance.json` (hand-made), `minigun.json` (TACZ).
"""
from __future__ import annotations

import contextlib
import gzip
import json
import math
from functools import lru_cache
from pathlib import Path

import numpy as np

from malib import pose_core as sp
from malib.rig import ROOT

DUMP = ROOT / 'tools/a3_dump'
TICK = sp.TICK
M = np.array([[-1.0, 0, 0], [0, 0, -1], [0, 1, 0]])
# A3 flat-foot ankle height
ANKLE = 0.1176
# MC shoulder -> fist 0.633 m over A3 arm pivot -> hand pivot 0.563 m
S_ARM = 0.633 / 0.563
# chest-frame lateral scale: MC shoulder half width 0.3125 over A3 0.203
S_LAT = 0.3125 / 0.203
S_H = 1.1
PALM = 0.05
SUPPORT_MAX = 0.15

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


def barrel_frame(Wg, origin):
    """gun frame for `sp.Pose`: columns barrel, up x barrel, up (Blender)"""
    b = Wg @ FWD
    u = Wg @ Z
    m = np.eye(4)
    m[:3, 0], m[:3, 1], m[:3, 2], m[:3, 3] = b, np.cross(u, b), u, origin
    return m


class Source:
    """One A3 move sampled at 20 ticks/s, FK'd to Blender, heading-normalised."""

    def __init__(self, mv: Move, loop: bool, gun_bone=None, travel=False, ticks=None, gait=False):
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
        self.Wg = None
        if gun_bone:
            gi = mv.bones.index(gun_bone)
            self.Wg = np.array([M @ sp.mat(np.r_[r[gi][3], r[gi][:3]]) @ M.T for r in rot])
        v = (self.Wb[:, IDX['pelvis']] @ FWD)[:, :2].sum(0)
        rz = sp.axis_angle(Z, sp.yaw_of((v[0], v[1], 0)))
        self.Wb = np.einsum('ij,nbjk->nbik', rz, self.Wb)
        self.Pb = self.Pb @ rz.T
        if self.Wg is not None:
            self.Wg = np.einsum('ij,njk->nik', rz, self.Wg)
        p = self.Pb[:, IDX['pelvis'], :2]
        self.xy = p - (p[0] if travel else p.mean(0))
        self.floor = np.array([[max(0.0, self.Pb[k, IDX[s + 'foot'], 2] - ANKLE) * K_Z for s in ('right', 'left')]
                               for k in range(len(self.Pb))])

    def pose(self, k):
        """(MC G dict with the hip on the ground plane) of tick k"""
        q = rest_fix()
        Wb = self.Wb[k]
        R = {b: Wb[IDX[SOURCES[b][0]]] @ q[b] for b in SOURCES}
        return chain(R, S_H * self.xy[k])

    def grounded(self, k, G, lying):
        """G lifted: stance foot on its A3 height, torso / shin / head cubes above the floor"""
        h = -lowest(G)
        if not lying:
            for j, s in enumerate(('right', 'left')):
                h = max(h, self.floor[k][j] - (G[s + '_shin'] @ np.r_[ANK[s], 1])[2])
        return lift(G, h)

    def grip(self, k):
        """A3 right-hand grip point + palm, left hand, gun frame (Blender, A3 metres)"""
        Pb, Wb = self.Pb[k], self.Wb[k]
        fore = Pb[IDX['righthand']] - Pb[IDX['rightforearm']]
        fore /= np.linalg.norm(fore)
        return Pb[IDX['righthand']] + PALM * fore, Pb[IDX['lefthand']], Pb[IDX['rightarm']]


def support_free(src: Source) -> bool:
    """left hand off the gun for the whole clip"""
    d = []
    for k in range(len(src.Pb)):
        og, lh, _ = src.grip(k)
        b = src.Wg[k] @ FWD
        v = lh - og
        d.append(np.linalg.norm(v - (v @ b) * b))
    return float(np.mean(d)) > SUPPORT_MAX


class Frames(list):
    """per-tick pose dicts; `left_local`: left hand target in the gun frame per tick (None: free)"""
    left_local = None


ARM_REACH = 0.97 * (np.linalg.norm(sp.ARM_POINTS['right'][1] - sp.ARM_POINTS['right'][0])
                    + np.linalg.norm(sp.ARM_POINTS['right'][2] - sp.ARM_POINTS['right'][1]))


def chest_map(src: Source, k, G, p):
    """A3 point -> MC: chest-frame offset from the shoulder midpoint scaled (S_LAT, S_ARM, S_ARM)"""
    Wb, Pb = src.Wb[k][IDX['spine3']], src.Pb[k]
    c0 = (Pb[IDX['rightarm']] + Pb[IDX['leftarm']]) / 2
    return shoulder_mid(G) + Wb @ (np.array([S_LAT, S_ARM, S_ARM]) * (Wb.T @ (p - c0)))


def shoulder_mid(G):
    return sum((G['chest'] @ np.r_[SHOULDER[s], 1])[:3] for s in SIDE) / 2


def reach_fit(G, points):
    """`points` ((side, world point)) pulled toward the shoulder midpoint until every arm reaches (2% steps)"""
    c = shoulder_mid(G)
    sh = {s: (G['chest'] @ np.r_[SHOULDER[s], 1])[:3] for s in SIDE}
    f = 1.0
    while f > 0.5 and any(np.linalg.norm(c + f * (p - c) - sh[side]) > ARM_REACH for side, p in points):
        f -= 0.02
    return c, f


def gun_pull(G, o, t):
    """gun move (toward the shoulder midpoint, 2% steps) until the right fist at `o` (+ left at `t`, riding the gun)
    reaches"""
    c = shoulder_mid(G)
    sh = {s: (G['chest'] @ np.r_[SHOULDER[s], 1])[:3] for s in SIDE}
    f = 1.0
    while True:
        d = (f - 1) * (o - c)
        if f <= 0.5 or (np.linalg.norm(o + d - sh['right']) <= ARM_REACH
                        and (t is None or np.linalg.norm(t + d - sh['left']) <= ARM_REACH)):
            return d
        f -= 0.02


def build_frames(src: Source, gun=None, lying=False, ground=True):
    """per-tick pose dicts incl. `gun` (+ IK arms) when `gun`; `ground` False: hip bob only (ladder)"""
    out = Frames()
    free = gun is not None and support_free(src)
    local = []
    bob = src.Pb[:, IDX['pelvis'], 2] - src.Pb[:, IDX['pelvis'], 2].mean()
    for k in range(len(src.Pb)):
        G = src.grounded(k, src.pose(k), lying) if ground else lift(src.pose(k), K_Z * bob[k])
        if gun is not None:
            og, lh, _ = src.grip(k)
            origin = chest_map(src, k, G, og)
            target = None if free else chest_map(src, k, G, lh)
            c, f = reach_fit(G, [('right', origin)] + ([] if free else [('left', target)]))
            origin = c + f * (origin - c)
            gm = barrel_frame(src.Wg[k], origin)
            sp.two_bone(G, 'right', origin)
            if not free:
                target = c + f * (target - c)
                sp.two_bone(G, 'left', target)
                local.append(gm[:3, :3].T @ (target - origin))
            G['gun'] = gm
        out.append(G)
    out.left_local = None if free else local
    return out


# muzzle pitch kick per tick, deg
KICK = {'rifle': [0, 5.0, 3.0, 1.6, 0.8, 0.3, 0], 'pistol': [0, 9.0, 5.5, 3.0, 1.5, 0.6, 0],
        'rpg': [0, 3.0, 5.0, 4.5, 3.0, 1.8, 1.0, 0.4, 0]}
# torso share of the kick, rest about the right shoulder
KICK_TORSO = 0.3
GUN_ARMS = ('right_arm', 'right_forearm', 'left_arm', 'left_forearm')


def kicked(base, deg, free, kind):
    """`base` frame with the muzzle pitched up `deg`: chest group about the waist, gun + arms about the shoulder."""
    g = {k: v.copy() for k, v in base.items()}
    gun = g['gun']
    b, u = gun[:3, 0], gun[:3, 2]
    n = np.cross(b, u)
    n /= np.linalg.norm(n)
    th = math.radians(deg)
    waist = (g['body'] @ np.r_[WAIST, 1])[:3]
    top = about(waist, sp.axis_angle(n, th * KICK_TORSO))
    for k in ('chest', 'head') + GUN_ARMS + ('gun',):
        g[k] = top @ g[k]
    sh = (g['chest'] @ np.r_[SHOULDER['right'], 1])[:3]
    arm = about(sh, sp.axis_angle(n, th * (1 - KICK_TORSO)))
    left_local = np.linalg.inv(base['gun']) @ np.r_[(base['left_forearm'] @ np.r_[WRIST['left'], 1])[:3], 1]
    for k in ('gun', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm'):
        g[k] = arm @ g[k]
    clip_arm(g, "right", g["gun"][:3, 3], kind)
    if not free:
        clip_arm(g, 'left', (g['gun'] @ left_local)[:3], kind)
    return g


FIRE_BASE = {'normal_fire_upper': 'hold_upper', 'aim_fire_upper': 'aim_upper',
             'crouch_normal_fire_upper': 'crouch_upper', 'crouch_aim_fire_upper': 'crouch_aim_upper',
             'lie_normal_fire': 'lie', 'lie_aim_fire': 'lie_aim'}
AIMED = ('aim_upper', 'aim_fire_upper', 'crouch_aim_upper', 'crouch_aim_fire_upper', 'lie', 'lie_aim', 'lie_aim_fire',
         'lie_normal_fire')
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
    """clip name -> (A3 move, loop) of one gun set; Slow falls back to Sras where the weapon has no lowered move."""
    def mv(stance, motion, level, d='Dnon'):
        other = 'Sras' if level == 'Slow' else 'Slow'
        return pick(cat, move_name(stance, motion, level, tok, d), move_name(stance, motion, other, tok, d))

    out = {
        'hold_upper': mv('Perc', 'stp', 'Slow'), 'aim_upper': mv('Perc', 'stp', 'Sras'),
        'walk_upper': mv('Perc', 'run', 'Slow', 'Df'), 'run_upper': mv('Perc', 'eva', 'Slow', 'Df'),
        'crouch_upper': mv('Pknl', 'stp', 'Slow'), 'crouch_aim_upper': mv('Pknl', 'stp', 'Sras'),
        'crouch_walk_upper': mv('Pknl', 'wlk', 'Slow', 'Df'),
        'hold_lower': mv('Perc', 'stp', 'Slow'), 'run_lower': mv('Perc', 'eva', 'Slow', 'Df'),
        'crouch_lower': mv('Pknl', 'stp', 'Slow'),
        'lie': mv('Ppne', 'stp', 'Sras'), 'lie_aim': mv('Ppne', 'stp', 'Sras'),
        'lie_move': pick(cat, move_name('Ppne', 'run', 'Slow', tok, 'Df'), move_name('Ppne', 'run', 'Sras', tok, 'Df')),
    }
    for sfx, d in LOWER_DIRS.items():
        out[f'walk{sfx}_lower'] = mv('Perc', 'run', 'Slow', d)
        out[f'crouch_walk{sfx}_lower'] = mv('Pknl', 'wlk', 'Slow', d)
        if sfx and exists(move_name('Perc', 'wlk', 'Slow', tok, d), cat):
            out[f'walk{sfx}_lower'] = move_name('Perc', 'wlk', 'Slow', tok, d)
            if exists(move_name('Perc', 'wlk', 'Slow', tok, d) + '_ver2', cat) and d == 'Dl':
                out[f'walk{sfx}_lower'] += '_ver2'
    if exists(move_name('Perc', 'run', 'Sras', tok, 'Df'), cat):
        out['walk_lower'] = move_name('Perc', 'run', 'Sras', tok, 'Df')
    for sfx, d in LOWER_DIRS.items():
        if sfx:
            out[f'lie_move{sfx}'] = pick(cat, move_name('Ppne', 'run', 'Slow', tok, d),
                                         move_name('Ppne', 'run', 'Sras', tok, d))
    return out


# loop turns per vanilla limb cycle (`stride_rate`): Igblon reference stride per cycle (hip heights) vs the MC 3.29
STRIDE_RATE = {'walk_back_lower': 0.727, 'walk_left_lower': 0.678, 'walk_right_lower': 0.713,
               'crouch_walk_lower': 0.661, 'crouch_walk_upper': 0.661, 'crouch_walk_left_lower': 0.858,
               'crouch_walk_right_lower': 0.84}


GUN_SETS = {'rifle_default': ('rifle', 'rfl', 'rifle', 'weapon'), 'pistol_default': ('pistol', 'pst', 'pistol', 'weapon'),
            'rpg': ('rpg', 'lnr', 'launcher', 'launcher')}


def pack(frames, kind, once):
    return {'kind': kind, 'once': once, 'fps': TICK, 'frames': frames}


@contextlib.contextmanager
def clear_probe():
    """`sp.Pose.clear` drops (model px, grip frame) of the poses built inside, appended to the yielded list"""
    drops = []
    orig = sp.Pose.clear

    def probe(grip, head, gun):
        out = orig(grip, head, gun)
        drops.append(out[:3, 3] - grip[:3, 3])
        return out
    sp.Pose.clear = staticmethod(probe)
    try:
        yield drops
    finally:
        sp.Pose.clear = staticmethod(orig)


def declutter(frames, gun, lying, aim, free):
    """gun (+ both hands) moved out of the head cube as `Pose.clear` would move the gun alone"""
    lie = float(lying)
    tilt = np.linalg.inv(sp.tr(sp.TILT_T * lie) @ sp.rx(lie * math.pi / 2))[:3, :3]
    for G in frames:
        with clear_probe() as drops:
            sp.Pose(G, gun, lie, aim)
        d = tilt.T @ sp.F[:3, :3] @ drops[0]
        if not np.any(d):
            continue
        lw = (G['left_forearm'] @ np.r_[WRIST['left'], 1])[:3] + d
        G['gun'] = sp.tr(d) @ G['gun']
        clip_arm(G, 'right', G['gun'][:3, 3], gun)
        if not free:
            clip_arm(G, 'left', lw, gun)


# aimed standing / kneeling chest: turned right of the barrel (bladed, right shoulder back), forward lean capped, deg
# every non-sprint upper. Rifle 45: grip_left (0.61 m ahead of the pocket) within the MC left arm's reach (30 => 0.71 m
# > 0.61); pistol square (isosceles, both arms out)
AIM_CHEST_YAW = {'rifle': 45.0, 'pistol': 0.0, 'rpg': 30.0}
AIM_LEAN_MAX = 10.0


def shoulder_aim(frames, yaw_deg, lean_max=AIM_LEAN_MAX):
    """A3 aim stance (chest ~66 deg off the barrel, 40 deg forward lean) reads hunched / sideways on MC boxes: frame 0
    sets one chest turn (about the waist) onto `yaw_deg` right of the barrel (None: kept) and a lean <= `lean_max`; chest, head,
    arms turned rigidly, the gun follows the right shoulder (barrel direction kept)."""
    g0 = frames[0]
    root = (g0['chest'] @ np.r_[WAIST, 1])[:3]
    c = g0['chest'][:3, :3]
    b = g0['gun'][:3, 0]
    yaw = 0.0 if yaw_deg is None else math.radians(yaw_deg) - (sp.yaw_of(c @ FWD) - sp.yaw_of(b))
    turn = sp.axis_angle(Z, -yaw)
    up = turn @ c @ Z
    lean = math.degrees(math.acos(np.clip(up[2], -1, 1)))
    r = turn
    if lean > lean_max:
        axis = np.cross(up, Z)
        axis /= np.linalg.norm(axis)
        r = sp.axis_angle(axis, math.radians(lean - lean_max)) @ turn
    t = about(root, r)
    sh = (g0['chest'] @ np.r_[SHOULDER['right'], 1])[:3]
    shift = (t @ np.r_[sh, 1])[:3] - sh
    for G in frames:
        for k in ('chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm'):
            G[k] = t @ G[k]
        G['gun'] = sp.tr(shift) @ G['gun']


def face_head(frames):
    """head level on the look (A3 heads roll / pitch with the source chest), neck kept"""
    for G in frames:
        G['head'] = sp.tr((G['chest'] @ np.r_[NECK, 1])[:3] - NECK)


# gun-frame point (barrel, side, up; m) -> chest rest point (Blender m; right = -x, forward = -y). A3 proportions put
# the rifle butt 0.05-0.22 m behind the MC chest front, the pistol grip 0.37 m off the shoulder (arms folded).
# Default packs (171 stocked): butt 0.35 m behind grip_right (p5-p95 0.21-0.44), 0.04 up; grip_left 0.26 ahead.
BUTT_POINT = (-0.35, 0.0, 0.04)
# right shoulder pocket: chest front (half depth 0.125) + stock half width, 0.38 of the half shoulder width off the midline
# (Igblon 0.445; -0.20 => grip 1.09 half widths out, gun beside the head), below the shoulder pivot
POCKET = (-0.12, -0.145, 1.315)
# pistol grip, two hands at arm's length (GAME_SHOULDER 0.70 / 0.70 m, 0.67 / 0.70 m <= GAME_REACH): aimed / ready
PISTOL_AIM = (0.0, -0.56, 1.33)
PISTOL_READY = (-0.02, -0.52, 1.26)
# launcher tube axis (above grip_right) on top of the right shoulder, right of the head cube. Grip 0.45 ahead (tube rear
# on the shoulder): tube drawn inside the head
TUBE_POINT = (0.0, 0.0, 0.05)
SHOULDER_TOP = (-0.32, -0.22, 1.56)


def seat_of(gun, name):
    """(gun point, chest point, rigid) of a clip; None: source placement (sprint carry); rigid: gun fixed in the chest
    frame (A3 launcher carry sways the tube)"""
    if name.startswith('run'):
        return None
    if gun == 'rifle':
        return BUTT_POINT, POCKET, False
    if gun == 'pistol':
        return (0.0, 0.0, 0.0), PISTOL_AIM if name.removesuffix(MIRROR) in AIMED else PISTOL_READY, False
    return TUBE_POINT, SHOULDER_TOP, True


def seat_gun(frames, point, target, rigid):
    """gun translated so `point` meets `target` on frame 0 (chest rest frame); same chest-frame shift on every frame
    (sway / bob relative to the chest kept) or, `rigid`, `point` on `target` every frame, orientation of frame 0"""
    g0 = frames[0]
    inv0 = np.linalg.inv(g0['chest'])
    cur = inv0 @ g0['gun'] @ np.r_[point, 1]
    d = np.asarray(target) - cur[:3]
    for G in frames:
        if rigid:
            G['gun'] = G['gun'].copy()
            G['gun'][:3, :3] = g0['gun'][:3, :3]
            G['gun'][:3, 3] += (G['chest'] @ np.r_[target, 1])[:3] - (G['gun'] @ np.r_[point, 1])[:3]
        else:
            G['gun'] = sp.tr(G['chest'][:3, :3] @ d) @ G['gun']


# in-game arm solve (AHF ArmSolver, vanilla landmarks): root = arm cube top centre, 12 px to the fist, 0.97 reach; the
# clip arms (pivot root, 10 px) only carry `right_item`, the game re-solves both onto the grips
GAME_SHOULDER = {s: np.array((k * 0.375, 0, 1.5)) for s, k in SIDE.items()}
GAME_REACH = 0.97 * 0.75
# left hand slid back along the barrel at most this far when the support point is out of the game arm's reach
SUPPORT_SLIDE = 0.15


def support_reach(G, t, b):
    sh = (G['chest'] @ np.r_[GAME_SHOULDER['left'], 1])[:3]
    s = 0.0
    while s < SUPPORT_SLIDE and np.linalg.norm(t - s * b - sh) > GAME_REACH:
        s += 0.01
    return t - s * b


# clip arm stretch cap (of the 0.625 m pivot -> fist arm): straight clip arm => elbow pole (game solve) flips per tick
CLIP_STRETCH = 0.92
# gun-hold elbow pole (world): down, outward share per side (A3 / carried elbows put the support elbow above the arm line).
# Launcher keeps its carried elbows: forced pole => tube drawn hanging / pitched (fist at the shoulder, bend ~140 deg)
ELBOW_OUT = 0.35


def clip_arm(G, side, t, gun=None):
    """`t` pulled toward the clip shoulder pivot to CLIP_STRETCH of the arm: the clip elbow is the game solve's pole hint
    (down / out, `ELBOW_OUT`), `right_item` keeps the gun on the grip"""
    sh = (G['chest'] @ np.r_[SHOULDER[side], 1])[:3]
    d = t - sh
    lim = CLIP_STRETCH * ARM_REACH / 0.97
    n = np.linalg.norm(d)
    out = (G['chest'][:3, :3] @ np.array([SIDE[side], 0, 0])) * ELBOW_OUT
    sp.two_bone(G, side, sh + d * min(1.0, lim / n), None if gun == 'rpg' else out - Z)


ARM_KEYS = ('right_arm', 'right_forearm', 'left_arm', 'left_forearm')


def carry_arms(frames):
    """frame 0's arms carried by each frame's chest: the per-frame solve then starts from (and keeps) frame 0's elbow
    (A3 elbows drift; RPG fist 0.28 m off the shoulder => upper arm X -17..-158 deg over the walk)"""
    g0 = frames[0]
    inv0 = np.linalg.inv(g0['chest'])
    for G in frames[1:]:
        c = G['chest'] @ inv0
        for k in ARM_KEYS:
            G[k] = c @ g0[k]


def hold_gun(frames, gun, lying, aim, free, seat=None, blade=None):
    """barrel onto the look (aim), chest bladed `blade` deg right of the barrel, head on the look, gun seated
    (`seat_of`; else pulled into reach), hands back on the gun, gun out of the head"""
    if aim:
        sp.level_barrel(frames, lying)
    if (blade is not None or seat is not None) and not lying:
        shoulder_aim(frames, blade)
    if (blade is not None or seat is not None) and not lying:
        face_head(frames)
    if seat is not None:
        seat_gun(frames, *seat)
        carry_arms(frames)
    for k, G in enumerate(frames):
        o = G['gun'][:3, 3]
        t = None if free else o + G['gun'][:3, :3] @ frames.left_local[k]
        d = np.zeros(3) if seat is not None else gun_pull(G, o, t)
        G['gun'] = sp.tr(d) @ G['gun']
        if seat is None:
            sp.two_bone(G, 'right', G['gun'][:3, 3])
            if not free:
                sp.two_bone(G, 'left', t + d)
            continue
        clip_arm(G, 'right', G['gun'][:3, 3], gun)
        if not free:
            clip_arm(G, 'left', support_reach(G, t, G['gun'][:3, 0]), gun)
    declutter(frames, gun, lying, aim, free)
    return frames


# unaimed upper clips of the rifle / pistol sets (run_upper kept: barrel 26 deg off the look, leveling breaks its loop seam): barrel onto the look about the right shoulder, chest kept (A3 low ready points
# the barrel 60-95 deg across the body; Igblon hip hold = barrel on the look, `tools/malib/tp_audit.py`)
LEVELED = ('hold_upper', 'walk_upper', 'crouch_upper', 'crouch_walk_upper')


def level_gun(frames, free):
    """barrel turned level onto the look about the right shoulder (up kept vertical), arms re-solved onto the grips"""
    target = np.array([0, -1.0, 0])
    for k, G in enumerate(frames):
        gun = G['gun']
        sh = (G['chest'] @ np.r_[SHOULDER['right'], 1])[:3]
        left_local = None if free else frames.left_local[k]
        r = sp.turn_onto(gun[:3, 0], target)
        o = sh + r @ (gun[:3, 3] - sh)
        up = Z - (Z @ target) * target
        gm = np.eye(4)
        gm[:3, 0], gm[:3, 1], gm[:3, 2], gm[:3, 3] = target, np.cross(up, target), up, o
        G['gun'] = gm
        t = None if free else o + gm[:3, :3] @ left_local
        d = gun_pull(G, o, t)
        G['gun'] = sp.tr(d) @ gm
        sp.two_bone(G, 'right', G['gun'][:3, 3])
        if not free:
            sp.two_bone(G, 'left', t + d)


def crawl(move, cat, still, gun):
    """prone crawl legs / hips (A3 arms drag the gun: wrist bend ~80 deg, Euler gimbal) under the propped aimed upper
    body of `still` (chest raised on the elbows, head up, gun + arms ahead): chest, head, arms, gun ride the moving hips"""
    fr, s = still
    static = hold_gun(fr, gun, True, True, support_free(s), seat_of(gun, 'lie_aim'), blade_of(gun, 'lie_aim'))[0]
    body = build_frames(Source(load(move, cat), True, gait=True), None, True)
    inv = np.linalg.inv(static['body'])
    out = Frames()
    for G in body:
        rel = G['body'] @ inv
        for k in ('chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm', 'gun'):
            G[k] = rel @ static[k]
        out.append(G)
    declutter(out, gun, True, True, support_free(s))
    return out


# share of the A3 gait chest swing kept on gun uppers (yaw: rifle walk 22 deg, launcher 46 deg peak to peak; launcher
# tilt 12-27 deg: the gun swings with it)
SWAY_KEEP = {'rifle': 0.3, 'pistol': 0.3, 'rpg': 0.15}
UPPER_KEYS = ('body', 'chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm', 'gun')


def damp_sway(frames, keep):
    """upper bones turned about the hip: chest rotation off its clip mean (quaternion average) scaled by `keep`"""
    qs = np.array([sp.quat(G['chest'][:3, :3]) for G in frames])
    qs *= np.sign(qs @ qs[0])[:, None]
    mean = sp.mat(qs.mean(0))
    for G in frames:
        q = sp.quat(G['chest'][:3, :3] @ mean.T)
        n = np.linalg.norm(q[1:])
        if n < 1e-9:
            continue
        ang = 2 * math.atan2(n, q[0])
        hip = (G['body'] @ np.r_[HIP, 1])[:3]
        t = about(hip, sp.axis_angle(q[1:], -(1 - keep) * ang))
        for k in UPPER_KEYS:
            if k in G:
                G[k] = t @ G[k]


def blade_of(gun, name):
    """chest yaw right of the barrel (deg) of an upright upper; None: source chest (sprint). A3 low ready turns the chest
    27 deg left of the levelled rifle (grip at the shoulder, support out of reach) and swings the launcher seat 0.3 m
    forward"""
    return None if name.startswith('run') else AIM_CHEST_YAW[gun]


def gait_name(name):
    return 'walk' in name or name.startswith('run')


def gun_set(set_name):
    """clip name -> clip dict (frames in Blender rest-to-posed) of a gun set"""
    gun, tok, cat, bone = GUN_SETS[set_name]
    src = gun_sources(cat, tok)
    cache = {}
    clips = {}

    def frames(name):
        move = src[name]
        lying = name.startswith('lie')
        lower = name.endswith('_lower')
        if (move, lying, lower) not in cache:
            s = Source(load(move, cat), True, None if lower else bone, gait=gait_name(name))
            cache[(move, lying, lower)] = (build_frames(s, None if lower else gun, lying), s)
        fr, s = cache[(move, lying, lower)]
        out = Frames({k: v.copy() for k, v in g.items()} for g in fr)
        out.left_local = fr.left_local
        return out, s

    def finish(fr, name, s):
        if gait_name(name) and not name.startswith('run'):
            damp_sway(fr, SWAY_KEEP[gun])
        if name in LEVELED:
            level_gun(fr, support_free(s))
        return hold_gun(fr, gun, name.startswith('lie'), name in AIMED, support_free(s), seat_of(gun, name),
                        blade_of(gun, name))

    for name in src:
        kind = 'lower' if name.endswith('_lower') else 'full' if name.startswith('lie') else 'upper'
        if name.startswith('lie_move'):
            clips[name] = pack(crawl(src[name], cat, frames('lie_aim'), gun), kind, False)
            continue
        fr, s = frames(name)
        clips[name] = pack(fr if kind == 'lower' else finish(fr, name, s), kind, False)
    for name, base in FIRE_BASE.items():
        fr, s = frames(base)
        fr = finish(fr, base, s)
        free = support_free(s)
        kind = 'full' if name.startswith('lie') else 'upper'
        kicks = [kicked(fr[0], d, free, gun) for d in KICK[gun]]
        declutter(kicks, gun, name.startswith('lie'), base in AIMED, free)
        clips[name] = pack(kicks, kind, True)
    for name in MIRRORED if gun != 'rpg' else ():
        clips[name + MIRROR] = dict(clips[name], frames=[mirror_frame(g) for g in clips[name]['frames']])
    return clips


REST = {b: np.eye(4).tolist() for b in SOURCES}


MIRROR_SX = np.diag([-1.0, 1, 1, 1])
# upper clips played while strafing left: gun on the left shoulder (`GunPoses.MIRROR`). Launcher none: right shoulder only
# (backblast, left-side optic)
MIRRORED = ('hold_upper', 'aim_upper', 'walk_upper', 'crouch_upper', 'crouch_aim_upper', 'crouch_walk_upper',
            'normal_fire_upper', 'aim_fire_upper', 'crouch_normal_fire_upper', 'crouch_aim_fire_upper')
MIRROR = '_mirror'


def mirror_frame(G):
    """pose `G` reflected across the sagittal plane (x = 0): left <-> right bones `S G S`; the gun frame keeps its
    handedness (barrel + up reflected, side re-derived): the same gun on the other shoulder, not a mirrored gun"""
    S = MIRROR_SX
    out = {}
    for k, m in G.items():
        if k == 'gun':
            b, u, o = S[:3, :3] @ m[:3, 0], S[:3, :3] @ m[:3, 2], S[:3, :3] @ m[:3, 3]
            g = np.eye(4)
            g[:3, 0], g[:3, 1], g[:3, 2], g[:3, 3] = b, np.cross(u, b), u, o
            out[k] = g
            continue
        name = ('left_' + k[6:] if k.startswith('right_') else 'right_' + k[5:] if k.startswith('left_') else k)
        out[name] = S @ m @ S
    return out


def gun_doc(set_name, clips):
    gun = GUN_SETS[set_name][0]
    old = json.loads((sp.TACZ / f"{sp.SET_TACZ.get(set_name, set_name)}.json").read_text())
    anims = {k: old['animations'][k] for k in sp.KEEP if k in old['animations']}
    for name, clip in clips.items():
        lower = clip['kind'] == 'lower'
        anims[name] = sp.clip_json(clip, None if lower else gun, REST, name.removesuffix(MIRROR) in AIMED,
                                   sp.CROUCH_LIFT if lower and name.startswith('crouch') else 0.0)
    sp.canon_bends(anims)
    for name, rate in STRIDE_RATE.items():
        if name in anims:
            anims[name]['stride_rate'] = rate
    return {'format_version': old.get('format_version', '1.8.0'), 'animations': anims}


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
        clips[name] = pack(build_frames(s), kind, False)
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
               'prone_to_stand': 'AmovPpneMstpSnonWnonDnon_AmovPercMstpSnonWnonDnon'}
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


SETS = tuple(GUN_SETS) + ('grenade', 'transitions', 'ladder')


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
        report.append((name, sorted(doc['animations'])))

    for name in sets:
        if name in GUN_SETS:
            emit(name, gun_doc(name, gun_set(name)), out, glb)
        elif name == 'grenade':
            emit(name, grenade_doc(grenade_set()), out, glb)
    ahf_sets = [n for n in sets if n in ('transitions', 'ladder')]
    if ahf_sets:
        docs = ahf_docs(ahf)
        for name in ahf_sets:
            emit(name, docs[name], ahf or sp.AHF_CLIPS, ahf_glb)
    return report
