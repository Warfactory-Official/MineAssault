#!/usr/bin/env python3
"""Independent structural audit of capability-based role requirements."""
import json
from pathlib import Path
import tempfile
import unittest

from verify_baked_assets import inspect_semantic


class SemanticAuditTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.pack = Path(self.tmp.name)
        (self.pack / 'pack.mcmeta').write_text(json.dumps({'mineassault': {'anchors': True}}))
        self.model = self.pack / 'assets/test/models/demo.gltf'
        self.model.parent.mkdir(parents=True)

    def inspect(self, kind, roles, data):
        nodes = []
        for i, role in enumerate(roles):
            nodes.append({'name': f'source_name_{i}', 'translation': [0, 0, -1 if role in
                          ('muzzle', 'sight_front') else 0],
                          'extras': {'mineassaultRole': role}})
        self.model.write_text(json.dumps({'nodes': nodes}))
        return inspect_semantic(kind, 'test:demo', self.pack, {'model': 'test:models/demo.gltf', **data})

    def test_magazine_feed_is_conditional(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', 'sight_rear', 'sight_front']
        gun = {'feed': {'magazine': {}}, 'ads': {'aimNode': 'legacy'}}
        self.assertTrue(any('mag_socket: required because feed.type' in e
                            for e in self.inspect('guns', roles, gun)))
        self.assertEqual([], self.inspect('guns', roles + ['mag_socket'], gun))
        self.assertEqual([], self.inspect('guns', roles, {'feed': {'internal': {}},
                                                          'ads': {'aimNode': 'legacy'}}))

    def test_independent_interfaces(self):
        self.assertEqual([], self.inspect('magazines', ['root', 'mount'], {}))
        self.assertTrue(any('mount:' in e for e in self.inspect('magazines', ['root'], {})))
        self.assertEqual([], self.inspect('attachments',
                                          ['root', 'mount', 'sight_eye', 'sight_lens'], {'sight': {}}))
        self.assertTrue(any('sight_eye:' in e for e in self.inspect('attachments',
                                                                    ['root', 'mount'], {'sight': {}})))

    def test_duplicate_role_and_opt_in(self):
        self.assertTrue(any('duplicate role' in e for e in self.inspect('magazines',
                                                                         ['root', 'mount', 'mount'], {})))
        (self.pack / 'pack.mcmeta').write_text(json.dumps({'mineassault': {}}))
        self.assertTrue(any('mineassault.anchors' in e for e in self.inspect('magazines',
                                                                              ['root', 'mount'], {})))


if __name__ == '__main__':
    unittest.main()
