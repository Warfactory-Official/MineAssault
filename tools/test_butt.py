"""malib/butt.py on shipped default guns (read-only) + `--move` on a temp pack copy."""
from __future__ import annotations

import json
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from malib import butt, preview

PACKS = Path(__file__).resolve().parents[1] / 'content' / 'packs'


def model(pack, name):
    return next((PACKS / pack).glob(f'assets/*/models/{name}.glb')).resolve()


def gun(path):
    model_ = butt.load(path)
    return model_, preview.gun_def(path)[1]


class ButtTest(unittest.TestCase):
    def test_golden_aks_on_the_plate(self):
        for name in ('ak_19', 'ak_74m', 'akm', 'aks_74', 'aks_74u'):
            g, d = gun(model('ma_defaults_rifles', name))
            found = butt.probe(g, d)
            self.assertLess(abs(butt.offset(g, d, found)).max(), 0.017, name)
            self.assertEqual(butt.problems(g, d), [], name)

    def test_pistols_stockless_launchers_none(self):
        g, d = gun(model('ma_defaults_pistols', 'g17'))
        self.assertIn('stockless', butt.probe(g, d))
        g, d = gun(model('ma_defaults_launchers', 'rpg7'))
        self.assertIsNone(butt.probe(g, d))

    def test_floating_butt_flagged_and_moved(self):
        source = model('ma_defaults_ww2', 'stg44')
        g, d = gun(source)
        self.assertTrue(butt.problems(g, d))
        with tempfile.TemporaryDirectory() as temp:
            pack = Path(temp) / 'ma_defaults_ww2'
            original = PACKS / 'ma_defaults_ww2'
            pack.mkdir()
            shutil.copy2(original / 'pack.mcmeta', pack / 'pack.mcmeta')
            target = pack / source.relative_to(original.resolve())
            target.parent.mkdir(parents=True)
            shutil.copy2(source, target)
            for definition in (original / 'mineassault').glob('*/guns/stg44.json'):
                copy = pack / definition.relative_to(original)
                copy.parent.mkdir(parents=True)
                copy.write_text(json.dumps(json.loads(definition.read_text())))
            with mock.patch.object(butt, 'BACKUPS', Path(temp) / 'backups'):
                done = butt.command([pack], True, True)
            self.assertEqual(list(next(iter(done.values()))), ['moved'])
            g, d = gun(target.resolve())
            self.assertEqual(butt.problems(g, d), [])
            self.assertLess(abs(butt.offset(g, d, butt.probe(g, d))).max(), 1e-4)


if __name__ == '__main__':
    unittest.main()
