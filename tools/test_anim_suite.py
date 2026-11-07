#!/usr/bin/env python3
"""anim_suite.analysis on synthetic traces: joint angles are measured at the joints (so entity yaw and the renderer's
flip do not matter), a held pose that moves is wobble, a joint past its limit is contortion."""
import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent / "anim_suite"))
import analysis as an  # noqa: E402
import cases  # noqa: E402
import report  # noqa: E402

J = ["torso", "leftLeg", "leftShin", "rightLeg", "rightShin", "head", "leftArm", "leftForearm", "rightArm", "rightForearm"]


def rot(axis, deg):
    a = np.radians(deg)
    c, s = np.cos(a), np.sin(a)
    return {"x": np.array([[1, 0, 0], [0, c, -s], [0, s, c]]), "y": np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]]),
            "z": np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])}[axis]


def axes(frames):
    """{joint: 3x3 frame} -> the trace's flat 60 floats (+y, +z per joint, in trace order)."""
    return np.concatenate([np.concatenate([frames[j][:, 1], frames[j][:, 2]]) for j in J])


def pose(torso=np.eye(3), knee=0.0, elbow=0.0, shin_twist=0.0, neck=np.eye(3), hip=np.eye(3), body=None):
    """body: the frame legs and head hang from (default: the torso's own, i.e. the whole body turns together)."""
    body = torso if body is None else body
    f = {"torso": torso}
    f["leftLeg"] = f["rightLeg"] = body @ hip
    f["leftShin"] = f["rightShin"] = f["leftLeg"] @ rot("x", knee) @ rot("y", shin_twist)
    f["head"] = body @ neck
    f["leftArm"] = f["rightArm"] = torso
    f["leftForearm"] = f["rightForearm"] = torso @ rot("x", -elbow)
    return f


def trace(poses, dt=0.5, posture="STAND"):
    n = len(poses)
    t = an.Trace(J, 6)
    t.players["p"] = {"t": np.arange(n) * dt, "posture": [posture] * n, "flags": np.zeros(n),
                      "axes": np.array([axes(p) for p in poses]).reshape(n, 10, 6), "state": np.zeros((n, 19))}
    return t


class AnalysisTest(unittest.TestCase):
    def test_a_natural_knee_and_elbow_are_inside_the_limits(self):
        m = an.metrics(trace([pose(knee=90, elbow=100)] * 20), "p")
        self.assertEqual(an.score(m)["contortion"]["deg"], 0.0)
        self.assertAlmostEqual(m["joints"]["knee_l"]["flex"]["median"], 90, delta=0.5)
        self.assertAlmostEqual(m["joints"]["elbow_l"]["flex"]["median"], 100, delta=0.5)

    def test_a_hyperextended_knee_is_a_contortion(self):
        m = an.metrics(trace([pose(knee=-40)] * 20), "p")
        c = an.score(m)["contortion"]
        self.assertEqual((c["joint"].startswith("knee"), c["axis"]), (True, "flex"))
        self.assertAlmostEqual(c["deg"], 32, delta=1)

    def test_a_twisted_shin_is_a_contortion(self):
        m = an.metrics(trace([pose(knee=40, shin_twist=70)] * 20), "p")
        self.assertEqual(an.score(m)["contortion"]["axis"], "twist")

    def test_a_head_on_backwards_is_a_contortion(self):
        m = an.metrics(trace([pose(neck=rot("y", 170))] * 20), "p")
        c = an.score(m)["contortion"]
        self.assertEqual((c["joint"], c["axis"]), ("neck", "twist"))

    def test_yaw_and_a_flipped_heading_change_nothing(self):
        base = pose(knee=70, elbow=60)
        spun = {k: rot("y", 137) @ v for k, v in base.items()}
        a = an.metrics(trace([base] * 10), "p")
        b = an.metrics(trace([spun] * 10), "p")
        for j in a["joints"]:
            for ax in an.AXES:
                self.assertAlmostEqual(a["joints"][j][ax]["median"], b["joints"][j][ax]["median"], delta=0.01)

    def test_a_steady_pose_does_not_wobble_and_a_swaying_torso_does(self):
        steady = an.metrics(trace([pose(knee=90)] * 40), "p")
        self.assertLess(an.score(steady)["wobble"]["deg"], 0.1)
        sway = [pose(torso=rot("y", 25 * np.sin(i * 0.4)), knee=90, body=np.eye(3)) for i in range(60)]
        w = an.score(an.metrics(trace(sway), "p"))["wobble"]
        self.assertGreater(w["deg"], 10)
        self.assertEqual(w["axis"], "twist")

    def test_moving_cases_are_judged_on_jitter_not_on_the_stride(self):
        stride = [pose(torso=rot("y", 0), hip=rot("x", 30 * np.sin(i * 0.15))) for i in range(120)]
        smooth_walk = an.score(an.metrics(trace(stride, dt=0.5), "p", static=False))["wobble"]["deg"]
        rng = np.random.default_rng(1)
        shaky = [pose(hip=rot("x", 30 * np.sin(i * 0.15) + rng.normal(0, 6))) for i in range(120)]
        shaky_walk = an.score(an.metrics(trace(shaky, dt=0.5), "p", static=False))["wobble"]["deg"]
        self.assertLess(smooth_walk, 1.0)
        self.assertGreater(shaky_walk, 3.0)

    def test_a_window_selects_frames(self):
        poses = [pose(knee=90)] * 20 + [pose(knee=-40)] * 20
        self.assertEqual(an.score(an.metrics(trace(poses), "p", t0=0, t1=9))["contortion"]["deg"], 0.0)
        self.assertGreater(an.score(an.metrics(trace(poses), "p", t0=10, t1=19))["contortion"]["deg"], 20)


class CaseAndReportTest(unittest.TestCase):
    def test_case_ids_are_unique_and_postures_have_their_levels(self):
        cs = cases.all_cases()
        self.assertEqual(len({c.id for c in cs}), len(cs))
        for c in cs:
            self.assertIn(c.level, cases.LEVELS[c.posture], c.id)

    def test_selection(self):
        cs = cases.all_cases()
        self.assertTrue(all("quick" in c.tags for c in cases.select(cs, quick=True)))
        self.assertEqual({c.group for c in cases.select(cs, groups=["hit"])}, {"hit"})

    def test_legacy_findings_are_parsed_and_runs_compare(self):
        self.assertEqual(report.parse_legacy("frames live=9 replay=0 rewinds=0\nleg_twist [live]: 12, worst 41.5\n  t=1"),
                         {"leg_twist": [12, 41.5]})
        mk = lambda w, c: {"id": "a", "score": {"wobble": {"deg": w, "joint": "j", "axis": "twist"},
                                                "contortion": {"deg": c, "joint": "j", "axis": "flex"}}}
        out = report.compare({"cases": [mk(10, 50)]}, {"cases": [mk(2, 0)]})
        self.assertIn("10.0 ->    2.0", out)


if __name__ == "__main__":
    unittest.main()
