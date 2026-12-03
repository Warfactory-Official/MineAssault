"""tp_audit helpers (synthetic) + the audit table over the Igblon reference dumps when present."""
import math
import sys
from pathlib import Path

import numpy as np
import pytest

sys.path.insert(0, str(Path(__file__).parent))
from malib import tp_audit as t  # noqa: E402


def test_canon_maps_blender_to_right_up_forward():
    assert np.allclose(t.canon([1, 0, 0]), [-1, 0, 0])
    assert np.allclose(t.canon([0, -1, 0]), [0, 0, 1])
    assert np.allclose(t.canon([0, 0, 1]), [0, 1, 0])


def test_flexion_straight_and_right_angle():
    assert t.flexion(np.array([0, 1.0, 0]), np.array([0, 0.5, 0]), np.array([0, 0, 0])) == pytest.approx(0, abs=1e-6)
    assert t.flexion(np.array([0, 1.0, 0]), np.array([0, 0.5, 0]), np.array([0.5, 0.5, 0])) == pytest.approx(90)


def test_yaw_pitch_signs():
    assert t.yaw_pitch([1, 0, 1]) == pytest.approx((45, 0))
    assert t.yaw_pitch([0, 1, 1]) == pytest.approx((0, 45))


def test_quat_rot_quarter_turn_about_up():
    q = [0, math.sin(math.pi / 4), 0, math.cos(math.pi / 4)]
    assert np.allclose(t.quat_rot(q, np.array([0, 0, 1.0])), [1, 0, 0], atol=1e-9)


def test_status_bands():
    assert t.status(1.0, 1.0, 0.5) == 'pass'
    assert t.status(1.8, 1.0, 0.5) == 'warn'
    assert t.status(3.0, 1.0, 0.5) == 'FAIL'
    assert t.status(None, 1.0, 0.5) == 'n/a'


@pytest.mark.skipif(not (t.REF / '_index.json').exists(), reason='no Igblon reference dumps (tools/a3_ref)')
def test_audit_runs_and_walk_cadence_matches_reference():
    rows = {(m, s): (ma, ref, st) for m, s, ma, ref, _, st in t.audit()}
    ma, ref, st = rows[('stride_h', 'walk_fwd')]
    assert st != 'FAIL', (ma, ref)
    assert rows[('ads_barrel_yaw', 'stand_ads')][2] == 'pass'


def test_eye_roll_sign_right_tilt_positive():
    s = math.sin(math.radians(10) / 2)
    q = [0, 0, -s, math.cos(math.radians(10) / 2)]
    assert t.eye_roll({'eyeQ': q}) == pytest.approx(10, abs=1e-6)


def test_ma_pocket_reads_the_adapter_constants():
    p = t.ma_pocket()
    assert p.shape == (3,) and p[0] > 0 and p[1] > 0 and p[2] > 0


@pytest.mark.skipif(not (t.REF / '_index.json').exists(), reason='no Igblon reference dumps (tools/a3_ref)')
def test_strafe_cadence_knees_and_pocket_match_reference():
    rows = {(m, s): st for m, s, _, _, _, st in t.audit()}
    for sit in ('walk_back', 'walk_left', 'walk_right'):
        assert rows[('stride_h', sit)] == 'pass', sit
        assert rows[('knee_min', sit)] != 'FAIL', sit
    for k in ('butt_in', 'butt_down', 'butt_fwd', 'lean_roll', 'strafe_roll_ptp'):
        assert 'FAIL' not in rows[(k, 'stand_hold' if k.startswith('butt') else 'sidestep_stand_left'
                                   if k == 'lean_roll' else 'walk_left')], k
