"""Tests for geometry-derived canonical mass-property defaults."""
from __future__ import annotations

import json
from pathlib import Path
import tempfile
import unittest

from bake_mass_properties import bake, derive_properties


MODEL = {
    'asset': {'version': '2.0'},
    'accessors': [{'min': [0, 0, 0], 'max': [1, 2, 3]}],
    'meshes': [{'primitives': [{'attributes': {'POSITION': 0}}]}],
    'nodes': [
        {'name': 'body', 'mesh': 0, 'translation': [2, 0, 0]},
        {'name': 'mass_center', 'translation': [2.5, 1, 1.5]},
    ],
}


class MassPropertiesBakeTest(unittest.TestCase):
    def test_uses_meshless_center_and_box_moments_in_si_units(self):
        center, inertia = derive_properties({'massKg': 2}, MODEL)
        scale = 0.09375
        width, height, length = scale, 2 * scale, 3 * scale
        self.assertEqual([2.5 * scale, scale, 1.5 * scale], center)
        self.assertAlmostEqual(2 * (height**2 + length**2) / 12, inertia[0])
        self.assertAlmostEqual(2 * (width**2 + length**2) / 12, inertia[1])
        self.assertAlmostEqual(2 * (width**2 + height**2) / 12, inertia[2])

    def test_baker_adds_defaults_and_preserves_existing_authored_values(self):
        with tempfile.TemporaryDirectory() as temporary:
            pack = Path(temporary)
            definition_path = pack / 'mineassault/test/attachments/scope.json'
            model_path = pack / 'assets/test/models/scope.gltf'
            definition_path.parent.mkdir(parents=True)
            model_path.parent.mkdir(parents=True)
            definition_path.write_text(json.dumps({
                'massKg': 0.65, 'model': 'test:models/scope.gltf'
            }))
            model_path.write_text(json.dumps(MODEL))

            changed, skipped = bake(pack, True)
            baked = json.loads(definition_path.read_text())
            self.assertEqual((1, 0), (changed, skipped))
            self.assertIn('centerOfMass', baked)
            self.assertIn('inertia', baked)

            baked['centerOfMass'] = [0, 0, 0]
            definition_path.write_text(json.dumps(baked))
            bake(pack, True)
            self.assertEqual([0, 0, 0], json.loads(definition_path.read_text())['centerOfMass'])


if __name__ == '__main__':
    unittest.main()
