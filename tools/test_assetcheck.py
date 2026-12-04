"""`ma.py check` (malib/assetcheck.py): each defect found on a copy of the test packs; MA_GAME_CHECK=1 also runs the
real Java loader on every mutation the loader covers and requires it to agree (~15 s each)."""
from __future__ import annotations

import json
import os
from pathlib import Path
import shutil
import tempfile
import unittest

import numpy as np

import glb_format
from malib import assetcheck, rig

ROOT = Path(__file__).resolve().parents[1]
PACKS = ROOT / 'src/test/packs'
GAME = os.environ.get('MA_GAME_CHECK') == '1'
RIFLE = 'matest_guns/assets/matestg/models/rifle.gltf'
RED_DOT = 'matest_base/assets/matest/models/red_dot.gltf'


def edit_json(path, change):
    data = json.loads(path.read_text())
    change(data)
    path.write_text(json.dumps(data))


def node(gltf, name):
    return next(n for n in gltf['nodes'] if n.get('name') == name)


# (name, file, change, expected substring, loader also refuses)
MUTATIONS = [
    ('image without resourceLocation', RIFLE, lambda g: g['images'][0].pop('extras'), 'drawn untextured', False),
    ('image file missing', RIFLE,
     lambda g: g['images'][0]['extras'].update(resourceLocation='matestg:textures/none.png'),
     'file matestg:textures/none.png missing', True),
    ('second UV map', RIFLE,
     lambda g: g['materials'][0]['pbrMetallicRoughness']['baseColorTexture'].update(texCoord=1),
     'first UV map only', False),
    ('arms material slot on a gun', RIFLE, lambda g: g['materials'][0].update(extras={'textureSlot': 'skin'}),
     'textureSlot', True),
    ('hidden node renamed', RIFLE, lambda g: node(g, 'mount').update(name='mount_renamed'),
     "hide: node 'mount' not in model", True),
    ('clip renamed', RIFLE, lambda g: g['animations'][0].update(name='shots_renamed'),
     "clip 'shots' not in model", True),
    ('unknown role', RIFLE, lambda g: node(g, 'cheek')['extras'].update(mineassaultRole='cheeks'),
     "unknown role 'cheeks'", True),
    ('required role missing', RIFLE, lambda g: node(g, 'muzzle').pop('extras'),
     'muzzle: required', True),
    ('slot interface missing', RIFLE, lambda g: node(g, 'socket_barrel').pop('extras'),
     "slots.barrel: needs semantic interface 'barrel'", True),
    ('interface without role', RIFLE, lambda g: node(g, 'mount').update(extras={'mineassaultInterface': 'x'}),
     'mineassaultInterface must be paired', True),
    ('frame on a mesh', RED_DOT, lambda g: node(g, 'mount').update(mesh=0),
     'mount: frame carries a mesh', True),
    ('optic lens without mesh', RED_DOT, lambda g: node(g, 'lens_main').pop('mesh'),
     'sight_lens: role must identify the lens surface mesh', True),
    ('attachment mount missing', RED_DOT, lambda g: node(g, 'mount').pop('extras'),
     'mount: required', True),
]


class AssetCheckTest(unittest.TestCase):
    def setUp(self):
        self.temp = Path(tempfile.mkdtemp(prefix='ma-assetcheck-'))
        for pack in ('matest_base', 'matest_guns'):
            shutil.copytree(PACKS / pack, self.temp / pack)

    def tearDown(self):
        shutil.rmtree(self.temp)

    def test_test_packs_clean(self):
        for path, report in assetcheck.check([self.temp / 'matest_base', self.temp / 'matest_guns']).items():
            self.assertEqual([], report.errors, path)
        if GAME:
            self.assertEqual([], assetcheck.game_check(self.temp / 'matest_guns', ROOT))

    def test_mutations(self):
        for name, rel, change, expected, loader in MUTATIONS:
            with self.subTest(name):
                path = self.temp / rel
                original = path.read_text()
                edit_json(path, change)
                try:
                    errors = assetcheck.check_model(path).errors
                    self.assertTrue(any(expected in e for e in errors), (expected, errors))
                    if GAME and loader:
                        problems = assetcheck.game_check(self.temp / 'matest_guns', ROOT)
                        self.assertTrue(problems, f'{name}: loader accepted it')
                finally:
                    path.write_text(original)

    def test_pose_set(self):
        path = self.temp / 'matest_guns/assets/matestg/animations/spread.glb'
        self.assertEqual([], assetcheck.check([path])[path].errors)
        gltf, binary = assetcheck.load(path)
        gltf['animations'] = [a for a in gltf['animations'] if a['name'] != 'hold_upper']
        path.write_bytes(glb_format.encode(gltf, binary))
        self.assertEqual(["missing clip 'hold_upper'"], assetcheck.check([path])[path].errors)
        if GAME:
            self.assertTrue(assetcheck.game_check(self.temp / 'matest_guns', ROOT))

    @unittest.skipUnless((ROOT / 'content/client/ma_motions/pack.mcmeta').is_file(), 'local T1 content')
    def test_motion_weapon_identity(self):
        shutil.copytree((ROOT / 'content/client/ma_motions').resolve(), self.temp / 'ma_motions')
        path = self.temp / 'ma_motions/assets/ma_motions/models/motions/ak_rifle/charge.glb'
        self.assertEqual([], assetcheck.check_model(path).errors)
        gltf, binary = assetcheck.load(path)
        next(n for n in gltf['nodes'] if (n.get('extras') or {}).get('mineassaultMotionChannel') == 'weapon')[
            'translation'] = [0, 0.01, 0]
        path.write_bytes(glb_format.encode(gltf, binary))
        errors = assetcheck.check_model(path).errors
        self.assertTrue(any('top-level identity frame' in e for e in errors), errors)
        if GAME:
            self.assertTrue(assetcheck.game_check(self.temp / 'ma_motions', ROOT))

    def test_skin_size(self):
        rifle = json.loads((self.temp / 'matest_guns/mineassault/matestg/guns/rifle.json').read_text())
        texture = self.temp / 'matest_guns/assets/matestg' / rifle['skins'][0]['texture'].split(':')[1]
        shutil.copyfile(self.temp / 'matest_base/assets/matest/textures/mag_box.png', texture)
        errors = assetcheck.check_model(self.temp / RIFLE).errors
        self.assertTrue(any('skins tan: texture size' in e for e in errors), errors)

    def test_users_and_units(self):
        found = assetcheck.users(self.temp / RIFLE)
        self.assertEqual({'matestg:rifle', 'matestg:dual'}, {ident for _, ident, _, _, _ in found})
        self.assertIsNone(assetcheck.pack_of(self.temp / 'elsewhere.glb')[0])



class GripRollTest(unittest.TestCase):
    def test_roll_about_the_hand_axis_only(self):
        def turn(axis, deg):
            k = np.asarray(axis, float) / np.linalg.norm(axis)
            k = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
            a = np.radians(deg)
            return np.eye(3) + np.sin(a) * k + (1 - np.cos(a)) * k @ k
        source = turn((0.3, 0.2, 1), 70)
        swing = rig.swing(source[:, 1], turn((1, 0.4, 0), 12) @ source[:, 1])
        target = swing @ source @ turn((0, 1, 0), -23)
        self.assertAlmostEqual(-23, rig.grip_roll(source, target), places=4)
        standard = rig.standard_grip(source, target)
        np.testing.assert_allclose(swing @ source, standard, atol=1e-9)
        self.assertAlmostEqual(0, rig.grip_roll(source, standard), places=6)


if __name__ == '__main__':
    unittest.main()
