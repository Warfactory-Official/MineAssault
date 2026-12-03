"""malib/a3_pose.py: retarget segments == A3 segments, IK keeps joints + lengths, hands on the gun, emitted channels
drawn through the AHF BodyRenderer emulation (`Clip`): feet on the floor, joint speeds, loop closure."""
from __future__ import annotations

import json
import math
import unittest

import numpy as np

from malib import a3_pose as a3
from malib import pose_core as sp

SETS = ('rifle_default', 'pistol_default', 'rpg')
REQUIRED = {'hold_upper', 'aim_upper', 'walk_upper', 'run_upper', 'crouch_walk_upper', 'normal_fire_upper',
            'aim_fire_upper', 'crouch_upper', 'crouch_aim_upper', 'crouch_normal_fire_upper', 'crouch_aim_fire_upper',
            'hold_lower', 'walk_lower', 'walk_back_lower', 'walk_left_lower', 'walk_right_lower', 'run_lower',
            'crouch_lower', 'crouch_walk_lower', 'crouch_walk_back_lower', 'crouch_walk_left_lower',
            'crouch_walk_right_lower', 'lie', 'lie_aim', 'lie_aim_fire', 'lie_normal_fire', 'lie_move', 'ride_lower',
            'empty'}
LOOPS = ('walk_upper', 'run_upper', 'crouch_walk_upper', 'walk_lower', 'walk_back_lower', 'walk_left_lower',
         'walk_right_lower', 'run_lower', 'crouch_walk_lower', 'crouch_walk_back_lower', 'crouch_walk_left_lower',
         'crouch_walk_right_lower', 'lie_move')
PAIRS = (('hold_upper', 'hold_lower'), ('walk_upper', 'walk_lower'), ('run_upper', 'run_lower'),
         ('walk_upper', 'walk_back_lower'), ('walk_upper', 'walk_left_lower'), ('walk_upper', 'walk_right_lower'),
         ('crouch_walk_upper', 'crouch_walk_lower'), ('crouch_upper', 'crouch_lower'))
# model px -> m
PX = sp.SCALE / 16
# hand / foot world speed limit, m/s (sprint hand ~ 5)
SPEED_MAX = 9.0
# lowest foot end above the floor / below it, model px
HOVER_MAX = {'hold_lower': 2.5, 'walk_lower': 3.5, 'walk_back_lower': 3.5, 'walk_left_lower': 3.5,
             'walk_right_lower': 3.5, 'run_lower': 7.0}
SINK_MAX = 0.6
TORSO = {'chest': (np.array([-4.0, 0, -2]), np.array([4.0, 6, 2])), 'body': (np.array([-4.0, 6, -2]), np.array([4.0, 12, 2]))}
TORSO_SKIN = 2.0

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
    """Upper + lower clip of a set played at one loop phase (AHF PhasedClip: both by the same walk position)."""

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

    def gun_frames(self, set_name, clip):
        gun, tok, cat, bone = a3.GUN_SETS[set_name]
        s = a3.Source(a3.load(a3.gun_sources(cat, tok)[clip], cat), True, bone)
        free = a3.support_free(s)
        return gun, s, a3.hold_gun(a3.build_frames(s, gun), gun, False, clip in a3.AIMED, free), free

    def test_joints_connected_rigid(self):
        """both arm parts share the elbow, bone lengths == rest after the gun IK"""
        for set_name in SETS:
            for clip in ('hold_upper', 'walk_upper', 'crouch_aim_upper'):
                _, _, frames, _ = self.gun_frames(set_name, clip)
                for G in frames:
                    for side in a3.SIDE:
                        s0, e0, w0 = sp.ARM_POINTS[side]
                        elbow = (G[side + '_arm'] @ np.r_[e0, 1])[:3]
                        self.assertLess(np.linalg.norm(elbow - (G[side + '_forearm'] @ np.r_[e0, 1])[:3]), 1e-6)
                        wrist = (G[side + '_forearm'] @ np.r_[w0, 1])[:3]
                        shoulder = (G[side + '_arm'] @ np.r_[s0, 1])[:3]
                        self.assertAlmostEqual(np.linalg.norm(wrist - elbow), np.linalg.norm(w0 - e0), 6)
                        self.assertAlmostEqual(np.linalg.norm(elbow - shoulder), np.linalg.norm(e0 - s0), 6)

    def test_hands_on_gun(self):
        """right wrist on the gun origin, left on its A3 gun-frame point (reach pull <= 4 cm); `Pose.clear` moves < 0.5 px"""
        for set_name in SETS:
            for clip in ('hold_upper', 'aim_upper', 'walk_upper', 'run_upper', 'crouch_upper', 'crouch_aim_upper'):
                gun, s, frames, free = self.gun_frames(set_name, clip)
                for k, G in enumerate(frames):
                    wr = (G['right_forearm'] @ np.r_[a3.WRIST['right'], 1])[:3]
                    self.assertLess(np.linalg.norm(wr - G['gun'][:3, 3]), 0.04, (set_name, clip, k))
                    if not free:
                        want = G['gun'][:3, 3] + G['gun'][:3, :3] @ frames.left_local[k]
                        wl = (G['left_forearm'] @ np.r_[a3.WRIST['left'], 1])[:3]
                        self.assertLess(np.linalg.norm(wl - want), 0.04, (set_name, clip, k))
                with a3.clear_probe() as drops:
                    for G in frames:
                        sp.Pose(G, gun, 0.0, clip in a3.AIMED)
                self.assertLess(max(np.linalg.norm(d) for d in drops), 0.5, (set_name, clip))

    def test_limbs_clear_of_torso(self):
        """elbows / fists outside the torso halves (rest boxes in the chest / body frames) by TORSO_SKIN px"""
        for set_name in SETS:
            for clip in ('hold_upper', 'aim_upper', 'walk_upper', 'run_upper', 'crouch_upper', 'crouch_aim_upper'):
                _, _, frames, _ = self.gun_frames(set_name, clip)
                for G in frames:
                    for side in a3.SIDE:
                        for bone, pt in ((side + '_arm', sp.ARM_POINTS[side][1]), (side + '_forearm', sp.ARM_POINTS[side][2])):
                            world = (G[bone] @ np.r_[pt, 1])[:3]
                            for part, (lo, hi) in TORSO.items():
                                q = (sp.F_INV @ (np.linalg.inv(G[part]) @ np.r_[world, 1]))[:3]
                                depth = np.minimum(q - lo, hi - q).min()
                                self.assertLess(depth, TORSO_SKIN, (set_name, clip, bone, part))

    def test_fire_kicks_and_returns(self):
        """one-shots start and end on their base pose, the kick moves the right arm"""
        base = {'normal_fire_upper': 'hold_upper', 'aim_fire_upper': 'aim_upper', 'crouch_aim_fire_upper': 'crouch_aim_upper'}
        for s, anims in self.sets.items():
            for fire, hold in base.items():
                f, h = anims[fire]['bones'], anims[hold]['bones']
                for b in ('torso', 'right_arm', 'left_arm', 'head'):
                    kf, kh = np.array(keys(f[b]['rotation'])), np.array(keys(h[b]['rotation']))
                    self.assertLess(np.abs(kf[0] - kh[0]).max(), 1.5, (s, fire, b))
                    self.assertLess(np.abs(kf[-1] - kf[0]).max(), 1.5, (s, fire, b))
                kick = np.array(keys(f['right_arm']['rotation']))
                self.assertGreater(np.abs(kick - kick[0]).max(), 1.5, (s, fire))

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

    def test_strafe_lowers_use_the_walk_moves_and_stride_rates(self):
        src = a3.gun_sources('rifle', 'rfl')
        for sfx in ('_back', '_left', '_right'):
            self.assertIn('Mwlk', src[f'walk{sfx}_lower'])
        doc = json.loads((a3.sp.OUT / 'rifle_default.json').read_text())['animations']
        for name, rate in a3.STRIDE_RATE.items():
            self.assertEqual(doc[name]['stride_rate'], rate, name)

    def test_aim_chest(self):
        """aimed standing upper: chest AIM_CHEST_YAW right of the barrel, lean <= AIM_LEAN_MAX"""
        src = a3.gun_sources('rifle', 'rfl')
        s = a3.Source(a3.load(src['aim_upper'], 'rifle'), True, 'weapon')
        fr = a3.hold_gun(a3.build_frames(s, 'rifle', False), 'rifle', False, True, a3.support_free(s),
                         a3.seat_of('rifle', 'aim_upper'), a3.blade_of('rifle', 'aim_upper'))
        G = fr[0]
        yaw = math.degrees(sp.yaw_of(G['chest'][:3, :3] @ a3.FWD) - sp.yaw_of(G['gun'][:3, 0]))
        lean = math.degrees(math.acos(float((G['chest'][:3, :3] @ a3.Z)[2])))
        self.assertAlmostEqual(yaw, a3.AIM_CHEST_YAW['rifle'], delta=3.0)
        self.assertLessEqual(lean, a3.AIM_LEAN_MAX + 0.5)

    def test_gun_seat(self):
        """every non-sprint upright upper of the generated sets: rifle butt in front of the chest at the right pocket,
        pistol grip >= 0.45 m ahead of the chest (arms out), barrel level on the look, grip within the game arm's reach"""
        for set_name, point in (('rifle_default', a3.BUTT_POINT), ('pistol_default', (0.0, 0.0, 0.0))):
            clips = a3.gun_set(set_name)
            for name in ('hold_upper', 'aim_upper', 'walk_upper', 'crouch_upper', 'crouch_aim_upper',
                         'crouch_walk_upper', 'aim_fire_upper'):
                G = clips[name]['frames'][0]
                p = (np.linalg.inv(G['chest']) @ G['gun'] @ np.r_[point, 1])[:3]
                if set_name == 'rifle_default':
                    self.assertLess(p[1], -0.125, f'{set_name} {name} butt behind the chest front {p}')
                else:
                    self.assertLess(p[1], -0.45, f'{set_name} {name} grip tucked {p}')
                self.assertGreater(-G['gun'][1, 0], 0.98, f'{set_name} {name} barrel off the look')
                sh = (G['chest'] @ np.r_[a3.GAME_SHOULDER['right'], 1])[:3]
                self.assertLess(np.linalg.norm(G['gun'][:3, 3] - sh), a3.GAME_REACH, f'{set_name} {name} grip out of reach')

    def test_prone_directions(self):
        anims = json.loads((sp.OUT / 'rifle_default.json').read_text())['animations']
        for n in ('lie_move_back', 'lie_move_left', 'lie_move_right'):
            self.assertIn(n, anims)


if __name__ == '__main__':
    unittest.main()


def test_mirror_frame_swaps_hands_and_keeps_gun_handed():
    import numpy as np
    from malib import a3_pose as a, pose_core as sp
    src = a.Source(a.load('AmovPercMstpSlowWrflDnon', 'rifle'), True, 'weapon')
    G = a.hold_gun(a.build_frames(src, 'rifle'), 'rifle', False, False, a.support_free(src))[0]
    M = a.mirror_frame(G)
    twice = a.mirror_frame(M)
    for k in G:
        assert np.allclose(G[k], twice[k], atol=1e-9), k
    wr = (G['right_forearm'] @ np.r_[a.WRIST['right'], 1])[:3]
    wl = (M['left_forearm'] @ np.r_[a.WRIST['left'], 1])[:3]
    assert np.allclose(wl, wr * [-1, 1, 1], atol=1e-9)
    assert np.linalg.det(M['gun'][:3, :3]) > 0.99
    assert np.allclose(M['gun'][:3, 0], G['gun'][:3, 0] * [-1, 1, 1])


def test_strafe_camera_curves_are_closed_and_rotation_means_removed():
    import numpy as np
    from malib import a3_camera
    for name, c in a3_camera.curves().items():
        for k in ('roll', 'pitch'):
            assert abs(np.mean(c[k])) < 1e-3, (name, k)
        assert all(len(v) == a3_camera.N for v in c.values())
        assert abs(c['x'][0] - c['x'][-1]) < 0.02, name
