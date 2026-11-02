"""Built-in third-person gun + grenade pose sets, WFMedical item use sets, AHF stance clips (`AHF_SETS`)
from retargeted STALKER / Mixamo clips (specs/stalker_pose.json.gz: per-frame bone matrices of the AHF jointed body,
Blender armature space, from the stalker_retarget Blender pipeline).

Channels: PA `body` = hip translation only (upper clips layer over any lower: TACZ crouch, AHF kneel stance); torso part
= pelvis orientation + chest twist (bends cannot twist), `torso_bend` = chest swing; forearm / shin twist moved onto the
upper limb about its cube axis. Lying clips authored inside AHF's prone tilt. `right_item`: gun at the retargeted gun
pose.
"""
from __future__ import annotations

import gzip
import json
import math
from pathlib import Path

import numpy as np

from malib.rig import ROOT

SPEC = ROOT / 'tools/malib/specs/stalker_pose.json.gz'
OUT = ROOT / 'src/main/resources/assets/mineassault/player_animator'
TICK = 20.0
SCALE = 0.9375
# model px -> Blender m: (x, z, 24 - y) / 16
A = np.array([[1.0, 0, 0], [0, 0, 1], [0, -1, 0]])
# Blender m -> PA frame (x right, y up, z back), unscaled
Q = np.array([[-1.0, 0, 0], [0, 0, 1], [0, 1, 0]])
HIP = np.array([0, 0, 0.75])
# AHF prone tilt at lie l, Blender unscaled: Rx(90 l) rig + shift rig (0, 0.3, -1) l blocks
TILT_T = np.array([0, 1.0, 0.3]) / SCALE
# part pivots (PA defaults), px; bend centres + twist axes part-local
PIVOT = {'right_arm': (-5, 2, 0), 'left_arm': (5, 2, 0), 'right_leg': (-1.9, 12, 0.1), 'left_leg': (1.9, 12, 0.1)}
CUBE_X = {'right_arm': -1.0, 'left_arm': 1.0, 'right_leg': 0.0, 'left_leg': 0.0}
LOWER = {'right_arm': 'right_forearm', 'left_arm': 'left_forearm', 'right_leg': 'right_shin', 'left_leg': 'left_shin'}
WAIST_C = np.array([0, 6.0, 0])
# ItemInHandLayer: Rx(-90) Ry(180) T(1, 2, -10) px (right hand); grip_right -> arm frame (-1, 10, 0) px
FIST = np.array([-1.0, 10.0, 0.0])
# Gun model (-Z barrel, +Y up) in the arm frame: display.thirdPerson rotate [-90, 0, 180] (every MA gun; grenades.py
# GRIP_ROT) => grip frame = hand frame, +Y along the barrel
GRIP = [[-1.0, 0, 0], [0, 0, -1], [0, -1, 0]]
# Gun outline in the grip (hand) frame, world m (+Y barrel, +Z down): kept out of the head cube
GUN_POINTS = {
    'rifle': [(0, -0.36, -0.05), (0, -0.05, -0.10), (0, 0.20, -0.09), (0, 0.40, -0.09), (0, 0.48, -0.06)],
    'pistol': [(0, -0.03, 0.0), (0, -0.02, -0.06), (0, 0.16, -0.04)],
    'rpg': [(0, -0.35, -0.10), (0, 0.0, -0.10), (0, 0.30, -0.10), (0, 0.60, -0.10)],
}
SET_GUN = {'rifle_default': 'rifle', 'pistol_default': 'pistol', 'rpg': 'rpg', 'grenade': None, 'medkit': None, 'bandage': None}
# WFMedical item use sets (MedicalPoses); TACZ ride_lower / empty as the gun sets
WFMEDICAL = ROOT.parent / 'WFMedical/src/main/resources/assets/wfmedical/player_animator'
SET_OUT = {'medkit': WFMEDICAL, 'bandage': WFMEDICAL}
SET_TACZ = {'medkit': 'rifle_default', 'bandage': 'rifle_default', 'rpg': 'rifle_default'}
# AHF stance clips (StanceClips): every bone absolute; set -> file
AHF_CLIPS = ROOT.parent / 'Advanced-Hitbox-Framework/common/src/main/resources/assets/ahf/player_animator'
AHF_SETS = {'downed': AHF_CLIPS / 'downed.json', 'ladder': AHF_CLIPS / 'ladder.json',
            'transitions': AHF_CLIPS / 'transitions.json'}
# source torso aims: barrel leveled on the look, head faces it
AIMED = ('aim_upper', 'aim_fire_upper', 'normal_fire_upper', 'crouch_upper', 'crouch_walk_upper', 'crouch_aim_upper',
         'crouch_aim_fire_upper', 'crouch_normal_fire_upper', 'lie_aim', 'lie_aim_fire', 'lie_normal_fire')
# vanilla sneak only (KNEEL: no lower): PlayerRenderer.getRenderOffset (-2/16 blocks) on render + AHF rig => lifted
CROUCH_LIFT = 2.0 / 16.0
HEAD_C = np.array([0, -4.0, 0])
# model px cube corners kept above the floor in transition clips: shins, torso (body + chest halves), head
FLOOR_POINTS = [(bone, np.array(c, float)) for bone, lo, hi in (
    ('right_shin', (-3.9, 18, -2), (0.1, 24, 2)), ('left_shin', (-0.1, 18, -2), (3.9, 24, 2)),
    ('body', (-4, 6, -2), (4, 12, 2)), ('chest', (-4, 0, -2), (4, 6, 2)), ('head', (-4, -8, -4), (4, 0, 4)))
    for c in ((x, y, z) for x in (lo[0], hi[0]) for y in (lo[1], hi[1]) for z in (lo[2], hi[2]))]
# `reblade` args per (gun, clip); support 'aim' = aim_upper's point. Rifle idle source hand 0.25 m off the barrel; pistol
# idle grip at the face (high ready): -30 => wrist 94 deg off the aim grip, source +10 => 66; pistol walk one-handed
BLADE = {('rifle', 'hold_upper'): (30.0, -30.0, 'aim'), ('rifle', 'walk_upper'): (15.0, None, None),
         ('pistol', 'hold_upper'): (30.0, None, None), ('pistol', 'walk_upper'): (15.0, None, False)}
# launcher non-aimed uppers: GAMMA idle / carry draw the tube upright or across the head, grip off the fist
SHOULDERED = {('rpg', 'hold_upper'), ('rpg', 'walk_upper'), ('rpg', 'run_upper')}
HEAD_HALF = 4.0
HEAD_MARGIN = 0.5
UPPER_BONES = ('torso', 'head', 'right_arm', 'left_arm')
LOWER_BONES = ('right_leg', 'left_leg')
# no source clip: TACZ's; grenade: hand-made (prone, ride, empty)
TACZ = ROOT / 'tools/malib/specs/tacz_player_animator'
KEEP = ('ride_lower', 'empty')
GRENADE_KEEP = ROOT / 'tools/malib/specs/grenade_lying.json'
# GrenadePoses: one-shots end on the loop they return to (crouch_* -> crouch_upper, else hold_upper; PA's end blend
# otherwise pops), last SETTLE_FRAMES source frames eased in
SETTLE = ('grenade',)
SETTLE_FRAMES = 6


def tr(t):
    m = np.eye(4)
    m[:3, 3] = t
    return m


def rot4(r):
    m = np.eye(4)
    m[:3, :3] = r
    return m


def rx(a):
    c, s = math.cos(a), math.sin(a)
    return rot4([[1, 0, 0], [0, c, -s], [0, s, c]])


def ry(a):
    c, s = math.cos(a), math.sin(a)
    return rot4([[c, 0, s], [0, 1, 0], [-s, 0, c]])


def axis_angle(u, a):
    u = np.asarray(u, float) / np.linalg.norm(u)
    k = np.array([[0, -u[2], u[1]], [u[2], 0, -u[0]], [-u[1], u[0], 0]])
    return np.eye(3) + math.sin(a) * k + (1 - math.cos(a)) * k @ k


ITEM = rx(math.radians(-90)) @ ry(math.radians(180)) @ tr((1, 2, -10))
F = np.eye(4)
F[:3, :3] = A / 16
F[:3, 3] = (0, 0, 1.5)
F_INV = np.linalg.inv(F)


def to_model(g):
    """Blender rigid transform (m) -> model px rigid transform."""
    return F_INV @ g @ F


def twist_swing(q):
    """q = T S: T about +Y, S swing (axis in XZ). Returns (T, S)."""
    w = quat(q.T)
    # standard q^-1 = sw tw (tw = projection on Y)
    tw = np.array([w[0], 0, w[2], 0])
    n = np.linalg.norm(tw)
    tw = np.array([1.0, 0, 0, 0]) if n < 1e-9 else tw / n
    t_inv = mat(tw)
    s_inv = q.T @ t_inv.T
    return t_inv.T, s_inv.T


def quat(m):
    """3x3 -> (w, x, y, z)"""
    t = np.trace(m)
    if t > 0:
        s = math.sqrt(t + 1) * 2
        return np.array([0.25 * s, (m[2, 1] - m[1, 2]) / s, (m[0, 2] - m[2, 0]) / s, (m[1, 0] - m[0, 1]) / s])
    i = int(np.argmax(np.diag(m)))
    j, k = (i + 1) % 3, (i + 2) % 3
    s = math.sqrt(1 + m[i, i] - m[j, j] - m[k, k]) * 2
    q = np.zeros(4)
    q[0] = (m[k, j] - m[j, k]) / s
    q[1 + i] = 0.25 * s
    q[1 + j] = (m[j, i] + m[i, j]) / s
    q[1 + k] = (m[k, i] + m[i, k]) / s
    return q


def mat(q):
    w, x, y, z = q / np.linalg.norm(q)
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y)],
                     [2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x)],
                     [2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)]])


def euler_zyx(m):
    """R = Rz Ry Rx -> (x, y, z) rad (StancePose.eulerZYX)."""
    return (math.atan2(m[2, 1], m[2, 2]), math.asin(max(-1.0, min(1.0, -m[2, 0]))), math.atan2(m[1, 0], m[0, 0]))


def swing_bend(s, limb):
    """swing -> (angle deg, axis deg) PA bend JSON; limb axis u = (cos a, 0, sin a), torso (cos a, 0, -sin a)."""
    w = quat(s)
    v = w[1:]
    n = np.linalg.norm(v)
    if n < 1e-9:
        return 0.0, 0.0
    angle = 2 * math.atan2(n, w[0])
    u = v / n
    a = math.atan2(u[2], u[0]) if limb else math.atan2(-u[2], u[0])
    return math.degrees(angle), math.degrees(a)


def interp(frames, t, loop):
    """frames: list of 4x4; t fractional index."""
    n = len(frames)
    i = int(math.floor(t))
    f = t - i
    a = frames[i % n] if loop else frames[min(i, n - 1)]
    b = frames[(i + 1) % n] if loop else frames[min(i + 1, n - 1)]
    qa, qb = quat(a[:3, :3]), quat(b[:3, :3])
    if qa @ qb < 0:
        qb = -qb
    q = qa * (1 - f) + qb * f
    out = np.eye(4)
    out[:3, :3] = mat(q)
    out[:3, 3] = a[:3, 3] * (1 - f) + b[:3, 3] * f
    return out


class Pose:
    """One tick of one clip: PA JSON channel values."""

    def __init__(self, g, gun, lie, aim):
        """gun: rifle | pistol | None; lie: AHF tilt the bones are relative to (0 upright, 1 prone); aim: head faces
        the barrel (vanilla look), not the source's sighting tilt."""
        tilt = np.linalg.inv(tr(TILT_T * lie) @ rx(lie * math.pi / 2))
        lying = lie > 0
        g = {k: tilt @ v for k, v in g.items()}
        hip = (g['body'] @ np.r_[HIP, 1])[:3] - HIP
        self.body = Q @ hip * SCALE
        # model-space offset of the PA translation
        d = np.r_[-self.body[0], -self.body[1], self.body[2]] * 16 / SCALE
        m = {k: tr(-d) @ to_model(v) for k, v in g.items() if k != 'gun'}
        self.ch = {}
        tw, sw = twist_swing(m['body'][:3, :3].T @ m['chest'][:3, :3])
        lower = rot4(m['body'][:3, :3] @ tw)
        lower[:3, 3] = m['body'][:3, 3]
        self.ch['torso'] = self.part(lower, (0, 0, 0))
        self.ch['torso_bend'] = swing_bend(sw, False)
        bend = tr(WAIST_C) @ rot4(sw) @ tr(-WAIST_C)
        conj = lower @ bend @ np.linalg.inv(lower)
        ci = np.linalg.inv(conj)
        head = m['head']
        grip = None
        if gun is not None and 'gun' in g:
            gb = g['gun']
            # gun model axes in Blender: X = -gm_y, Y = gm_z, Z = -gm_x
            r = np.c_[-gb[:3, 1], gb[:3, 2], -gb[:3, 0]] @ np.asarray(GRIP)
            grip = np.eye(4)
            grip[:3, :3] = A.T @ r
            grip[:3, 3] = (F_INV @ np.r_[gb[:3, 3], 1])[:3]
            grip = tr(-d) @ grip
            if aim and not lying:
                b = grip[:3, 1]
                head = tr(head[:3, 3]) @ ry(math.atan2(-b[0], -b[2]))
            grip = self.clear(grip, head, gun)
        self.ch['head'] = self.part(ci @ head, (0, 0, 0))
        arm_frames = {}
        for limb in ('right_arm', 'left_arm', 'right_leg', 'left_leg'):
            arm = limb.endswith('arm')
            pr = np.array(PIVOT[limb], float)
            pr[2] = 0
            up = (ci if arm else np.eye(4)) @ m[limb] @ tr(pr)
            lo = (ci if arm else np.eye(4)) @ m[LOWER[limb]] @ tr(pr)
            tw, sw = twist_swing(up[:3, :3].T @ lo[:3, :3])
            c0 = np.array([CUBE_X[limb], 0, 0])
            up = up @ tr(c0) @ rot4(tw) @ tr(-c0)
            self.ch[limb] = self.part(up, PIVOT[limb])
            self.ch[limb + '_bend'] = swing_bend(sw, True)
            c = np.array([CUBE_X[limb], 6.0 if not arm else 4.0, 0])
            arm_frames[limb] = up @ tr(c) @ rot4(sw) @ tr(-c)
        if grip is not None:
            hand = conj @ arm_frames['right_arm']
            pi = np.linalg.inv(ITEM) @ np.linalg.inv(hand) @ grip @ tr(-FIST) @ ITEM
            self.ch['right_item'] = (pi[:3, :3], pi[:3, 3])

    @staticmethod
    def clear(grip, head, gun):
        """grip moved down the head's +Y until the gun outline is out of the head cube (MC head 0.47 m: a cheek weld
        buries the receiver)."""
        hi = np.linalg.inv(head)
        drop = 0.0
        for p in GUN_POINTS[gun]:
            q = (hi @ grip @ np.r_[np.asarray(p) * 16 / SCALE, 1])[:3] - HEAD_C
            if np.all(np.abs(q) < HEAD_HALF + HEAD_MARGIN):
                drop = max(drop, HEAD_HALF + HEAD_MARGIN - q[1])
        return tr(head[:3, :3] @ np.array([0, drop, 0])) @ grip

    @staticmethod
    def part(mm, pivot):
        """part transform T(p) R (part-local origin) -> (R, position JSON offset from the PA default)"""
        p = mm[:3, 3] - np.asarray(pivot, float)
        return mm[:3, :3], np.array([p[0], -p[1], p[2]])


def unwrap(seq, prev):
    """deg"""
    out = []
    for v in seq:
        if prev is not None:
            v = [a + 360 * round((p - a) / 360) for a, p in zip(v, prev)]
        out.append(v)
        prev = v
    return out


def angle_track(values, loop, end=None):
    """unwrapped Euler (deg); last key within [-180, 180) (PoseSets.problems), or == `end` (same rotation, written
    as the loop the clip returns to)."""
    vals = unwrap(values, None)
    last = vals[-1]
    to = end if end is not None else [0.0] * len(last)
    shift = [360 * round((t - a) / 360) if end is not None or not -180 <= a < 180 else 0 for a, t in zip(last, to)]
    vals = [[a + s for a, s in zip(v, shift)] for v in vals]
    return vals


# bend axis reference per track, deg: every shipped clip's bend axes cluster here (elbows +-16 with negative angles == +-164
# positive; waist, knees 0), mid-range: PA clamps track ends to +-180 (PoseSets.problems). Per-clip reference (its largest
# bend) FORBIDDEN: clips in opposite (a, x) forms => PA fades lerp through bend 0 with the axis sweeping (idle <-> walk
# spun the gun 270 deg)
BEND_REF = {'right_arm_bend': 16.0, 'left_arm_bend': -16.0, 'torso_bend': 0.0, 'right_leg_bend': 0.0,
            'left_leg_bend': 0.0}


def bend_key(ang, ax, ref):
    """(angle, axis) deg -> [angle, axis] with the axis within 90 deg of `ref`; (a, x) == (-a, x + 180)"""
    ang = (ang + 180) % 360 - 180
    d = (ax - ref + 180) % 360 - 180
    if abs(d) > 90:
        ang, d = -ang, d - 180 if d > 0 else d + 180
    return [ang, ref + d]


def bend_track(bends, ref):
    """(angle, axis) deg per key -> [angle, axis, 0], BEND_REF form (PA lerps angle and axis separately)"""
    return [bend_key(ang, ax, ref) + [0] for ang, ax in bends]


def canon_bends(anims):
    """every `_bend` key of `anims` (PA JSON) in BEND_REF form, in place: kept / hand-made clips too"""
    for clip in anims.values():
        for name, bone in clip.get('bones', {}).items():
            ref = BEND_REF.get(name)
            rot = bone.get('rotation')
            if ref is None:
                continue
            keys = [rot] if isinstance(rot, list) or 'vector' in rot else rot.values()
            for k in keys:
                for v in ([k[f] for f in ('vector', 'pre', 'post') if f in k] if isinstance(k, dict) else [k]):
                    v[:2] = bend_key(v[0], v[1], ref)


def key(k, vec):
    # PoseClip / PA: tick = (int) (float(time) * 20) => time a hair past the tick
    return '0' if k == 0 else f'{(k + 0.01) / TICK:.5f}', {'vector': [round(float(x), 4) + 0.0 for x in vec], 'lerp_mode': 'LINEAR'}


ARMS = ('right_arm', 'right_forearm', 'left_arm', 'left_forearm', 'gun')


def level_barrel(mats, whole):
    """Frame 0's barrel onto the look (Blender -Y, level), kept for every frame (recoil / sway stay): body (upper
    bones; `whole` = all) yawed about the hip vertical, arms + gun pitched about the shoulders."""
    g0 = mats[0]
    b = g0['gun'][:3, 0]
    yaw = math.atan2(-b[0], -b[1])
    hip = (g0['body'] @ np.r_[HIP, 1])[:3]
    turn = tr(hip) @ rot4(axis_angle((0, 0, 1), yaw)) @ tr(-hip)
    b = turn[:3, :3] @ b
    pitch = math.atan2(b[2], -b[1])
    for m in mats:
        for k in m:
            if whole or k not in ('right_leg', 'right_shin', 'left_leg', 'left_shin'):
                m[k] = turn @ m[k]
        for k in ARMS:
            side = 'left_arm' if k.startswith('left') else 'right_arm'
            sh = (m[side] @ np.r_[0.3125 if side == 'left_arm' else -0.3125, 0, 1.375, 1])[:3]
            m[k] = tr(sh) @ rot4(axis_angle((1, 0, 0), pitch)) @ tr(-sh) @ m[k]


def yaw_of(v):
    """forward-vector yaw, rad; + = toward the right side (-X)"""
    return math.atan2(-v[0], -v[1])


def turn_onto(u, v):
    """minimal rotation u -> v (3x3)"""
    u, v = np.asarray(u, float) / np.linalg.norm(u), np.asarray(v, float) / np.linalg.norm(v)
    c = np.cross(u, v)
    s = np.linalg.norm(c)
    return np.eye(3) if s < 1e-9 else axis_angle(c, math.atan2(s, u @ v))


def about(p, r):
    return tr(p) @ rot4(r) @ tr(-np.asarray(p))


def reblade(mats, chest_yaw, gun_pitch, support, hand):
    """STALKER idle / walk torsos (chest 85 / 43 deg right of the gun, rifle across the chest) read sideways on MC
    boxes: frame 0 sets one chest turn (about the chest root's vertical) onto `chest_yaw` deg and one gun turn about its
    grip onto the look (barrel yaw 0; pitch `gun_pitch` deg, None = kept; cant 0: port-arms idle 83-88 deg); chest,
    head, arms turned rigidly, right arm then re-solved (two-bone, elbow side kept) onto the gun's source grip and
    twisted onto `hand` (gun -> forearm rotation), left onto `support` (gun-frame point; None: source hand point; False:
    left arm stays rigid); head faces the look."""
    g0 = mats[0]
    yaw = math.radians(chest_yaw) - yaw_of(g0['chest'][:3, :3] @ (0, -1.0, 0))
    root = (g0['chest'] @ np.r_[CHEST_ROOT, 1])[:3]
    turn = about(root, axis_angle((0, 0, 1), -yaw))
    b = (turn @ g0['gun'])[:3, 0]
    aim = axis_angle((0, 0, 1), yaw_of(b))
    b = aim @ b
    if gun_pitch is not None:
        aim = axis_angle((1, 0, 0), math.atan2(b[2], -b[1]) - math.radians(gun_pitch)) @ aim
    b = aim @ (turn @ g0['gun'])[:3, 0]
    aim = axis_angle(b, -cant(b, aim @ (turn @ g0['gun'])[:3, 2])) @ aim
    sides = ('right',) if support is False else ('right', 'left')
    for m in mats:
        gun = turn @ m['gun']
        gun = about(gun[:3, 3], aim) @ gun
        reach = {side: gun @ (support if side == 'left' and support is not None else
                              np.linalg.inv(m['gun']) @ m[f'{side}_forearm'] @ np.r_[ARM_POINTS[side][2], 1])
                 for side in sides}
        for k in ('chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm'):
            m[k] = turn @ m[k]
        m['head'] = tr((m['head'] @ np.r_[REST_HEAD, 1])[:3] - REST_HEAD)
        m['gun'] = gun
        for side in sides:
            two_bone(m, side, reach[side][:3])
        lo = m['right_forearm']
        e, w = (lo @ np.r_[ARM_POINTS['right'][1], 1])[:3], (lo @ np.r_[ARM_POINTS['right'][2], 1])[:3]
        m['right_forearm'] = about(e, twist(gun[:3, :3] @ hand @ lo[:3, :3].T, w - e)) @ lo


def cant(b, up):
    """gun roll, rad: `up` (gun +Z) off the vertical plane through barrel `b`, + = about +b"""
    n = np.cross(b, (0, 0, 1.0))
    n /= np.linalg.norm(n)
    return math.atan2(up @ n, up @ np.cross(n, b))


def twist(r, u):
    """twist part of rotation `r` about axis `u` (3x3)"""
    q = quat(r)
    u = np.asarray(u, float) / np.linalg.norm(u)
    return axis_angle(u, 2 * math.atan2(q[1:] @ u, q[0]))


def support_point(frame):
    """left fist in the gun frame (homogeneous)"""
    return np.linalg.inv(frame['gun']) @ frame['left_forearm'] @ np.r_[ARM_POINTS['left'][2], 1]


# Blender rest points (m): shoulder pivot, elbow (bend centre), fist (FIST)
ARM_POINTS = {s: [np.array((x * k, 0, z)) for x, z in ((0.3125, 1.375), (0.375, 1.125), (0.375, 0.75))]
              for s, k in (('right', -1), ('left', 1))}
CHEST_ROOT = np.array([0, 0, 1.125])
REST_HEAD = np.array([0, 0, 1.5])


def two_bone(m, side, target):
    """upper arm + forearm onto `target` (fist), bend plane through the current elbow; minimal turns (twists kept)"""
    s0, e0, w0 = ARM_POINTS[side]
    up, lo = m[f'{side}_arm'], m[f'{side}_forearm']
    s, e = (up @ np.r_[s0, 1])[:3], (up @ np.r_[e0, 1])[:3]
    a, b = np.linalg.norm(e0 - s0), np.linalg.norm(w0 - e0)
    d = target - s
    dist = min(max(np.linalg.norm(d), abs(a - b) + 1e-4), a + b - 1e-4)
    n = d / np.linalg.norm(d)
    along = (a * a - b * b + dist * dist) / (2 * dist)
    pole = (e - s) - ((e - s) @ n) * n
    pole /= np.linalg.norm(pole)
    want = s + n * along + pole * math.sqrt(max(a * a - along * along, 0.0))
    q = about(s, turn_onto(e - s, want - s))
    up, lo = q @ up, q @ lo
    w = (lo @ np.r_[w0, 1])[:3]
    lo = about(want, turn_onto(w - want, s + n * dist - want)) @ lo
    m[f'{side}_arm'], m[f'{side}_forearm'] = up, lo


def posed(frame, inv):
    """bone pose matrix M -> rest-to-posed G = M REST^-1; gun = frame"""
    return {k: np.array(v, float).reshape(4, 4) @ inv[k] if k in inv else np.array(v, float).reshape(4, 4)
            for k, v in frame.items() if k != 'head_eye'}


def clip_json(clip, gun, rest, aim, lift=0.0, settle=None, end=None, lie=None, blade=None):
    """settle: posed frame the clip's last frame becomes (eased over SETTLE_FRAMES); end: bones of the clip whose
    key 0 that is (tracks written in its representation); lie: clip progress 0..1 -> AHF tilt (default: full clips
    1, else 0); given => transition: ground travel removed; blade: `reblade` args"""
    frames = clip['frames']
    fps = clip['fps']
    kind = clip['kind']
    lying = kind == 'full'
    loop = not clip['once']
    inv = {b: np.linalg.inv(np.array(m, float).reshape(4, 4)) for b, m in rest.items()}
    mats = [posed(f, inv) for f in frames]
    if settle is not None:
        k = min(SETTLE_FRAMES, len(mats) - 1)
        for j in range(1, k + 1):
            w = j / k
            m = mats[len(mats) - 1 - k + j]
            for b in m:
                m[b] = interp([m[b], settle[b]], w * w * (3 - 2 * w), False)
    if aim and gun:
        level_barrel(mats, kind == 'full')
    if blade is not None:
        reblade(mats, *blade)
    dur = len(frames) / fps if loop else (len(frames) - 1) / fps
    ticks = max(1, round(dur * TICK))
    count = ticks if loop else ticks + 1
    gs = []
    for k in range(count):
        t = k * len(frames) / ticks if loop else k * (len(frames) - 1) / ticks
        gs.append({b: interp([m[b] for m in mats], t, loop) for b in mats[0]})
    if lie is not None:
        # transition: actor's ground travel off (world, eased between the endpoint offsets from AHF's hip)
        def off(k):
            l = lie(k / ticks)
            d = (gs[k]['body'] @ np.r_[HIP, 1] - tr(TILT_T * l) @ rx(l * math.pi / 2) @ np.r_[HIP, 1])[:3]
            d[2] = 0.0
            return d
        d0, d1 = off(0), off(ticks)
        gs = [{b: tr(-(d0 + (d1 - d0) * smooth(k / ticks))) @ v for b, v in g.items()} for k, g in enumerate(gs)]
        # squats sink the shins, push-ups the chest: lift onto the floor
        for g in gs:
            low = min((g[bone] @ F @ np.r_[p, 1])[2] for bone, p in FLOOR_POINTS)
            if low < 0:
                for b in g:
                    g[b] = tr((0, 0, -low)) @ g[b]
    poses = [Pose(g, gun, lie(k / ticks) if lie else float(lying), aim) for k, g in enumerate(gs)]
    bones = {}
    want = UPPER_BONES if kind == 'upper' else LOWER_BONES if kind == 'lower' else UPPER_BONES + LOWER_BONES
    def track(fn):
        return dict(key(k, v) for k, v in enumerate(fn))

    if kind != 'upper':
        bones['body'] = {'position': track([[-p.body[0] * 16, (p.body[1] + lift) * 16, p.body[2] * 16]
                                            for p in poses])}
    def first(bone):
        return None if end is None else end[bone]['rotation']['0']['vector']

    for b in want:
        rots = angle_track([[math.degrees(a) for a in euler_zyx(p.ch[b][0])] for p in poses], loop, first(b))
        bones[b] = {'rotation': track(rots), 'position': track([p.ch[b][1] for p in poses])}
        if b != 'head':
            name = 'torso_bend' if b == 'torso' else b + '_bend'
            bones[name] = {'rotation': track(bend_track([p.ch[name] for p in poses], BEND_REF[name]))}
    if kind != 'lower' and 'right_item' in poses[0].ch:
        rots = angle_track([[math.degrees(a) for a in euler_zyx(p.ch['right_item'][0])] for p in poses], loop)
        bones['right_item'] = {'rotation': track(rots),
                               'position': track([[p.ch['right_item'][1][0], -p.ch['right_item'][1][1],
                                                   p.ch['right_item'][1][2]] for p in poses])}
    # PoseClip / PA: endTick = ceil(float(length) * 20) => a hair under the tick
    out = {'animation_length': round((ticks - 0.01) / TICK, 5), 'bones': bones}
    if loop:
        out['loop'] = True
    return out


def smooth(u):
    return u * u * (3 - 2 * u)


def transition_lie(name):
    """AHF lie over a posture transition clip (StancePose: smoothstep of the blend)"""
    if name.endswith('_to_prone'):
        return smooth
    if name.startswith('prone_to_'):
        return lambda u: 1 - smooth(u)
    return lambda u: 0.0


# hold_lower source (`norm_*_0`) = bladed, thighs 19 / 39 deg forward, knees 39 / 44, hips 0.59 px down => replaced:
# near-vertical legs, slight stagger (right fwd); (thigh pitch, knee bend) deg
STAND_LEGS = {'right_leg': (-5.0, 5.0), 'left_leg': (3.0, 4.0)}


def neutral_stand(clip):
    """`hold_lower` legs + hip held at STAND_LEGS, keys / length kept"""
    bones = clip['bones']
    for k in bones['body']['position'].values():
        k['vector'] = [0.0, 0.0, 0.0]
    for leg, (pitch, bend) in STAND_LEGS.items():
        for k in bones[leg]['rotation'].values():
            k['vector'] = [pitch, 0.0, 0.0]
        for k in bones[leg]['position'].values():
            k['vector'] = [0.0, 0.0, 0.0]
        for k in bones[leg + '_bend']['rotation'].values():
            k['vector'] = [bend, 0.0, 0.0]


def blade(clips, inv, gun, name):
    """`reblade` args: support 'aim' resolved, hand = aim_upper's grip"""
    b = BLADE.get((gun, name))
    if b is None:
        return None
    aim = posed(clips['aim_upper']['frames'][0], inv)
    return b[:2] + (support_point(aim) if b[2] == 'aim' else b[2], aim['gun'][:3, :3].T @ aim['right_forearm'][:3, :3])


def write(spec: Path = SPEC):
    data = json.loads(gzip.decompress(spec.read_bytes()))
    report = []
    inv = {b: np.linalg.inv(np.array(m, float).reshape(4, 4)) for b, m in data['rest'].items()}
    for set_name, clips in data['sets'].items():
        if set_name in AHF_SETS:
            anims = {name.removeprefix(f'{set_name}_'):
                     clip_json(clip, None, data['rest'], False,
                               lie=transition_lie(name) if set_name == 'transitions' else None) for name, clip in clips.items()}
            canon_bends(anims)
            path = AHF_SETS[set_name]
            path.write_text(json.dumps({'format_version': '1.8.0', 'animations': anims}, indent=1) + '\n')
            report.append((str(path), sorted(anims)))
            continue
        gun = SET_GUN[set_name]
        if set_name == 'grenade':
            old = json.loads(GRENADE_KEEP.read_text())
            anims = dict(old['animations'])
        else:
            old = json.loads((TACZ / f"{SET_TACZ.get(set_name, set_name)}.json").read_text())
            anims = {k: old['animations'][k] for k in KEEP if k in old['animations']}
        # loops first: settled one-shots end in their representation
        for name, clip in sorted(clips.items(), key=lambda kv: kv[1]['once']):
            if (gun, name) in SHOULDERED:
                clip = clips['aim_upper']
            lower = clip['kind'] == 'lower'
            settle = end = None
            if set_name in SETTLE and clip['once']:
                hold = 'crouch_upper' if name.startswith('crouch') else 'hold_upper'
                if (gun, hold) in SHOULDERED:
                    hold = 'aim_upper'
                settle = posed(clips[hold]['frames'][0], inv)
                end = anims[hold]['bones']
            anims[name] = clip_json(clip, None if lower else gun, data['rest'],
                                    name in AIMED or (gun, name) in SHOULDERED, CROUCH_LIFT if lower and name.startswith('crouch') else 0.0, settle, end,
                                    blade=blade(clips, inv, gun, name))
            if name == 'hold_lower':
                neutral_stand(anims[name])
        canon_bends(anims)
        doc = {'format_version': old.get('format_version', '1.8.0'), 'animations': anims}
        out = SET_OUT.get(set_name, OUT)
        out.mkdir(parents=True, exist_ok=True)
        (out / f'{set_name}.json').write_text(json.dumps(doc, indent=1) + '\n')
        report.append((set_name, sorted(anims)))
    return report
