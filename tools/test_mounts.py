"""`specs/mounts.json` against the shipped default packs: rails, slots, sight fit."""
import json
from pathlib import Path
import sys
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))

from glb_format import read_doc  # noqa: E402
from malib import mounts  # noqa: E402
from malib.gltf import compose, quaternion_from_rotation  # noqa: E402
from malib.rig import metres_per_unit  # noqa: E402

PACKS = Path(__file__).resolve().parents[1] / 'content/packs'
SPEC = mounts.load()
PITCH_MM = 10
FACE_MM = 30


def attachments():
    pool = {}
    for entry in SPEC['attachments']:
        for f in sorted((PACKS / entry['id']).glob('mineassault/*/attachments/*.json')):
            d = json.loads(f.read_text())
            pool.setdefault(d['slot'], []).append((f'{entry["id"]}:{f.stem}', d))
    return pool


def root_frames(doc):
    """(role, interface) -> frame relative to the parent of its root-child ancestor chain (nested rails: MGL)."""
    nodes = doc['nodes']
    parent = {c: i for i, n in enumerate(nodes) for c in n.get('children', [])}
    root = next(i for i, n in enumerate(nodes) if (n.get('extras') or {}).get('mineassaultRole') == 'root')
    out = {}
    for i, n in enumerate(nodes):
        e = n.get('extras') or {}
        if not e.get('mineassaultRole'):
            continue
        m, k = np.eye(4), i
        while k != root and k in parent:
            m = compose(np.array(nodes[k].get('translation', [0, 0, 0])), np.array(nodes[k].get('rotation', [0, 0, 0, 1])),
                        np.array(nodes[k].get('scale', [1, 1, 1]))) @ m
            k = parent[k]
        out[(e['mineassaultRole'], e.get('mineassaultInterface'))] = m
    return out


def frames(doc):
    return {k: m[:3, 3] for k, m in root_frames(doc).items()}


def rotations(doc):
    return {k: quaternion_from_rotation(m[:3, :3] / np.linalg.norm(m[:3, :3], axis=0)) for k, m in root_frames(doc).items()}


def guns():
    for pack, entries in SPEC['guns'].items():
        for gun_id, mount in entries.items():
            path = next((PACKS / pack / 'mineassault').glob(f'*/guns/{gun_id}.json'))
            definition = json.loads(path.read_text())
            ns, rel = definition['model'].split(':', 1)
            yield gun_id, mount, definition, read_doc(PACKS / pack / 'assets' / ns / rel)


def mount_mm(rl: str):
    ns, name = rl.split(':', 1)
    d = json.loads(next((PACKS / ns / 'mineassault').glob(f'*/attachments/{name}.json')).read_text())
    mns, rel = d['model'].split(':', 1)
    f = frames(read_doc(PACKS / ns / 'assets' / mns / rel))
    return d, float(np.linalg.norm(f[('mount_end', None)] - f[('mount', None)]) * metres_per_unit(d) * 1000)


class MountsTest(unittest.TestCase):
    def test_slots_and_rails_match_spec(self):
        pool = attachments()
        for gun_id, mount, definition, doc in guns():
            with self.subTest(gun_id):
                merged = mounts.merged(definition, SPEC, mount, pool)
                self.assertEqual(merged.get('slots'), definition.get('slots'))
                self.assertEqual(merged.get('hide'), definition.get('hide'))
                for rail in mounts.rails(mount.get('frames', {})):
                    self.assertIn(rail, definition['rails'])
                for key, f in mount.get('frames', {}).items():
                    role, interface = key.split(':')
                    root_metres = metres_per_unit(definition) * 1000
                    at, rotation = (f['at'], f['rotation']) if isinstance(f, dict) else (f, [0, 0, 0, 1])
                    self.assertTrue(np.allclose(frames(doc)[(role, interface)] * root_metres, at, atol=1e-2), key)
                    self.assertTrue(np.allclose(rotations(doc)[(role, interface)], rotation, atol=1e-6), key)

    def test_every_accepted_sight_fits_a_notch(self):
        for gun_id, mount, definition, doc in guns():
            f = frames(doc)
            host = metres_per_unit(definition) * 1000
            for slot, sd in definition.get('slots', {}).items():
                if 'rail' not in sd or not mount.get('slots', {}).get(slot):
                    continue
                start, end = f[('rail_start', sd['rail'])], f[('rail_end', sd['rail'])]
                length = float(np.linalg.norm(end - start)) * host
                eye = float(np.dot(f[('cheek', None)] - start, (end - start) / np.linalg.norm(end - start))) * host
                for rl in sd['accepts']:
                    with self.subTest(f'{gun_id} {rl}'):
                        a, footprint = mount_mm(rl)
                        fits = [k for k in range(int(length // PITCH_MM) + 1)
                                if k * PITCH_MM + footprint <= length
                                and ('sight' not in a or k * PITCH_MM - a.get('rear', 0) >= eye + FACE_MM)]
                        self.assertTrue(fits, f'rail {length:.0f} mm, eye {eye:.0f} mm')


if __name__ == '__main__':
    unittest.main()
