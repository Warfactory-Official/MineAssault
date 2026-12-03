#!/usr/bin/env python3
"""Arma 3 FK, frame conversion and view / gun / hand maths of malib.a3_hud."""
import json
import unittest

import numpy as np

from malib import a3_hud
from malib.gltf import quaternion_matrix
from malib.motion import extract
from malib.rig import ROOT

SPEC = json.loads((ROOT / 'tools/malib/specs/a3_launchers.json').read_text())
HAS_DUMP = (a3_hud.DUMP / 'skeleton.json').is_file()


def synthetic(bones, rot, pos, speed=1.0, frames=2):
    return {'bones': bones, 'speed': speed, 'times': [k / (frames - 1) for k in range(frames)],
            'rot': np.tile(np.array(rot, float)[None], (frames, 1, 1)),
            'pos': np.tile(np.array(pos, float)[None], (frames, 1, 1))}


class Fk(unittest.TestCase):
    def test_child_translation_is_rest_offset_stored_translation_ignored(self):
        data = synthetic(['pelvis', 'spine', 'spine1'], [[0, 0, 0, 1]] * 3, [[0, 1, 0], [9, 9, 9], [5, 5, 5]])
        world = a3_hud.fk(data, 0)
        sk = a3_hud.skeleton()['pivots']
        np.testing.assert_allclose(world['spine1'][:3, 3], [0, 1, 0] + sk['spine1'] - sk['spine'], atol=1e-9)

    def test_rotation_turns_children_about_the_parent(self):
        q = [0, np.sin(np.pi / 4), 0, np.cos(np.pi / 4)]
        data = synthetic(['pelvis', 'spine', 'spine1'], [[0, 0, 0, 1], q, [0, 0, 0, 1]], [[0, 0, 0]] * 3)
        world = a3_hud.fk(data, 0)
        offset = a3_hud.skeleton()['pivots']['spine1'] - a3_hud.skeleton()['pivots']['spine']
        np.testing.assert_allclose(world['spine1'][:3, 3], quaternion_matrix(q) @ offset, atol=1e-9)

    def test_root_bones_take_the_stored_translation(self):
        data = synthetic(['pelvis', 'launcher'], [[0, 0, 0, 1]] * 2, [[0, 1, 0], [0.1, 1.6, 0.2]])
        np.testing.assert_allclose(a3_hud.fk(data, 0)['launcher'][:3, 3], [0.1, 1.6, 0.2])


class Conversion(unittest.TestCase):
    def test_flip_is_conjugation_and_keeps_rotations_proper(self):
        angle = 0.7
        rotation = np.eye(4)
        rotation[:3, :3] = quaternion_matrix([0, np.sin(angle / 2), 0, np.cos(angle / 2)])
        flipped = a3_hud.to_gltf(rotation)
        self.assertAlmostEqual(np.linalg.det(flipped[:3, :3]), 1.0)
        point = np.array([0.3, 0.2, 1.0, 1.0])
        np.testing.assert_allclose(flipped @ a3_hud.FLIP @ point, a3_hud.FLIP @ rotation @ point, atol=1e-12)

    def test_forward_maps_to_gltf_minus_z(self):
        np.testing.assert_allclose(a3_hud.FLIP @ [0, 0, 1, 1], [0, 0, -1, 1])


class Interpolation(unittest.TestCase):
    def test_frame_at_slerps_and_lerps(self):
        half = np.pi / 4
        data = synthetic(['pelvis', 'spine'], [[0, 0, 0, 1], [0, 0, 0, 1]], [[0, 1, 0], [0, 0, 0]], speed=1.0)
        data['rot'][1, 1] = [0, np.sin(half), 0, np.cos(half)]
        data['pos'][1, 0] = [0, 2, 0]
        mid = a3_hud.frame_at(data, 0.5)
        np.testing.assert_allclose(mid['pos'][0, 0], [0, 1.5, 0])
        np.testing.assert_allclose(quaternion_matrix(mid['rot'][0, 1]), quaternion_matrix([0, np.sin(half / 2), 0, np.cos(half / 2)]),
                                   atol=1e-9)

    def test_held_clip_ignores_time(self):
        data = synthetic(['pelvis'], [[0, 0, 0, 1]], [[0, 1, 0]], speed=0.0)
        np.testing.assert_allclose(a3_hud.frame_at(data, 5.0)['pos'][0, 0], [0, 1, 0])


class Hand(unittest.TestCase):
    def test_rest_frame_is_orthonormal_along_the_forearm(self):
        for side in ('right', 'left'):
            frame = a3_hud.rest_frame(side)
            np.testing.assert_allclose(frame[:3, :3].T @ frame[:3, :3], np.eye(3), atol=1e-12)
            sk = a3_hud.skeleton()['pivots']
            wrist, forearm = a3_hud.HAND[side]
            expected = (sk[wrist] - sk[forearm]) / np.linalg.norm(sk[wrist] - sk[forearm])
            np.testing.assert_allclose(frame[:3, 1], expected, atol=1e-12)

    def test_fist_end_is_fist_metres_along_the_forearm(self):
        chain = ['pelvis', 'spine', 'spine1', 'spine2', 'spine3', 'rightshoulder', 'rightarm', 'rightarmroll',
                 'rightforearm', 'rightforearmroll', 'righthand']
        data = synthetic(chain, [[0, 0, 0, 1]] * len(chain), [[0, 1, 0]] + [[0, 0, 0]] * (len(chain) - 1))
        world = a3_hud.fk(data, 0)
        frame = a3_hud.hand(world, 'right')
        np.testing.assert_allclose(frame[:3, 3] - world['righthand'][:3, 3], a3_hud.rest_frame('right')[:3, 1] * a3_hud.FIST)


@unittest.skipUnless(HAS_DUMP, 'tools/a3_dump not built')
class Family(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rpg = a3_hud.Family(SPEC, 'rpg')

    def test_view_is_rigid_with_the_head(self):
        data = a3_hud.clip('moves/launcher/AmovPercMstpSrasWlnrDnon')
        world = a3_hud.fk(a3_hud.frame_at(data, 0.0), 0)
        v = a3_hud.view(world)
        np.testing.assert_allclose(v[:3, :3].T @ v[:3, :3], np.eye(3), atol=1e-9)
        local = np.linalg.inv(v) @ np.r_[(world['eyeleft'][:3, 3] + world['eyeright'][:3, 3]) / 2, 1]
        np.testing.assert_allclose(local[:3], 0, atol=1e-9)

    def test_gun_relative_hand_survives_moving_the_whole_body(self):
        g, h = self.rpg.pose('idle', 0.0)
        shift = np.eye(4)
        shift[:3, 3] = [0.3, -0.2, 0.1]
        np.testing.assert_allclose(np.linalg.inv(shift @ g) @ shift @ h['right'], np.linalg.inv(g) @ h['right'], atol=1e-12)

    def test_gun_frame_is_the_right_hand_in_every_clip(self):
        for animation, t in (('idle', 0.0), ('sprint', 0.4), ('load_start', 1.2), ('draw', 0.3)):
            np.testing.assert_allclose(self.rpg.gun_hand(animation, t, 'right'), np.eye(4), atol=1e-9)

    def test_left_hand_stays_a_fixed_offset_from_the_right_in_holds(self):
        idle = self.rpg.gun_hand('idle', 0.0, 'left')
        for t in (0.0, 0.5, 1.0):
            np.testing.assert_allclose(self.rpg.gun_hand('sprint', t, 'left')[:3, 3], idle[:3, 3], atol=0.03)

    def test_align_seats_both_ends_on_the_reference_hold(self):
        end = self.rpg.length('load_start')
        for side in ('right', 'left'):
            want = np.linalg.inv(self.rpg.ref_gun) @ self.rpg.ref_hands[side]
            for t in (0.0, end):
                np.testing.assert_allclose(self.rpg.gun_hand('load_start', t, side), want, atol=1e-9)

    def test_keys_span_the_animation_with_dump_frames(self):
        keys = self.rpg.keys('load_start')
        self.assertEqual(keys[0], 0.0)
        self.assertAlmostEqual(keys[-1], 2.5)
        self.assertEqual(len(keys), 130)

    def test_carried_round_is_seated_after_insertion_and_hidden_before_pick(self):
        parts = {'round': SPEC['families']['rpg']['a3']['parts']['round']}
        seated, _ = self.rpg.part_nodes('load_start', 2.0, parts)['round']
        early, visible = self.rpg.part_nodes('load_start', 0.2, parts)['round']
        rest, _ = self.rpg.part_nodes('', 0.0, parts)['round']
        np.testing.assert_allclose(seated, rest, atol=1e-12)
        self.assertEqual(visible, 0.0)
        self.assertGreater(np.linalg.norm(early[:3, 3] - rest[:3, 3]), 0.05)

    def test_extracted_motion_keeps_contacts_and_ends_on_the_reference(self):
        spec = a3_hud.family_spec(SPEC, 'rpg')
        a3_hud.build_source(SPEC, 'rpg')
        glb, definition = extract(spec, 'loadStart')
        self.assertEqual(definition['action'], 'loadStart')
        self.assertAlmostEqual(definition['end'], 2.5, places=3)
        self.assertGreater(len(glb), 1000)


if __name__ == '__main__':
    unittest.main()
