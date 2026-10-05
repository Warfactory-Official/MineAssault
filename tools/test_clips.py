#!/usr/bin/env python3
"""Per-action clip split (malib.clips): window slicing + segment layout."""
import unittest

import numpy as np

from malib.clips import GAP, Bake, sample, window

T = np.array([0, 1, 2, 3], dtype=np.float32)
LIN = (T, np.array([[0, 0, 0], [10, 0, 0], [10, 0, 0], [40, 0, 0]], dtype=np.float32), 'LINEAR')
STEP = (T, np.array([[0, 0, 0], [1, 0, 0], [2, 0, 0], [3, 0, 0]], dtype=np.float32), 'STEP')
Q = np.array([[0, 0, 0, 1], [0, np.sin(0.5), 0, np.cos(0.5)]], dtype=np.float32)
ROT = (np.array([0, 1], dtype=np.float32), Q, 'LINEAR')


def at(keys, t, interpolation):
    times, values = keys
    return sample(np.asarray(times, dtype=np.float32), np.asarray(values, dtype=np.float32), interpolation,
                  np.float32(t))


class ClipsTest(unittest.TestCase):
    def test_window_reproduces_source_inside(self):
        for track in (LIN, STEP, ROT):
            s, e = np.float32(0.25), np.float32(0.75 if track is ROT else 2.5)
            keys = window(track, s, e, 1.0, 1.0 + float(e - s))
            for f in np.linspace(0, 1, 11):
                t = s + np.float32(f) * (e - s)
                np.testing.assert_allclose(at(keys, 1.0 + float(t - s), track[2]), sample(*track, t), atol=1e-5)

    def test_bounds_are_keys(self):
        times, _ = window(LIN, np.float32(0.5), np.float32(2.5), 0.1, 2.1)
        self.assertEqual((times[0], times[-1]), (np.float32(0.1), np.float32(2.1)))

    def test_static_segment_is_one_key(self):
        times, values = window(LIN, np.float32(0.5), np.float32(0.5), 0.0, 0.0)
        self.assertEqual(len(times), 1)
        np.testing.assert_allclose(values[0], [5, 0, 0])

    def test_contiguous_segments_share_their_boundary(self):
        bake = Bake({(0, 'translation'): LIN})
        self.assertEqual(bake.add({(0, 'translation'): LIN}, '*', np.float32(0), np.float32(1)), (0.0, 1.0))
        self.assertEqual(bake.add({(0, 'translation'): LIN}, '*', np.float32(1), np.float32(2)), (1.0, 2.0))
        self.assertEqual(bake.add({(0, 'translation'): LIN}, '*', np.float32(0), np.float32(1)),
                         (round(2.0 + GAP, 6), round(3.0 + GAP, 6)))
        times = bake.keys[(0, 'translation')][0]
        self.assertEqual(len(times), len(set(times)))

    def test_other_channels_refused(self):
        bake = Bake({(0, 'translation'): LIN})
        with self.assertRaises(ValueError):
            bake.add({(1, 'translation'): LIN}, 'x', np.float32(0), np.float32(1))


if __name__ == '__main__':
    unittest.main()
