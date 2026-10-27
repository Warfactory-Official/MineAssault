#!/usr/bin/env python3
"""Contact-relative motion extraction (malib.motion) on a synthetic source."""
import json
import tempfile
from pathlib import Path
import unittest

import numpy as np

from malib.gltf import Gltf, Writer, quaternion_matrix
from malib.motion import ease_splices, extract
from malib.rig import feed_lips


def source_glb(path):
    """Gun 'carrier' yaws 90 deg about +Y over 1 s; right arm rides it, fist on the yaw axis; left fist static at x=5."""
    doc = {'asset': {'version': '2.0'}, 'nodes': [
        {'name': 'carrier', 'children': [1]},
        {'name': 'arm_r', 'translation': [-10, -1, 0]},
        {'name': 'arm_l', 'translation': [-5, -1, 0]}]}
    writer = Writer(doc)
    times = writer.accessor([[0], [0.5], [1]], 'SCALAR', [0], [1])
    half = np.sqrt(0.5)
    eighth = [0, np.sin(np.pi / 8), 0, np.cos(np.pi / 8)]
    rotation = writer.accessor([[0, 0, 0, 1], eighth, [0, half, 0, half]], 'VEC4')
    doc['animations'] = [{'name': 'all', 'samplers': [{'input': times, 'output': rotation}],
                          'channels': [{'sampler': 0, 'target': {'node': 0, 'path': 'rotation'}}]}]
    doc['scenes'] = [{'nodes': [0, 2]}]
    path.write_bytes(writer.encode())


class MotionExtractTest(unittest.TestCase):
    def test_world_samples_animation_index_zero(self):
        with tempfile.TemporaryDirectory() as tmp:
            source_glb(Path(tmp) / 'source.glb')
            g = Gltf(Path(tmp) / 'source.glb')
            np.testing.assert_allclose(g.world(0, 1.0)[1][:3, 3], [0, -1, 10], atol=1e-5)

    def test_pivot_relative_weapon_and_hand_channels_in_metres(self):
        with tempfile.TemporaryDirectory() as temp:
            temp = Path(temp)
            source_glb(temp / 'source.glb')
            (temp / 'gun.json').write_text(json.dumps({'display': {'thirdPerson': {'scale': [2, 2, 2]}}}))
            spec = {'actions': {'inspect': [{'clip': 'all', 'start': 0, 'end': 1, 'speed': 1.5}]},
                    'motion': {'pack': str(temp / 'pack'), 'family': 'test:rifle'},
                    'source': {'model': str(temp / 'source.glb'), 'def': str(temp / 'gun.json'),
                               'forward': '+X', 'up': '+Y', 'weapon': 'carrier',
                               'hands': {'hand_right': 'arm_r', 'hand_left': 'arm_l'},
                               'contacts': {'grip_right': {'hand': 'hand_right'},
                                            'grip_left': {'hand': 'hand_left'}}}}
            glb, definition = extract(spec, 'inspect')
            (temp / 'motion.glb').write_bytes(glb)
            motion = Gltf(temp / 'motion.glb')

        metres = 0.09375 * 2
        self.assertEqual({'family': 'test:rifle', 'action': 'inspect', 'model': 'test:models/motions/rifle/inspect.glb',
                          'clip': 'inspect', 'start': 0.0, 'end': 1.0, 'speed': 1.5}, definition)
        self.assertEqual('mineassault-v2', motion.doc['extras']['mineassaultMotionNormalization']['canonicalFrame'])
        contact = motion.nodes[motion.slot('contact_grip_left')]
        # left fist (5,-1,0) - pivot (0,-1,0) = +5 source X = 5 canonical -Z
        np.testing.assert_allclose(contact['translation'], [0, 0, -5 * metres], atol=1e-6)
        # hand frame = canonical(source) x ARM_BASIS: forearm +Y = arm-model +X = source forward = canonical -Z
        np.testing.assert_allclose(quaternion_matrix(contact['rotation']) @ [0, 1, 0], [0, 0, -1], atol=1e-6)
        end = motion.world('inspect', 1.0)
        weapon = end[motion.slot('motion_weapon')]
        # source yaw +90 about +Y; canonical conjugation keeps the axis, pivot on the axis => no translation
        np.testing.assert_allclose(weapon[:3, :3], quaternion_matrix([0, np.sqrt(0.5), 0, np.sqrt(0.5)]),
                                   atol=1e-6)
        np.testing.assert_allclose(weapon[:3, 3], [0, 0, 0], atol=1e-6)
        right = end[motion.slot('motion_hand_right')]
        np.testing.assert_allclose(right[:3, 3], [0, 0, 0], atol=1e-6)
        left = end[motion.slot('motion_hand_left')]
        # hand channel = weapon child: world = static fist; its local = fist in the turned pivot frame
        np.testing.assert_allclose(left[:3, 3], [0, 0, -5 * metres], atol=1e-6)
        local = np.linalg.inv(weapon) @ left
        np.testing.assert_allclose(local[:3, 3], weapon[:3, :3].T @ [0, 0, -5 * metres], atol=1e-6)

    def test_window_from_mid_action_keeps_reference_contacts_and_start_offset(self):
        with tempfile.TemporaryDirectory() as temp:
            temp = Path(temp)
            source_glb(temp / 'source.glb')
            (temp / 'gun.json').write_text(json.dumps({'display': {'thirdPerson': {'scale': [2, 2, 2]}}}))
            spec = {'actions': {'turn': [{'clip': 'all', 'start': 0.5, 'end': 1}]},
                    'motion': {'pack': str(temp / 'pack'), 'family': 'test:rifle'},
                    'source': {'model': str(temp / 'source.glb'), 'def': str(temp / 'gun.json'),
                               'forward': '+X', 'up': '+Y', 'weapon': 'carrier',
                               'reference': {'clip': 'all', 'time': 0},
                               'hands': {'hand_right': 'arm_r', 'hand_left': 'arm_l'},
                               'contacts': {'grip_right': {'hand': 'hand_right'},
                                            'grip_left': {'hand': 'hand_left'}}}}
            glb, definition = extract(spec, 'turn')
            (temp / 'motion.glb').write_bytes(glb)
            motion = Gltf(temp / 'motion.glb')

        metres = 0.09375 * 2
        self.assertEqual(0.5, definition['end'])
        contact = motion.nodes[motion.slot('contact_grip_left')]
        np.testing.assert_allclose(contact['translation'], [0, 0, -5 * metres], atol=1e-6)
        start = motion.world('turn', 0)[motion.slot('motion_weapon')]
        # window opens 45 deg into the source yaw: offset from the reference kept
        np.testing.assert_allclose(start[:3, :3], quaternion_matrix([0, np.sin(np.pi / 8), 0, np.cos(np.pi / 8)]),
                                   atol=1e-6)

    def test_splice_gap_eased(self):
        rest, turned = np.array([0, 0, 0, 1.0]), np.array([0, np.sin(np.pi / 4), 0, np.cos(np.pi / 4)])
        samples = [(np.zeros(3), rest, np.ones(3)), (np.zeros(3), rest, np.ones(3)),
                   (np.array([3.0, 0, 0]), turned, np.ones(3)), (np.array([3.0, 0, 0]), turned, np.ones(3))]
        times, (out,) = ease_splices(np.array([0, 0.1, 0.5, 0.6]), [samples], [2])
        np.testing.assert_allclose(times[:3], [0, 0.1, 0.1 + 0.4 / 12])
        self.assertEqual(15, len(out))
        steps = np.diff([s[0][0] for s in out[1:14]])
        self.assertTrue(steps[0] < steps[5] > steps[-1])
        np.testing.assert_allclose(out[7][0], [1.5, 0, 0], atol=1e-9)
        np.testing.assert_allclose(out[7][1], [0, np.sin(np.pi / 8), 0, np.cos(np.pi / 8)], atol=1e-9)


    def test_feed_lips_not_curved_mag_bounds(self):
        # mm, metres 1e-3: lips z -30..30 at y 0, curve sweeps forward to z -150 at y -200
        lips = [[x, y, z] for x in (-10, 10) for y in (0, -15) for z in (-30, 30)]
        curve = [[x, -200, z] for x in (-10, 10) for z in (-150, -90)]
        np.testing.assert_allclose(feed_lips(np.array(lips + curve, float), 1e-3), [0, 0, 0])

    def test_feed_lips_side_magazine_leads_along_insert(self):
        # mm, metres 1e-3: left-side mag inserted +X, feed end x 0..15, body out to x -200
        mag = [[x, y, z] for x in (-200, 0, 15) for y in (-10, 10) for z in (-20, 20)]
        np.testing.assert_allclose(feed_lips(np.array(mag, float), 1e-3, '+X'), [15, 0, 0])
        np.testing.assert_allclose(feed_lips(np.array(mag, float) * (1, -1, 1), 1e-3, '-Y')[1], -10)


if __name__ == '__main__':
    unittest.main()
