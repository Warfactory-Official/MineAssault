#!/usr/bin/env python3
"""The gun pose sets' idle / aim loops must hold still: no bone may swing more than a breath over the loop."""
import json
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import steady_crouch_idle as s  # noqa: E402

IDLE = ("hold_upper", "aim_upper", "crouch_upper", "crouch_aim_upper")
LIMIT = 8.0   # degrees; TACZ breathing is 1-6


class PoseIdleTest(unittest.TestCase):
    def test_idle_loops_hold_still(self):
        for path in sorted(s.DIR.glob("*.json")):
            anims = json.loads(path.read_text())["animations"]
            for name in IDLE:
                if name in anims:
                    self.assertLess(s.swing(anims[name]), LIMIT, f"{path.name}:{name}")

    def test_the_crouch_idle_keeps_the_aiming_crouch_torso(self):
        for name in s.SETS:
            a = json.loads((s.DIR / f"{name}.json").read_text())["animations"]
            idle = np.median(s.series(a["crouch_upper"]["bones"]["torso"]["rotation"])[1], axis=0)
            aim = np.median(s.series(a["crouch_aim_upper"]["bones"]["torso"]["rotation"])[1], axis=0)
            # compared as orientations: pistol Euler triples near gimbal lock differ by far more than the pose does
            self.assertLess(np.linalg.norm(s.rotmat(idle) - s.rotmat(aim)), 0.15, name)


if __name__ == "__main__":
    unittest.main()
