// node tools/blockbench/test_mineassault.mjs
// fixtures/rig-blockbench.json: real Blockbench 5.1.6 export of fixtures/pack/.../rig.glb through the plugin (import ->
// MineAssaultTools.compileTagged): {gltf (Codecs.gltf output), meshes, textures}. Recapture after changing the import
// or make_rig.py (see capture_fixture.js).
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {createRequire} from 'node:module';
import {fileURLToPath} from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const tools = path.resolve(here, '..');
const repo = path.resolve(tools, '..');
const ma = createRequire(import.meta.url)('./mineassault.js');

let failures = 0;
function test(name, body) {
	try {
		body();
		console.log(`ok   ${name}`);
	} catch (err) {
		failures++;
		console.log(`FAIL ${name}\n     ${err.message.split('\n').join('\n     ')}`);
	}
}

const pyWords = (source, name) => {
	const match = source.match(new RegExp(`^${name} = frozenset\\(\\(?([^)]*)\\)`, 'm'));
	return [...match[1].matchAll(/'([^']+)'/g)].flatMap(m => m[1].split(/\s+/)).filter(Boolean);
};

test('roles equal RigRole (order) and verify_baked_assets', () => {
	const java = fs.readFileSync(path.join(repo, 'src/main/java/com/wf/mineassault/pack/RigRole.java'), 'utf8')
		.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
	const open = java.indexOf('{', java.indexOf('enum RigRole'));
	const roles = [...java.slice(open + 1, java.indexOf(';', open)).matchAll(/([A-Z_]+)/g)].map(m => m[1].toLowerCase());
	assert.deepEqual(ma.ROLE_KEYS, roles);
	const py = fs.readFileSync(path.join(tools, 'verify_baked_assets.py'), 'utf8');
	assert.deepEqual([...ma.ROLE_KEYS].sort(), pyWords(py, 'ROLE_KEYS').sort());
	const frames = pyWords(py, 'FRAME_ROLES');
	assert.deepEqual([...ma.MESH_ROLES].sort(), ma.ROLE_KEYS.filter(r => !frames.includes(r)
		&& !['sight_eye', 'rail_start', 'rail_end', 'mount_socket', 'laser', 'flashlight'].includes(r)).sort());
	assert.deepEqual([...ma.REPEATABLE].sort(), pyWords(py, 'REPEATABLE_ROLES').sort());
});

test('role hints equal assetcheck.ROLE_HINTS', () => {
	const py = fs.readFileSync(path.join(tools, 'malib/assetcheck.py'), 'utf8');
	const block = py.slice(py.indexOf('ROLE_HINTS = {'), py.indexOf('\n}', py.indexOf('ROLE_HINTS = {')));
	const hints = Object.fromEntries([...block.matchAll(/'([a-z_]+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
	assert.deepEqual(ma.ROLE_HINTS, hints);
});

test('poseSet = assetcheck.pose_set = PoseSets.of', () => {
	assert.equal(ma.poseSet({}, true), 'rifle_default');
	assert.equal(ma.poseSet({}, false), 'pistol_default');
	assert.equal(ma.poseSet({pose: {hold: 'shoulder'}}, false), 'rifle_default');
	assert.equal(ma.poseSet({pose: {hold: 'pistol'}}, true), 'pistol_default');
	assert.equal(ma.poseSet({thirdPerson: {animation: 'rpg'}}, false), 'rpg');
});

test('player reference equals tools/reference/player_reference.json', () => {
	const ref = JSON.parse(fs.readFileSync(path.join(tools, 'reference/player_reference.json'), 'utf8'));
	assert.deepEqual(ma.PLAYER, ref.player.map(b => [b.name, b.lo, b.hi]));
	assert.deepEqual(ma.FIST, [ref.fist.lo, ref.fist.hi]);
	assert.equal(ma.EYE, ref.eye);
});

test('extras: role panel over source, everything else verbatim', () => {
	const raw = {mineassaultRole: 'muzzle', note: 'kept', mineassaultMotionTarget: 'weapon'};
	assert.deepEqual(ma.splitExtras(raw), {role: 'muzzle'});
	assert.deepEqual(ma.mergeExtras(raw, ma.splitExtras(raw)), raw);
	assert.deepEqual(ma.mergeExtras(raw, {role: 'none'}), {note: 'kept', mineassaultMotionTarget: 'weapon'});
	assert.deepEqual(ma.mergeExtras(null, {role: 'sight_eye', interface: 'main'}),
		{mineassaultRole: 'sight_eye', mineassaultInterface: 'main'});
	assert.deepEqual(ma.splitExtras({mineassaultRole: 'rail_start', mineassaultInterface: 'top'}), {role: 'rail_start', interface: 'top'});
});

test('roleProblems', () => {
	assert.deepEqual(ma.roleProblems({role: 'muzzle'}, 'locator'), []);
	assert.match(ma.roleProblems({role: 'muzzle'}, 'mesh')[0], /frame: use a locator/);
	assert.deepEqual(ma.roleProblems({role: 'bolt'}, 'mesh'), []);
	assert.match(ma.roleProblems({role: 'sight_lens', interface: 'main'}, 'locator')[0], /lens mesh/);
	assert.match(ma.roleProblems({role: 'sight_eye'}, 'locator')[0], /needs an interface/);
	assert.match(ma.roleProblems({role: 'muzzle', interface: 'x'}, 'locator')[0], /takes no interface/);
	assert.match(ma.roleProblems({role: 'muzle'}, 'locator')[0], /unknown role/);
	assert.match(ma.roleProblems({role: 'none', interface: 'x'}, 'group')[0], /no role/);
});

test('roleSetProblems: duplicates, interface shapes', () => {
	assert.deepEqual(ma.roleSetProblems([{name: 'a', props: {role: 'sight_eye', interface: 'main'}},
		{name: 'b', props: {role: 'sight_lens', interface: 'main'}}, {name: 'c', props: {role: 'mount_socket', interface: 'sight'}}]), []);
	const p = ma.roleSetProblems([{name: 'a', props: {role: 'muzzle'}}, {name: 'b', props: {role: 'muzzle'}},
		{name: 'c', props: {role: 'sight_eye', interface: 'side'}}]);
	assert.match(p[0], /role muzzle on both a and b/);
	assert.match(p[1], /interface side/);
});

test('metresPerUnit = reference.metres_per_unit', () => {
	assert.equal(ma.metresPerUnit({}), 0.09375);
	assert.equal(ma.metresPerUnit({display: {thirdPerson: {scale: [2, 2, 2]}}}), 0.1875);
	assert.equal(ma.metresPerUnit({hostUnits: true, display: {thirdPerson: {scale: [2, 2, 2]}}}), 0.09375);
});

test('definitionRefs: clips + nodes', () => {
	const def = JSON.parse(fs.readFileSync(path.join(here, 'fixtures/pack/mineassault/matest/guns/bb/rig.json'), 'utf8'));
	const refs = ma.definitionRefs('guns', def);
	assert.deepEqual(refs.clips.map(([at, s]) => [at, s.clip]), [['animations.fire[0]', 'fire'], ['animations.inspect[0]', 'missing_clip']]);
	assert.deepEqual(refs.nodes, [['hide', 'round'], ['hide', 'gone']]);
	assert.deepEqual(ma.requiredRoles('magazines', {}).map(r => r[0]), ['root', 'mount']);
});

test('molang never uses exponent notation', () => {
	assert.equal(ma.molang(-2.3e-8), '-0.000000023');
	assert.equal(ma.molang(1e-13), '0');
	assert.equal(ma.molang(1234.5), '1234.5');
	assert.equal(ma.molang(-7), '-7');
});

test('pushable: uniform positive non-zero only', () => {
	assert.equal(ma.pushable([0.5, 0.5, 0.5]), true);
	assert.equal(ma.pushable([1, 1.0000001, 1]), true);
	assert.equal(ma.pushable([1, 2, 1]), false);
	assert.equal(ma.pushable([0, 0, 0]), false);
	assert.equal(ma.pushable([-1, -1, -1]), false);
});

test('packPaths / relative', () => {
	const p = ma.packPaths('/p/pack', 'matest', 'guns/rifle');
	assert.equal(p.model, '/p/pack/assets/matest/models/guns/rifle.glb');
	assert.equal(p.binary, true);
	assert.equal(p.textureLocation, 'matest:textures/guns');
	assert.equal(ma.packPaths('/p/pack', 'matest', 'a.gltf').bin, '/p/pack/assets/matest/models/a.bin');
	assert.equal(ma.relative('/p/pack/assets/ns/models/guns', '/p/pack/assets/ns/textures/guns/a.png'), '../../textures/guns/a.png');
	assert.equal(ma.resourceLocationOf('/p/pack', '/p/pack/assets/ns/textures/a.png'), 'ns:textures/a.png');
});

test('GLB encode / parse round trip', () => {
	const gltf = {asset: {version: '2.0'}, buffers: [{byteLength: 3}]};
	const out = ma.parseModel(ma.encodeGlb(gltf, Buffer.from([1, 2, 3])));
	assert.deepEqual(out.gltf, gltf);
	assert.deepEqual([...out.bin], [1, 2, 3, 0]);
});

const rigPath = path.join(here, 'fixtures/pack/assets/matest/models/bb/rig.glb');
const source = (() => {
	const {gltf, bin} = ma.parseModel(fs.readFileSync(rigPath));
	return {gltf, buffers: [bin]};
})();

test('planImport: scales pushed / kept, own meshes, groups, clip keys', () => {
	const plan = ma.planImport(source.gltf, source.buffers, {frame: 'ZYX', mesh: 'XYZ'});
	const by = name => {
		const entry = plan.entries.find(e => e.name === name);
		const {index, scale, pushed, own} = entry.marker;
		return Object.assign({}, entry, {marker: Object.fromEntries(Object.entries({index, scale, pushed, own}).filter(([, v]) => v !== undefined))});
	};
	assert.deepEqual(by('gun').marker, {index: 0, scale: [0.5, 0.5, 0.5], pushed: true});
	assert.equal(by('gun').kind, 'group');
	assert.deepEqual(by('body').origin, [0, 0.5 * 0.5 * 16, -1 * 0.5 * 16]);
	assert.equal(by('bolt').kind, 'group');
	assert.equal(by('bolt_mesh').marker.own, true);
	assert.equal(by('muzzle').kind, 'group');
	assert.equal(by('bolt_grab').kind, 'locator');
	assert.deepEqual(by('round').marker, {index: 5, scale: [0, 0, 0], pushed: false});
	assert.deepEqual(by('sight').marker, {index: 6, scale: [1, 2, 1], pushed: false});
	assert.equal(by('skinned').skin, 0);
	const fire = plan.clips.find(c => c.name === 'fire');
	const bolt = fire.channels.find(c => c.channel === 'position');
	assert.deepEqual(bolt.keys[1].value.map(v => +v.toFixed(9)), [0, 0, 8]);
	const round = fire.channels.find(c => c.channel === 'scale');
	assert.equal(round.interpolation, 'step');
	const inspect = plan.clips.find(c => c.name === 'inspect').channels[0];
	assert.ok(inspect.keys.map(k => k.value[1]).every((v, k, a) => !k || Math.abs(v - a[k - 1]) < 180), 'unwrapped');
});

const fixturePath = path.join(here, 'fixtures/rig-blockbench.json');
if (fs.existsSync(fixturePath)) {
	for (const verbatim of [true, false]) test(`finishGltf: Blockbench export -> source rig (order, scales, own meshes, skins, clips ${verbatim ? 'verbatim' : 're-encoded'})`, () => {
		const fixture = JSON.parse(fs.readFileSync(fixturePath, 'utf8'));
		assert.ok(fixture.channels.length >= 3, 'captured unchanged channels');
		const packRoot = path.join(here, 'fixtures/pack');
		const textures = {};
		for (const [name, info] of Object.entries(fixture.textures)) {
			textures[name] = Object.assign({}, info, {file: info.file && path.join(packRoot, info.file)});
		}
		const out = ma.finishGltf(fixture.gltf, {packRoot, namespace: 'matest', modelPath: 'bb/rig.glb', textures,
			meshes: fixture.meshes, channels: verbatim ? fixture.channels : [], source});
		assert.deepEqual(out.problems, []);
		assert.deepEqual(out.writes, []);
		const a = source.gltf;
		const b = out.gltf;
		assert.deepEqual(b.nodes.map(n => n.name), a.nodes.map(n => n.name));
		assert.deepEqual(b.nodes.map(n => n.children || []), a.nodes.map(n => n.children || []));
		assert.deepEqual(b.nodes.map(n => n.extras || {}), a.nodes.map(n => n.extras || {}));
		assert.deepEqual(b.nodes.map(n => n.mesh !== undefined), a.nodes.map(n => n.mesh !== undefined));
		for (let i = 0; i < a.nodes.length; i++) {
			const close = (x, y, what) => (x || [0, 0, 0]).forEach((v, j) => assert.ok(Math.abs(v - (y || [0, 0, 0])[j]) < 1e-6,
				`${a.nodes[i].name} ${what} ${JSON.stringify(x)} -> ${JSON.stringify(y)}`));
			close(a.nodes[i].translation, b.nodes[i].translation, 'translation');
			close(a.nodes[i].scale || [1, 1, 1], b.nodes[i].scale || [1, 1, 1], 'scale');
		}
		assert.deepEqual(b.skins.map(s => s.joints), a.skins.map(s => s.joints));
		assert.equal(b.nodes[9].skin, 0);
		assert.deepEqual(b.extras, a.extras);
		assert.equal(b.scenes[0].name, 'rig');
		assert.deepEqual(b.images.map(i => [i.uri, i.extras]), a.images.map(i => [i.uri, i.extras]));
		const bin = [out.bin];
		const keys = (g, buffers, clip, node, p) => {
			const c = g.animations.find(x => x.name === clip);
			const ch = c.channels.find(x => x.target.node === node && x.target.path === p);
			const s = c.samplers[ch.sampler];
			return [s.interpolation || 'LINEAR', ma.readAccessor(g, buffers, s.input).flat(), ma.readAccessor(g, buffers, s.output)];
		};
		for (const [clip, node, p] of [['fire', 2, 'translation'], ['fire', 5, 'scale'], ['inspect', 3, 'rotation']]) {
			const [ia, ta, va] = keys(a, source.buffers, clip, node, p);
			const [ib, tb, vb] = keys(b, bin, clip, node, p);
			if (verbatim) assert.deepEqual(vb, va, `${clip} ${p} verbatim`);
			assert.equal(ib, ia, `${clip} ${p} interpolation`);
			// Re-encoded: Blockbench adds keys where an Euler angle steps over 180 deg; the source keys stay.
			va.forEach((row, k) => {
				const at = tb.indexOf(ta[k]);
				assert.ok(at >= 0, `${clip} ${p} key time ${ta[k]} kept`);
				const sign = p === 'rotation' && row.reduce((s, v, j) => s + v * vb[at][j], 0) < 0 ? -1 : 1;
				row.forEach((v, j) => assert.ok(Math.abs(v - sign * vb[at][j]) < 1e-5, `${clip} ${p} key ${k}: ${row} -> ${vb[at]}`));
			});
		}
		for (const i of [1, 2, 9]) {
			const pa = a.meshes[a.nodes[i].mesh].primitives[0];
			const pb = b.meshes[b.nodes[i].mesh].primitives[0];
			for (const key of Object.keys(pa.attributes)) {
				assert.deepEqual(ma.accessorBytes(b, bin, pb.attributes[key]), ma.accessorBytes(a, source.buffers, pa.attributes[key]),
					`${a.nodes[i].name} ${key} verbatim`);
			}
		}
	});
} else {
	console.log('skip finishGltf fixture test: fixtures/rig-blockbench.json absent');
}

console.log(failures ? `${failures} failed` : 'all passed');
process.exitCode = failures ? 1 : 0;
