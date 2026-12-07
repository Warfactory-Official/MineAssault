#!/usr/bin/env python3
"""Independent structural audit of capability-based role requirements."""
import json
from pathlib import Path
import tempfile
import unittest

from verify_baked_assets import inspect, inspect_motion_metadata


class SemanticAuditTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.pack = Path(self.tmp.name)
        (self.pack / 'pack.mcmeta').write_text(json.dumps({'mineassault': {}}))
        self.model = self.pack / 'assets/test/models/demo.gltf'
        self.model.parent.mkdir(parents=True)

    def inspect(self, kind, roles, data):
        nodes = []
        for i, entry in enumerate(roles):
            role, interface = entry if isinstance(entry, tuple) else (entry, None)
            extras = {'mineassaultRole': role}
            if interface is not None:
                extras['mineassaultInterface'] = interface
            node = {'name': f'source_name_{i}', 'translation': [0, 0, -1 if role in
                          ('muzzle', 'sight_front', 'sight_lens', 'rail_end') else 0],
                    'extras': extras}
            if role == 'sight_lens':
                node['mesh'] = 0
            nodes.append(node)
        self.model.write_text(json.dumps({'nodes': nodes}))
        return inspect(kind, 'test:demo', self.pack, {'model': 'test:models/demo.gltf', **data})

    def write(self, nodes):
        self.model.write_text(json.dumps({'nodes': nodes}))

    def gun(self, data):
        return inspect('guns', 'test:demo', self.pack, {'model': 'test:models/demo.gltf',
                                                        'feed': {'internal': {'perRound': False}}, **data})

    @staticmethod
    def role(name, role, **node):
        return {'name': name, 'extras': {'mineassaultRole': role}, **node}

    IRONS = ['sight_rear', 'sight_front']

    def test_parent_transforms_compose_and_unnormalised_quaternions_match_java(self):
        nodes = [self.role('root', 'root', children=[1, 2, 3, 4, 5], rotation=[0, 2, 0, 0]),
                 self.role('breech', 'breech', rotation=[0, 1, 0, 0]),
                 self.role('muzzle', 'muzzle', translation=[0, 0, 1]),
                 self.role('grip', 'grip_right'),
                 self.role('rear', 'sight_rear', rotation=[0, 1, 0, 0], translation=[0, 1, 0]),
                 self.role('front', 'sight_front', translation=[0, 1, 1])]
        self.write(nodes)
        self.assertEqual([], self.gun({}), 'root yaw 180 (|q| = 2) turns the muzzle to -Z, along breech -Z')

    def test_mirrored_frames_are_rejected(self):
        self.write([self.role('root', 'root'), self.role('breech', 'breech'),
                    self.role('muzzle', 'muzzle', translation=[0, 0, -1]),
                    self.role('grip', 'grip_right', scale=[-1, 1, 1]), self.role('rear', 'sight_rear'),
                    self.role('front', 'sight_front', translation=[0, 0, -1])])
        self.assertTrue(any('grip_right: mirrored frame' in e for e in self.gun({})))

    def test_posed_frames_under_hideable_nodes_are_rejected(self):
        self.write([self.role('root', 'root'), self.role('breech', 'breech'),
                    self.role('muzzle', 'muzzle', translation=[0, 0, -1]),
                    {'name': 'handguard', 'children': [4]}, self.role('grip_l', 'grip_left'),
                    self.role('grip', 'grip_right'), self.role('rear', 'sight_rear'),
                    self.role('front', 'sight_front', translation=[0, 0, -1])])
        self.assertEqual([], self.gun({}))
        errors = self.gun({'slots': {'sight': {'placement': {'x:y': {'hide': ['handguard']}}}}})
        self.assertTrue(any('grip_left: on grip_l sits under hideable node handguard' in e for e in errors), errors)

    def test_guns_need_a_role_annotated_model_and_irons(self):
        self.assertEqual(['model: required (semantic rig)'], inspect('guns', 'test:demo', self.pack, {}))
        self.assertEqual([], inspect('magazines', 'test:demo', self.pack, {}))
        self.write([{'name': 'body'}])
        self.assertTrue(any('no mineassaultRole frames' in e for e in self.gun({})))
        errors = self.inspect('guns', ['root', 'breech', 'muzzle', 'grip_right'],
                              {'feed': {'internal': {'perRound': False}}})
        self.assertTrue(any('sight_rear: required because the iron line of sight' in e for e in errors))

    def test_arm_texture_slots_are_rejected(self):
        self.model.write_text(json.dumps({'nodes': [self.role('root', 'root'), self.role('mount', 'mount')],
                                          'materials': [{'extras': {'textureSlot': 'player_arm'}}]}))
        self.assertTrue(any('textureSlot' in e for e in inspect('magazines', 'test:demo', self.pack,
                                                                {'model': 'test:models/demo.gltf'})))

    def test_laser_interfaces_pair_with_the_definition(self):
        roles = ['root', 'mount', ('laser', 'beam')]
        self.assertEqual([], self.inspect('attachments', roles, {'laser': {'color': '#ff0000'}}))
        self.assertTrue(any('require a laser definition' in e for e in self.inspect('attachments', roles, {})))
        self.assertTrue(any('laser interface frame' in e for e in self.inspect(
            'attachments', roles[:-1], {'laser': {'color': '#ff0000'}})))

    def test_flashlight_interfaces_pair_with_the_definition(self):
        light = ('flashlight', 'light')
        gun = {'feed': {'internal': {'perRound': False}}}
        self.assertTrue(any('flashlight interface frame' in e for e in self.inspect(
            'guns', ['root'], {**gun, 'flashlight': {}})))
        self.assertFalse(any('flashlight' in e for e in self.inspect('guns', ['root', light], {**gun, 'flashlight': {}})))
        self.assertFalse(any('flashlight' in e for e in self.inspect('attachments', ['root', 'mount'],
                                                                     {'slot': 'flashlight'})))
        self.assertEqual([], self.inspect('attachments', ['root', 'mount', light], {'flashlight': {}}))
        self.assertTrue(any('require a flashlight definition' in e for e in self.inspect(
            'attachments', ['root', 'mount', light], {})))

    def test_model_resolves_through_the_required_pack(self):
        base = Path(self.tmp.name) / 'packs'
        own, lib = base / 'own', base / 'lib'
        for pack, meta in ((own, {'id': 'own', 'requires': ['lib']}), (lib, {'id': 'lib'})):
            pack.mkdir(parents=True)
            (pack / 'pack.mcmeta').write_text(json.dumps({'mineassault': meta}))
        model = lib / 'assets/test/models/demo.gltf'
        model.parent.mkdir(parents=True)
        model.write_text(json.dumps({'nodes': [self.role('root', 'root'), self.role('mount', 'mount')]}))
        self.assertEqual([], inspect('magazines', 'test:demo', own, {'model': 'test:models/demo.gltf'}))

    def test_magazine_feed_is_conditional(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', 'sight_rear', 'sight_front']
        gun = {'feed': {'magazine': {}}, 'ads': {}}
        self.assertTrue(any('mag_socket: required because feed.type' in e
                            for e in self.inspect('guns', roles, gun)))
        self.assertEqual([], self.inspect('guns', roles + ['mag_socket'], gun))
        self.assertEqual([], self.inspect('guns', roles, {'feed': {'internal': {'perRound': False}},
                                                          'ads': {}}))

    def test_independent_interfaces(self):
        self.assertEqual([], self.inspect('magazines', ['root', 'mount'], {}))
        self.assertTrue(any('mount:' in e for e in self.inspect('magazines', ['root'], {})))
        self.assertEqual([], self.inspect('attachments',
                                          ['root', 'mount', ('sight_eye', 'main'), ('sight_lens', 'main')],
                                          {'sight': {'channels': [{'id': 'main'}]}}))
        self.assertTrue(any('sight.channels: required' in e for e in self.inspect('attachments',
                                                                                   ['root', 'mount'], {'sight': {}})))

    def test_duplicate_role(self):
        self.assertTrue(any('duplicate role' in e for e in self.inspect('magazines',
                                                                         ['root', 'mount', 'mount'], {})))

    def test_repeated_optic_interfaces_pair_by_id(self):
        roles = ['root', 'mount', ('sight_eye', 'main'), ('sight_lens', 'main'),
                 ('sight_eye', 'side'), ('sight_lens', 'side')]
        data = {'sight': {'channels': [{'id': 'main'}, {'id': 'side'}]}}
        self.assertEqual([], self.inspect('attachments', roles, data))
        self.assertTrue(any('matching optic interface' in e for e in self.inspect(
            'attachments', roles[:-1], data)))

    def test_fixed_slots_and_rails_resolve_by_interface_id(self):
        roles = ['root', 'breech', 'muzzle', 'grip_right', *self.IRONS, ('mount_socket', 'sight'),
                 ('rail_start', 'top'), ('rail_end', 'top')]
        data = {'feed': {'internal': {'perRound': False}}, 'ads': {},
                'slots': {'sight': {'accepts': []}, 'barrel': {'rail': 'top', 'accepts': []}},
                'rails': {'top': {}}}
        self.assertEqual([], self.inspect('guns', roles + ['cheek'], data))
        self.assertTrue(any("semantic interface 'top'" in e for e in self.inspect('guns', roles[:-1] + ['cheek'],
                                                                                   data)))
        self.assertIn("cheek: required because rail 'top' without eye (ADS eye pinned at the cheek)",
                      self.inspect('guns', roles, data))
        self.assertEqual([], self.inspect('guns', roles, {**data, 'rails': {'top': {'eye': -50}}}))

    def cheek_gun(self, end, split=False, cheek=True):
        """Gun with `cheek` (origin) and `cheek_end` (z = `end`) under `root`, or `cheek_end` under `other`."""
        nodes = [self.role('root', 'root', children=[1, 2, 3, 4, 5, 6]),
                 self.role('breech', 'breech'), self.role('muzzle', 'muzzle', translation=[0, 0, -1]),
                 self.role('grip', 'grip_right'), self.role('rear', 'sight_rear', translation=[0, 1, 0]),
                 self.role('front', 'sight_front', translation=[0, 1, -1]), {'name': 'other', 'children': []},
                 self.role('cheek_end', 'cheek_end', translation=[0, 0, end])]
        nodes[6 if split else 0]['children'].append(7)
        if cheek:
            nodes[0]['children'].append(8)
            nodes.append(self.role('cheek', 'cheek'))
        self.write(nodes)
        return [e for e in self.gun({}) if 'cheek' in e]

    def test_cheek_end_range(self):
        unit = 1 / (0.09375 * 1000)  # default display: 0.09375 m per unit
        self.assertEqual([], self.cheek_gun(-50 * unit))
        self.assertEqual(['cheek_end under 10.0 mm from cheek (one ADS eye notch)'], self.cheek_gun(-5 * unit))
        self.assertEqual(["cheek_end must share cheek's parent"], self.cheek_gun(-50 * unit, split=True))
        self.assertEqual(['cheek: required because cheek_end ends the ADS eye range starting there'],
                         self.cheek_gun(-50 * unit, cheek=False))

    def test_sight_leaf_needs_ladder_and_notch_child(self):
        def errors(ads, child=True):
            nodes = [self.role('root', 'root', children=[1, 2, 3, 4, 5]),
                     self.role('breech', 'breech'), self.role('muzzle', 'muzzle', translation=[0, 0, -1]),
                     self.role('grip', 'grip_right'), self.role('front', 'sight_front', translation=[0, 1, -1]),
                     self.role('leaf', 'sight_leaf', translation=[0, 0.9, -0.2]),
                     self.role('rear', 'sight_rear', translation=[0, 0.1, 0.2])]
            nodes[5 if child else 0].setdefault('children', []).append(6)
            self.write(nodes)
            return [e for e in self.gun({'ads': ads}) if e.startswith('sight_')]
        self.assertEqual([], errors({'ladder': 'wflib:7.62x39/ball'}))
        self.assertEqual(['sight_leaf requires ads.ladder (leaf angle per zero step)'], errors({}))
        self.assertEqual(['sight_rear must be a child of sight_leaf (notch rides the leaf)'],
                         errors({'ladder': 'wflib:7.62x39/ball'}, child=False))

    def test_operations_drive_mechanism_roles_and_per_round_loading(self):
        common = ['root', 'breech', 'muzzle', 'grip_right', *self.IRONS]
        data = {'feed': {'internal': {'perRound': False}}, 'ads': {}, 'operations': ['pump']}
        self.assertTrue(any("pump_grab: required because operations includes 'pump'" in e
                            for e in self.inspect('guns', common + ['pump'], data)))
        self.assertEqual([], self.inspect('guns', common + ['pump', 'pump_grab'], data))
        self.assertTrue(any("operations entry 'pump'" in e for e in self.inspect(
            'guns', common + ['pump', 'pump_grab'], {'feed': data['feed'], 'ads': {}})))

        per_round = {'feed': {'internal': {'perRound': True}}, 'ads': {},
                     'operations': ['single_round_load']}
        self.assertTrue(any('load_socket: required because feed.internal.perRound = true' in e
                            for e in self.inspect('guns', common, per_round)))
        self.assertEqual([], self.inspect('guns', common + ['load_socket'], per_round))

    def test_chamber_seat_and_extractor_follow_the_java_validator(self):
        def errors(seat=None, under=None, extra=()):
            nodes = [self.role('root', 'root'), self.role('breech', 'breech'),
                     self.role('muzzle', 'muzzle', translation=[0, 0, -1]), self.role('grip', 'grip_right'),
                     self.role('rear', 'sight_rear'), self.role('front', 'sight_front', translation=[0, 0, -1]),
                     self.role('seat', 'chamber_seat', **(seat or {})),
                     self.role('moving', under or 'bolt'), *extra]
            if under:
                nodes[-1 - len(extra)]['children'] = [6]
            self.write(nodes)
            data = {'operations': ['slide' if under == 'slide' else 'bolt']}
            return [e for e in self.gun(data) if 'chamber' in e or 'extractor' in e or 'cylinder' in e]

        self.assertEqual([], errors())
        for moving in ('bolt', 'slide'):
            self.assertEqual([f'chamber_seat must not ride {moving} (static: the bolt travel is added)'],
                             errors(under=moving))
        self.assertEqual(['chamber_seat: frame carries a mesh'], errors({'mesh': 0}))
        self.assertEqual(['chambered round: chamber_seat -Z disagrees with muzzle'], errors({'rotation': [0, 1, 0, 0]}))
        extractor = self.role('ejector', 'extractor')
        self.assertEqual(['cylinder: required because extractor travels along the cylinder axis'],
                         errors(extra=[extractor]))
        self.assertEqual([], errors(extra=[extractor, self.role('drum', 'cylinder')]))

    def test_motion_source_and_target_channels_are_unique_and_complete(self):
        nodes = [{'name': 'motion_weapon', 'children': [1, 2, 3],
                  'extras': {'mineassaultMotionChannel': 'weapon'}}]
        nodes += [{'name': f'motion_{channel}', 'extras': {'mineassaultMotionChannel': channel}}
                  for channel in ('hand_left', 'hand_right')]
        nodes.append({'name': 'contact_grip_right', 'extras': {'mineassaultMotionContact': 'grip_right'}})
        normalization = {
            'canonicalFrame': 'mineassault-v2', 'sourceForwardAxis': '-Z', 'sourceUpAxis': '+Y',
            'sourceToCanonicalMatrix': [1, 0, 0, 0, 1, 0, 0, 0, 1],
        }
        self.model.write_text(json.dumps({'nodes': nodes,
                                          'extras': {'mineassaultMotionNormalization': normalization},
                                          'animations': [{'name': 'inspect'}]}))
        motion = {'model': 'test:models/demo.gltf', 'clip': 'inspect'}
        self.assertEqual([], inspect_motion_metadata('motions', 'test:motion', self.pack, motion))

        invalid_normalization = dict(normalization, sourceToCanonicalMatrix=[1, 0, 0, 0, 1, 0, 0, 0, -1])
        self.model.write_text(json.dumps({'nodes': nodes,
                                          'extras': {'mineassaultMotionNormalization': invalid_normalization},
                                          'animations': [{'name': 'inspect'}]}))
        self.assertTrue(any('does not match its declared source axes' in error
                            for error in inspect_motion_metadata('motions', 'test:motion', self.pack, motion)))

        self.model.write_text(json.dumps({'nodes': nodes[:3], 'extras': {'mineassaultMotionNormalization': normalization},
                                          'animations': [{'name': 'inspect'}]}))
        self.assertTrue(any('grip_right at the weapon pivot' in error
                            for error in inspect_motion_metadata('motions', 'test:motion', self.pack, motion)))

        target_nodes = [{'name': 'root', 'children': [1, 2], 'extras': {'mineassaultMotionTarget': 'weapon'}},
                        {'name': 'left', 'extras': {'mineassaultMotionTarget': 'hand_left'}},
                        {'name': 'right', 'extras': {'mineassaultMotionTarget': 'hand_right'}}]
        self.model.write_text(json.dumps({'nodes': target_nodes}))
        gun = {'model': 'test:models/demo.gltf', 'animationFamily': 'test:ak', 'animations': {}}
        self.assertEqual([], inspect_motion_metadata('guns', 'test:gun', self.pack, gun))

        target_nodes[0]['children'] = [1]
        self.model.write_text(json.dumps({'nodes': target_nodes}))
        self.assertTrue(any('hand_right: must be a child of the weapon frame' in error
                            for error in inspect_motion_metadata('guns', 'test:gun', self.pack, gun)))

        target_nodes[0]['children'] = [1, 2, 3]
        target_nodes.append({'name': 'fist', 'extras': {'mineassaultMotionContact': 'grip_right'}})
        self.model.write_text(json.dumps({'nodes': target_nodes}))
        self.assertTrue(any('belong to motion assets' in error for error in inspect_motion_metadata(
            'guns', 'test:gun', self.pack, gun)))

if __name__ == '__main__':
    unittest.main()
