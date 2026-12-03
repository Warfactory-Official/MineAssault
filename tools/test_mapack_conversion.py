#!/usr/bin/env python3
"""Safety checks for candidate-only MAPack conversion helpers."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import json

import mapack_conversion
from malib import recoilfacts, tacz as tacz_to_mapack


class MapackConversionSafetyTest(unittest.TestCase):
    def test_recoil_curves_become_facts_and_a_shape_character(self):
        with tempfile.TemporaryDirectory() as tmp:
            gun = Path(tmp) / 'p/mineassault/ns/guns/gun/ak.json'
            gun.parent.mkdir(parents=True)
            gun.write_text(json.dumps({'action': 'closed', 'massKg': 3.3, 'flash': 'rifle', 'recoil': {
                'pitch': [{'time': 0, 'value': [0, 0]}, {'time': 0.05, 'value': [1, 3]}], 'yaw': [], 'ads': 0.8}}))
            self.assertEqual(recoilfacts.convert(Path(tmp))[0]['definitions'], 1)
            self.assertEqual(json.loads(gun.read_text())['recoil'], {
                'mechanism': 'short_stroke', 'device': 'flash_hider', 'ads': 0.8, 'character': 'ns:gun/ak'})
            self.assertEqual(json.loads((Path(tmp) / 'p/mineassault/ns/recoils/gun/ak.json').read_text()),
                             {'shape': [[0, 0.0], [0.05, 1.0]]})

    def test_reversed_animation_reverses_sequence_and_toggles_segment_direction(self):
        source = [{'clip': 'draw_start', 'start': 0.0, 'end': 0.2, 'speed': 2.0},
                  {'clip': 'draw_end', 'start': 0.2, 'end': 0.5, 'speed': 1.0, 'reverse': True}]
        self.assertEqual(tacz_to_mapack.reversed_animation(source), [
            {'clip': 'draw_end', 'start': 0.2, 'end': 0.5, 'speed': 1.0, 'reverse': False},
            {'clip': 'draw_start', 'start': 0.0, 'end': 0.2, 'speed': 2.0, 'reverse': True},
        ])
        self.assertEqual(tacz_to_mapack.reversed_animation(
            {'clip': 'draw', 'start': 0.0, 'end': 0.4, 'speed': 1.0}),
            {'clip': 'draw', 'start': 0.0, 'end': 0.4, 'speed': 1.0, 'reverse': True})

    def test_tacz_unequip_uses_reversed_equip_and_empty_variant(self):
        gun = {'animations': {
            'draw': [{'clip': 'draw_a', 'start': 0.0, 'end': 0.2, 'speed': 1.0},
                     {'clip': 'draw_b', 'start': 0.2, 'end': 0.4, 'speed': 1.0}],
            'drawEmpty': {'clip': 'draw_empty', 'start': 0.0, 'end': 0.5, 'speed': 1.0},
            'holster': {'clip': 'unused', 'start': 0.0, 'end': 0.3, 'speed': 1.0},
        }}
        self.assertTrue(tacz_to_mapack.apply_tacz_reverse_unequip(gun))
        self.assertEqual([s['clip'] for s in gun['animations']['takedown']], ['draw_b', 'draw_a'])
        self.assertTrue(all(s['reverse'] for s in gun['animations']['takedown']))
        self.assertTrue(gun['animations']['takedownEmpty']['reverse'])
        self.assertEqual('unused', gun['animations']['holster']['clip'])

    def test_reviewed_viewmodel_z_changes_only_target_axis_and_checks_source(self):
        gun = {'viewmodel': {'base': {'translate': [-0.3, -1.6, 2.14]}}}
        source = tacz_to_mapack.set_reviewed_viewmodel_z(gun, 2.14, 2.0625)
        self.assertEqual(source, 2.14)
        self.assertEqual(gun['viewmodel']['base']['translate'], [-0.3, -1.6, 2.0625])
        with self.assertRaisesRegex(ValueError, 'changed from reviewed'):
            tacz_to_mapack.set_reviewed_viewmodel_z(gun, 2.14, 2.0)

    def test_reviewed_hip_z_offset_changes_only_hip_depth_and_checks_source(self):
        gun = {'pose': {'hip': {'offset': [0.02, -0.03, 0.0], 'gripNode': 'socket_righthand_pos'}}}
        source = tacz_to_mapack.set_reviewed_hip_z_offset(gun, 0.1)
        self.assertEqual(source, [0.02, -0.03, 0.0])
        self.assertEqual(gun['pose']['hip']['offset'], [0.02, -0.03, 0.1])
        self.assertEqual('socket_righthand_pos', gun['pose']['hip']['gripNode'])
        with self.assertRaisesRegex(ValueError, 'changed from reviewed'):
            tacz_to_mapack.set_reviewed_hip_z_offset(gun, 0.1)

    def test_reviewed_spas_base_orientation_stays_upright_and_checks_source(self):
        gun = {'viewmodel': {'base': {'rotate': [0.0, -90.0, 0.0]}}}
        source = tacz_to_mapack.reviewed_base_rotation(gun, [0.0, -90.0, 0.0])
        self.assertEqual(source, [0.0, -90.0, 0.0])
        self.assertEqual(gun['viewmodel']['base']['rotate'], [0.0, -90.0, 0.0])
        gun['viewmodel']['base']['rotate'][2] = -37.5
        with self.assertRaisesRegex(ValueError, 'changed from reviewed'):
            tacz_to_mapack.reviewed_base_rotation(gun, [0.0, -90.0, 0.0])

    def test_spas_ads_marker_rolls_are_removed_without_touching_positions(self):
        markers = [
            {'name': 'sight_aim', 'translation': [0.07, 0.33, -0.66],
             'rotation': [0.0, 0.0, -0.321439465, 0.946930129]},
            {'name': 'socket_iron_view', 'translation': [0.31, 0.02, 0.5],
             'rotation': [0.0, 0.0, -0.3214395, 0.9469301]},
        ]
        source_rolls = tacz_to_mapack.upright_spas_ads_markers({'nodes': markers})
        self.assertAlmostEqual(-37.5, source_rolls['sight_aim'], places=2)
        self.assertAlmostEqual(-37.5, source_rolls['socket_iron_view'], places=2)
        self.assertEqual([[0.0, 0.0, 0.0, 1.0]] * 2, [n['rotation'] for n in markers])
        self.assertEqual([[0.07, 0.33, -0.66], [0.31, 0.02, 0.5]], [n['translation'] for n in markers])

    def test_spas_aim_frame_refuses_geometry_or_unreviewed_rotation(self):
        with self.assertRaisesRegex(ValueError, 'must remain meshless'):
            tacz_to_mapack.upright_spas_ads_markers({'nodes': [
                {'name': 'sight_aim', 'mesh': 0}, {'name': 'socket_iron_view'}]})
        with self.assertRaisesRegex(ValueError, 'changed from reviewed'):
            tacz_to_mapack.upright_spas_ads_markers({'nodes': [
                {'name': 'sight_aim', 'rotation': [0.0, 0.0, 0.0, 1.0]},
                {'name': 'socket_iron_view', 'rotation': [0.0, 0.0, -0.3214395, 0.9469301]}]})

    def test_each_candidate_gets_a_new_incoming_directory(self):
        with tempfile.TemporaryDirectory() as temporary:
            incoming = Path(temporary)
            old_incoming = mapack_conversion.INCOMING
            try:
                mapack_conversion.INCOMING = incoming
                first = mapack_conversion.candidate_dir('tacz', 'test')
                second = mapack_conversion.candidate_dir('tacz', 'test')
            finally:
                mapack_conversion.INCOMING = old_incoming
            self.assertNotEqual(first, second)
            self.assertEqual(incoming, first.parent)
            self.assertEqual(incoming, second.parent)

    def test_glb_write_helper_refuses_tier_sources(self):
        root = Path(__file__).resolve().parents[1]
        result = subprocess.run([
            sys.executable, str(root / 'tools/convert_packs_glb.py'),
            str(root / 'content/T1'), '--write', '--report',
            str(root / 'content/incoming/forbidden-report.json')],
            capture_output=True, text=True)
        self.assertNotEqual(0, result.returncode)
        self.assertIn('refusing to rewrite MAPack outside content/incoming', result.stderr)
        self.assertFalse((root / 'content/incoming/forbidden-report.json').exists())


if __name__ == '__main__':
    unittest.main()
