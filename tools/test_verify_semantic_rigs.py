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

    def inspect(self, kind, roles, data, legacy_sight=False):
        nodes = []
        for i, entry in enumerate(roles):
            role, interface = entry if isinstance(entry, tuple) else (entry, None)
            extras = {'mineassaultRole': role}
            if interface is not None:
                extras['mineassaultInterface'] = interface
            if legacy_sight and i == 0:
                extras['mineassaultSight'] = {'id': 'old'}
            node = {'name': f'source_name_{i}', 'translation': [0, 0, -1 if role in
                          ('muzzle', 'sight_front', 'sight_lens', 'rail_end') else 0],
                    'extras': extras}
            if role == 'sight_lens':
                node['mesh'] = 0
            nodes.append(node)
        self.model.write_text(json.dumps({'nodes': nodes}))
        return inspect_semantic(kind, 'test:demo', self.pack, {'model': 'test:models/demo.gltf', **data})

    def test_magazine_feed_is_conditional(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', 'sight_rear', 'sight_front']
        gun = {'feed': {'magazine': {}}, 'ads': {}}
        self.assertTrue(any('mag_socket: required because feed.type' in e
                            for e in self.inspect('guns', roles, gun)))
        self.assertEqual([], self.inspect('guns', roles + ['mag_socket'], gun))
        self.assertEqual([], self.inspect('guns', roles, {'feed': {'internal': {}},
                                                          'ads': {}}))

    def test_complete_semantic_sights_reject_manual_geometry(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', 'sight_rear', 'sight_front']
        errors = self.inspect('guns', roles, {'feed': {'internal': {}}, 'ads': {'aimNode': 'legacy'}})
        self.assertTrue(any('ads.aimNode' in error for error in errors))

    def test_independent_interfaces(self):
        self.assertEqual([], self.inspect('magazines', ['root', 'mount'], {}))
        self.assertTrue(any('mount:' in e for e in self.inspect('magazines', ['root'], {})))
        self.assertEqual([], self.inspect('attachments',
                                          ['root', 'mount', ('sight_eye', 'main'), ('sight_lens', 'main')],
                                          {'sight': {'channels': [{'id': 'main'}]}}))
        self.assertTrue(any('sight.channels: required' in e for e in self.inspect('attachments',
                                                                                   ['root', 'mount'], {'sight': {}})))

    def test_duplicate_role_and_opt_in(self):
        self.assertTrue(any('duplicate role' in e for e in self.inspect('magazines',
                                                                         ['root', 'mount', 'mount'], {})))
        (self.pack / 'pack.mcmeta').write_text(json.dumps({'mineassault': {}}))
        self.assertTrue(any('mineassault.anchors' in e for e in self.inspect('magazines',
                                                                              ['root', 'mount'], {})))

    def test_repeated_optic_interfaces_pair_by_id(self):
        roles = ['root', 'mount', ('sight_eye', 'main'), ('sight_lens', 'main'),
                 ('sight_eye', 'side'), ('sight_lens', 'side')]
        data = {'sight': {'channels': [{'id': 'main'}, {'id': 'side'}]}}
        self.assertEqual([], self.inspect('attachments', roles, data))
        self.assertTrue(any('matching optic interface' in e for e in self.inspect(
            'attachments', roles[:-1], data)))

    def test_fixed_slots_and_rails_resolve_by_interface_id(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', ('mount_socket', 'sight'),
                 ('rail_start', 'top'), ('rail_end', 'top')]
        data = {'feed': {'internal': {}}, 'ads': {},
                'slots': {'sight': {'accepts': []}, 'barrel': {'rail': 'top', 'accepts': []}},
                'rails': {'top': {}}}
        self.assertEqual([], self.inspect('guns', roles, data))
        self.assertTrue(any("semantic interface 'top'" in e for e in self.inspect('guns', roles[:-1], data)))

    def test_legacy_sight_hints_conflict_with_canonical_roles(self):
        errors = self.inspect('magazines', ['root', 'mount'], {}, legacy_sight=True)
        self.assertTrue(any('retired beside semantic roles' in error for error in errors))


if __name__ == '__main__':
    unittest.main()
