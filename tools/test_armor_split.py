"""Tests for splitting converted MW suits and freeing exoskeleton slots."""
from __future__ import annotations

import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

from malib import armor_split

PARTS = ['body', 'left_arm', 'right_arm', 'left_leg', 'right_leg', 'head']
MODEL = {
    'asset': {'version': '2.0'},
    'buffers': [{'uri': 'suit.bin', 'byteLength': 4}],
    'meshes': [{'name': p} for p in PARTS],
    'nodes': [{'name': p, 'mesh': i} for i, p in enumerate(PARTS)],
    'scenes': [{'nodes': list(range(len(PARTS)))}],
}


def write(path: Path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data))


class ArmorSplitTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.pack = Path(tmp.name) / 'mwarchive.test.gear'
        self.backups = mock.patch.object(armor_split, 'BACKUPS', Path(tmp.name) / 'backups')
        self.backups.start()
        self.addCleanup(self.backups.stop)
        models = self.pack / 'assets/mw/models/p/armor'
        write(models / 'suit.gltf', MODEL)
        write(models / 'exo.gltf', MODEL)
        write(self.pack / 'assets/mw/lang/en_us.json', {'item.mw.p.armor.suit': 'Suit'})
        defs = self.pack / 'mineassault/mw/armor/p/armor'
        protection = {'kinetic': {'dr': 0.4}}
        write(defs / 'suit.json', {'slot': 'chest', 'model': 'mw:models/p/armor/suit.gltf', 'durability': 500,
                                   'occupies': ['head', 'legs'], 'protection': protection})
        write(defs / 'exo.json', {'slot': 'feet', 'model': 'mw:models/p/armor/exo.gltf', 'durability': 2000,
                                  'occupies': ['chest', 'legs'], 'protection': protection})
        write(defs / 'vest.json', {'slot': 'legs', 'model': 'mw:models/p/armor/exo.gltf', 'durability': 1,
                                   'occupies': ['chest']})

    def read(self, rel):
        return json.loads((self.pack / rel).read_text())

    def test_dry_run_changes_nothing(self):
        before = self.read('mineassault/mw/armor/p/armor/suit.json')
        report = armor_split.command([self.pack], write=False)['mwarchive.test.gear']
        self.assertEqual({'suit': ['chest', 'head', 'legs']}, report['suits'])
        self.assertEqual(['exo'], report['exoskeletons'])
        self.assertEqual(['vest'], list(report['skipped']))
        self.assertEqual(before, self.read('mineassault/mw/armor/p/armor/suit.json'))

    def test_apply_splits_suit_and_frees_exoskeleton(self):
        armor_split.command([self.pack], write=True)
        defs, models = 'mineassault/mw/armor/p/armor/', 'assets/mw/models/p/armor/'
        chest, head, legs = (self.read(defs + f) for f in ('suit.json', 'suit_head.json', 'suit_legs.json'))
        self.assertNotIn('occupies', chest)
        self.assertEqual(('chest', 'head', 'legs'), (chest['slot'], head['slot'], legs['slot']))
        self.assertEqual(chest['protection'], legs['protection'])
        # 500 shared by coverage 0.40 / 0.15 / 0.30 of 0.85
        self.assertEqual((235, 88, 176), (chest['durability'], head['durability'], legs['durability']))
        self.assertEqual('mw:models/p/armor/suit_legs.gltf', legs['model'])
        for name, parts in (('suit_chest', ['body', 'left_arm', 'right_arm']), ('suit_head', ['head']),
                            ('suit_legs', ['left_leg', 'right_leg'])):
            doc = self.read(models + name + '.gltf')
            self.assertEqual(parts, [n['name'] for n in doc['nodes']])
            self.assertEqual(parts, [doc['meshes'][n['mesh']]['name'] for n in doc['nodes']])
            self.assertEqual(list(range(len(parts))), doc['scenes'][0]['nodes'])
            self.assertEqual(MODEL['buffers'], doc['buffers'])
        exo = self.read(defs + 'exo.json')
        self.assertNotIn('occupies', exo)
        self.assertEqual('mw:models/p/armor/exo.gltf', exo['model'])
        self.assertEqual(['chest'], self.read(defs + 'vest.json')['occupies'])
        lang = self.read('assets/mw/lang/en_us.json')
        self.assertEqual(('Suit (Head)', 'Suit (Legs)'), (lang['item.mw.p.armor.suit_head'],
                                                          lang['item.mw.p.armor.suit_legs']))
        # second run: nothing left to split
        self.assertEqual([], armor_split.command([self.pack], write=True)['mwarchive.test.gear']['suits'] or [])


if __name__ == '__main__':
    unittest.main()
