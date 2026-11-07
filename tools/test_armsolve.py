#!/usr/bin/env python3
"""malib.armsolve == the game's arm solve (MotionTraceTest traces, headless Gradle ~1 min): solver replayed on each
trace frame's own inputs; hip / ADS placement from the model's rest roles; hinted (g17, kar98k) + unhinted (mp5a3)."""
import json
import math
from pathlib import Path
import subprocess
import tempfile
import unittest

import numpy as np

from malib import armsolve, assetcheck, preview
from malib.gltf import Gltf, quaternion_matrix

ROOT = Path(__file__).resolve().parents[1]
BOLT = ROOT / 'content/packs/ma_defaults_bolt/assets/ma_bolt/models'
PISTOLS = ROOT / 'content/packs/ma_defaults_pistols/assets/ma_pistols/models'
SMGS = ROOT / 'content/packs/ma_defaults_smgs/assets/ma_smgs/models'
FPS = 60.0
SWEEP = [0.0] * 20 + [i / 15 for i in range(16)] + [1.0] * 20 + [i / 15 for i in range(16)][::-1] + [0.0] * 20


class ArmSolveParityTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory(dir=ROOT / 'build')
        tmp = Path(cls.dir.name)
        cls.cases = []
        batch = []
        for name, model, action, ads in (('g17', PISTOLS / 'g17.glb', 'inspect', SWEEP),
                                         ('mp5a3', SMGS / 'mp5a3.glb', 'charge', 0.0),
                                         ('kar98k', BOLT / 'kar98k.glb', 'inspect', SWEEP)):
            out = tmp / f'{name}.json'
            request = json.loads(preview.request(ROOT, model, action, 0.0, FPS, out).read_text())
            if isinstance(ads, list):
                request['view'] = dict(request['view'], ads=ads, dt=1 / FPS)
                request['clipTimes'] = [request['clipTimes'][0]] * len(ads)
            else:
                request['view'] = dict(request['view'], dt=1 / FPS)
            batch.append(request)
            cls.cases.append((name, model, request))
        path = tmp / 'batch.json'
        path.write_text(json.dumps({'batch': batch}))
        subprocess.run([str(ROOT / 'gradlew'), 'test', '--tests', '*MotionTraceTest', '--offline', '-q',
                        f'-PmotionTrace={path}'], cwd=ROOT, env=assetcheck.java_env(), check=True,
                       capture_output=True)
        arms = Gltf(Path(batch[0]['view']['armsGlb']))
        cls.l1 = float(arms.rest[arms.slot('arm_right_lower')][0][1])
        cls.l2 = float(arms.rest[arms.slot('arm_right_fist')][0][1])
        cls.traces = {name: json.loads(Path(request['out']).read_text()) for name, _, request in cls.cases}

    @classmethod
    def tearDownClass(cls):
        cls.dir.cleanup()

    def test_solver_replays_every_frame(self):
        for name, _, request in self.cases:
            pistol = request['view']['pistol']
            for s, side in enumerate(('right', 'left')):
                bend, twist = armsolve.Bend(), armsolve.Twist()
                for i, frame in enumerate(self.traces[name]['frames']):
                    diag = frame['arms'][side + 'Twist']
                    hand = quaternion_matrix(diag['hand'])
                    dt = 0.0 if i == 0 else 1 / FPS
                    ads = request['view']['ads']
                    rest = armsolve.rest_shoulder(s == 1, ads[min(i, len(ads) - 1)] if isinstance(ads, list) else ads, pistol)
                    solved = armsolve.solve(diag['wrist'], hand, rest, np.array(diag['pole']),
                                            diag['hinted'], self.l1, self.l2,
                                            armsolve.PISTOL_REACH if pistol else 0.0, armsolve.MAX_REACH, bend, dt)
                    twist.update(solved.twist, armsolve.swing(hand, solved.lower), armsolve.TWIST, dt)
                    where = f'{name} {side} frame {i}'
                    np.testing.assert_allclose(solved.elbow, diag['elbow'], atol=2e-4, err_msg=where)
                    self.assertAlmostEqual(math.degrees(twist.roll), diag['roll'], delta=0.1, msg=where)
                    self.assertAlmostEqual(math.degrees(twist.base), diag['base'], delta=0.1, msg=where)
                    joints = armsolve.joints(solved.upper, solved.lower, twist.roll, twist.base, self.l2)
                    for joint, m in joints.items():
                        expected = np.asarray(frame['arms'][side][f'arm_{side}_{joint}']).reshape(4, 4).T
                        np.testing.assert_allclose(m, expected, atol=5e-4, err_msg=f'{where} {joint}')

    def test_view_from_rest_roles(self):
        for name, model, request in self.cases:
            gltf = Gltf(model)
            world = gltf.world()
            roles = {(gltf.extras(i) or {}).get(assetcheck.ROLE): i for i in range(len(gltf.nodes))}
            at = lambda role: world[roles[role]][:3, 3]  # noqa: E731
            pistol = request['view']['pistol']
            pocket = armsolve.pocket(pistol, request['view']['hipOffset'])
            ads = request['view']['ads']
            for i, frame in enumerate(self.traces[name]['frames']):
                a = ads[min(i, len(ads) - 1)] if isinstance(ads, list) else ads
                v = armsolve.view(at('cheek'), at('butt') if 'butt' in roles else at('grip_right'),
                                  request['target']['metresPerUnit'], pocket, a, at('grip_right') if pistol else None)
                np.testing.assert_allclose(v, np.asarray(frame['view']).reshape(4, 4).T, atol=1e-5,
                                           err_msg=f'{name} frame {i}')

    def test_hint_bounds_the_elbow(self):
        for name, side in (('g17', 'right'), ('kar98k', 'right'), ('kar98k', 'left')):
            for i, frame in enumerate(self.traces[name]['frames']):
                diag = frame['arms'][side + 'Twist']
                self.assertTrue(diag['hinted'])
                wrist, elbow = np.array(diag['wrist']), np.array(diag['elbow'])
                sh = np.array(diag['shoulder'])
                line = (wrist - sh) / np.linalg.norm(wrist - sh)
                off = lambda v: (v - np.dot(v, line) * line) / np.linalg.norm(v - np.dot(v, line) * line)  # noqa: E731
                angle = math.degrees(math.acos(np.clip(np.dot(off(elbow - sh), off(np.array(diag['pole']))), -1, 1)))
                held = SWEEP[i] == SWEEP[max(i - 19, 0)]  # 19 frames still: Bend settled
                # moving arm line: Bend lag, g17 6.7 deg
                self.assertLessEqual(angle, math.degrees(armsolve.HINT_CONE) + (0.5 if held else 8), f'{name} {side} {i}')


if __name__ == '__main__':
    unittest.main()
