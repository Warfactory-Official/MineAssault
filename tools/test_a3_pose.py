"""malib/a3_pose.py: retarget segments == A3 segments, A3 frame kept (stance blade, prone heading, strafe pelvis),
emitted channels drawn through the AHF BodyRenderer emulation (`Clip`): feet on the floor, joint speeds, loop closure."""
from __future__ import annotations

import json
import math
import unittest

import numpy as np

from malib import a3_pose as a3
from malib import pose_core as sp

SETS = ('rifle_default', 'pistol_default', 'rpg')
DIRS = ('', '_back', '_left', '_right')
WALKS = [f'{base}{d}_{layer}' for base in ('walk', 'crouch_walk') for d in DIRS for layer in ('upper', 'lower')]
REQUIRED = {'hold_upper', 'aim_upper', 'run_upper', 'normal_fire_upper', 'aim_fire_upper', 'crouch_upper',
            'crouch_aim_upper', 'crouch_normal_fire_upper', 'crouch_aim_fire_upper', 'hold_lower', 'run_lower',
            'crouch_lower', 'lie', 'lie_aim', 'lie_aim_fire', 'lie_normal_fire', 'ride_lower', 'empty',
            *WALKS, *(f'aim_walk{d}_upper' for d in DIRS), *(f'lie_move{d}' for d in DIRS),
            'sit', 'lie_to_sit', 'sit_to_lie', *(f'sit_move{d}' for d in DIRS)}
LOOPS = (*WALKS, 'run_upper', 'run_lower', *(f'lie_move{d}' for d in DIRS), *(f'sit_move{d}' for d in DIRS))
PAIRS = (('hold_upper', 'hold_lower'), ('run_upper', 'run_lower'), ('crouch_upper', 'crouch_lower'),
         *((f'walk{d}_upper', f'walk{d}_lower') for d in DIRS),
         *((f'crouch_walk{d}_upper', f'crouch_walk{d}_lower') for d in DIRS))
# model px -> m
PX = sp.SCALE / 16
# hand / foot world speed limit, m/s (sprint hand ~ 5)
SPEED_MAX = 9.0
# lowest foot end above the floor / below it, model px
HOVER_MAX = {'hold_lower': 2.5, 'walk_lower': 7.0, 'walk_back_lower': 7.0, 'walk_left_lower': 7.0,
             'walk_right_lower': 7.0, 'run_lower': 7.0}
SINK_MAX = 0.6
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


def keys(track):
    return [v if isinstance(v, list) else v.get('post', v.get('vector'))
            for _, v in sorted(((t, v) for t, v in track.items() if t not in ('vector', 'easing')),
                               key=lambda kv: float(kv[0]))]


def body_track(clip):
    return [(-v[0] / 16, v[1] / 16, v[2] / 16) for v in keys(clip['bones']['body']['position'])]


class Pair:
    """Upper + lower clip of a set played at one loop phase (AHF stride: both by the same walk position)."""

    def __init__(self, anims, upper, lower):
        self.up, self.lo = Clip(anims[upper]['bones']), Clip(anims[lower]['bones'])
        self.nu = len(self.up.tracks['torso']['rotation'])
        self.body = body_track(anims[lower])

    def joints(self, phase):
        """model px joints, BodyRenderer: torso / arms from the upper clip, legs + hip from the lower"""
        ku = int(phase * self.nu) % self.nu
        kl = int(phase * len(self.body)) % len(self.body)
        body = self.body[kl]
        t = sp.tr(np.r_[-body[0], -body[1], body[2]] * 16 / sp.SCALE)
        lower = self.up.part('torso', ku, 0.0)
        conj = (lower @ sp.tr(sp.WAIST_C) @ self.up.bend('torso_bend', ku, 0.0, False) @ sp.tr(-sp.WAIST_C)
                @ np.linalg.inv(lower))
        out = {}
        for limb in ('right_arm', 'left_arm', 'right_leg', 'left_leg'):
            arm = limb.endswith('arm')
            c, k = (self.up, ku) if arm else (self.lo, kl)
            part = (t @ conj if arm else t) @ c.part(limb, k, 0.0)
            cc = np.array([sp.CUBE_X[limb], 4.0 if arm else 6.0, 0])
            end = part @ sp.tr(cc) @ c.bend(limb + '_bend', k, 0.0, True) @ sp.tr(-cc)
            out[limb + '_end'] = (end @ np.r_[sp.CUBE_X[limb], 10 if arm else 12, 0, 1])[:3]
        return out


class A3PoseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sets = {s: json.loads((sp.OUT / f'{s}.json').read_text())['animations'] for s in SETS}

    def test_clip_names(self):
        for s, anims in self.sets.items():
            self.assertEqual(REQUIRED - set(anims), set(), s)

    def test_retarget_segments(self):
        """MC segment axes == A3 segment directions (Blender), per tick"""
        par, piv, rel = a3.skeleton()
        for name in ('AmovPercMwlkSlowWrflDf', 'AmovPknlMstpSrasWrflDnon', 'AmovPpneMstpSrasWrflDnon'):
            src = a3.Source(a3.load(name), True)
            for k in range(0, len(src.Pb), max(1, len(src.Pb) // 6)):
                G = src.pose(k)
                for bone, (s, child, axis) in a3.SOURCES.items():
                    if child is None:
                        continue
                    want = src.Wb[k][a3.IDX[s]] @ (a3.M @ (piv[a3.IDX[child]] - piv[a3.IDX[s]]))
                    got = G[bone][:3, :3] @ axis
                    self.assertGreater(want @ got / np.linalg.norm(want), 1 - 1e-9, f'{name} {bone}')

    def test_fire_kicks_and_returns(self):
        """one-shots start and end on their base pose, the kick bends the chest"""
        base = {'normal_fire_upper': 'hold_upper', 'aim_fire_upper': 'aim_upper', 'crouch_aim_fire_upper': 'crouch_aim_upper'}
        for s, anims in self.sets.items():
            for fire, hold in base.items():
                f, h = anims[fire]['bones'], anims[hold]['bones']
                for b in ('torso', 'right_arm', 'left_arm', 'head'):
                    kf, kh = np.array(keys(f[b]['rotation'])), np.array(keys(h[b]['rotation']))
                    self.assertLess(np.abs(kf[0] - kh[0]).max(), 1.5, (s, fire, b))
                    self.assertLess(np.abs(kf[-1] - kf[0]).max(), 1.5, (s, fire, b))
                kick = np.array(keys(f['torso_bend']['rotation']))
                self.assertGreater(np.abs(kick - kick[0]).max(), 0.5, (s, fire))

    def test_loop_closure(self):
        """the step from the last key to the first is no bigger than the clip's largest step"""
        for s, anims in self.sets.items():
            for name in LOOPS:
                clip = anims[name]
                self.assertTrue(clip.get('loop'), (s, name))
                for b, ch in clip['bones'].items():
                    for c, tr in ch.items():
                        v = np.array(keys(tr), float)
                        if len(v) < 3:
                            continue
                        step = np.abs(np.diff(np.r_[v, v[:1]], axis=0)).max(axis=1)
                        self.assertLessEqual(step[-1], 1.4 * step[:-1].max() + 1.0, (s, name, b, c, step[-1]))

    def sweep(self, p, keys_, steps):
        pts = [p.joints(k / steps) for k in range(steps + 1)]
        return max(np.linalg.norm(b[key] - a[key]) * PX * sp.TICK
                   for a, b in zip(pts, pts[1:]) for key in keys_)

    def test_joint_speeds(self):
        """drawn fist / foot speed per own tick under SPEED_MAX (m/s)"""
        for s, anims in self.sets.items():
            for up, lo in PAIRS:
                p = Pair(anims, up, lo)
                if len(p.body) == 1 and p.nu == 1:
                    continue
                arms = self.sweep(p, ('right_arm_end', 'left_arm_end'), max(p.nu, 2))
                feet = self.sweep(p, ('right_leg_end', 'left_leg_end'), max(len(p.body), 2))
                self.assertLess(arms, SPEED_MAX, (s, up, arms))
                self.assertLess(feet, SPEED_MAX, (s, lo, feet))

    def test_feet_floor(self):
        """lowest drawn foot end (model px, floor at 24 - lift): never through, hovering within HOVER_MAX"""
        for s, anims in self.sets.items():
            for up, lo in PAIRS:
                if lo not in HOVER_MAX:
                    continue
                p = Pair(anims, up, lo)
                n = max(len(p.body), 2)
                low = [max(p.joints(k / n)['right_leg_end'][1], p.joints(k / n)['left_leg_end'][1]) for k in range(n)]
                self.assertLess(max(low), 24 + SINK_MAX, (s, lo, max(low)))
                self.assertGreater(min(low), 24 - HOVER_MAX[lo], (s, lo, min(low)))


class Gait(unittest.TestCase):
    def test_one_cycle_per_loop(self):
        """A3 run / walk loops hold 2 gait cycles (one MC stride plays one loop): kept 1; sprint already 1"""
        self.assertEqual(a3.gait_cycles(a3.load('AmovPercMrunSlowWrflDf', 'rifle')), 2)
        self.assertEqual(a3.gait_cycles(a3.load('AmovPercMevaSlowWrflDf', 'rifle')), 1)
        self.assertEqual(a3.gait_cycles(a3.load('AmovPercMwlkSlowWrflDr', 'rifle')), 5)
        s = a3.Source(a3.load('AmovPercMrunSlowWrflDf', 'rifle'), True, gait=True)
        self.assertEqual(len(s.Pb), 14)
        self.assertLess(np.abs(s.Wb[0] - a3.Source(a3.load('AmovPercMrunSlowWrflDf', 'rifle'), True,
                                                   gait=True).Wb[0]).max(), 1e-9)

    def test_directional_clips_share_the_run_move_and_carry_a_stride_rate(self):
        src = a3.gun_sources('rifle', 'rfl')
        doc = json.loads((a3.sp.OUT / 'rifle_default.json').read_text())['animations']
        for sfx in DIRS:
            self.assertIn('Mrun', src[f'walk{sfx}_lower'])
            self.assertEqual(src[f'walk{sfx}_upper'], src[f'walk{sfx}_lower'])
            self.assertEqual(doc[f'walk{sfx}_upper']['stride_rate'], doc[f'walk{sfx}_lower']['stride_rate'])
            self.assertEqual(doc[f'walk{sfx}_lower']['stride_rate'], a3.RATE_SLOW if sfx else a3.RATE, sfx)


def chest_yaw(G):
    """deg, + = right shoulder back"""
    s = (G['chest'] @ np.r_[a3.SHOULDER['right'], 1] - G['chest'] @ np.r_[a3.SHOULDER['left'], 1])[:3]
    return math.degrees(math.atan2(s[1], -s[0]))


class Frame(unittest.TestCase):
    """A3 model frame kept: +Z (Blender -Y) = look"""

    @classmethod
    def setUpClass(cls):
        cls.clips = a3.gun_set('rifle_default')

    def test_stand_blade(self):
        self.assertAlmostEqual(chest_yaw(self.clips['aim_upper']['frames'][0]), 27.0, delta=5.0)

    def test_prone_lies_along_the_look(self):
        G = self.clips['lie_aim']['frames'][0]
        spine = (G['chest'] @ np.r_[a3.NECK, 1] - G['body'] @ np.r_[a3.HIP, 1])[:3]
        heading = math.degrees(math.atan2(-spine[0], -spine[1]))
        self.assertLess(abs(heading), 20.0)
        self.assertLess(abs(spine[2]) / np.linalg.norm(spine), 0.45)

    def test_strafe_turns_the_pelvis_into_the_travel(self):
        def hip_yaw(name):
            out = []
            for G in self.clips[name]['frames']:
                s = (G['right_leg'] @ np.r_[a3.LEG_HIP['right'], 1] - G['left_leg'] @ np.r_[a3.LEG_HIP['left'], 1])[:3]
                out.append(math.degrees(math.atan2(s[1], -s[0])))
            return float(np.mean(out))
        self.assertLess(hip_yaw('walk_left_lower'), -25.0)
        self.assertGreater(hip_yaw('walk_right_lower'), 25.0)

    def test_no_gun_channel(self):
        doc = json.loads((sp.OUT / 'rifle_default.json').read_text())['animations']
        for name, clip in doc.items():
            if name not in sp.KEEP:
                self.assertNotIn('right_item', clip['bones'], name)

    def test_stance_deltas_rebuild_the_target(self):
        """reference channels + delta == target channels (rotation premultiplied)"""
        name, target, ref, lying, bones = a3.STANCE_DELTA[0]
        t, r = a3.stance_pose(target, lying), a3.stance_pose(ref, lying)
        delta, _ = a3.stance_delta(t, r, lying, bones, np.eye(4))
        pt, pr = sp.Pose(t, None, 1.0, False), sp.Pose(r, None, 1.0, False)
        for b in bones:
            d = zyx(*(math.radians(x) for x in delta[b][0]))[:3, :3]
            self.assertLess(np.abs(d @ pr.ch[b][0] - pt.ch[b][0]).max(), 1e-6, b)


if __name__ == '__main__':
    unittest.main()


def test_mirror_frame_swaps_sides():
    import numpy as np
    from malib import a3_pose as a
    G = a.build_frames(a.Source(a.load('AmovPercMstpSrasWrflDnon', 'rifle'), True))[0]
    M = a.mirror_frame(G)
    twice = a.mirror_frame(M)
    for k in G:
        assert np.allclose(G[k], twice[k], atol=1e-9), k
    wr = (G['right_forearm'] @ np.r_[a.WRIST['right'], 1])[:3]
    wl = (M['left_forearm'] @ np.r_[a.WRIST['left'], 1])[:3]
    assert np.allclose(wl, wr * [-1, 1, 1], atol=1e-9)


def test_strafe_camera_curves_are_closed_and_rotation_means_removed():
    import numpy as np
    from malib import a3_camera
    for name, c in a3_camera.curves().items():
        for k in ('roll', 'pitch'):
            assert abs(np.mean(c[k])) < 1e-3, (name, k)
        assert all(len(v) == a3_camera.N for v in c.values())
        assert abs(c['x'][0] - c['x'][-1]) < 0.02, name
