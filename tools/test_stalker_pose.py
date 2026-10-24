"""malib/stalker_pose.py: AHF BodyRenderer re-implemented over the exported channels == the retargeted joints (keys:
exact, between ticks: PA's linear channel blend near the slerp truth)."""
from __future__ import annotations

import gzip
import json
import math
import unittest

import numpy as np

from malib import stalker_pose as sp

DEFAULT = {'head': (0, 0, 0), 'torso': (0, 0, 0), 'right_arm': (-5, 2, 0), 'left_arm': (5, 2, 0),
           'right_leg': (-1.9, 12, 0.1), 'left_leg': (1.9, 12, 0.1)}
BONES = ('body', 'chest', 'head', 'right_arm', 'right_forearm', 'left_arm', 'left_forearm', 'right_leg', 'right_shin',
         'left_leg', 'left_shin')


def zyx(x, y, z):
    return (sp.rot4(sp.axis_angle((0, 0, 1), z)) @ sp.rot4(sp.axis_angle((0, 1, 0), y))
            @ sp.rot4(sp.axis_angle((1, 0, 0), x)))


def keys(track):
    """Key values by time; a key leaves at its `post`, else `vector` (TACZ clips kept as is: `post`)."""
    out = []
    for _, v in sorted(((t, v) for t, v in track.items() if t not in ('vector', 'easing')), key=lambda kv: float(kv[0])):
        out.append(v if isinstance(v, list) else v.get('post', v.get('vector')))
    return out


class Clip:
    """Exported clip channels at key k blended toward k + 1 by f (PA: LINEAR per channel, loop wraps)."""

    def __init__(self, bones):
        self.tracks = {b: {c: keys(t) for c, t in ch.items()} for b, ch in bones.items()}

    def at(self, bone, channel, k, f):
        ks = self.tracks[bone][channel]
        a, b = np.array(ks[k]), np.array(ks[(k + 1) % len(ks)])
        return a * (1 - f) + b * f

    def part(self, bone, k, f):
        r = [math.radians(v) for v in self.at(bone, 'rotation', k, f)]
        p = self.at(bone, 'position', k, f)
        d = DEFAULT[bone]
        return sp.tr((p[0] + d[0], -p[1] + d[1], p[2] + d[2])) @ zyx(*r)

    def bend(self, name, k, f, limb):
        a, ax, _ = self.at(name, 'rotation', k, f)
        ax = math.radians(ax)
        u = (math.cos(ax), 0, math.sin(ax) if limb else -math.sin(ax))
        return sp.rot4(sp.axis_angle(u, math.radians(a))) if abs(a) > 1e-9 else np.eye(4)


def drawn(clip, k, f, body):
    """Joint points (model px) as BodyRenderer poses them; `body` = PA whole translation (blocks)."""
    d = np.r_[-body[0], -body[1], body[2]] * 16 / sp.SCALE
    t = sp.tr(d)
    lower = clip.part('torso', k, f)
    conj = lower @ sp.tr(sp.WAIST_C) @ clip.bend('torso_bend', k, f, False) @ sp.tr(-sp.WAIST_C) @ np.linalg.inv(lower)
    out = {'neck': (t @ conj @ lower @ np.r_[0, 0, 0, 1])[:3], 'hip': (t @ lower @ np.r_[0, 12, 0, 1])[:3],
           'head_top': (t @ conj @ clip.part('head', k, f) @ np.r_[0, -8, 0, 1])[:3]}
    for limb in ('right_arm', 'left_arm', 'right_leg', 'left_leg'):
        if limb not in clip.tracks:
            continue
        arm = limb.endswith('arm')
        part = (t @ conj if arm else t) @ clip.part(limb, k, f)
        c = np.array([sp.CUBE_X[limb], 4.0 if arm else 6.0, 0])
        end = part @ sp.tr(c) @ clip.bend(limb + '_bend', k, f, True) @ sp.tr(-c)
        out[limb + '_mid'] = (part @ np.r_[c, 1])[:3]
        out[limb + '_end'] = (end @ np.r_[sp.CUBE_X[limb], 10 if arm else 12, 0, 1])[:3]
    return out


def truth(frames, t, rest, lying, loop):
    inv = {b: np.linalg.inv(np.array(m, float).reshape(4, 4)) for b, m in rest.items()}
    mats = [{b: np.array(f[b], float).reshape(4, 4) @ inv[b] for b in BONES} for f in frames]
    g = {b: sp.interp([m[b] for m in mats], t, loop) for b in BONES}
    tilt = np.linalg.inv(sp.tr(sp.TILT_T) @ sp.rx(math.pi / 2)) if lying else np.eye(4)
    m = {b: sp.to_model(tilt @ v) for b, v in g.items()}
    hip = (tilt @ g['body'] @ np.r_[sp.HIP, 1])[:3] - sp.HIP
    out = {'neck': (m['chest'] @ np.r_[0, 0, 0, 1])[:3], 'hip': (m['body'] @ np.r_[0, 12, 0, 1])[:3],
           'head_top': (m['head'] @ np.r_[0, -8, 0, 1])[:3]}
    for limb in ('right_arm', 'left_arm', 'right_leg', 'left_leg'):
        pr = np.array(sp.PIVOT[limb], float)
        pr[2] = 0
        arm = limb.endswith('arm')
        out[limb + '_mid'] = (m[limb] @ np.r_[pr + (sp.CUBE_X[limb], 4 if arm else 6, 0), 1])[:3]
        out[limb + '_end'] = (m[sp.LOWER[limb]] @ np.r_[pr + (sp.CUBE_X[limb], 10 if arm else 12, 0), 1])[:3]
    return out, sp.Q @ hip * sp.SCALE


class StalkerPoseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = json.loads(gzip.decompress(sp.SPEC.read_bytes()))
        cls.sets = {s: json.loads((sp.OUT / f'{s}.json').read_text())['animations']
                    for s in ('rifle_default', 'pistol_default')}

    def check(self, name, kind_lying, tol_key, tol_mid, skip=()):
        clip = self.data['sets']['rifle_default'][name]
        frames, once = clip['frames'], clip['once']
        anim = Clip(self.sets['rifle_default'][name]['bones'])
        nk = len(anim.tracks['torso']['rotation'])
        ticks = nk - 1 if once else nk
        n = len(frames)
        for k in range(nk - (1 if once else 0)):
            for f in (0.0, 0.5):
                t = (k + f) * (n - 1) / ticks if once else (k + f) * n / ticks
                # off source frames the truth slerps upper / lower limb independently (elbow drifts ~0.1 px)
                tol = tol_key if f == 0 and abs(t - round(t)) < 1e-6 else tol_mid
                want, body = truth(frames, t, self.data['rest'], kind_lying, not once)
                got = drawn(anim, k, f, body)
                for p in got:
                    if p in skip:
                        continue
                    self.assertLess(np.linalg.norm(got[p] - want[p]), tol, f'{name} k{k}+{f} {p}')

    # keys: JSON 4-decimal rounding only
    def test_hold_exact(self):
        self.check('hold_upper', False, 0.01, 0.1)

    def test_walk_stride(self):
        self.check('walk_upper', False, 0.01, 0.5)

    def test_prone_crawl(self):
        self.check('lie_move', True, 0.01, 0.5)

    def test_end_keys_in_range(self):
        for name, clip in self.sets['rifle_default'].items():
            if name in sp.KEEP:
                continue
            for bone, chans in clip['bones'].items():
                track = chans.get('rotation')
                if isinstance(track, dict):
                    last = keys(track)[-1]
                    self.assertTrue(all(abs(v) <= 180 for v in last), f'{name} {bone} {last}')


if __name__ == '__main__':
    unittest.main()
