#!/usr/bin/env python3
"""Player arm GLB (malib.arms): vanilla skin UV regions, skin weights, bind pose."""
import tempfile
from pathlib import Path
import unittest

import numpy as np

from malib import arms
from malib.gltf import Gltf


class PlayerArmsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory()
        path = Path(cls.dir.name) / 'arms.glb'
        path.write_bytes(arms.build())
        cls.gltf = Gltf(path)

    @classmethod
    def tearDownClass(cls):
        cls.dir.cleanup()

    def values(self, accessor):
        return np.asarray(self.gltf.accessor(accessor))

    def test_uvs_stay_inside_each_skin_box(self):
        materials = [m['name'] for m in self.gltf.doc['materials']]
        for mesh in self.gltf.doc['meshes']:
            side = mesh['name'].removeprefix('arm_')
            for primitive in mesh['primitives']:
                material = materials[primitive['material']]
                u, v = arms.SKIN_UV[side][1 if 'sleeve' in material else 0]
                width = 3 if material.endswith('_slim') else 4
                uv = self.values(primitive['attributes']['TEXCOORD_0']) * 64
                self.assertGreaterEqual(uv[:, 0].min(), u - 1e-4, material)
                self.assertLessEqual(uv[:, 0].max(), u + 8 + 2 * width + 1e-4, material)
                self.assertGreaterEqual(uv[:, 1].min(), v - 1e-4, material)
                self.assertLessEqual(uv[:, 1].max(), v + 16 + 1e-4, material)

    def test_weights_are_normalised_and_the_forearm_twists_by_share(self):
        for mesh in self.gltf.doc['meshes']:
            for primitive in mesh['primitives']:
                weights = self.values(primitive['attributes']['WEIGHTS_0'])
                np.testing.assert_allclose(weights.sum(1), 1, atol=1e-6)
        fist = arms.JOINTS.index('fist')

        def share(y):
            joints, weights = arms.weights(y)
            return {j: round(w, 9) for j, w in zip(joints, weights) if w > 1e-9}

        self.assertEqual(share(arms.END), {fist: 1.0})
        self.assertEqual(share(-arms.CAP), {0: 1.0})
        for k in range(1, arms.TWISTS):
            self.assertEqual(share(arms.UPPER + arms.FOREARM * k / arms.TWISTS), {1 + k: 1.0})
        mid = share(arms.UPPER + arms.FOREARM * 2.5 / arms.TWISTS)
        self.assertAlmostEqual(mid[3], 0.5)
        self.assertAlmostEqual(mid[4], 0.5)

    def test_bind_hangs_from_the_vanilla_shoulder(self):
        nodes = {n['name']: n for n in self.gltf.nodes}
        right = nodes['arm_right_upper']
        self.assertAlmostEqual(right['translation'][0], 5 * arms.PX)
        self.assertAlmostEqual(right['translation'][1], arms.SHOULDER_Y)
        self.assertEqual(right['rotation'], [0.0, 0.0, 1.0, 0.0])
        self.assertAlmostEqual(nodes['arm_right_lower']['translation'][1], arms.UPPER)
        self.assertAlmostEqual(nodes['arm_right_fist']['translation'][1], arms.FOREARM)
        self.assertNotIn('arm_right_hand', nodes)


if __name__ == '__main__':
    unittest.main()
