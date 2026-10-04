#!/usr/bin/env python3
"""Tests shared-model weapon motion and independent viewmodel hand goals."""
import tempfile
from pathlib import Path
import unittest

import numpy as np

from extract_motion_asset import (accessor, canonicalize_delta, extract, quaternion_matrix,
                                  source_to_canonical_basis)
from glb_format import encode, read_doc, chunks, BIN


def add_input(doc, binary, values, typ):
    while len(binary) % 4: binary.append(0)
    offset = len(binary)
    values = np.asarray(values, dtype='<f4')
    raw = values.tobytes()
    binary.extend(raw)
    view = len(doc.setdefault('bufferViews', []))
    doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': len(raw)})
    index = len(doc.setdefault('accessors', []))
    doc['accessors'].append({'bufferView': view, 'componentType': 5126, 'count': len(values), 'type': typ})
    return index


class ExtractMotionAssetTest(unittest.TestCase):
    def test_extracts_weapon_delta_and_independent_hand_target_deltas(self):
        doc = {'asset': {'version': '2.0'}, 'nodes': [
            {'name': 'j_gun'}, {'name': 'left'}, {'name': 'right'}],
            'buffers': [{'byteLength': 0}], 'bufferViews': [], 'accessors': []}
        binary = bytearray()
        times = add_input(doc, binary, [[0], [1]], 'SCALAR')
        gun = add_input(doc, binary, [[0, 0, 0], [1, 0, 0]], 'VEC3')
        left = add_input(doc, binary, [[0, 1, 0], [2, 1, 0]], 'VEC3')
        right = add_input(doc, binary, [[0, 1, 0], [1, 1, 0]], 'VEC3')
        samplers, channels = [], []
        for slot, output in enumerate((gun, left, right)):
            samplers.append({'input': times, 'output': output, 'interpolation': 'LINEAR'})
            channels.append({'sampler': slot, 'target': {'node': slot, 'path': 'translation'}})
        doc['animations'] = [{'name': 'whole', 'samplers': samplers, 'channels': channels}]
        doc['buffers'][0]['byteLength'] = len(binary)
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / 'source.glb'
            source.write_bytes(encode(doc, binary))
            motion = extract(source, 'whole', 0, 1, 0.1, 'j_gun', 'left', 'right', fps=1,
                             source_forward_axis='+X', source_up_axis='+Y')
            output = Path(temp) / 'motion.glb'
            output.write_bytes(motion)
            result = read_doc(output)
            binary_out = next(data for kind, data in chunks(output) if kind == BIN)
            self.assertEqual(['weapon', 'hand_left', 'hand_right'],
                             [n['extras']['mineassaultMotionChannel'] for n in result['nodes'][:3]])
            normalization = result['extras']['mineassaultMotionNormalization']
            self.assertEqual('mineassault-v1', normalization['canonicalFrame'])
            self.assertEqual('+X', normalization['sourceForwardAxis'])
            self.assertEqual('+Y', normalization['sourceUpAxis'])
            animation = result['animations'][0]
            sampled = {}
            for channel in animation['channels']:
                path = channel['target']['path']
                sampler = animation['samplers'][channel['sampler']]
                if path == 'translation':
                    values, _ = accessor(result, binary_out, sampler['output'])
                    sampled[channel['target']['node']] = values
            np.testing.assert_allclose(sampled[0][-1], [0, 0, -0.1], atol=1e-6)
            np.testing.assert_allclose(sampled[1][-1], [0, 0, -0.2], atol=1e-6)
            np.testing.assert_allclose(sampled[2][-1], [0, 0, -0.1], atol=1e-6)

    def test_canonical_source_axes_are_identity(self):
        np.testing.assert_allclose(source_to_canonical_basis('-Z', '+Y'), np.eye(3), atol=1e-6)

    def test_rotations_are_conjugated_into_the_canonical_basis(self):
        conversion = source_to_canonical_basis('+X', '+Y')
        angle = np.pi / 2
        source = np.eye(4)
        source[:3, :3] = [[1, 0, 0], [0, np.cos(angle), -np.sin(angle)],
                          [0, np.sin(angle), np.cos(angle)]]

        canonical = canonicalize_delta(source, conversion)
        canonical_rotation = quaternion_matrix(np.array([0, 0, -np.sin(angle / 2), np.cos(angle / 2)]))

        np.testing.assert_allclose(canonical[:3, :3], canonical_rotation, atol=1e-6)
        np.testing.assert_allclose(canonical[:3, 3], [0, 0, 0], atol=1e-6)

    def test_rejects_nonperpendicular_source_axes(self):
        with self.assertRaisesRegex(ValueError, 'perpendicular'):
            source_to_canonical_basis('+X', '-X')


if __name__ == '__main__':
    unittest.main()
