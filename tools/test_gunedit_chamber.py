"""`gun-edit` chamber-seat / port / bolt-body / round-frames / squeeze + role `extractor` (malib/gunedit.py,
assetcheck.py) on temp copies of shipped default guns. Calibre sizes come from the sibling WFLib checkout."""
from __future__ import annotations

import io
import json
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile
import unittest
from unittest import mock
import warnings

import numpy as np

from malib import assetcheck, gunedit, stroke

ROOT = Path(__file__).resolve().parents[1]
# Fixtures come from this commit, not the working tree: shipped guns as before the edits under test (the ops refuse or
# no-op on guns that already have them).
FIXTURES = 'f787745a53b35d5e5265ca83592a8fa0371e19f7'
_cache = None


def setUpModule():
    global _cache
    _cache = tempfile.TemporaryDirectory()


def tearDownModule():
    _cache.cleanup()


def fixture(pack: str) -> Path:
    """content/packs/`pack` at FIXTURES, extracted once per run."""
    target = Path(_cache.name) / 'content' / 'packs' / pack
    if not target.exists():
        archive = subprocess.run(['git', '-C', str(ROOT), 'archive', FIXTURES, f'content/packs/{pack}'],
                                 capture_output=True)
        if archive.returncode:
            raise unittest.SkipTest(f'fixture commit {FIXTURES[:8]} not in this checkout (shallow clone?)')
        with tarfile.open(fileobj=io.BytesIO(archive.stdout)) as tar:
            tar.extractall(_cache.name, filter='data')
    return target


def role_extras(gun, role):
    return gun.body.doc['nodes'][gun.slot(role)].get('extras') or {}


def node(gun, name):
    return next(i for i, n in enumerate(gun.body.doc['nodes']) if n.get('name') == name)


def inside_box(tri, lo, hi, shrink=0.5):
    """Triangle area samples inside the box (`shrink` mm in: slivers under 1e-3 mm^2 stay uncut)."""
    w = np.array([[a, b, 10 - a - b] for a in range(11) for b in range(11 - a)]) / 10
    points = np.einsum('sk,nkc->nsc', w, tri).reshape(-1, 3)
    return int(((points > np.asarray(lo) + shrink) & (points < np.asarray(hi) - shrink)).all(1).sum())


@unittest.skipUnless(stroke.CATALOGUE.is_file(), 'sibling WfLib checkout')
class GunEditChamberTest(unittest.TestCase):
    def setUp(self):
        self._temp = tempfile.TemporaryDirectory()
        self.temp = Path(self._temp.name)
        self.packs = self.temp / 'packs'
        for name, value in (('PACKS', self.packs), ('JOURNAL', self.temp / 'journal'),
                            ('BACKUP', self.temp / 'backups')):
            patch = mock.patch.object(gunedit, name, value)
            patch.start()
            self.addCleanup(patch.stop)
        self.addCleanup(self._temp.cleanup)
        quiet = warnings.catch_warnings()
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)
        warnings.simplefilter('ignore', RuntimeWarning)  # stroke.openings: empty depth columns

    def pack(self, name):
        target = self.packs / f'ma_defaults_{name}'
        if not target.exists():
            shutil.copytree(fixture(target.name), target)

    def gun(self, pack, name):
        self.pack(pack)
        return gunedit.Gun(name)

    def apply(self, pack, name, ops, kept=True):
        self.pack(pack)
        log = gunedit.apply(name, ops, True)
        self.assertEqual(not kept, any('REVERTED' in line for line in log), '\n'.join(log))
        return '\n'.join(log)

    def files(self):
        return {p.relative_to(self.packs).as_posix(): p.read_bytes() for p in self.packs.rglob('*') if p.is_file()}

    def test_catalogue_found(self):
        self.assertEqual(65.0, stroke.dims()['12ga']['oal'])
        self.assertEqual(19.15, stroke.dims()['9x19']['case'])

    def test_seat_reproduces_authored_rims(self):
        for name, z in (('rem870', 69.6), ('spas12', 9.5), ('ks23', -31.6)):
            gun = self.gun('shotguns', name)
            for source in ('rim', 'face'):
                gunedit.op_chamber_seat(gun, source=source)
                self.assertAlmostEqual(z, gun.at(gun.slot('chamber_seat'))[2], delta=0.3, msg=f'{name} {source}')

    def test_seat_on_the_bore_under_the_root_and_moved_on_rerun(self):
        log = self.apply('pistols', 'usp', [{'op': 'chamber-seat'}])
        self.assertIn('(barrel,', log)
        gun = gunedit.Gun('usp')
        seat = gun.slot('chamber_seat')
        muzzle, _, back = gunedit.bore(gun)
        off = gun.at(seat) - muzzle
        self.assertLess(np.linalg.norm(off - (off @ back) * back), 0.01)
        self.assertEqual(gun.body.root, gun.parent(seat))
        self.apply('pistols', 'usp', [{'op': 'chamber-seat', 'at': 14.0}])
        gun = gunedit.Gun('usp')
        self.assertAlmostEqual(14.0, gun.at(gun.slot('chamber_seat'))[2], places=3)
        self.assertEqual(1, sum(gun.body.role(n) == 'chamber_seat' for n in gun.body.doc['nodes']))

    def test_seat_without_barrel_node_falls_back_to_the_magazine(self):
        self.assertIn('(mag,', self.apply('pistols', 'tt33', [{'op': 'chamber-seat'}]))

    def test_seat_refused_where_round_nodes_draw_the_rounds(self):
        with self.assertRaisesRegex(ValueError, 'roundNodes'):
            gunedit.op_chamber_seat(self.gun('revolvers', 'colt_python'))

    def test_seat_checks(self):
        gun = self.gun('pistols', 'usp')
        self.assertFalse([e for e in sum(gun.checks(), []) if 'chamber_seat' in e], 'seat-less gun flagged')
        before = self.files()
        gunedit.op_chamber_seat(gun)
        z = gun.at(gun.slot('chamber_seat'))
        log = self.apply('pistols', 'usp', [{'op': 'chamber-seat', 'at': [z[0] + 4, z[1], z[2]]}], kept=False)
        self.assertIn('off the bore line', log)
        self.assertEqual(before, self.files())
        log = self.apply('pistols', 'usp', [{'op': 'chamber-seat'},
                                            {'op': 'reparent', 'role': 'chamber_seat', 'to': 'raw:^usp9 slide_5$'}],
                         kept=False)
        self.assertIn('under moving part', log)

    def test_port_cuts_slide_and_barrel_and_builds_two_recesses(self):
        gun = self.gun('pistols', 'usp')
        before_model = assetcheck.check_model(gun.glb).errors
        gunedit.op_chamber_seat(gun)
        lo, hi = gunedit.port_box(gun, 'right')
        slide = gun.body.scene.subtree(gun.slot('slide'))
        moving = gunedit.mesh_triangles(gun, set(slide) | gunedit.static_barrel(gun))
        self.assertGreater(inside_box(moving, lo, hi), 0)
        log = self.apply('pistols', 'usp', [{'op': 'chamber-seat'}, {'op': 'port'}])
        self.assertIn('under slide', log)
        self.assertIn('under root', log)
        self.assertIn('(ok;', log.split('port:')[1])
        gun = gunedit.Gun('usp')
        slide = set(gun.body.scene.subtree(gun.slot('slide')))
        recesses = [i for i, n in enumerate(gun.body.doc['nodes']) if (n.get('name') or '').startswith('ma port')]
        self.assertEqual({True, False}, {i in slide for i in recesses})
        cut = (slide | gunedit.static_barrel(gun)) - set(recesses)
        self.assertEqual(0, inside_box(gunedit.mesh_triangles(gun, cut), lo, hi))
        self.assertTrue((self.packs / 'ma_defaults_pistols/assets/ma_pistols/textures/sketchfab/ma_recess.png').is_file())
        self.assertTrue(all(m['primitives'] for m in gun.body.doc['meshes']))
        self.assertEqual(before_model, assetcheck.check_model(gun.glb).errors)

    def test_port_failure_writes_nothing(self):
        self.pack('pistols')
        before = self.files()
        with self.assertRaisesRegex(ValueError, 'nothing inside'):
            gunedit.apply('usp', [{'op': 'chamber-seat'}, {'op': 'port', 'box': [[500, 500, 500], [510, 510, 510]]}],
                          True)
        self.assertEqual(before, self.files())

    def test_reverted_edit_removes_the_new_texture(self):
        self.pack('pistols')
        before = self.files()
        self.apply('pistols', 'usp', [{'op': 'chamber-seat'}, {'op': 'port'},
                                      {'op': 'chamber-seat', 'at': [30, 42, 10]}], kept=False)
        self.assertEqual(before, self.files())

    def test_bolt_body_face_on_the_seat(self):
        log = self.apply('bullpups', 'aug', [{'op': 'chamber-seat'}, {'op': 'port'}, {'op': 'bolt-body'}])
        self.assertIn('under bolt', log)
        gun = gunedit.Gun('aug')
        body = node(gun, 'ma bolt body')
        self.assertEqual(gun.slot('bolt'), gun.parent(body))
        rim = gun.at(gun.slot('chamber_seat'))
        muzzle, _, back = gunedit.bore(gun)
        t = stroke.first_hit(gunedit.mesh_triangles(gun, [body]), muzzle[None], back)[0]
        self.assertAlmostEqual(float((rim - muzzle) @ back), float(t), delta=0.05)
        found = gunedit.seat_candidates(gun, gunedit.cartridge_of(gun))[0]
        self.assertAlmostEqual(rim[2], found['face'], delta=0.1, msg='re-measured face moved')
        claw = gunedit.mesh_triangles(gun, [body]).reshape(-1, 3) - rim
        self.assertGreater(claw[:, 0].max(), -claw[:, 0].min(), 'claw toward the ejection side')
        with self.assertRaisesRegex(ValueError, 'exists'):
            gunedit.op_bolt_body(gun)

    def test_bolt_body_under_bolt_creates_the_role_and_operation(self):
        gun = self.gun('smgs', 'vector')
        self.assertFalse(gunedit.has_role(gun, 'bolt'))
        gunedit.op_chamber_seat(gun)
        self.assertIn('new role bolt', gunedit.op_bolt_body(gun, under='bolt'))
        self.assertEqual(gun.slot('bolt'), gun.parent(node(gun, 'ma bolt body')))
        self.assertEqual(gun.body.root, gun.parent(gun.slot('bolt')))
        self.assertIn('bolt', gun.definition['operations'])

    def assert_cartridge_frame(self, gun, slot, head):
        """WFLib mesh space (metres, base z = 0, nose +Z) -> root: nose forward, origin at `head` mm, true size."""
        m = gun.to_root(slot)
        np.testing.assert_allclose(m[:3, 3] * gun.mm, head, atol=0.05)
        tip = (m @ [0, 0, 0.04, 1])[:3] * gun.mm - m[:3, 3] * gun.mm
        np.testing.assert_allclose(tip, [0, 0, -40], atol=0.01)
        side = (m @ [0.01, 0, 0, 1])[:3] * gun.mm - m[:3, 3] * gun.mm
        np.testing.assert_allclose(side, [-10, 0, 0], atol=0.01)

    def baked_head(self, gun, slot):
        p = gunedit.mesh_triangles(gun, gun.body.scene.subtree(slot)).reshape(-1, 3)
        return np.array([*((p.min(0) + p.max(0)) / 2)[:2], p[:, 2].max()])

    def assert_held_round(self, gun, head, oal):
        """Empty HELD_ROUND whose rim / tip extras place the cartridge: rim on the baked head, nose forward."""
        held = gun.slot('held_round')
        self.assertFalse(gun.body.doc['nodes'][held].get('children'))
        self.assertNotIn('mesh', gun.body.doc['nodes'][held])
        extras = role_extras(gun, 'held_round')
        rim, tip = ((gun.to_root(held) @ [*extras[k], 1])[:3] * gun.mm
                    for k in ('mineassaultRoundBase', 'mineassaultRoundNose'))
        np.testing.assert_allclose(rim, head, atol=0.05)
        np.testing.assert_allclose(tip - rim, [0, 0, -oal], atol=0.05)

    def test_round_frames_revolver(self):
        gun = self.gun('revolvers', 'colt_python')
        names = list(gun.definition['roundNodes'])
        heads = {name: self.baked_head(gun, node(gun, name)) for name in names}
        incoming = self.baked_head(gun, gun.slot('held_round'))
        socket = gun.at(gun.slot('held_round'))
        self.apply('revolvers', 'colt_python', [{'op': 'round-frames'}])
        gun = gunedit.Gun('colt_python')
        self.assertEqual(names, list(gun.definition['roundNodes']))
        for name in names:
            slot = node(gun, name)
            self.assertNotIn('mesh', gun.body.doc['nodes'][slot])
            self.assertFalse(gun.body.doc['nodes'][slot].get('children'))
            self.assert_cartridge_frame(gun, slot, heads[name])
        np.testing.assert_allclose(gun.at(gun.slot('held_round')), socket, atol=1e-6)
        self.assert_held_round(gun, incoming, stroke.dims()['9x33r']['oal'])

    def test_round_frames_tube_gun(self):
        gun = self.gun('shotguns', 'rem870')
        head = self.baked_head(gun, gun.slot('held_round'))
        base = role_extras(gun, 'held_round')['mineassaultRoundBase']
        chamber = role_extras(gun, 'held_round')['mineassaultChamberRim']
        self.apply('shotguns', 'rem870', [{'op': 'round-frames'}])
        gun = gunedit.Gun('rem870')
        self.assertFalse(gun.definition.get('roundNodes'))
        self.assertEqual(base, role_extras(gun, 'held_round')['mineassaultRoundBase'])
        self.assertEqual(chamber, role_extras(gun, 'held_round')['mineassaultChamberRim'])
        self.assert_held_round(gun, head, stroke.dims()['12ga']['oal'])
        self.assertFalse(any((n.get('name') or '').startswith('ma_held_round_mesh') for n in gun.body.doc['nodes']))
        with self.assertRaisesRegex(ValueError, 'no round node with meshes'):
            gunedit.op_round_frames(gun)

    def test_round_frames_fit(self):
        gun = self.gun('launchers', 'm79')
        head = self.baked_head(gun, node(gun, 'ma_round'))
        socket = gun.to_root(gun.slot('load_socket'))
        self.apply('launchers', 'm79', [{'op': 'round-frames', 'fit': 0.9}])
        gun = gunedit.Gun('m79')
        m = gun.to_root(node(gun, 'ma_round'))
        np.testing.assert_allclose(m[:3, 3] * gun.mm, head, atol=0.05)
        np.testing.assert_allclose(np.linalg.norm(m[:3, :3], axis=0) * gun.body.metres, 0.9, rtol=1e-6)
        held = gun.to_root(gun.slot('held_round'))
        np.testing.assert_allclose(held[:3, 3], socket[:3, 3], atol=1e-6)
        np.testing.assert_allclose(np.linalg.norm(held[:3, :3], axis=0), 1 / 0.9, rtol=1e-6)
        # keyed `round`: the node takes the load_socket's transform, rim / tip extras are in that frame
        extras = role_extras(gun, 'held_round')
        rim, tip = ((socket @ [*extras[k], 1])[:3] * gun.mm for k in ('mineassaultRoundBase', 'mineassaultRoundNose'))
        np.testing.assert_allclose(rim, head, atol=0.05)
        np.testing.assert_allclose(tip - rim, [0, 0, -0.9 * stroke.dims()['40x46']['oal']], atol=0.05)

    def test_round_frames_fit_refuses_a_gated_tube(self):
        with self.assertRaisesRegex(ValueError, 'load_gate'):
            gunedit.op_round_frames(self.gun('shotguns', 'rem870'), fit=0.9)

    def test_round_frames_bolt_rifle_gains_the_extras(self):
        gun = self.gun('bolt', 'mosin')
        self.assertNotIn('mineassaultRoundBase', role_extras(gun, 'held_round'))
        head = self.baked_head(gun, gun.slot('held_round'))
        self.apply('bolt', 'mosin', [{'op': 'round-frames'}])
        self.assert_held_round(gunedit.Gun('mosin'), head, stroke.dims()['7.62x54r']['oal'])

    def test_extractor_must_ride_the_cylinder(self):
        part = {'op': 'part', 'role': 'extractor', 'nodes': r'raw:^Cylinder\.003_3$'}
        log = self.apply('revolvers', 'colt_python', [part], kept=False)
        self.assertIn('not under the cylinder', log)
        self.apply('revolvers', 'colt_python', [part, {'op': 'reparent', 'role': 'extractor',
                                                       'to': 'raw:^ma_cylinder$'}])
        gun = gunedit.Gun('colt_python')
        self.assertEqual(gun.slot('cylinder'), gun.parent(gun.slot('extractor')))
        self.assertFalse([e for e in assetcheck.check_model(gun.glb).errors if 'extractor' in e])

    def test_squeeze_and_replay(self):
        nodes = r'raw:^Object_22\.pump_02$'
        gun = self.gun('shotguns', 'ks23')
        before = gunedit.mesh_triangles(gun, gun.body.find(nodes))
        grip = gun.at(gun.slot('grip_left'))
        self.apply('shotguns', 'ks23', [{'op': 'squeeze', 'nodes': nodes, 'short': 100},
                                        {'op': 'pump-stop', 'nodes': nodes}])
        gun = gunedit.Gun('ks23')
        after = gunedit.mesh_triangles(gun, gun.body.find(nodes))
        lo, hi = before[:, :, 2].min(), before[:, :, 2].max()
        self.assertAlmostEqual(lo, after[:, :, 2].min(), delta=0.01)
        self.assertAlmostEqual(hi - 100, after[:, :, 2].max(), delta=0.01)
        np.testing.assert_allclose(after[:, :, :2], before[:, :, :2], atol=0.01)
        self.assertAlmostEqual(lo + (grip[2] - lo) * (hi - lo - 100) / (hi - lo), gun.at(gun.slot('grip_left'))[2],
                               delta=0.01)
        self.assertAlmostEqual(0.0992, role_extras(gun, 'pump')['mineassaultStop'], delta=0.0005)
        shutil.rmtree(self.packs)
        self.pack('shotguns')
        gunedit.replay('ma_defaults_shotguns', ['ks23'], True)
        again = gunedit.Gun('ks23')
        np.testing.assert_allclose(gunedit.mesh_triangles(again, again.body.find(nodes)), after, atol=1e-3)

    def test_journal_is_json_of_the_ops(self):
        ops = [{'op': 'chamber-seat'}, {'op': 'port'}]
        self.apply('pistols', 'usp', ops)
        entries = [json.loads(line) for line in
                   (self.temp / 'journal/ma_defaults_pistols.jsonl').read_text().splitlines()]
        self.assertEqual(ops, [{k: v for k, v in e.items() if k not in ('gun', 'time')} for e in entries])
        self.assertEqual({'pistols/usp'}, {e['gun'] for e in entries})

    def test_replay_picks_the_journal_pack_for_a_repeated_id(self):
        for pack in ('bullpups', 'marksman'):  # both ship an `sks`
            self.pack(pack)
        with self.assertRaisesRegex(SystemExit, '2 defs'):
            gunedit.Gun('sks')
        other = {p: b for p, b in self.files().items() if p.startswith('ma_defaults_bullpups')}
        journal = self.temp / 'journal/ma_defaults_marksman.jsonl'
        journal.parent.mkdir()
        move = {'op': 'frame', 'role': 'grip_left', 'by': [0, 0, -5]}
        # old line (id only) and new line (pack/id): one gun, in order
        journal.write_text(''.join(json.dumps({'gun': g, **move, 'time': 't'}) + '\n' for g in ('sks', 'marksman/sks')))
        before = gunedit.Gun('marksman/sks')
        z = before.at(before.slot('grip_left'))[2]
        for guns in ([], ['sks'], ['marksman/sks']):
            self.assertIn('sks (ma_defaults_marksman)', gunedit.replay('ma_defaults_marksman', guns, False))
        self.assertEqual([], gunedit.replay('ma_defaults_marksman', ['bullpups/sks'], False))
        gunedit.replay('ma_defaults_marksman', [], True)
        after = gunedit.Gun('marksman/sks')
        self.assertAlmostEqual(z - 10, after.at(after.slot('grip_left'))[2], delta=0.01)
        self.assertEqual(other, {p: b for p, b in self.files().items() if p.startswith('ma_defaults_bullpups')})

    def test_part_after_a_removed_role_gets_a_free_node_name(self):
        gun = self.gun('pistols', 'usp')
        gunedit.op_frame(gun, 'chamber_seat', at=[0, 0, 0])
        gunedit.op_extras(gun, 'chamber_seat', 'mineassaultRole', None)
        gunedit.op_frame(gun, 'chamber_seat', at=[0, 0, 0])
        gunedit.op_part(gun, 'extractor', nodes=r'raw:^usp9 slide_5$')
        gunedit.op_extras(gun, 'extractor', 'mineassaultRole', None)
        gunedit.op_part(gun, 'extractor', nodes=r'raw:^usp9 slide_5$')
        names = [n.get('name') for n in gun.body.doc['nodes'] if n.get('name')]
        self.assertEqual(sorted(set(names)), sorted(names))
        for role, name in (('chamber_seat', 'ma_chamber_seat_2'), ('extractor', 'ma_extractor_2')):
            self.assertEqual(name, gun.body.doc['nodes'][gun.slot(role)]['name'])

    def test_def_keeps_its_bytes_and_line_endings(self):
        self.pack('pistols')
        path = next(self.packs.rglob('guns/usp.json'))
        lf = path.read_bytes().replace(b'\r\n', b'\n')
        for data in (lf, lf.replace(b'\n', b'\r\n')):
            path.write_bytes(data)
            self.apply('pistols', 'usp', [{'op': 'frame', 'role': 'grip_left', 'by': [0, 0, -1]}])
            self.assertEqual(data, path.read_bytes(), 'glb-only edit rewrote the def')
            self.apply('pistols', 'usp', [{'op': 'def', 'path': 'hide', 'value': ['x']}])
            changed = path.read_bytes()
            self.assertIn(b'"x"', changed)
            self.assertEqual(b'\r\n' in data, b'\r\n' in changed)
            self.assertEqual(changed.count(b'\n'), changed.count(b'\r\n') if b'\r\n' in data else changed.count(b'\n'))

    def test_reverted_glb_only_edit_leaves_the_def(self):
        self.pack('pistols')
        self.apply('pistols', 'usp', [{'op': 'def', 'path': 'hide', 'value': []}])  # an older backup of the def
        before = self.files()
        self.apply('pistols', 'usp', [{'op': 'chamber-seat', 'at': [30, 42, 10]}], kept=False)
        self.assertEqual(before, self.files())


if __name__ == '__main__':
    unittest.main()
