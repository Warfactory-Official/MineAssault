"""Third-person pose sets with elbows + knees: TACZ player-animator sets (specs/tacz_player_animator) -> shipped built-ins.

Forward-held arms (standing clips, pitch within FORWARD of -90 deg): gun pulled PULL px back along the right arm, right
elbow bent in the arm's own pitch plane (head-pitch layer keeps turning arm + gun rigidly), `right_item` = the inverse,
so the gun keeps its orientation; left hand re-aimed at the moved handguard and bent elbow-down (prone: onto the
ground). Run arms untouched. Strides (KNEE): knee flex = peak x forward thigh swing rate / the clip's max, per rotation key.
"""
from __future__ import annotations

import json
import math

import numpy as np

from malib.rig import ROOT

SRC = ROOT / 'tools/malib/specs/tacz_player_animator'
OUT = ROOT / 'src/main/resources/assets/mineassault/player_animator'
SETS = ('rifle_default', 'pistol_default')
PULL = 2.0
FORWARD = 35.0
# PlayerModel wide arm (px): pivot default, cube centre x; elbow = cube centre (AHF body joint), fist end y 10.
ARM = {'right': ((-5, 2, 0), -1.0), 'left': ((5, 2, 0), 1.0)}
UPPER, FOREARM = 4.0, 6.0
KNEE = {'walk_lower': 55.0, 'run_lower': 95.0, 'crouch_walk_lower': 50.0}


def rx(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[1, 0, 0, 0], [0, c, -s, 0], [0, s, c, 0], [0, 0, 0, 1.0]])


def ry(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, 0, s, 0], [0, 1, 0, 0], [-s, 0, c, 0], [0, 0, 0, 1.0]])


def rz(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, -s, 0, 0], [s, c, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1.0]])


def tr(x, y, z):
    m = np.eye(4)
    m[:3, 3] = (x, y, z)
    return m


def euler_zyx(m, near):
    """R = Rz(z) Ry(y) Rx(x) -> (x, y, z) rad, each unwrapped to the branch nearest `near`."""
    y = math.asin(max(-1.0, min(1.0, -m[2, 0])))
    x = math.atan2(m[2, 1], m[2, 2])
    z = math.atan2(m[1, 0], m[0, 0])
    out = []
    for v, n in zip((x, y, z), near):
        out.append(v + 2 * math.pi * round((n - v) / (2 * math.pi)))
    return out


def frame(side, rot_deg, pos):
    """ModelPart transform of a PA arm keyframe (JSON rotation deg, JSON position px)."""
    d = ARM[side][0]
    x, y, z = (math.radians(v) for v in rot_deg)
    return tr(pos[0] + d[0], -pos[1] + d[1], pos[2] + d[2]) @ rz(z) @ ry(y) @ rx(x)


def right_solution():
    """(phi, theta) rad: upper arm pitch added, elbow bend, hand PULL px back along the straight arm line."""
    reach = UPPER + FOREARM - PULL
    theta = -math.acos((reach * reach - UPPER * UPPER - FOREARM * FOREARM) / (2 * UPPER * FOREARM))
    phi = -math.atan2(FOREARM * math.sin(theta), UPPER + FOREARM * math.cos(theta))
    return phi, theta


def right_item(phi, theta):
    """`right_item` (rotation deg, position px, PA JSON) undoing the bend + pull on the held item."""
    cx = ARM['right'][1]
    k = rx(math.radians(-90)) @ ry(math.radians(180)) @ tr(1, 2, -10)
    m = tr(cx, UPPER, 0) @ rx(-theta) @ tr(-cx, -UPPER, 0) @ rx(-phi) @ tr(0, -PULL, 0)
    x = np.linalg.inv(k) @ m @ k
    e = euler_zyx(x, (0, 0, 0))
    t = x[:3, 3]
    return [round(math.degrees(v), 4) for v in e], [round(t[0], 4), round(-t[1], 4), round(t[2], 4)]


def left_solution(left, right):
    """Left arm frame -> (rotation deg, bend deg): fist end at its TACZ point moved with the gun, elbow down."""
    cx = ARM['left'][1]
    shoulder = left[:3, 3]
    hand = (left @ np.array([cx, UPPER + FOREARM, 0, 1]))[:3]
    gun_back = right[:3, :3] @ np.array([0, 1.0, 0])
    target = hand - PULL * gun_back
    reach = target - shoulder
    d = np.linalg.norm(reach)
    # Local fist point (cx, 4 + 6 cos t, 6 sin t) -> |.| = d.
    c = (d * d - cx * cx - UPPER * UPPER - FOREARM * FOREARM) / (2 * UPPER * FOREARM)
    best = None
    for sign in (1, -1):
        theta = sign * math.acos(max(-1.0, min(1.0, c)))
        local = np.array([cx, UPPER + FOREARM * math.cos(theta), FOREARM * math.sin(theta)])
        cur = left[:3, :3] @ local
        axis = np.cross(cur, reach)
        n = np.linalg.norm(axis)
        rot = left[:3, :3]
        if n > 1e-9:
            ang = math.atan2(n, np.dot(cur, reach))
            axis /= n
            k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
            rot = (np.eye(3) + math.sin(ang) * k + (1 - math.cos(ang)) * k @ k) @ rot
        elbow = rot @ np.array([cx, UPPER, 0])
        if best is None or elbow[1] > best[0]:
            best = (elbow[1], rot, theta)
    return best[1], best[2]


class Track:
    """PA keyframe channel: {time: {pre/vector/post, lerp_mode}} or bare array; values linear in time."""

    def __init__(self, node):
        self.node = node
        if isinstance(node, list):
            self.keys = [(0.0, node)]
        else:
            self.keys = sorted(((float(t), self.vec(v)) for t, v in node.items() if t not in ('vector', 'easing')),
                               key=lambda k: k[0])

    @staticmethod
    def vec(v):
        return v if isinstance(v, list) else v.get('post', v.get('vector', v.get('pre')))

    def at(self, t):
        ks = self.keys
        if t <= ks[0][0]:
            return ks[0][1]
        for (t0, a), (t1, b) in zip(ks, ks[1:]):
            if t <= t1:
                f = (t - t0) / (t1 - t0)
                return [x + (y - x) * f for x, y in zip(a, b)]
        return ks[-1][1]

    def times(self):
        return [t for t, _ in self.keys]

    def rewrite(self, fn):
        if isinstance(self.node, list):
            return fn(0.0, self.node)
        out = {}
        for t, v in self.node.items():
            if t in ('vector', 'easing'):
                out[t] = v
                continue
            if isinstance(v, list):
                out[t] = fn(float(t), v)
                continue
            v = dict(v)
            for k in ('pre', 'vector', 'post'):
                if k in v:
                    v[k] = fn(float(t), v[k])
            out[t] = v
        return out


def forward(rot_track):
    """Standing: pitch near -90 deg; lying: near 180 (along the body, elbow plane = ground)."""
    return all(abs(v[0] + 90) <= FORWARD or abs(abs(v[0]) - 180) <= FORWARD for _, v in rot_track.keys)


def convert(clip, phi, theta, item):
    bones = clip.get('bones', {})
    ra, la = bones.get('right_arm'), bones.get('left_arm')
    if not ra or 'rotation' not in ra or not forward(Track(ra['rotation'])):
        return False
    r_rot, r_pos = Track(ra['rotation']), Track(ra.get('position', [0, 0, 0]))
    if la and 'rotation' in la:
        l_rot, l_pos = Track(la['rotation']), Track(la.get('position', [0, 0, 0]))
        prev = [None]

        def left_key(t, v):
            right = frame('right', r_rot.at(t), r_pos.at(t))
            rot, bend = left_solution(frame('left', v, l_pos.at(t)), right)
            near = prev[0] or [math.radians(a) for a in v]
            e = euler_zyx(np.vstack([np.c_[rot, np.zeros(3)], [0, 0, 0, 1]]), near)
            prev[0] = e
            bends[t] = math.degrees(bend)
            return [round(math.degrees(a), 4) for a in e]

        bends = {}
        la['rotation'] = l_rot.rewrite(left_key)
        bones['left_arm_bend'] = {'rotation': bend_track(la['rotation'], bends)}
    ra['rotation'] = r_rot.rewrite(lambda t, v: [round(v[0] + math.degrees(phi), 4), v[1], v[2]])
    bones['right_arm_bend'] = {'rotation': [round(math.degrees(theta), 4), 0, 0]}
    bones['right_item'] = {'rotation': item[0], 'position': item[1]}
    return True


def bend_track(rotation, bends):
    """Bend keys at the rotation's key times and easing ([angle, axis, 0], PA order)."""
    if isinstance(rotation, list):
        return [round(bends[0.0], 4), 0, 0]
    out = {}
    for t, v in rotation.items():
        if t in ('vector', 'easing'):
            continue
        b = [round(bends[float(t)], 4), 0, 0]
        out[t] = b if isinstance(v, list) else {**{k: b for k in ('pre', 'vector', 'post') if k in v},
                                               **({'lerp_mode': v['lerp_mode']} if 'lerp_mode' in v else {})}
    return out


def knees(clip, peak):
    bones = clip['bones']
    for leg in ('right_leg', 'left_leg'):
        track = Track(bones[leg]['rotation'])
        keys = track.keys
        span = keys[-1][0]
        rates = {}
        for i, (t, v) in enumerate(keys):
            # Loop: last key == first key; neighbours wrap past it.
            prev = keys[i - 1] if i > 0 else (keys[-2][0] - span, keys[-2][1])
            nxt = keys[i + 1] if i + 1 < len(keys) else (keys[1][0] + span, keys[1][1])
            rates[t] = max(0.0, -(nxt[1][0] - prev[1][0]) / (nxt[0] - prev[0]))
        top = max(rates.values())
        bones[f'{leg}_bend'] = {'rotation': bend_track(bones[leg]['rotation'],
                                                       {t: peak * r / top for t, r in rates.items()})}


def write():
    phi, theta = right_solution()
    item = right_item(phi, theta)
    report = []
    for name in SETS:
        doc = json.loads((SRC / f'{name}.json').read_text())
        done = [k for k, clip in doc['animations'].items()
                if not k.startswith('run') and convert(clip, phi, theta, item)]
        for k, peak in KNEE.items():
            knees(doc['animations'][k], peak)
        (OUT / f'{name}.json').write_text(json.dumps(doc, indent=2) + '\n')
        report.append((name, done))
    return math.degrees(phi), math.degrees(theta), item, report
