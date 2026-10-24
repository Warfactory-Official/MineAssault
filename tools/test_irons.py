"""malib/irons.py front ring (`frontSight: ring`) on a synthetic aperture + ring, eye at the origin looking -Z."""
from __future__ import annotations

import math
import unittest

import numpy as np

from malib import irons


def quad(x0, x1, y0, y1, z):
    a, b, c, d = (x0, y0, z), (x1, y0, z), (x1, y1, z), (x0, y1, z)
    return [(a, b, c), (a, c, d)]


def plate(z, hole, size=0.02):
    """Square plate with a square hole on the line."""
    return (quad(-size, size, hole, size, z) + quad(-size, size, -size, -hole, z) + quad(-size, -hole, -hole, hole, z)
            + quad(hole, size, -hole, hole, z))


def ring(z, inner, outer, shift=0.0, gap=0.0, n=48):
    """Annulus about (shift, 0); `gap` rad left out round +X (open ring)."""
    out = []
    for k in range(n):
        a, b = 2 * math.pi * k / n, 2 * math.pi * (k + 1) / n
        if gap and (min(a, 2 * math.pi - b) < gap / 2):
            continue
        p = [(shift + r * math.cos(t), r * math.sin(t), z) for r, t in ((inner, a), (outer, a), (outer, b), (inner, b))]
        out += [(p[0], p[1], p[2]), (p[0], p[2], p[3])]
    return out


def report(tris):
    mesh = irons.Mesh(np.array(tris, float), ['m'] * len(tris))
    return irons.check(mesh, (0, 0, -0.1), (0, 1, 0), (0, 0, -0.4), (0, 0, 0), None, None, 1.0, front_kind='ring')


class FrontRingTest(unittest.TestCase):
    def test_centred_ring_passes(self):
        out = report(plate(-0.1, 0.004) + ring(-0.4, 0.003, 0.006))
        self.assertEqual('ring', out['post']['kind'])
        self.assertAlmostEqual(3.0, out['post']['radius_mm'], delta=0.1)
        self.assertEqual(([], []), irons.problems(out))

    def test_offset_ring_reported(self):
        out = report(plate(-0.1, 0.004) + ring(-0.4, 0.003, 0.006, shift=0.001))
        self.assertAlmostEqual(2.5, out['post']['x_mrad'], delta=0.05)
        self.assertTrue(any('front ring centre' in e for e in irons.problems(out)[0]))

    def test_open_ring_is_no_ring(self):
        out = report(plate(-0.1, 0.004) + ring(-0.4, 0.003, 0.006, gap=0.6))
        self.assertIsNone(out['post'])
        self.assertTrue(any('no front ring' in e for e in irons.problems(out)[0]))


if __name__ == '__main__':
    unittest.main()
