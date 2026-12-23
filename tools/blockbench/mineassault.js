// MineAssault model authoring for Blockbench 5.1 (desktop). Install: File > Plugins > Load Plugin from File.
(function () {
'use strict';

// ---------------------------------------------------------------- vocabulary (tools/malib/assetcheck.py)

const ROLE = 'mineassaultRole';
const INTERFACE = 'mineassaultInterface';
// RigRole order.
const ROLE_KEYS = ['root', 'muzzle', 'breech', 'eject', 'butt', 'cheek', 'grip_right', 'grip_left', 'sight_rear',
	'sight_front', 'sight_leaf', 'mag_socket', 'mag_drop', 'mag_release', 'mag_release_grab', 'load_socket', 'held_round',
	'pump', 'chamber', 'cylinder', 'hammer', 'pump_grab', 'charging_handle', 'charging_grab', 'bolt', 'slide', 'trigger', 'selector', 'safety', 'mount',
	'mount_socket', 'grab', 'sight_eye', 'sight_lens', 'belt_feed', 'belt_box_socket', 'belt_spawn', 'belt_guide',
	'feed_cover', 'rail_start', 'rail_end', 'mount_end', 'bolt_grab', 'cover_grab', 'stock', 'bipod', 'bipod_left_contact',
	'bipod_right_contact', 'bipod_leg_left', 'bipod_leg_right', 'laser', 'flashlight', 'magnifier', 'magnifier_up',
	'sight_fold', 'sight_stowed', 'pin', 'spoon', 'spoon_released', 'cheek_end', 'elbow_right', 'elbow_left'];
// verify_baked_assets.py: meshless frames; one per interface id.
const MESH_ROLES = ['root', 'mag_release', 'held_round', 'pump', 'chamber', 'cylinder', 'hammer', 'charging_handle', 'bolt', 'slide',
	'trigger', 'selector', 'safety', 'sight_lens', 'stock', 'bipod', 'bipod_leg_left', 'bipod_leg_right', 'pin', 'spoon'];
const REPEATABLE = ['mount_socket', 'sight_eye', 'sight_lens', 'belt_guide', 'rail_start', 'rail_end', 'laser',
	'flashlight'];
const ROLE_HINTS = {
	root: 'gun / attachment / magazine root frame',
	muzzle: 'bore exit; -Z = shot direction',
	breech: 'rear of the bore; -Z toward the muzzle',
	eject: 'case spawn; -Z = ejection direction',
	butt: 'shoulder contact: rear end of the stock, plate centre; 1P pocket + 3P seat; none => pistol pocket + set',
	cheek: 'cheek weld; ADS eye = cheek (or picked cheek_end notch) projected on the sight line',
	grip_right: 'right fist end; +Y forearm -> fist',
	grip_left: 'left fist end; absent => viewmodel rest',
	sight_rear: 'rear iron; -Z toward sight_front',
	sight_front: 'front iron',
	sight_leaf: 'tangent leaf moving node; origin = hinge, X = hinge axis; sight_rear (notch) its child; needs ads.ladder',
	mag_socket: 'where the magazine mount seats',
	mag_drop: 'outgoing magazine of a magazine_drop motion; rest = mag_socket frame',
	mag_release: 'mag release button / paddle moving node; driven by motion channel mag_release',
	mag_release_grab: 'pressed face of the mag release',
	load_socket: 'single-round load point (feed.internal perRound)',
	held_round: 'round carried by the loading hand of a round motion; rest = load_socket frame; hidden unless a playing clip keys round',
	pump: 'moving pump part (operation pump)',
	chamber: 'break-open barrel / swing-out chamber moving node; origin at its hinge, rest = closed',
	cylinder: 'revolver cylinder; origin = axis; driven by motion channel cylinder',
	hammer: 'hammer; origin = pin; driven by motion channel hammer',
	pump_grab: 'hand on the pump (operation pump)',
	charging_handle: 'moving charging handle (operation charging_handle)',
	charging_grab: 'hand on the charging handle',
	bolt: 'moving bolt (operation bolt)',
	slide: 'moving slide (operation slide)',
	trigger: 'trigger (operation trigger)',
	selector: 'fire selector (operation selector)',
	mount: 'attachment / magazine seating frame; -Z forward',
	mount_socket: 'gun / attachment slot; interface = slot key',
	grab: 'hand contact on a magazine / attachment',
	sight_eye: 'optic exit pupil; -Z through the sight, +Y reticle up; interface = channel id',
	sight_lens: 'lens surface MESH of that channel; same interface',
	belt_feed: 'belt entry (belt feed)',
	belt_box_socket: 'belt box seat (belt feed)',
	belt_spawn: 'ignored (mouth derived per gun x box)',
	belt_guide: 'drawn belt path point after belt_feed; interface belt_guide_<n> = path order',
	feed_cover: 'belt top cover; origin = hinge; driven by motion channel cover',
	rail_start: 'rail rear; interface = rail name; -Z toward rail_end',
	rail_end: 'rail front; same interface',
	mount_end: 'rail attachment: front of its footprint',
	bolt_grab: 'hand on the bolt (operation bolt_manipulation)',
	cover_grab: 'hand on the feed cover',
	stock: 'moving stock part',
	bipod: 'bipod part (bipod: true)',
	bipod_left_contact: 'left bipod foot',
	bipod_right_contact: 'right bipod foot',
	bipod_leg_left: 'bipod attachment left leg moving node (rest = stowed); origin at its top',
	bipod_leg_right: 'bipod attachment right leg moving node (rest = stowed)',
	laser: 'laser emitter, beam -Z; interface per beam',
	flashlight: 'weapon light, beam -Z, cookie up +Y; interface per light',
	magnifier: 'flip magnifier moving node (rest = folded)',
	magnifier_up: 'raised pose of magnifier, same parent',
	sight_fold: 'underbarrel folding sight; origin = hinge, rest = raised; driven by motion channel sight',
	sight_stowed: 'folded pose of sight_fold, same parent (underbarrel unarmed, unkeyed)',
	pin: 'grenade safety pin (ring); off hand grips here, hidden once pulled',
	spoon: 'grenade spoon (lever) moving node at its hinge',
	spoon_released: 'released pose of spoon, same parent',
	cheek_end: 'front of the ADS eye range from cheek (same parent); player picks the notch',
	elbow_right: 'right elbow points here (hold pose, not clip-animated); hand axis may lean ~30 deg off it',
	elbow_left: 'left elbow points here (hold pose, not clip-animated); hand axis may lean ~30 deg off it',
};
// GltfMaterial.CUTOUTS
const CUTOUTS = [0.0, 0.1, 0.5];
const RESOURCE_PATH = /^[a-z0-9_.\-/]+$/;
const NAMESPACE = /^[a-z0-9_.\-]+$/;
const SUFFIX = /^(.*)\.\d{3}$/;
// 1 glTF unit = 16 Blockbench units: power of two, so positions survive the trip bit for bit.
const PX = 16;
// reference.MODEL_METRES_PER_UNIT = GunDef.MODEL_METRES_PER_UNIT.
const MODEL_METRES_PER_UNIT = 0.09375;
// tools/reference/player_reference.json (metres, +Y up, faces -Z); test_mineassault.mjs compares.
const PLAYER = [['head', [-0.234375, 1.40625, -0.234375], [0.234375, 1.875, 0.234375]],
	['body', [-0.234375, 0.703125, -0.1171875], [0.234375, 1.40625, 0.1171875]],
	['arm_right', [0.234375, 0.703125, -0.1171875], [0.46875, 1.40625, 0.1171875]],
	['arm_left', [-0.46875, 0.703125, -0.1171875], [-0.234375, 1.40625, 0.1171875]],
	['leg_right', [0, 0, -0.1171875], [0.234375, 0.703125, 0.1171875]],
	['leg_left', [-0.234375, 0, -0.1171875], [0, 0.703125, 0.1171875]],
	['hitbox', [-0.3, 0, -0.3], [0.3, 1.8, 0.3]]];
const FIST = [[-0.055, -0.33, -0.056], [0.055, 0, 0.056]];
const EYE = 1.62;
const DEF_KINDS = ['guns', 'attachments', 'magazines', 'motions', 'rounds'];

function settingsOf(props) {
	return Object.assign({role: 'none', interface: ''}, props || {});
}

/** Node extras -> panel settings. */
function splitExtras(extras) {
	const e = extras || {};
	const s = {role: e[ROLE] === undefined ? 'none' : e[ROLE]};
	if (e[INTERFACE] !== undefined) s.interface = e[INTERFACE];
	return s;
}

/** Source extras with role / interface from the panel; every other key verbatim (motion keys, hashes...). */
function mergeExtras(raw, props) {
	const out = raw ? JSON.parse(JSON.stringify(raw)) : {};
	const s = settingsOf(props);
	delete out[ROLE];
	delete out[INTERFACE];
	if (s.role !== 'none') out[ROLE] = s.role;
	if (s.interface) out[INTERFACE] = s.interface;
	return out;
}

/** Role problems of one node: kind = group | mesh | locator | cube. */
function roleProblems(props, kind) {
	const s = settingsOf(props);
	const out = [];
	if (s.role === 'none') {
		if (s.interface) out.push('has an interface but no role');
		return out;
	}
	if (!ROLE_KEYS.includes(s.role)) return [`unknown role '${s.role}'`];
	if (REPEATABLE.includes(s.role) && !s.interface) out.push(`role ${s.role} needs an interface id`);
	if (!REPEATABLE.includes(s.role) && s.interface) out.push(`role ${s.role} takes no interface`);
	if (!MESH_ROLES.includes(s.role) && (kind === 'mesh' || kind === 'cube')) {
		out.push(`${s.role} is a frame: use a locator (or a group), not a ${kind}`);
	}
	if (s.role === 'sight_lens' && kind !== 'mesh' && kind !== 'cube') out.push('sight_lens must be the lens mesh');
	return out;
}

/** [(where, problem)] over [{name, props, kind}]: duplicates. */
function roleSetProblems(nodes) {
	const out = [];
	const seen = new Map();
	for (const n of nodes) {
		const s = settingsOf(n.props);
		if (s.role === 'none' || !ROLE_KEYS.includes(s.role)) continue;
		const key = REPEATABLE.includes(s.role) ? `${s.interface}.${s.role}` : s.role;
		if (seen.has(key)) out.push(`role ${key} on both ${seen.get(key)} and ${n.name}`);
		else seen.set(key, n.name);
	}
	const interfaces = new Map();
	for (const n of nodes) {
		const s = settingsOf(n.props);
		if (!REPEATABLE.includes(s.role) || !s.interface) continue;
		if (!interfaces.has(s.interface)) interfaces.set(s.interface, new Set());
		interfaces.get(s.interface).add(s.role);
	}
	const shapes = [['sight_eye', 'sight_lens'], ['rail_start', 'rail_end'], ['mount_socket'], ['laser'], ['flashlight']];
	for (const [id, roles] of interfaces) {
		const ok = shapes.some(shape => shape.length === roles.size && shape.every(r => roles.has(r)));
		if (!ok) out.push(`interface ${id}: one optic pair (sight_eye + sight_lens), rail pair (rail_start + rail_end), `
			+ `mount_socket, laser or flashlight; has ${[...roles].join(', ')}`);
	}
	return out;
}

/** reference.metres_per_unit. */
function metresPerUnit(def) {
	if (def && def.hostUnits) return MODEL_METRES_PER_UNIT;
	const scale = def && def.display && def.display.thirdPerson && def.display.thirdPerson.scale;
	return MODEL_METRES_PER_UNIT * (scale ? scale[0] : 1);
}

/** assetcheck.clip_refs + node_refs: what a definition expects of its model. */
function definitionRefs(kind, def) {
	const clips = [];
	const nodes = [];
	const segments = v => Array.isArray(v) ? v : [v];
	if (kind === 'guns') {
		for (const [action, value] of Object.entries(def.animations || {})) {
			segments(value).forEach((s, i) => clips.push([`animations.${action}[${i}]`, s]));
		}
		for (const [name, layer] of Object.entries(def.layers || {})) {
			for (const part of ['enter', 'loop', 'exit']) if (layer && layer[part]) clips.push([`layers.${name}.${part}`, layer[part]]);
		}
		for (const n of def.hide || []) nodes.push(['hide', n]);
		for (const n of Object.keys(def.roundNodes || {})) nodes.push(['roundNodes', n]);
		for (const n of Object.keys(def.shellNodes || {})) nodes.push(['shellNodes', n]);
		for (const [m, r] of Object.entries(def.magazineRender || {})) {
			for (const key of ['hide', 'show']) for (const n of r[key] || []) nodes.push([`magazineRender.${m}.${key}`, n]);
		}
		if (def.camera && def.camera.node) nodes.push(['camera.node', def.camera.node]);
		const sprint = (def.animations || {}).sprint;
		if (sprint && !Array.isArray(sprint)) for (const n of sprint.nodes || []) nodes.push(['animations.sprint.nodes', n]);
	}
	if (kind === 'guns' || kind === 'attachments') {
		for (const [slot, spec] of Object.entries(def.slots || {})) {
			for (const [a, p] of Object.entries(spec.placement || {})) {
				for (const key of ['hide', 'show']) for (const n of p[key] || []) nodes.push([`slots.${slot}.placement.${a}.${key}`, n]);
			}
		}
	}
	if (kind === 'magazines') for (const n of Object.keys(def.roundNodes || {})) nodes.push(['roundNodes', n]);
	return {clips, nodes};
}

/** Required roles (verify_baked_assets.inspect core). */
function requiredRoles(kind, def) {
	const out = [];
	const need = (role, why) => out.push([role, why]);
	if (kind === 'guns') {
		need('root', 'a gun needs a root');
		need('muzzle', 'projectile origin');
		need('breech', 'physical bore');
		need('grip_right', 'primary hand contact');
		need('sight_rear', 'the iron line of sight');
		need('sight_front', 'the iron line of sight');
		const feed = def.feed || {};
		if (feed.magazine) need('mag_socket', 'magazine feed');
		if (feed.belt) {
			need('belt_feed', 'belt feed');
			need('belt_box_socket', 'belt feed');
		}
		if ((def.pose || {}).hold === 'shoulder') need('butt', 'pose.hold = shoulder');
		if (def.bipod) ['bipod', 'bipod_left_contact', 'bipod_right_contact'].forEach(r => need(r, 'bipod = true'));
	} else if (kind === 'attachments' || kind === 'magazines') {
		need('root', `a ${kind.slice(0, -1)} needs a root`);
		need('mount', `a ${kind.slice(0, -1)} needs a mounting frame`);
		if (def.suppressor) need('muzzle', 'suppressor exit');
		if (def.slot === 'bipod') ['bipod', 'bipod_leg_left', 'bipod_leg_right', 'bipod_left_contact', 'bipod_right_contact']
			.forEach(r => need(r, 'slot = bipod'));
	} else if (kind === 'grenades') {
		need('root', 'a grenade needs a root');
		need('grip_right', 'the throwing hand holds the grenade here');
		need('pin', 'the off hand pulls the pin here');
	}
	return out;
}

/** PoseSets.of: thirdPerson.animation, else pose.hold, else no butt => pistol. */
function poseSet(def, butt) {
	const named = (def.thirdPerson || {}).animation;
	if (named) return named;
	const hold = (def.pose || {}).hold;
	return (hold ? hold === 'pistol' : !butt) ? 'pistol_default' : 'rifle_default';
}

/** GltfMaterial.quantiseCutoff: nearest, ties to the lower. */
function quantiseCutoff(cutoff) {
	let chosen = CUTOUTS[0];
	for (const candidate of CUTOUTS) {
		if (Math.abs(cutoff - candidate) < Math.abs(cutoff - chosen)) chosen = candidate;
	}
	return chosen;
}

/** OPAQUE: every texel a=255; MASK: a in {0,255}; else BLEND. */
function alphaModeOf(rgba) {
	let cut = false;
	for (let i = 3; i < rgba.length; i += 4) {
		const a = rgba[i];
		if (a === 255) continue;
		if (a !== 0) return 'BLEND';
		cut = true;
	}
	return cut ? 'MASK' : 'OPAQUE';
}

function slashes(path) {
	return path.replace(/\\/g, '/').replace(/\/+$/, '');
}

/** Model path under assets/<ns>/models/ with extension (.glb default). */
function cleanModelPath(model) {
	const path = slashes(model.trim()).replace(/^\/+/, '');
	return /\.(glb|gltf)$/i.test(path) ? path : path + '.glb';
}

function packPaths(packRoot, ns, model) {
	const root = slashes(packRoot);
	const modelPath = cleanModelPath(model);
	const stem = modelPath.replace(/\.(glb|gltf)$/i, '');
	const assets = `${root}/assets/${ns}`;
	const dir = stem.includes('/') ? stem.slice(0, stem.lastIndexOf('/')) : '';
	return {
		model: `${assets}/models/${modelPath}`,
		binary: /\.glb$/i.test(modelPath),
		modelLocation: `${ns}:models/${modelPath}`,
		bin: `${assets}/models/${stem}.bin`,
		binLocation: `${ns}:models/${stem}.bin`,
		textureDir: `${assets}/textures${dir ? '/' + dir : ''}`,
		textureLocation: `${ns}:textures${dir ? '/' + dir : ''}`,
	};
}

/** `<ns>:<path under assets/<ns>/>` for a file under <packRoot>/assets/, else null. */
function resourceLocationOf(packRoot, file) {
	const prefix = slashes(packRoot) + '/assets/';
	const path = slashes(file);
	if (!path.startsWith(prefix)) return null;
	const rest = path.slice(prefix.length);
	const cut = rest.indexOf('/');
	if (cut <= 0) return null;
	return `${rest.slice(0, cut)}:${rest.slice(cut + 1)}`;
}

/** Relative path from directory `from` to file `to`, both absolute with '/'. */
function relative(from, to) {
	const a = slashes(from).split('/');
	const b = slashes(to).split('/');
	let i = 0;
	while (i < a.length && i < b.length && a[i] === b[i]) i++;
	return [...Array(a.length - i).fill('..'), ...b.slice(i)].join('/');
}

function pngName(name) {
	return /\.png$/i.test(name) ? name : name + '.png';
}

function decodeDataUri(uri) {
	return Buffer.from(uri.slice(uri.indexOf(',') + 1), 'base64');
}

// ---------------------------------------------------------------- GLB

/** GLB / glTF bytes -> {gltf, bin (embedded BIN chunk or null)}. */
function parseModel(bytes) {
	if (bytes.length >= 12 && bytes.toString('latin1', 0, 4) === 'glTF') {
		const total = bytes.readUInt32LE(8);
		let pos = 12;
		let gltf = null;
		let bin = null;
		while (pos < total) {
			const size = bytes.readUInt32LE(pos);
			const type = bytes.toString('latin1', pos + 4, pos + 8);
			const body = bytes.subarray(pos + 8, pos + 8 + size);
			if (type === 'JSON') gltf = JSON.parse(body.toString('utf8'));
			else if (type === 'BIN\0') bin = Buffer.from(body);
			pos += 8 + size;
		}
		if (!gltf) throw new Error('GLB has no JSON chunk');
		return {gltf, bin};
	}
	return {gltf: JSON.parse(bytes.toString('utf8')), bin: null};
}

function encodeGlb(gltf, bin) {
	let json = Buffer.from(JSON.stringify(gltf), 'utf8');
	json = Buffer.concat([json, Buffer.alloc((4 - json.length % 4) % 4, 0x20)]);
	const body = Buffer.concat([bin, Buffer.alloc((4 - bin.length % 4) % 4)]);
	const header = Buffer.alloc(12);
	header.write('glTF', 0, 'latin1');
	header.writeUInt32LE(2, 4);
	header.writeUInt32LE(12 + 8 + json.length + 8 + body.length, 8);
	const chunk = (length, type) => {
		const b = Buffer.alloc(8);
		b.writeUInt32LE(length, 0);
		b.write(type, 4, 'latin1');
		return b;
	};
	return Buffer.concat([header, chunk(json.length, 'JSON'), json, chunk(body.length, 'BIN\0'), body]);
}

const COMPONENTS = {5120: ['Int8', 1, 127], 5121: ['Uint8', 1, 255], 5122: ['Int16', 2, 32767], 5123: ['Uint16', 2, 65535],
	5125: ['Uint32', 4, 0], 5126: ['Float32', 4, 0]};
const WIDTH = {SCALAR: 1, VEC2: 2, VEC3: 3, VEC4: 4, MAT2: 4, MAT3: 9, MAT4: 16};

/** Accessor -> rows of numbers (normalized integers scaled to [0,1] / [-1,1]). */
function readAccessor(gltf, buffers, index) {
	const a = gltf.accessors[index];
	if (a.sparse) throw new Error(`accessor ${index} is sparse: not supported`);
	const component = COMPONENTS[a.componentType];
	const width = WIDTH[a.type];
	if (!component || !width) throw new Error(`accessor ${index}: component type ${a.componentType} / ${a.type} not supported`);
	const [type, size, max] = component;
	const rows = [];
	if (a.bufferView === undefined) {
		for (let i = 0; i < a.count; i++) rows.push(new Array(width).fill(0));
		return rows;
	}
	const view = gltf.bufferViews[a.bufferView];
	const buffer = buffers[view.buffer || 0];
	const data = new DataView(buffer.buffer, buffer.byteOffset, buffer.byteLength);
	const stride = view.byteStride || width * size;
	const base = (view.byteOffset || 0) + (a.byteOffset || 0);
	const get = data['get' + type].bind(data);
	for (let i = 0; i < a.count; i++) {
		const row = [];
		for (let c = 0; c < width; c++) {
			const v = get(base + i * stride + c * size, true);
			row.push(a.normalized && max ? Math.max(v / max, -1) : v);
		}
		rows.push(row);
	}
	return rows;
}

/** Raw bytes of an accessor, packed (stride removed). */
function accessorBytes(gltf, buffers, index) {
	const a = gltf.accessors[index];
	const [, size] = COMPONENTS[a.componentType];
	const width = WIDTH[a.type];
	const element = size * width;
	const out = Buffer.alloc(element * a.count);
	if (a.bufferView === undefined) return out;
	const view = gltf.bufferViews[a.bufferView];
	const buffer = buffers[view.buffer || 0];
	const stride = view.byteStride || element;
	const base = (view.byteOffset || 0) + (a.byteOffset || 0);
	for (let i = 0; i < a.count; i++) buffer.copy(out, i * element, base + i * stride, base + i * stride + element);
	return out;
}

function appendView(state, bytes, target) {
	const pad = (4 - state.bin.length % 4) % 4;
	state.bin = Buffer.concat([state.bin, Buffer.alloc(pad), bytes]);
	const view = {buffer: 0, byteOffset: state.bin.length - bytes.length, byteLength: bytes.length};
	if (target) view.target = target;
	state.gltf.bufferViews.push(view);
	return state.gltf.bufferViews.length - 1;
}

function appendAccessor(state, array, type, componentType, bounds, target) {
	const view = appendView(state, Buffer.from(array.buffer, array.byteOffset, array.byteLength), target);
	const accessor = {bufferView: view, componentType, count: array.length / WIDTH[type], type};
	if (bounds) Object.assign(accessor, bounds);
	state.gltf.accessors.push(accessor);
	return state.gltf.accessors.length - 1;
}

/** Copy accessor `index` of the source model into state (fields kept, data packed). */
function copyAccessor(state, source, index) {
	const a = JSON.parse(JSON.stringify(source.gltf.accessors[index]));
	const target = a.bufferView !== undefined ? source.gltf.bufferViews[a.bufferView].target : undefined;
	if (a.bufferView !== undefined) {
		a.bufferView = appendView(state, accessorBytes(source.gltf, source.buffers, index), target);
		delete a.byteOffset;
	}
	state.gltf.accessors.push(a);
	return state.gltf.accessors.length - 1;
}

/** Keep only referenced accessors / bufferViews; rebuild the buffer 4-aligned. */
function repack(gltf, bin) {
	const accessorRefs = [];
	for (const mesh of gltf.meshes || []) {
		for (const p of mesh.primitives) {
			for (const key in p.attributes) accessorRefs.push([p.attributes, key]);
			if (p.indices !== undefined) accessorRefs.push([p, 'indices']);
			for (const target of p.targets || []) for (const key in target) accessorRefs.push([target, key]);
		}
	}
	for (const animation of gltf.animations || []) {
		for (const sampler of animation.samplers) accessorRefs.push([sampler, 'input'], [sampler, 'output']);
	}
	for (const skin of gltf.skins || []) if (skin.inverseBindMatrices !== undefined) accessorRefs.push([skin, 'inverseBindMatrices']);
	const accessorMap = new Map();
	const accessors = [];
	for (const [holder, key] of accessorRefs) {
		const old = holder[key];
		if (!accessorMap.has(old)) {
			accessorMap.set(old, accessors.length);
			accessors.push(gltf.accessors[old]);
		}
		holder[key] = accessorMap.get(old);
	}
	const viewRefs = accessors.filter(a => a.bufferView !== undefined).map(a => [a, 'bufferView'])
		.concat((gltf.images || []).filter(i => i.bufferView !== undefined).map(i => [i, 'bufferView']));
	const viewMap = new Map();
	const views = [];
	const chunks = [];
	let length = 0;
	for (const [holder] of viewRefs) {
		const old = holder.bufferView;
		if (!viewMap.has(old)) {
			const view = Object.assign({}, gltf.bufferViews[old]);
			const pad = (4 - length % 4) % 4;
			if (pad) chunks.push(Buffer.alloc(pad));
			chunks.push(bin.subarray(view.byteOffset || 0, (view.byteOffset || 0) + view.byteLength));
			view.byteOffset = length + pad;
			view.buffer = 0;
			length = view.byteOffset + view.byteLength;
			viewMap.set(old, views.length);
			views.push(view);
		}
		holder.bufferView = viewMap.get(old);
	}
	gltf.accessors = accessors;
	gltf.bufferViews = views;
	return Buffer.concat(chunks);
}

// ---------------------------------------------------------------- transforms

function dot(a, b) {
	return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
}

function sub(a, b) {
	return [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
}

function cross(a, b) {
	return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
}

/** three.js Euler.setFromRotationMatrix for the orders Blockbench formats use; degrees. */
function quatToEuler(q, order) {
	const length = Math.hypot(...q);
	const [x, y, z, w] = q.map(v => v / length);
	const m11 = 1 - 2 * (y * y + z * z), m12 = 2 * (x * y - z * w), m13 = 2 * (x * z + y * w);
	const m21 = 2 * (x * y + z * w), m22 = 1 - 2 * (x * x + z * z), m23 = 2 * (y * z - x * w);
	const m31 = 2 * (x * z - y * w), m32 = 2 * (y * z + x * w), m33 = 1 - 2 * (x * x + y * y);
	const clamp = v => Math.max(-1, Math.min(1, v));
	let e;
	// atan2 throughout: asin(m31) and three.js's 0.9999999 gimbal cut lose ~1e-4 near +-90 deg.
	if (order === 'ZYX') {
		const ey = Math.atan2(-clamp(m31), Math.hypot(m11, m21));
		e = Math.hypot(m11, m21) > 1e-12 ? [Math.atan2(m32, m33), ey, Math.atan2(m21, m11)] : [0, ey, Math.atan2(-m12, m22)];
	} else if (order === 'XYZ') {
		const ey = Math.atan2(clamp(m13), Math.hypot(m11, m12));
		e = Math.hypot(m11, m12) > 1e-12 ? [Math.atan2(-m23, m33), ey, Math.atan2(-m12, m11)] : [Math.atan2(m32, m22), ey, 0];
	} else {
		throw new Error(`euler order ${order} not supported`);
	}
	return e.map(v => v * 180 / Math.PI);
}

/** three.js Quaternion.setFromEuler; degrees. */
function eulerToQuat(e, order) {
	const [c1, c2, c3] = e.map(v => Math.cos(v * Math.PI / 360));
	const [s1, s2, s3] = e.map(v => Math.sin(v * Math.PI / 360));
	if (order === 'ZYX') {
		return [s1 * c2 * c3 - c1 * s2 * s3, c1 * s2 * c3 + s1 * c2 * s3, c1 * c2 * s3 - s1 * s2 * c3, c1 * c2 * c3 + s1 * s2 * s3];
	}
	if (order === 'XYZ') {
		return [s1 * c2 * c3 + c1 * s2 * s3, c1 * s2 * c3 - s1 * c2 * s3, c1 * c2 * s3 + s1 * s2 * c3, c1 * c2 * c3 - s1 * s2 * s3];
	}
	throw new Error(`euler order ${order} not supported`);
}

/**
 * Euler key whose Blockbench quaternion equals q, sign included (GemRender slerps the shortest way; at dot 0 the
 * sign picks the direction), within 360 deg of `near` per angle (+-720 keeps the sign).
 */
function keyEuler(q, order, near) {
	const e = quatToEuler(q, order);
	const r = eulerToQuat(e, order);
	if (r[0] * q[0] + r[1] * q[1] + r[2] * q[2] + r[3] * q[3] < 0) e[0] += 360;
	return e.map((v, j) => v - 720 * Math.round((v - near[j]) / 720));
}

/** Column-major glTF matrix -> {t, q, s}; negative determinant folded into s[0]. */
function decompose(m) {
	const col = j => [m[j * 4], m[j * 4 + 1], m[j * 4 + 2]];
	const s = [0, 1, 2].map(j => Math.hypot(...col(j)));
	const det = dot(col(0), cross(col(1), col(2)));
	if (det < 0) s[0] = -s[0];
	const r = [0, 1, 2].map(j => col(j).map(v => v / (s[j] || 1)));
	const [m11, m21, m31] = r[0];
	const [m12, m22, m32] = r[1];
	const [m13, m23, m33] = r[2];
	const trace = m11 + m22 + m33;
	let q;
	if (trace > 0) {
		const k = 0.5 / Math.sqrt(trace + 1);
		q = [(m32 - m23) * k, (m13 - m31) * k, (m21 - m12) * k, 0.25 / k];
	} else if (m11 > m22 && m11 > m33) {
		const k = 2 * Math.sqrt(1 + m11 - m22 - m33);
		q = [0.25 * k, (m12 + m21) / k, (m13 + m31) / k, (m32 - m23) / k];
	} else if (m22 > m33) {
		const k = 2 * Math.sqrt(1 + m22 - m11 - m33);
		q = [(m12 + m21) / k, 0.25 * k, (m23 + m32) / k, (m13 - m31) / k];
	} else {
		const k = 2 * Math.sqrt(1 + m33 - m11 - m22);
		q = [(m13 + m31) / k, (m23 + m32) / k, 0.25 * k, (m21 - m12) / k];
	}
	return {t: [m[12], m[13], m[14]], q, s};
}

/** T R S -> column-major glTF matrix. */
function composeMatrix(t, q, s) {
	const [x, y, z, w] = q;
	const r = [[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
		[2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
		[2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]];
	const m = [];
	for (let c = 0; c < 3; c++) for (let row = 0; row < 3; row++) m.push(r[row][c] * s[c]);
	return [m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, t[0], t[1], t[2], 1];
}

function trs(node) {
	if (node.matrix) return decompose(node.matrix);
	return {t: node.translation || [0, 0, 0], q: node.rotation || [0, 0, 0, 1], s: node.scale || [1, 1, 1]};
}

const mul3 = (a, b) => [a[0] * b[0], a[1] * b[1], a[2] * b[2]];
const isOne = s => s.every(v => v === 1);

/** Keyframe value as Blockbench stores it: Molang reads `1e-9` as `1 * e - 9`, so never exponent notation. */
function molang(v) {
	if (Math.abs(v) < 1e-12) return '0';
	return v.toFixed(12).replace(/\.?0+$/, '');
}

/** Uniform, non-zero: moved into children / vertices (Blockbench groups have no scale). Else kept on the node. */
function pushable(s) {
	const max = Math.max(...s.map(Math.abs));
	return s.every(v => v !== 0) && s.every(v => v > 0) && Math.max(...s) - Math.min(...s) <= 1e-5 * max;
}

/** Geometry fingerprint: mesh unchanged since import => its source primitives are written verbatim. */
function geometryKey(points, faces) {
	let h = 2166136261;
	const feed = text => {
		for (let i = 0; i < text.length; i++) h = Math.imul(h ^ text.charCodeAt(i), 16777619);
	};
	points.forEach(p => feed(p.map(v => v.toFixed(5)).join(',') + ';'));
	faces.forEach(f => feed(f.join(',') + '|'));
	return (h >>> 0).toString(16) + ':' + points.length + ':' + faces.length;
}

// ---------------------------------------------------------------- import plan

const MAP_SLOTS = [['pbrMetallicRoughness', 'baseColorTexture'], ['pbrMetallicRoughness', 'metallicRoughnessTexture'],
	[null, 'normalTexture'], [null, 'occlusionTexture'], [null, 'emissiveTexture']];

/** Material JSON with texture references as {location | uri, ...}: survives the trip through Blockbench. */
function materialSource(gltf, material) {
	const copy = JSON.parse(JSON.stringify(material));
	for (const [outer, key] of MAP_SLOTS) {
		const holder = outer ? copy[outer] : copy;
		if (!holder || !holder[key]) continue;
		const texture = gltf.textures[holder[key].index];
		const image = gltf.images[texture.source];
		delete holder[key].index;
		holder[key].location = image.extras && image.extras.resourceLocation || null;
		if (!holder[key].location) holder[key].uri = image.uri;
		if (texture.sampler !== undefined) holder[key].sampler = gltf.samplers[texture.sampler];
	}
	return copy;
}

/**
 * Pack glTF -> Blockbench build list. Px = units * 16; origins absolute (Blockbench group origin semantics).
 * Groups have no scale: a uniform node scale moves into child translations + mesh vertices + clip keys
 * (`pushed`); any other scale (uneven, zero, mirrored) stays on the node (`keep`) and is written back on export.
 * Every entry carries its source node index: export restores node order, own meshes, skins.
 */
function planImport(gltf, buffers, orders) {
	const warnings = [];
	const nodes = gltf.nodes || [];
	const entries = [];
	const materials = new Map();
	const animated = new Set();
	for (const clip of gltf.animations || []) for (const c of clip.channels) animated.add(c.target.node);
	const joints = new Set((gltf.skins || []).flatMap(s => s.joints));
	let roots;
	if (gltf.scenes && gltf.scenes.length) {
		roots = gltf.scenes[gltf.scene || 0].nodes || [];
	} else {
		const child = new Set(nodes.flatMap(n => n.children || []));
		roots = nodes.map((_, i) => i).filter(i => !child.has(i));
	}
	const entryOfNode = new Map();
	const restOfNode = new Map();

	const material = index => {
		if (index === undefined) return null;
		if (!materials.has(index)) {
			const m = gltf.materials[index];
			const pbr = m.pbrMetallicRoughness || {};
			const ref = pbr.baseColorTexture;
			const image = ref ? gltf.images[gltf.textures[ref.index].source] : null;
			const location = image && image.extras && image.extras.resourceLocation;
			const name = m.name || `material ${index}`;
			if (ref && ref.texCoord) warnings.push(`material ${name}: uses UV map ${ref.texCoord}; read as the first`);
			if (ref && !location && !(image && image.uri)) warnings.push(`material ${name}: image has no file`);
			materials.set(index, {
				index, key: `m${index}`, location: location || null, uri: image && !location ? image.uri : null,
				kept: {order: index, name: m.name, alphaMode: m.alphaMode || 'OPAQUE', alphaCutoff: m.alphaCutoff === undefined ? 0.5 : m.alphaCutoff,
					doubleSided: !!m.doubleSided, source: materialSource(gltf, m)},
			});
		}
		return index;
	};

	const geometry = (meshIndex, scale, label) => {
		const det = scale[0] * scale[1] * scale[2];
		const prims = gltf.meshes[meshIndex].primitives;
		const points = [];
		const faces = [];
		const primitives = [];
		for (const p of prims) {
			if (p.mode !== undefined && p.mode !== 4) throw new Error(`${label}: primitive mode ${p.mode} (only triangles)`);
			if (p.attributes.POSITION === undefined) continue;
			const base = points.length;
			for (const v of readAccessor(gltf, buffers, p.attributes.POSITION)) points.push(mul3(scale, v).map(x => x * PX));
			const uv = p.attributes.TEXCOORD_0 !== undefined ? readAccessor(gltf, buffers, p.attributes.TEXCOORD_0) : null;
			const normal = p.attributes.NORMAL !== undefined
				? readAccessor(gltf, buffers, p.attributes.NORMAL).map(n => {
					const v = n.map((x, j) => x / scale[j]);
					const length = Math.hypot(...v) || 1;
					return v.map(x => x / length);
				}) : null;
			const count = points.length - base;
			const indices = p.indices !== undefined ? readAccessor(gltf, buffers, p.indices).map(r => r[0])
				: [...Array(count).keys()];
			const mat = material(p.material);
			for (let k = 0; k + 2 < indices.length; k += 3) {
				const tri = [indices[k], indices[k + 1], indices[k + 2]];
				if (det < 0) tri.reverse();
				if (new Set(tri).size < 3) continue;
				faces.push({vertices: tri.map(i => base + i), uv: uv && tri.map(i => uv[i]),
					normals: normal && tri.map(i => normal[i]), material: mat});
			}
			primitives.push({material: mat, skinned: p.attributes.JOINTS_0 !== undefined});
		}
		const key = geometryKey(points, faces.map(f => f.vertices));
		return {points, faces, key, mesh: meshIndex, primitives};
	};

	const visit = (i, parent, parentOrigin, pending) => {
		const node = nodes[i];
		const name = node.name || `node_${i}`;
		const {t, q, s} = trs(node);
		const local = mul3(pending, t).map(v => v * PX);
		const origin = [0, 1, 2].map(j => parentOrigin[j] + local[j]);
		const pushed = pushable(s);
		const keep = isOne(s) || pushed ? null : s.slice();
		const scale = pushed ? mul3(pending, s) : pending;
		for (const key of ['camera', 'weights', 'extensions']) if (node[key]) warnings.push(`${name}: ${key} not kept`);
		const props = splitExtras(node.extras);
		const children = node.children || [];
		const hasMesh = node.mesh !== undefined;
		const kind = children.length || animated.has(i) || joints.has(i) || keep ? 'group' : hasMesh ? 'mesh' : 'locator';
		const euler = quatToEuler(q, kind === 'mesh' ? orders.mesh : orders.frame);
		const marker = {index: i, scale: pushed && !isOne(s) ? s.slice() : keep, pushed: pushed && !isOne(s)};
		if (node.matrix) marker.matrix = true;
		// Source transform fields, written back verbatim while the Blockbench pose is still the imported one.
		marker.rest = {local: local.slice(), rotation: euler.slice(), node: {}};
		for (const key of ['matrix', 'translation', 'rotation', 'scale']) if (node[key]) marker.rest.node[key] = node[key].slice();
		const entry = {kind, name, parent, node: i, origin, local, rotation: euler, extras: node.extras || null, props, marker};
		const index = entries.push(entry) - 1;
		entryOfNode.set(i, index);
		restOfNode.set(i, {local, rotation: euler, pending, s, pushed: marker.pushed});
		if (kind === 'mesh') entry.mesh = geometry(node.mesh, scale, name);
		if (kind === 'group' && hasMesh) {
			const own = {kind: 'mesh', name: `${name}_mesh`, parent: index, node: i, origin, local: [0, 0, 0],
				rotation: [0, 0, 0], extras: null, props: {role: 'none'}, marker: {index: -1, own: true}};
			if (MESH_ROLES.includes(props.role) && props.role !== 'root' && !animated.has(i) && !children.length) {
				warnings.push(`${name}: ${props.role} kept on its group; geometry in ${name}_mesh`);
			}
			own.mesh = geometry(node.mesh, scale, name);
			entries.push(own);
		}
		if (node.skin !== undefined) entry.skin = node.skin;
		for (const c of children) visit(c, index, origin, scale);
	};
	for (const r of roots) visit(r, -1, [0, 0, 0], [1, 1, 1]);

	const clips = (gltf.animations || []).map((clip, a) => {
		let length = 0;
		const channels = [];
		for (const c of clip.channels) {
			const path = c.target.path;
			if (!['translation', 'rotation', 'scale'].includes(path) || !entryOfNode.has(c.target.node)) {
				warnings.push(`clip ${clip.name}: ${path} channel dropped`);
				continue;
			}
			const sampler = clip.samplers[c.sampler];
			const times = readAccessor(gltf, buffers, sampler.input).map(r => r[0]);
			let values = readAccessor(gltf, buffers, sampler.output);
			if (sampler.interpolation === 'CUBICSPLINE') {
				values = times.map((_, k) => values[k * 3 + 1]);
				warnings.push(`clip ${clip.name}: cubic spline keys imported as linear`);
			}
			const rest = restOfNode.get(c.target.node);
			let previous = [0, 0, 0];
			const keys = times.map((time, k) => {
				let value;
				if (path === 'translation') {
					value = mul3(rest.pending, values[k]).map((v, j) => v * PX - rest.local[j]);
				} else if (path === 'rotation') {
					// Blockbench export: Euler(rest + key) in the format order.
					const e = keyEuler(values[k], orders.frame, previous.map((v, j) => v + rest.rotation[j]));
					value = e.map((v, j) => v - rest.rotation[j]);
					previous = value;
				} else {
					value = rest.pushed ? values[k].map((v, j) => v / rest.s[j]) : values[k];
				}
				return {time, value};
			});
			length = Math.max(length, ...times);
			channels.push({entry: entryOfNode.get(c.target.node), channel: path === 'translation' ? 'position' : path, keys,
				interpolation: sampler.interpolation === 'STEP' ? 'step' : 'linear'});
		}
		return {name: clip.name || `animation_${a}`, length, channels};
	});
	return {entries, materials: [...materials.values()], clips, warnings};
}

// ---------------------------------------------------------------- export

/**
 * Blockbench glTF (ascii, embed_textures off, scale 16) -> pack form. Node markers (extras.mineassaultBlockbench,
 * removed): source index, rest scale, pushed. Restores: node order (source order, new nodes after), rest scales and
 * un-pushed translations / clip keys, own meshes (`<name>_mesh` back onto its node), verbatim source primitives for
 * unchanged meshes, source samplers for unchanged clip channels, skins, root extras.
 * opts: {packRoot, namespace, modelPath, textures: {<image name>: {file?, data?, alpha, doubleSided}},
 *   meshes: {<marker uuid>: {groups} | {verbatim: [{material: texture name | null, kept}]}},
 *   channels: [{clip, source: source clip name, node: source node index, path}] unchanged since import,
 *   clips: every animation name in order (Blockbench drops keyless ones; they are written channel-less),
 *   rotationKeys: {<clip>|<group uuid>: keyframe times}: Blockbench's extra rotation keys (steps over 180 deg,
 *     sampled through an Euler round trip) dropped; GemRender slerps between the real keys like the preview,
 *   source: {gltf, buffers} | null}.
 * Returns {gltf, bin, writes: [{path, data}], locations, paths, problems}.
 */
function finishGltf(gltf, opts) {
	const paths = packPaths(opts.packRoot, opts.namespace, opts.modelPath);
	const buffers = gltf.buffers || [];
	if (buffers.length > 1) throw new Error(`expected one glTF buffer, got ${buffers.length}`);
	let bin = Buffer.alloc(0);
	if (buffers.length) {
		const uri = buffers[0].uri || '';
		if (!uri.startsWith('data:')) throw new Error('glTF buffer is not embedded');
		bin = decodeDataUri(uri);
	}
	gltf.buffers = [{byteLength: bin.length}];
	gltf.accessors = gltf.accessors || [];
	gltf.bufferViews = gltf.bufferViews || [];
	const state = {gltf, bin, materials: new Map(), kept: new Set(), order: new Map(), keep: new Set()};
	const problems = [];
	const source = opts.source;
	const nodes = gltf.nodes || [];
	const markers = nodes.map(node => {
		const m = node.extras && node.extras[MARKER];
		if (m) {
			delete node.extras[MARKER];
			if (!Object.keys(node.extras).length) delete node.extras;
		}
		return m || {index: -1};
	});
	const parentOf = new Map();
	nodes.forEach((n, i) => (n.children || []).forEach(c => parentOf.set(c, i)));

	// Unchanged channels: the source sampler verbatim (Blockbench's Euler round trip flips quaternion signs, which
	// decides the slerp direction at dot ~ 0, and resamples steps over 180 deg).
	const verbatim = new Set();
	if (source && opts.channels) {
		const unchanged = new Map(opts.channels.map(c => [`${c.clip}|${c.node}|${c.path}`, c.source]));
		for (const clip of gltf.animations || []) {
			for (const c of clip.channels) {
				const from = unchanged.get(`${clip.name}|${markers[c.target.node].index}|${c.target.path}`);
				const sourceClip = from !== undefined && (source.gltf.animations || []).find(a => a.name === from);
				const sourceChannel = sourceClip && sourceClip.channels.find(x => x.target.node === markers[c.target.node].index
					&& x.target.path === c.target.path);
				if (!sourceChannel) continue;
				const s = sourceClip.samplers[sourceChannel.sampler];
				const sampler = {input: copyAccessor(state, source, s.input), output: copyAccessor(state, source, s.output)};
				if (s.interpolation) sampler.interpolation = s.interpolation;
				c.sampler = clip.samplers.push(sampler) - 1;
				verbatim.add(sampler);
			}
		}
		for (const clip of gltf.animations || []) {
			const used = [...new Set(clip.channels.map(c => c.sampler))];
			clip.samplers = used.map(i => clip.samplers[i]);
			clip.channels.forEach(c => { c.sampler = used.indexOf(c.sampler); });
		}
	}

	if (opts.rotationKeys) {
		for (const clip of gltf.animations || []) {
			for (const c of clip.channels) {
				const sampler = clip.samplers[c.sampler];
				const times = c.target.path === 'rotation' && !verbatim.has(sampler)
					&& opts.rotationKeys[`${clip.name}|${markers[c.target.node].node}`];
				if (!times) continue;
				const keep = new Set(times.map(Math.fround));
				const input = readAccessor(gltf, [state.bin], sampler.input).map(r => r[0]);
				const rows = readAccessor(gltf, [state.bin], sampler.output);
				const kept = input.map((t, k) => k).filter(k => keep.has(Math.fround(input[k])));
				if (kept.length === input.length) continue;
				const t = new Float32Array(kept.map(k => input[k]));
				sampler.input = appendAccessor(state, t, 'SCALAR', 5126, {min: [t[0]], max: [t[t.length - 1]]});
				sampler.output = appendAccessor(state, new Float32Array(kept.flatMap(k => rows[k])), 'VEC4', 5126);
			}
		}
	}
	if (opts.clips) {
		const byName = new Map((gltf.animations || []).map(a => [a.name, a]));
		gltf.animations = opts.clips.map(name => byName.get(name) || {name, channels: [], samplers: []});
		if (!gltf.animations.length) delete gltf.animations;
	}

	// Blockbench's hidden-face material: no Blockbench texture behind its 1 px image.
	const imageOfMaterial = m => {
		const t = m && m.pbrMetallicRoughness && m.pbrMetallicRoughness.baseColorTexture;
		return t ? gltf.images[gltf.textures[t.index].source] : null;
	};

	// Meshes: re-encoded groups, or the source primitives verbatim.
	nodes.forEach((node, i) => {
		const data = markers[i].uuid !== undefined && opts.meshes ? opts.meshes[markers[i].uuid] : null;
		if (!data) return;
		if (data.cube) {
			if (node.mesh === undefined || isOne(data.divide)) return;
			for (const p of gltf.meshes[node.mesh].primitives) {
				const rows = readAccessor(gltf, [state.bin], p.attributes.POSITION).map(r => r.map((v, j) => v / data.divide[j]));
				const min = [0, 1, 2].map(j => Math.min(...rows.map(r => Math.fround(r[j]))));
				const max = [0, 1, 2].map(j => Math.max(...rows.map(r => Math.fround(r[j]))));
				p.attributes.POSITION = appendAccessor(state, new Float32Array(rows.flat()), 'VEC3', 5126, {min, max}, 34962);
			}
			return;
		}
		if (data.verbatim) {
			const sourceMesh = source.gltf.meshes[data.mesh];
			const primitives = sourceMesh.primitives.map((p, k) => {
				const out = JSON.parse(JSON.stringify(p));
				out.attributes = {};
				for (const [key, index] of Object.entries(p.attributes)) out.attributes[key] = copyAccessor(state, source, index);
				if (p.indices !== undefined) out.indices = copyAccessor(state, source, p.indices);
				if (p.targets) out.targets = p.targets.map(t => Object.fromEntries(Object.entries(t).map(([key, index]) => [key, copyAccessor(state, source, index)])));
				const m = data.verbatim[k];
				if (p.material !== undefined) out.material = materialFor(state, m.texture, m.kept);
				return out;
			});
			const mesh = Object.assign(JSON.parse(JSON.stringify(sourceMesh)), {primitives});
			node.mesh = (gltf.meshes = gltf.meshes || []).push(mesh) - 1;
		} else if (!data.groups.length) {
			delete node.mesh;
		} else {
			if (node.mesh === undefined) node.mesh = (gltf.meshes = gltf.meshes || []).push({}) - 1;
			gltf.meshes[node.mesh] = elementMesh(state, data.groups, data.divide || [1, 1, 1], data.name);
		}
	});

	// Un-push: P = product of pushed ancestor scales.
	const pending = new Map();
	const pendingOf = i => {
		if (pending.has(i)) return pending.get(i);
		const p = parentOf.has(i) ? parentOf.get(i) : -1;
		let v = [1, 1, 1];
		if (p >= 0) {
			v = pendingOf(p);
			if (markers[p].pushed) v = mul3(v, markers[p].scale);
		}
		pending.set(i, v);
		return v;
	};
	nodes.forEach((node, i) => {
		const P = pendingOf(i);
		if (node.translation) node.translation = node.translation.map((v, j) => v / P[j]);
		if (markers[i].scale) node.scale = markers[i].scale.slice();
	});
	for (const clip of gltf.animations || []) {
		for (const c of clip.channels) {
			const i = c.target.node;
			const sampler = clip.samplers[c.sampler];
			if (verbatim.has(sampler)) continue;
			const divide = c.target.path === 'translation' ? pendingOf(i).map(v => 1 / v)
				: c.target.path === 'scale' && markers[i].pushed ? markers[i].scale : null;
			if (!divide || isOne(divide)) continue;
			const rows = readAccessor(gltf, [state.bin], sampler.output).map(r => r.map((v, j) => v * divide[j]));
			sampler.output = appendAccessor(state, new Float32Array(rows.flat()), 'VEC3', 5126);
		}
	}

	// Unmoved nodes: the source transform fields verbatim.
	nodes.forEach((node, i) => {
		const rest = markers[i].rest;
		if (!rest) return;
		for (const key of ['matrix', 'translation', 'rotation', 'scale']) {
			if (rest[key]) node[key] = rest[key].slice();
			else delete node[key];
		}
		markers[i].matrix = false;
	});

	// Source `matrix` nodes (GemRender: fixed, never animated) written back as matrices.
	const animatedNodes = new Set((gltf.animations || []).flatMap(a => a.channels.map(c => c.target.node)));
	nodes.forEach((node, i) => {
		if (!markers[i].matrix || animatedNodes.has(i)) return;
		node.matrix = composeMatrix(node.translation || [0, 0, 0], node.rotation || [0, 0, 0, 1], node.scale || [1, 1, 1]);
		delete node.translation;
		delete node.rotation;
		delete node.scale;
	});

	// Own meshes back onto their node when still at its origin, unrotated.
	const removed = new Set();
	nodes.forEach((node, i) => {
		if (!markers[i].own || !parentOf.has(i)) return;
		const p = parentOf.get(i);
		const identity = !node.translation && !node.rotation && !node.scale && !(node.children || []).length;
		if (!identity || nodes[p].mesh !== undefined) return;
		if (node.mesh !== undefined) nodes[p].mesh = node.mesh;
		removed.add(i);
	});
	const animatedRemoved = (gltf.animations || []).some(a => a.channels.some(c => removed.has(c.target.node)));
	if (animatedRemoved) throw new Error('an own mesh node is animated');

	// Node order: source order first, then new nodes in Blockbench order.
	const keep = nodes.map((_, i) => i).filter(i => !removed.has(i));
	const sourceIndex = i => markers[i].index >= 0 ? markers[i].index : Infinity;
	keep.sort((a, b) => sourceIndex(a) - sourceIndex(b) || a - b);
	const map = new Map(keep.map((old, k) => [old, k]));
	// Siblings in their source order (position under the source parent / scene), new ones after.
	const slot = new Map();
	if (source) {
		const sg = source.gltf;
		sg.nodes.forEach(n => (n.children || []).forEach((c, k) => slot.set(c, k)));
		((sg.scenes && sg.scenes[sg.scene || 0] || {}).nodes || []).forEach((c, k) => slot.set(c, k));
	}
	const order = list => list.filter(c => !removed.has(c)).sort((a, b) => {
		const sa = slot.has(markers[a].index) ? slot.get(markers[a].index) : Infinity;
		const sb = slot.has(markers[b].index) ? slot.get(markers[b].index) : Infinity;
		return sa - sb || map.get(a) - map.get(b);
	}).map(c => map.get(c));
	gltf.nodes = keep.map(i => {
		const node = nodes[i];
		if (node.children) {
			node.children = order(node.children);
			if (!node.children.length) delete node.children;
		}
		return node;
	});
	for (const scene of gltf.scenes || []) scene.nodes = order(scene.nodes);
	for (const clip of gltf.animations || []) for (const c of clip.channels) c.target.node = map.get(c.target.node);
	const byIndex = new Map(keep.map(old => [markers[old].index, map.get(old)]).filter(([index]) => index >= 0));

	// Skins + root / scene / asset fields from the source.
	if (source) {
		const sg = source.gltf;
		if (sg.skins) {
			gltf.skins = sg.skins.map(skin => {
				const out = JSON.parse(JSON.stringify(skin));
				out.joints = skin.joints.map(j => {
					if (!byIndex.has(j)) problems.push(`skin ${skin.name || ''}: joint ${sg.nodes[j].name} was deleted`);
					return byIndex.get(j);
				});
				if (skin.skeleton !== undefined) out.skeleton = byIndex.get(skin.skeleton);
				if (skin.inverseBindMatrices !== undefined) out.inverseBindMatrices = copyAccessor(state, source, skin.inverseBindMatrices);
				return out;
			});
			sg.nodes.forEach((n, i) => {
				if (n.skin !== undefined && byIndex.has(i)) gltf.nodes[byIndex.get(i)].skin = n.skin;
			});
		}
		if (sg.extras) gltf.extras = JSON.parse(JSON.stringify(sg.extras));
		const scene = sg.scenes && sg.scenes[sg.scene || 0];
		if (scene && gltf.scenes && gltf.scenes[0]) {
			if (scene.name !== undefined) gltf.scenes[0].name = scene.name;
			else delete gltf.scenes[0].name;
			if (scene.extras) gltf.scenes[0].extras = scene.extras;
		}
		for (const key of ['generator', 'copyright', 'extras']) {
			if (sg.asset && sg.asset[key] !== undefined) gltf.asset[key] = sg.asset[key];
		}
	}

	// Primitives on Blockbench's invisible material dropped.
	const invisible = new Set();
	(gltf.materials || []).forEach((m, i) => {
		const image = imageOfMaterial(m);
		if (image && !(image.name in opts.textures) && !state.kept.has(m)) {
			if (image.name !== 'Unknown') throw new Error(`no texture named ${image.name}`);
			invisible.add(i);
		}
	});
	for (const mesh of gltf.meshes || []) mesh.primitives = mesh.primitives.filter(p => !invisible.has(p.material));
	for (const node of gltf.nodes) {
		if (node.mesh !== undefined && !gltf.meshes[node.mesh].primitives.length) delete node.mesh;
	}
	// Source materials no primitive uses: kept (Validator sizes skins against the first base colour image).
	if (source) {
		const used = new Set((source.gltf.meshes || []).flatMap(m => m.primitives.map(p => p.material)));
		(source.gltf.materials || []).forEach((m, i) => {
			if (used.has(i)) return;
			const material = {};
			gltf.images = gltf.images || [];
			gltf.textures = gltf.textures || [];
			restoreMaterial(gltf, material, materialSource(source.gltf, m), undefined);
			(gltf.materials = gltf.materials || []).push(material);
			state.kept.add(material);
			state.keep.add(material);
			state.order.set(material, i);
		});
	}
	prune(gltf, state.keep);
	// Materials in source order, new ones after.
	if (gltf.materials) {
		const order = gltf.materials.map((m, i) => i).sort((a, b) => {
			const oa = state.order.has(gltf.materials[a]) ? state.order.get(gltf.materials[a]) : Infinity;
			const ob = state.order.has(gltf.materials[b]) ? state.order.get(gltf.materials[b]) : Infinity;
			return oa - ob || a - b;
		});
		const map = new Map(order.map((old, k) => [old, k]));
		gltf.materials = order.map(i => gltf.materials[i]);
		for (const mesh of gltf.meshes || []) for (const p of mesh.primitives) if (p.material !== undefined) p.material = map.get(p.material);
	}

	const writes = [];
	const locations = {};
	const modelDir = paths.model.slice(0, paths.model.lastIndexOf('/'));
	for (const image of gltf.images || []) {
		let location = image.extras && image.extras.resourceLocation;
		if (!location) {
			const info = opts.textures[image.name];
			location = info.file ? resourceLocationOf(opts.packRoot, info.file) : null;
			if (!location) {
				const file = pngName(image.name);
				location = `${paths.textureLocation}/${file}`;
				writes.push({path: `${paths.textureDir}/${file}`, data: Buffer.from(info.data, 'base64')});
			}
			locations[image.name] = location;
			image.extras = Object.assign({}, image.extras, {resourceLocation: location});
		}
		const cut = location.indexOf(':');
		image.uri = relative(modelDir, `${slashes(opts.packRoot)}/assets/${location.slice(0, cut)}/${location.slice(cut + 1)}`);
		image.mimeType = 'image/png';
	}
	for (const material of gltf.materials || []) {
		const image = imageOfMaterial(material);
		const info = image && !state.kept.has(material) ? opts.textures[image.name] : null;
		if (info) {
			material.name = image.name.replace(/\.png$/i, '');
			material.alphaMode = info.alpha;
			material.doubleSided = !!info.doubleSided;
		}
		if (material.alphaMode === 'MASK') {
			material.alphaCutoff = quantiseCutoff(material.alphaCutoff === undefined ? 0.5 : material.alphaCutoff);
		} else {
			delete material.alphaCutoff;
		}
		if (material.alphaMode === 'OPAQUE') delete material.alphaMode;
		if (!material.doubleSided) delete material.doubleSided;
	}
	dedupeImages(gltf);
	bin = repack(gltf, state.bin);
	if (paths.binary) {
		gltf.buffers = [{byteLength: bin.length}];
	} else {
		gltf.buffers = [{byteLength: bin.length, uri: paths.bin.split('/').pop(), extras: {resourceLocation: paths.binLocation}}];
	}
	if (!bin.length) {
		delete gltf.buffers;
		delete gltf.bufferViews;
		delete gltf.accessors;
	}
	return {gltf, bin, writes, locations, paths, problems};
}

const MARKER = 'mineassaultBlockbench';

function textureOf(gltf, imageName) {
	gltf.images = gltf.images || [];
	gltf.textures = gltf.textures || [];
	let image = gltf.images.findIndex(i => i.name === imageName);
	if (image < 0) image = gltf.images.push({mimeType: 'image/png', name: imageName}) - 1;
	let texture = gltf.textures.findIndex(t => t.source === image && t.sampler === undefined);
	if (texture < 0) texture = gltf.textures.push({source: image}) - 1;
	return texture;
}

/** glTF material index for (texture, kept material); kept = imported material fields (materialSource). */
function materialFor(state, texture, kept) {
	const key = `${texture}|${JSON.stringify(kept)}`;
	if (state.materials.has(key)) return state.materials.get(key);
	const gltf = state.gltf;
	const material = {pbrMetallicRoughness: {metallicFactor: 0, roughnessFactor: 1}};
	const base = texture !== null ? textureOf(gltf, texture) : null;
	if (base !== null) material.pbrMetallicRoughness.baseColorTexture = {index: base};
	if (kept) {
		restoreMaterial(gltf, material, kept.source, base);
		Object.assign(material, {name: kept.name, alphaMode: kept.alphaMode, alphaCutoff: kept.alphaCutoff,
			doubleSided: kept.doubleSided});
		if (material.name === undefined) delete material.name;
		state.kept.add(material);
		if (kept.order !== undefined) state.order.set(material, kept.order);
	}
	gltf.materials = gltf.materials || [];
	const index = gltf.materials.push(material) - 1;
	state.materials.set(key, index);
	return index;
}

function elementMesh(state, groups, divide, name) {
	const mesh = {primitives: groups.map(g => {
		const positions = new Float32Array(g.positions.map((v, i) => v / divide[i % 3]));
		const min = [Infinity, Infinity, Infinity];
		const max = [-Infinity, -Infinity, -Infinity];
		positions.forEach((v, i) => {
			min[i % 3] = Math.min(min[i % 3], v);
			max[i % 3] = Math.max(max[i % 3], v);
		});
		const normals = [];
		for (let k = 0; k < g.normals.length; k += 3) {
			const n = [g.normals[k] * divide[0], g.normals[k + 1] * divide[1], g.normals[k + 2] * divide[2]];
			const length = Math.hypot(...n) || 1;
			normals.push(...n.map(v => v / length));
		}
		const attributes = {
			POSITION: appendAccessor(state, positions, 'VEC3', 5126, {min, max}, 34962),
			NORMAL: appendAccessor(state, new Float32Array(normals), 'VEC3', 5126, null, 34962),
		};
		if (g.texture !== null) attributes.TEXCOORD_0 = appendAccessor(state, new Float32Array(g.uvs), 'VEC2', 5126, null, 34962);
		const wide = positions.length / 3 > 65535;
		const primitive = {attributes, indices: appendAccessor(state, wide ? new Uint32Array(g.indices) : new Uint16Array(g.indices),
			'SCALAR', wide ? 5125 : 5123, null, 34963), mode: 4};
		if (g.texture !== null || g.material) primitive.material = materialFor(state, g.texture, g.material);
		return primitive;
	})};
	if (name) mesh.name = name;
	return mesh;
}

/** Source material fields over Blockbench's; extra maps re-added as resourceLocation images. */
function restoreMaterial(gltf, material, source, baseIndex) {
	const copy = JSON.parse(JSON.stringify(source || {}));
	for (const [outer, key] of MAP_SLOTS) {
		const holder = outer ? copy[outer] : copy;
		if (!holder || !holder[key]) continue;
		const {location, uri, sampler} = holder[key];
		delete holder[key].location;
		delete holder[key].uri;
		delete holder[key].sampler;
		let index;
		if (key === 'baseColorTexture' && baseIndex !== undefined) {
			if (baseIndex === null) {
				delete holder[key];
				continue;
			}
			index = baseIndex;
		} else {
			gltf.images.push(location ? {mimeType: 'image/png', extras: {resourceLocation: location}} : {uri});
			index = gltf.textures.push({source: gltf.images.length - 1}) - 1;
		}
		if (sampler) {
			gltf.samplers = gltf.samplers || [];
			let s = gltf.samplers.findIndex(x => JSON.stringify(x) === JSON.stringify(sampler));
			if (s < 0) s = gltf.samplers.push(sampler) - 1;
			const texture = gltf.textures[index];
			if (texture.sampler !== s) {
				index = gltf.textures.findIndex(t => t.source === texture.source && t.sampler === s);
				if (index < 0) index = gltf.textures.push({source: texture.source, sampler: s}) - 1;
			}
		}
		holder[key].index = index;
	}
	Object.assign(material, copy);
}

/** One image per resource, one texture per (image, sampler); Blockbench names dropped. */
function dedupeImages(gltf) {
	if (!gltf.images) return;
	const imageMap = new Map();
	const images = [];
	gltf.images.forEach((image, i) => {
		delete image.name;
		const key = JSON.stringify([image.extras && image.extras.resourceLocation, image.uri, image.bufferView]);
		const found = images.findIndex(x => JSON.stringify([x.extras && x.extras.resourceLocation, x.uri, x.bufferView]) === key);
		imageMap.set(i, found >= 0 ? found : images.push(image) - 1);
	});
	gltf.images = images;
	const textureMap = new Map();
	const textures = [];
	gltf.textures.forEach((t, i) => {
		t.source = imageMap.get(t.source);
		const found = textures.findIndex(x => x.source === t.source && x.sampler === t.sampler);
		textureMap.set(i, found >= 0 ? found : textures.push(t) - 1);
	});
	gltf.textures = textures;
	for (const m of gltf.materials || []) {
		for (const slot of [m.pbrMetallicRoughness && m.pbrMetallicRoughness.baseColorTexture,
			m.pbrMetallicRoughness && m.pbrMetallicRoughness.metallicRoughnessTexture, m.normalTexture, m.occlusionTexture,
			m.emissiveTexture]) {
			if (slot) slot.index = textureMap.get(slot.index);
		}
	}
}

/** Drop materials, textures, images, samplers nothing references; reindex. */
function prune(gltf, keep) {
	const remap = (list, used) => {
		const map = new Map();
		const kept = [];
		(list || []).forEach((item, i) => {
			if (used.has(i)) {
				map.set(i, kept.length);
				kept.push(item);
			}
		});
		return {kept, map};
	};
	const usedMeshes = new Set((gltf.nodes || []).filter(n => n.mesh !== undefined).map(n => n.mesh));
	const me = remap(gltf.meshes, usedMeshes);
	for (const node of gltf.nodes || []) if (node.mesh !== undefined) node.mesh = me.map.get(node.mesh);
	gltf.meshes = me.kept;
	const usedMaterials = new Set((gltf.materials || []).map((m, i) => keep && keep.has(m) ? i : -1).filter(i => i >= 0));
	for (const mesh of gltf.meshes || []) {
		for (const p of mesh.primitives) if (p.material !== undefined) usedMaterials.add(p.material);
	}
	const m = remap(gltf.materials, usedMaterials);
	for (const mesh of gltf.meshes || []) {
		for (const p of mesh.primitives) if (p.material !== undefined) p.material = m.map.get(p.material);
	}
	gltf.materials = m.kept;
	const textureSlots = mat => [mat.pbrMetallicRoughness && mat.pbrMetallicRoughness.baseColorTexture,
		mat.pbrMetallicRoughness && mat.pbrMetallicRoughness.metallicRoughnessTexture, mat.normalTexture,
		mat.occlusionTexture, mat.emissiveTexture].filter(Boolean);
	const usedTextures = new Set();
	gltf.materials.forEach(mat => textureSlots(mat).forEach(slot => usedTextures.add(slot.index)));
	const t = remap(gltf.textures, usedTextures);
	gltf.materials.forEach(mat => textureSlots(mat).forEach(slot => { slot.index = t.map.get(slot.index); }));
	gltf.textures = t.kept;
	const usedImages = new Set(gltf.textures.map(x => x.source));
	const usedSamplers = new Set(gltf.textures.filter(x => x.sampler !== undefined).map(x => x.sampler));
	const im = remap(gltf.images, usedImages);
	const sm = remap(gltf.samplers, usedSamplers);
	gltf.textures.forEach(x => {
		x.source = im.map.get(x.source);
		if (x.sampler !== undefined) x.sampler = sm.map.get(x.sampler);
	});
	gltf.images = im.kept;
	gltf.samplers = sm.kept;
	for (const key of ['materials', 'textures', 'images', 'samplers', 'meshes']) {
		if (!gltf[key].length) delete gltf[key];
	}
}

const api = {
	ROLE_KEYS, MESH_ROLES, REPEATABLE, ROLE_HINTS, PLAYER, FIST, EYE, PX, MARKER,
	splitExtras, mergeExtras, roleProblems, roleSetProblems, metresPerUnit, definitionRefs, requiredRoles, poseSet,
	molang, quantiseCutoff, alphaModeOf, packPaths, resourceLocationOf, relative, parseModel, encodeGlb, readAccessor,
	accessorBytes, repack, quatToEuler, eulerToQuat, keyEuler, decompose, composeMatrix, pushable, geometryKey, materialSource, planImport, finishGltf, prune,
};
if (typeof Plugin === 'undefined') {
	module.exports = api;
	return;
}

// ---------------------------------------------------------------- Blockbench

const PROP = 'mineassault';
const EXTRAS_PROP = 'mineassault_extras';
const NODE_PROP = 'mineassault_node';
const SCALE_PROP = 'mineassault_scale';
const FACE_MATERIAL = 'mineassault_material';
const FACE_NORMALS = 'mineassault_normals';
const NODE_CLASSES = [Group, Cube, Mesh, Locator];
const fsModule = requireNativeModule;
// MineAssaultTools.force.reencode: every mesh and clip channel through Blockbench (tests of the edited-content path).
const FORCE = {reencode: false};
// Project uuid -> {gltf, buffers, path}: the imported file, for verbatim meshes and skins.
const SOURCES = new Map();
let properties = [];
let actions = [];
let menu;
let panel;
let selectionListener;

function roleOf(node) {
	return node && node[PROP] ? node[PROP].role || 'none' : 'none';
}

function kindOf(node) {
	if (node instanceof Group) return 'group';
	if (node instanceof Cube) return 'cube';
	if (node instanceof Mesh) return 'mesh';
	if (node instanceof Locator) return 'locator';
	return node.type;
}

function exported(node) {
	for (let n = node; n instanceof OutlinerNode; n = n.parent) {
		if (n.export === false) return false;
	}
	return true;
}

function allNodes() {
	return [...Group.all, ...Outliner.elements].filter(exported);
}

/** glTF node name as exported: own meshes fold into their group. */
function exportName(node) {
	const marker = node[NODE_PROP];
	return marker && marker.own && node.parent instanceof Group ? node.parent.name : node.name;
}

function faceTextures(element) {
	return Object.values(element.faces).map(f => f.getTexture());
}

function usedTextures() {
	const used = new Set();
	for (const node of allNodes()) {
		if (node.faces) faceTextures(node).forEach(t => t instanceof Texture && used.add(t));
	}
	return [...used];
}

function findTools(packRoot) {
	const fs = fsModule('fs', {scope: '/', message: 'Find the MineAssault tools folder (tools/ma.py)'});
	const setting = settings.mineassault_tools && settings.mineassault_tools.value;
	// Trusted unchecked: in the Flatpak sandbox the host path may be invisible here.
	if (setting) return slashes(setting);
	let dir = slashes(packRoot || '');
	while (dir.includes('/')) {
		if (fs.existsSync(`${dir}/tools/ma.py`)) return `${dir}/tools`;
		dir = dir.slice(0, dir.lastIndexOf('/'));
	}
	return null;
}

/** [(kind, id, def)] of the pack definitions naming this model (sibling packs of packRoot). */
function definitionsUsing(packRoot, location) {
	if (!packRoot || !location) return [];
	const packsDir = slashes(packRoot).slice(0, slashes(packRoot).lastIndexOf('/'));
	const fs = fsModule('fs', {scope: packsDir, message: 'Read the pack definitions that use this model'});
	const out = [];
	let packs = [];
	try {
		packs = fs.readdirSync(packsDir).map(d => `${packsDir}/${d}`).filter(p => fs.existsSync(`${p}/pack.mcmeta`));
	} catch (err) {
		packs = [slashes(packRoot)];
	}
	const walk = (dir, cb) => {
		for (const name of fs.readdirSync(dir)) {
			const path = `${dir}/${name}`;
			if (fs.statSync(path).isDirectory()) walk(path, cb);
			else if (name.endsWith('.json')) cb(path);
		}
	};
	for (const pack of packs) {
		const root = `${pack}/mineassault`;
		if (!fs.existsSync(root)) continue;
		for (const ns of fs.readdirSync(root)) {
			for (const kind of DEF_KINDS) {
				const dir = `${root}/${ns}/${kind}`;
				if (!fs.existsSync(dir)) continue;
				walk(dir, path => {
					let def;
					try {
						def = JSON.parse(fs.readFileSync(path, 'utf8'));
					} catch (err) {
						return;
					}
					if (def.model === location) out.push([kind, `${ns}:${path.slice(dir.length + 1, -5)}`, def]);
				});
			}
		}
	}
	return out;
}

/** [errors, warnings] for the open project as the export would write it. */
function checkProject() {
	const errors = [];
	const warnings = [];
	const nodes = allNodes();
	const listed = [];
	for (const node of nodes) {
		const kind = kindOf(node);
		const props = node[PROP];
		roleProblems(props, kind).forEach(m => errors.push(`${node.name}: ${m}`));
		if (roleOf(node) !== 'none') listed.push({name: exportName(node), props, kind});
		if (kind === 'locator' && roleOf(node) === 'none' && !(node[EXTRAS_PROP] && Object.keys(node[EXTRAS_PROP]).length)) {
			warnings.push(`${node.name}: locator has no role: it exports as an empty node`);
		}
		if ((kind === 'mesh' || kind === 'cube') && Object.values(node.faces).some(f => f.texture !== null && !f.getTexture())) {
			warnings.push(`${node.name}: has faces with no texture: drawn in a flat colour`);
		}
	}
	roleSetProblems(listed).forEach(m => errors.push(m));
	const names = new Map();
	for (const texture of usedTextures()) {
		const label = `texture ${texture.name}`;
		if (names.has(texture.name)) errors.push(`${label}: two textures share this name; rename one`);
		names.set(texture.name, true);
		if ((texture.file_format && texture.file_format !== 'png') || (texture.path && !/\.png$/i.test(texture.path))) {
			errors.push(`${label}: not a PNG; GemRender reads PNG only`);
		}
		const fileName = texture.path && /\/assets\/[^/]+\/textures\//.test(slashes(texture.path))
			? slashes(texture.path).split('/').pop() : texture.name;
		if (!RESOURCE_PATH.test(fileName)) errors.push(`${label}: file name must be lowercase a-z 0-9 _ - . (resource name)`);
		if (texture.path && !texture.internal && !texture.saved) errors.push(`${label}: has unsaved changes; save it first`);
	}
	const clips = new Set(Animator.animations.map(a => a.name));
	for (const animation of Animator.animations) {
		const m = SUFFIX.exec(animation.name);
		if (m && !clips.has(m[1])) warnings.push(`animation ${animation.name}: duplicate suffix; definitions name ${m[1]}`);
	}
	const nodeNames = new Set(nodes.map(exportName));
	const palette = nodes.filter(n => !(n[NODE_PROP] && n[NODE_PROP].own)).length;
	if (palette > 256) errors.push(`${palette} nodes: GemRender palette holds 256`);
	const paths = Project.ma_pack_root ? packPaths(Project.ma_pack_root, Project.ma_namespace, Project.ma_model_path) : null;
	const users = paths ? definitionsUsing(Project.ma_pack_root, paths.modelLocation) : [];
	const roles = new Set(listed.map(n => settingsOf(n.props).role));
	for (const [kind, id, def] of users) {
		const where = `${kind.slice(0, -1)} ${id}`;
		const refs = definitionRefs(kind, def);
		for (const [at, segment] of refs.clips) {
			if (segment.clip !== '*' && !clips.has(segment.clip)) errors.push(`${where}: ${at}: animation '${segment.clip}' missing`);
			else {
				const a = Animator.animations.find(x => x.name === segment.clip);
				if (a && segment.end > a.length + 1e-3) warnings.push(`${where}: ${at}: ends after animation ${a.name} (${a.length} s)`);
			}
		}
		for (const [at, name] of refs.nodes) if (!nodeNames.has(name)) errors.push(`${where}: ${at}: node '${name}' missing`);
		for (const [role, why] of requiredRoles(kind, def)) if (!roles.has(role)) errors.push(`${where}: role ${role} missing (${why})`);
		if (kind === 'guns' && !roles.has('butt') && poseSet(def, false) === 'pistol_default' && !(def.pose || {}).hold) {
			warnings.push(`${where}: no butt => pistol pocket + third person pistol_default (stocked gun: add butt at the stock end; ma.py check probes it)`);
		}
	}
	if (paths && !users.length) warnings.push('no definition in these packs uses this model: clip / node / role needs not checked');
	return [errors, warnings, users];
}

function escapeHtml(text) {
	return String(text).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));
}

function showReport(title, errors, warnings, footer) {
	const lines = [];
	if (!errors.length && !warnings.length) lines.push('<p>No problems found.</p>');
	if (errors.length) lines.push(`<h3>Must fix (${errors.length})</h3><ul>${errors.map(m => `<li>${escapeHtml(m)}</li>`).join('')}</ul>`);
	if (warnings.length) lines.push(`<h3>Check (${warnings.length})</h3><ul>${warnings.map(m => `<li>${escapeHtml(m)}</li>`).join('')}</ul>`);
	if (footer) lines.push(footer);
	new Dialog({id: 'ma_report', title, width: 680, lines, singleButton: true}).show();
}

// ---------------------------------------------------------------- export

function textureInfo(texture, packRoot, fs) {
	const ctx = texture.canvas.getContext('2d');
	const rgba = ctx.getImageData(0, 0, texture.canvas.width, texture.canvas.height).data;
	const file = texture.path && !texture.internal && texture.saved
		&& resourceLocationOf(packRoot, texture.path) && fs.existsSync(texture.path) ? texture.path : null;
	return {
		file,
		data: file ? null : texture.canvas.toDataURL('image/png').replace(/^data:image\/png;base64,/, ''),
		alpha: alphaModeOf(rgba),
		doubleSided: Canvas.getRenderSide(texture) === THREE.DoubleSide,
	};
}

function flatNormal(points) {
	let n = [0, 0, 0];
	for (let k = 0; k < points.length; k++) {
		const a = points[k];
		const b = points[(k + 1) % points.length];
		n = [n[0] + (a[1] - b[1]) * (a[2] + b[2]), n[1] + (a[2] - b[2]) * (a[0] + b[0]), n[2] + (a[0] - b[0]) * (a[1] + b[1])];
	}
	const length = Math.hypot(...n) || 1;
	return n.map(v => v / length);
}

/** Mesh element -> primitives per (texture, material); imported corner normals kept while the face is unmoved. */
function meshGroups(mesh) {
	const groups = new Map();
	const table = Project.ma_materials || {};
	for (const face of Object.values(mesh.faces)) {
		if (face.texture === null || face.vertices.length < 3) continue;
		const texture = face.getTexture();
		const name = texture instanceof Texture ? texture.name : null;
		const kept = face[FACE_MATERIAL] && table[face[FACE_MATERIAL]] || null;
		const key = `${name}|${face[FACE_MATERIAL] || ''}`;
		if (!groups.has(key)) groups.set(key, {texture: name, material: kept, positions: [], normals: [], uvs: [], indices: []});
		const g = groups.get(key);
		const order = face.vertices.length === 4 ? face.getSortedVertices() : face.vertices;
		const flat = flatNormal(order.map(k => mesh.vertices[k]));
		const stored = face[FACE_NORMALS];
		const keep = stored && stored.corners && stored.flat && dot(stored.flat, flat) > 0.99999;
		const first = g.positions.length / 3;
		for (const k of order) {
			g.positions.push(...mesh.vertices[k].map(v => v / PX));
			g.normals.push(...(keep && stored.corners[k] || flat));
			const uv = face.uv[k] || [0, 0];
			if (texture instanceof Texture) g.uvs.push(uv[0] / texture.getUVWidth(), uv[1] / texture.getUVHeight());
		}
		for (let k = 1; k + 1 < order.length; k++) g.indices.push(first, first + k, first + k + 1);
	}
	return [...groups.values()];
}

/** Geometry key of a Mesh element as the import computed it (vertex keys v0.., faces in order). */
function elementKey(mesh) {
	const keys = Object.keys(mesh.vertices);
	const index = new Map(keys.map((k, i) => [k, i]));
	const faces = Object.values(mesh.faces).filter(f => f.vertices.length >= 3);
	const textures = faces.map(f => {
		const t = f.getTexture();
		return t instanceof Texture ? t.name : String(f.texture);
	});
	return geometryKey(keys.map(k => mesh.vertices[k]), faces.map(f => f.vertices.map(v => index.get(v))))
		+ '#' + textures.join('|') + '#' + faces.map(f => f.vertices.map(v => (f.uv[v] || []).join(',')).join(';')).join('|');
}

/** Imported local position (px) and rotation untouched. */
function restUnchanged(node, rest) {
	const origin = node instanceof Locator ? node.position : node.origin;
	const parent = node.parent instanceof Group ? node.parent.origin : [0, 0, 0];
	const local = origin.map((v, j) => v - parent[j]);
	const rotation = node.rotation || [0, 0, 0];
	return local.every((v, j) => Math.abs(v - rest.local[j]) <= 1e-9 * Math.max(1, Math.abs(v)))
		&& rotation.every((v, j) => v === rest.rotation[j]);
}

const CHANNEL_PATHS = {rotation: 'rotation', position: 'translation', scale: 'scale'};

/** Keyframes of one animator channel as text: equal => untouched since import. */
function channelKey(animator, channel) {
	return (animator[channel] || []).slice().sort((a, b) => a.time - b.time)
		.map(k => `${k.time}:${k.interpolation}:${k.data_points.map(d => `${d.x},${d.y},${d.z}`).join('/')}`).join(';');
}

/** finishGltf opts.channels: animator channels unchanged since import (Project.ma_clips). */
function unchangedChannels() {
	const out = [];
	const clips = Project.ma_clips || {};
	for (const animation of Animator.animations) {
		const record = clips[animation.uuid];
		if (!record) continue;
		for (const [uuid, animator] of Object.entries(animation.animators)) {
			const group = animator.getGroup && animator.getGroup();
			const marker = group && group[NODE_PROP];
			if (!marker || marker.index < 0) continue;
			for (const channel of Object.keys(CHANNEL_PATHS)) {
				const key = record.channels[`${uuid}|${channel}`];
				if (key !== undefined && key === channelKey(animator, channel) && key.length) {
					out.push({clip: animation.name, source: record.name, node: marker.index, path: CHANNEL_PATHS[channel]});
				}
			}
		}
	}
	return out;
}

/** Element pending scale (mesh vertices were imported times this). */
function divisorOf(node) {
	let p = [1, 1, 1];
	for (let n = node.parent; n instanceof Group; n = n.parent) {
		const m = n[NODE_PROP];
		if (m && m.pushed) p = mul3(p, m.scale);
	}
	return p;
}

/** {gltf, meshes}: node extras via userData (GLTFExporter writes it as extras). */
async function compileTagged(source) {
	const restore = [];
	const meshes = {};
	const problems = [];
	try {
		for (const node of [...Group.all, ...Outliner.elements]) {
			const object = node.scene_object || node.mesh;
			if (!object) continue;
			const extras = mergeExtras(node[EXTRAS_PROP], node[PROP]);
			const marker = Object.assign({index: -1}, node[NODE_PROP] || {});
			delete marker.mesh;
			delete marker.key;
			delete marker.verbatim;
			marker.rest = marker.rest && restUnchanged(node, marker.rest) ? marker.rest.node : undefined;
			marker.node = node.uuid;
			if (node instanceof Cube && exported(node)) {
				marker.uuid = node.uuid;
				meshes[node.uuid] = {cube: true, divide: divisorOf(node)};
			}
			if (node instanceof Mesh && exported(node)) {
				marker.uuid = node.uuid;
				const own = node[NODE_PROP] || {};
				if (source && own.key && own.key === elementKey(node) && !FORCE.reencode) {
					meshes[node.uuid] = {mesh: own.mesh, verbatim: own.verbatim.map(v => ({
						texture: v.texture, kept: v.material && (Project.ma_materials || {})[v.material] || null}))};
				} else {
					if (own.skinned) problems.push(`${node.name}: skinned mesh edited; Blockbench cannot re-weight it (edit it in Blender)`);
					meshes[node.uuid] = {groups: meshGroups(node), divide: divisorOf(node).map((v, j) => v
						* (own.pushed ? own.scale[j] : 1)), name: own.meshName};
				}
			}
			extras[MARKER] = marker;
			restore.push(() => { object.userData = {}; });
			object.userData = extras;
			if (object.sprite) {
				const sprite = object.sprite;
				restore.push(() => { sprite.no_export = false; });
				sprite.no_export = true;
			}
		}
		const text = await Codecs.gltf.compile({encoding: 'ascii', scale: PX, embed_textures: false, armature: false,
			animations: true});
		const rotationKeys = {};
		for (const animation of Animator.animations) {
			for (const [uuid, animator] of Object.entries(animation.animators)) {
				// Slerp animators only (imported ones); Euler ones keep the samples that make glTF follow their preview.
				if (animator.quaternion_interpolation && animator.rotation && animator.rotation.length) {
					rotationKeys[`${animation.name}|${uuid}`] = animator.rotation.map(k => k.time);
				}
			}
		}
		return {gltf: JSON.parse(text), meshes, problems, channels: FORCE.reencode ? [] : unchangedChannels(),
			clips: Animator.animations.map(a => a.name), rotationKeys};
	} finally {
		restore.forEach(f => f());
	}
}

function exportDialog() {
	const [errors, warnings] = checkProject();
	if (errors.length) {
		showReport('MineAssault: fix before export', errors, warnings, '<p>Nothing was written.</p>');
		return;
	}
	new Dialog({
		id: 'ma_export',
		title: 'Export to MineAssault pack',
		width: 600,
		form: {
			pack_root: {label: 'Pack folder', type: 'folder', value: Project.ma_pack_root,
				description: 'The folder holding pack.mcmeta and assets/'},
			namespace: {label: 'Namespace', type: 'text', value: Project.ma_namespace || 'mypack'},
			model_path: {label: 'Model path', type: 'text', value: Project.ma_model_path
				|| (Project.name || 'untitled').toLowerCase().replace(/[^a-z0-9_.-]+/g, '_') + '.glb',
				description: 'Under assets/<namespace>/models/; .glb (or .gltf)'},
			info: {type: 'info', text: '1 model unit = 16 px. Forward -Z (north), up +Y, right +X.'},
		},
		onConfirm(result) {
			const packRoot = slashes(result.pack_root || '');
			const ns = (result.namespace || '').trim();
			const modelPath = cleanModelPath(result.model_path || '');
			const problems = [];
			if (!packRoot) problems.push('choose the pack folder');
			if (!NAMESPACE.test(ns)) problems.push('namespace: lowercase a-z 0-9 _ - . only');
			if (!modelPath || !RESOURCE_PATH.test(modelPath)) problems.push('model path: lowercase a-z 0-9 _ - . / only');
			if (problems.length) {
				Blockbench.showMessageBox({title: 'Export', message: problems.join('\n')});
				return false;
			}
			Project.ma_pack_root = packRoot;
			Project.ma_namespace = ns;
			Project.ma_model_path = modelPath;
			Project.saved = false;
			writePack(packRoot, ns, modelPath, warnings).catch(err => {
				console.error(err);
				Blockbench.showMessageBox({title: 'Export failed', message: String(err && err.message || err)});
			});
		},
	}).show();
}

async function writePack(packRoot, ns, modelPath, warnings) {
	const fs = fsModule('fs', {scope: packRoot, message: 'Write the model and textures into the pack folder'});
	if (!fs) throw new Error('No permission to write into the pack folder');
	if (!fs.existsSync(packRoot + '/pack.mcmeta')) warnings.push(`${packRoot} has no pack.mcmeta: is it the pack folder?`);
	const textures = {};
	for (const texture of usedTextures()) textures[texture.name] = textureInfo(texture, packRoot, fs);
	const source = sourceOf(fs);
	const {gltf, meshes, problems, channels, clips, rotationKeys} = await compileTagged(source);
	if (problems.length) throw new Error(problems.join('\n'));
	const out = finishGltf(gltf, {packRoot, namespace: ns, modelPath, textures, meshes, channels: source ? channels : [], clips,
		rotationKeys, source});
	if (out.problems.length) throw new Error(out.problems.join('\n'));
	const mkdir = path => fs.mkdirSync(path.slice(0, path.lastIndexOf('/')), {recursive: true});
	mkdir(out.paths.model);
	for (const w of out.writes) {
		mkdir(w.path);
		fs.writeFileSync(w.path, w.data);
	}
	if (out.paths.binary) {
		fs.writeFileSync(out.paths.model, encodeGlb(out.gltf, out.bin));
	} else {
		fs.writeFileSync(out.paths.bin, out.bin);
		fs.writeFileSync(out.paths.model, JSON.stringify(out.gltf));
	}
	rebind(out.gltf, out.bin, out.paths.model);
	const rows = Object.keys(out.locations).map(name => {
		const written = out.writes.some(w => w.path.endsWith('/' + pngName(name)));
		return `<li>${escapeHtml(name)} -> ${escapeHtml(out.locations[name])} (${written ? 'written' : 'in place'})</li>`;
	}).join('');
	const tools = findTools(packRoot);
	const report = check => showReport('MineAssault: exported', [], warnings,
		`<p>Wrote ${escapeHtml(out.paths.model)}</p>${rows ? `<p>Textures:</p><ul>${rows}</ul>` : ''}`
		+ `<p>Definition: <code>"model": "${escapeHtml(out.paths.modelLocation)}"</code>. In game: /reload.</p>`
		+ `<h3>ma.py check</h3><pre>${check}</pre>`);
	if (!tools) return report('tools/ma.py not found (plugin setting "MineAssault tools folder"): run <code>python3 tools/ma.py check &lt;file&gt;</code>');
	runCheck(tools, out.paths.model, false, result => report(escapeHtml(result.text)));
}

/** The imported file: cached at import, else re-read while its bytes are unchanged. */
function sourceOf(fs) {
	const cached = SOURCES.get(Project.uuid);
	if (cached) return cached;
	const info = Project.ma_source;
	if (!info || !info.path || !fs.existsSync(info.path)) return null;
	const bytes = fs.readFileSync(info.path);
	if (bytes.length !== info.size || hashBytes(bytes) !== info.hash) return null;
	return loadSource(fs, info.path, bytes);
}

function hashBytes(bytes) {
	let h = 2166136261;
	for (let i = 0; i < bytes.length; i++) h = Math.imul(h ^ bytes[i], 16777619);
	return (h >>> 0).toString(16);
}

function loadSource(fs, path, bytes) {
	const {gltf, bin} = parseModel(bytes);
	const root = path.match(PACK_MODEL);
	const dir = path.slice(0, path.lastIndexOf('/'));
	const buffers = (gltf.buffers || []).map((b, i) => {
		if (i === 0 && bin && b.uri === undefined) return bin;
		if (b.uri && b.uri.startsWith('data:')) return decodeDataUri(b.uri);
		const location = b.extras && b.extras.resourceLocation;
		if (location && root) {
			const cut = location.indexOf(':');
			return fs.readFileSync(`${root[1]}/assets/${location.slice(0, cut)}/${location.slice(cut + 1)}`);
		}
		if (b.uri) return fs.readFileSync(`${dir}/${decodeURIComponent(b.uri)}`);
		throw new Error('a buffer has neither resourceLocation nor uri');
	});
	return {gltf, buffers, path};
}

/** After an export: the written file is the new source; node markers follow its order. */
function rebind(gltf, bin, path) {
	const fs = fsModule('fs', {scope: path.slice(0, path.lastIndexOf('/')), message: 'Read back the exported model'});
	const bytes = fs.readFileSync(path);
	const source = loadSource(fs, path, bytes);
	SOURCES.set(Project.uuid, source);
	Project.ma_source = {path, size: bytes.length, hash: hashBytes(bytes)};
	const byName = new Map();
	source.gltf.nodes.forEach((n, i) => {
		if (!byName.has(n.name)) byName.set(n.name, i);
	});
	for (const node of [...Group.all, ...Outliner.elements]) {
		const marker = node[NODE_PROP];
		if (!marker || marker.own) continue;
		if (byName.has(node.name)) marker.index = byName.get(node.name);
	}
	Project.ma_clips = {};
	for (const animation of Animator.animations) {
		const record = Project.ma_clips[animation.uuid] = {name: animation.name, channels: {}};
		for (const [uuid, animator] of Object.entries(animation.animators)) {
			for (const channel of Object.keys(CHANNEL_PATHS)) record.channels[`${uuid}|${channel}`] = channelKey(animator, channel);
		}
	}
	for (const node of Outliner.elements) {
		if (!(node instanceof Mesh)) continue;
		const marker = node[NODE_PROP] || (node[NODE_PROP] = {index: -1});
		const host = marker.own && node.parent instanceof Group ? node.parent.name : node.name;
		const index = byName.get(host);
		const gnode = index !== undefined ? source.gltf.nodes[index] : null;
		if (!gnode || gnode.mesh === undefined) {
			delete marker.key;
			continue;
		}
		const mesh = source.gltf.meshes[gnode.mesh];
		const textureOfMaterial = m => {
			const t = m !== undefined && source.gltf.materials[m].pbrMetallicRoughness && source.gltf.materials[m].pbrMetallicRoughness.baseColorTexture;
			if (!t) return null;
			const image = source.gltf.images[source.gltf.textures[t.index].source];
			const texture = Texture.all.find(x => x.path && image.extras && resourceLocationOf(Project.ma_pack_root, x.path) === image.extras.resourceLocation);
			return texture ? texture.name : null;
		};
		marker.mesh = gnode.mesh;
		marker.verbatim = mesh.primitives.map(p => ({texture: textureOfMaterial(p.material),
			material: p.material !== undefined ? rememberMaterial(source.gltf, p.material) : null}));
		marker.key = elementKey(node);
	}
}

function rememberMaterial(gltf, index) {
	const m = gltf.materials[index];
	const key = 'x' + hashBytes(Buffer.from(JSON.stringify(m)));
	Project.ma_materials = Project.ma_materials || {};
	Project.ma_materials[key] = {name: m.name, alphaMode: m.alphaMode || 'OPAQUE',
		alphaCutoff: m.alphaCutoff === undefined ? 0.5 : m.alphaCutoff, doubleSided: !!m.doubleSided, source: materialSource(gltf, m)};
	return key;
}

/** python3 tools/ma.py check <file> [--game] in the background; Flatpak => flatpak-spawn --host. done({ok, text}). */
function runCheck(tools, file, game, done) {
	const cp = fsModule('child_process', {scope: tools, message: 'Run tools/ma.py check on the exported model'});
	if (!cp) return done({ok: false, text: 'no permission to run python3'});
	const fs = fsModule('fs', {scope: '/.flatpak-info', message: 'Detect the Flatpak sandbox'});
	const args = [`${tools}/ma.py`, 'check', file].concat(game ? ['--game'] : []);
	const host = fs.existsSync('/.flatpak-info');
	const child = host ? cp.spawn('flatpak-spawn', ['--host', 'python3', ...args]) : cp.spawn('python3', args);
	let text = '';
	child.stdout.on('data', d => text += d);
	child.stderr.on('data', d => text += d);
	const fail = message => done({ok: false, text: `${message}\n`
		+ (host ? 'Flatpak Blockbench cannot start host programs until allowed (once, in a terminal):\n'
			+ '  flatpak override --user --talk-name=org.freedesktop.Flatpak net.blockbench.Blockbench\n' : '')
		+ `Or run it yourself: python3 ${args.join(' ')}`});
	child.on('error', e => fail(e.message));
	child.on('close', status => {
		if (host && status !== 0 && /org\.freedesktop\.Flatpak|Portal|not allowed/i.test(text)) fail(text);
		else done({ok: status === 0, text});
	});
}

function checkFileAction(game) {
	if (!Project || !Project.ma_pack_root) {
		Blockbench.showMessageBox({title: 'MineAssault', message: 'Import or export a pack model first.'});
		return;
	}
	const paths = packPaths(Project.ma_pack_root, Project.ma_namespace, Project.ma_model_path);
	const tools = findTools(Project.ma_pack_root);
	if (!tools) {
		Blockbench.showMessageBox({title: 'MineAssault', message: 'tools/ma.py not found: set "MineAssault tools folder" in the settings.'});
		return;
	}
	Blockbench.showQuickMessage(`ma.py check${game ? ' --game (~15 s)' : ''} running...`, 2500);
	runCheck(tools, paths.model, game, result => new Dialog({id: 'ma_check',
		title: `ma.py check${game ? ' --game' : ''}: ${result.ok ? 'clean' : 'problems'}`, width: 820,
		lines: [`<pre style="white-space: pre-wrap">${escapeHtml(result.text)}</pre>`], singleButton: true}).show());
}

// ---------------------------------------------------------------- role panel

function roleForm() {
	const options = {none: 'None (drawn part)'};
	for (const key of ROLE_KEYS) options[key] = key;
	const form = {role: {label: 'Role', type: 'select', options, value: 'none'}};
	form.info_none = {type: 'info', condition: r => r.role === 'none', text: 'Drawn geometry or a plain node.'};
	for (const key of ROLE_KEYS) {
		form['info_' + key] = {type: 'info', condition: r => r.role === key,
			text: `${ROLE_HINTS[key]}. ${MESH_ROLES.includes(key) ? (key === 'sight_lens' ? 'A mesh.' : 'A group or mesh.') : 'A locator (-Z forward, +Y up).'}`};
	}
	form.interface = {label: 'Interface', type: 'text', condition: r => REPEATABLE.includes(r.role),
		description: 'Slot key (mount_socket), rail name (rail_*), sight channel id (sight_*), beam id (laser / flashlight)'};
	return form;
}

/** Selecting a group also marks its children selected: groups win. */
function selectedNodes() {
	if (Group.multi_selected.length) return Group.multi_selected.slice();
	return Outliner.selected.filter(n => NODE_CLASSES.some(c => n instanceof c));
}

function writeSettings(nodes, result) {
	const value = {role: result.role || 'none'};
	if (REPEATABLE.includes(value.role) && result.interface) value.interface = result.interface;
	const groups = nodes.filter(n => n instanceof Group);
	const elements = nodes.filter(n => !(n instanceof Group));
	Undo.initEdit({groups, elements});
	nodes.forEach(n => { n[PROP] = Object.assign({}, value); });
	Undo.finishEdit('Change MineAssault role');
}

function buildPanel() {
	const form = new InputForm(roleForm());
	panel = new Panel('mineassault_role', {
		name: 'MineAssault',
		icon: 'gps_fixed',
		condition: {modes: ['edit']},
		display_condition: () => selectedNodes().length > 0,
		default_position: {slot: 'right_bar', float_position: [0, 0], float_size: [300, 400], height: 300,
			sidebar_index: 7},
		form,
	});
	form.update(form.getResult());
	form.on('input', ({result}) => {
		const nodes = selectedNodes();
		if (nodes.length) writeSettings(nodes, result);
	});
	selectionListener = () => {
		const node = selectedNodes()[0];
		if (!node) return;
		form.setValues(settingsOf(node[PROP]));
	};
	Blockbench.on('update_selection', selectionListener);
}

// ---------------------------------------------------------------- frames, player reference

function insertionGroup() {
	const node = selectedNodes()[0];
	if (!node) return null;
	return node instanceof Group ? node : node.parent instanceof Group ? node.parent : null;
}

function addFrameDialog() {
	const options = {};
	for (const key of ROLE_KEYS) if (!MESH_ROLES.includes(key)) options[key] = `${key}: ${ROLE_HINTS[key]}`;
	new Dialog({
		id: 'ma_add_frame',
		title: 'Add role frame',
		form: {
			role: {label: 'Role', type: 'select', options},
			interface: {label: 'Interface', type: 'text', condition: r => REPEATABLE.includes(r.role)},
			info: {type: 'info', text: 'Locator at the pivot of the selected group. -Z = forward, +Y = up: rotate it to match.'},
		},
		onConfirm(result) {
			const parent = insertionGroup();
			const origin = parent ? parent.origin.slice() : [0, 0, 0];
			Undo.initEdit({elements: [], outliner: true});
			const name = [result.role, REPEATABLE.includes(result.role) ? result.interface : ''].filter(Boolean).join('_');
			const locator = new Locator({name, position: origin});
			locator[PROP] = {role: result.role};
			if (REPEATABLE.includes(result.role)) locator[PROP].interface = result.interface;
			locator.addTo(parent || undefined).init();
			locator.select();
			Undo.finishEdit('Add MineAssault frame', {elements: [locator], outliner: true});
		},
	}).show();
}

/** Model-space px pose of a node: [position, quaternion (THREE)]. */
function poseOf(node) {
	const object = node.scene_object || node.mesh;
	const v = object.getWorldPosition(new THREE.Vector3());
	Project.model_3d.worldToLocal(v);
	const q = object.getWorldQuaternion(new THREE.Quaternion());
	const root = Project.model_3d.getWorldQuaternion(new THREE.Quaternion());
	q.premultiply(root.invert());
	return [[v.x, v.y, v.z], q];
}

function addPlayerReference() {
	const paths = Project.ma_pack_root ? packPaths(Project.ma_pack_root, Project.ma_namespace, Project.ma_model_path) : null;
	const users = paths ? definitionsUsing(Project.ma_pack_root, paths.modelLocation) : [];
	const mpu = users.length ? metresPerUnit(users[0][2]) : MODEL_METRES_PER_UNIT;
	const k = PX / mpu;
	Undo.initEdit({elements: [], outliner: true});
	const group = new Group({name: 'player_reference', origin: [0, 0, 0], export: false}).init();
	const cubes = [];
	// Eye level with the model origin, half a metre to the right.
	const feet = [0.5 * k, -EYE * k, 0];
	for (const [name, lo, hi] of PLAYER) {
		cubes.push(new Cube({name, export: false, color: name === 'hitbox' ? 6 : 1,
			from: lo.map((v, j) => feet[j] + v * k), to: hi.map((v, j) => feet[j] + v * k), origin: feet.slice()}).addTo(group).init());
	}
	for (const node of allNodes()) {
		const role = roleOf(node);
		if (role !== 'grip_right' && role !== 'grip_left') continue;
		const [p, q] = poseOf(node);
		const euler = new THREE.Euler().setFromQuaternion(q, Format.euler_order);
		cubes.push(new Cube({name: `fist_${role.slice(5)}`, export: false, color: 3,
			from: FIST[0].map((v, j) => p[j] + v * k), to: FIST[1].map((v, j) => p[j] + v * k), origin: p,
			rotation: [euler.x, euler.y, euler.z].map(Math.radToDeg)}).addTo(group).init());
	}
	for (const cube of cubes) for (const face of Object.values(cube.faces)) face.texture = false;
	Canvas.updateView({elements: cubes, element_aspects: {geometry: true, faces: true, uv: true}});
	Undo.finishEdit('Add player reference', {elements: cubes, outliner: true});
	Blockbench.showQuickMessage(`Player reference at ${(mpu * 1000).toFixed(2)} mm per model unit${users.length ? ` (${users[0][1]})` : ' (default)'}`, 3000);
}

// ---------------------------------------------------------------- import

const PACK_MODEL = /^(.*)\/assets\/([^/]+)\/models\/(.+\.(?:glb|gltf))$/i;

function importDialog() {
	Blockbench.import({resource_id: 'mineassault_model', extensions: ['glb', 'gltf'], type: 'MineAssault pack model',
		readtype: 'none'}, files => {
		importPackModel(slashes(files[0].path)).catch(err => {
			console.error(err);
			Blockbench.showMessageBox({title: 'Import failed', message: String(err && err.message || err)});
		});
	});
}

function waitForTexture(texture) {
	return new Promise(resolve => {
		const started = Date.now();
		const poll = () => {
			if (texture.width > 0 || texture.error || Date.now() - started > 10000) resolve();
			else setTimeout(poll, 20);
		};
		poll();
	});
}

async function importPackModel(path) {
	const match = path.match(PACK_MODEL);
	if (!match) throw new Error('Pick a .glb / .gltf inside <pack>/assets/<namespace>/models/');
	const [, packRoot, ns, modelPath] = match;
	const fs = fsModule('fs', {scope: packRoot, message: 'Read the model and its textures from the pack folder'});
	if (!fs) throw new Error('No permission to read the pack folder');
	const bytes = fs.readFileSync(path);
	const source = loadSource(fs, path, bytes);
	const gltf = source.gltf;
	const dir = path.slice(0, path.lastIndexOf('/'));
	const fileOf = (location, uri) => {
		if (location) {
			const cut = location.indexOf(':');
			const own = `${packRoot}/assets/${location.slice(0, cut)}/${location.slice(cut + 1)}`;
			if (fs.existsSync(own) || !uri) return own;
		}
		return uri ? `${dir}/${decodeURIComponent(uri)}` : null;
	};
	// Mesh elements build a plain THREE.Mesh: default 'XYZ', not Format.euler_order.
	const plan = planImport(gltf, source.buffers, {frame: Formats.free.euler_order, mesh: 'XYZ'});

	newProject(Formats.free);
	Project.name = modelPath.split('/').pop().replace(/\.(glb|gltf)$/i, '');
	Project.ma_pack_root = packRoot;
	Project.ma_namespace = ns;
	Project.ma_model_path = modelPath;
	Project.ma_source = {path, size: bytes.length, hash: hashBytes(bytes)};
	SOURCES.set(Project.uuid, source);

	// Blockbench holds one texture per file: the glTF material rides on each face, the image on the face texture.
	const byFile = new Map();
	const textures = new Map();
	const names = new Set();
	Project.ma_materials = {};
	for (const m of plan.materials) {
		Project.ma_materials[m.key] = m.kept;
		const file = fileOf(m.location, m.uri);
		if (!file) continue;
		if (!byFile.has(file)) {
			const texture = new Texture().fromPath(file);
			let name = texture.name;
			for (let k = 2; names.has(name); k++) name = texture.name.replace(/(\.png)?$/i, `_${k}$1`);
			names.add(name);
			texture.name = name;
			texture.render_sides = 'front';
			texture.add(false);
			byFile.set(file, texture);
		}
		const texture = byFile.get(file);
		if (m.kept.doubleSided) texture.render_sides = 'double';
		textures.set(m.index, texture);
	}
	await Promise.all([...textures.values()].map(waitForTexture));
	for (const texture of byFile.values()) {
		if (texture.error) plan.warnings.push(`texture ${texture.name}: ${texture.path} did not load`);
		texture.uv_width = texture.width;
		texture.uv_height = texture.height;
	}

	const built = [];
	for (const entry of plan.entries) {
		const parent = entry.parent >= 0 ? built[entry.parent] : undefined;
		const base = {name: entry.name, origin: entry.origin, rotation: entry.rotation};
		let node;
		if (entry.kind === 'group') {
			node = new Group(base);
		} else if (entry.kind === 'locator') {
			node = new Locator({name: entry.name, position: entry.origin, rotation: entry.rotation});
		} else {
			const vertices = {};
			entry.mesh.points.forEach((p, i) => { vertices[`v${i}`] = p; });
			const faces = {};
			entry.mesh.faces.forEach((f, i) => {
				const material = plan.materials.find(m => m.index === f.material);
				const texture = material ? textures.get(material.index) : null;
				const face = {vertices: f.vertices.map(v => `v${v}`), texture: texture ? texture.uuid : false};
				if (material) face[FACE_MATERIAL] = material.key;
				if (f.normals) {
					face[FACE_NORMALS] = {flat: flatNormal(f.vertices.map(v => entry.mesh.points[v])), corners: {}};
					f.vertices.forEach((v, k) => { face[FACE_NORMALS].corners[`v${v}`] = f.normals[k]; });
				}
				if (f.uv && texture) {
					face.uv = {};
					f.vertices.forEach((v, k) => { face.uv[`v${v}`] = [f.uv[k][0] * texture.uv_width, f.uv[k][1] * texture.uv_height]; });
				}
				faces[`f${i}`] = face;
			});
			node = new Mesh(Object.assign(base, {vertices, faces}));
		}
		node[PROP] = entry.props;
		const marker = Object.assign({}, entry.marker);
		if (entry.mesh) {
			Object.assign(marker, {mesh: entry.mesh.mesh, skinned: entry.mesh.primitives.some(p => p.skinned),
				meshName: gltf.meshes[entry.mesh.mesh].name,
				verbatim: entry.mesh.primitives.map(p => {
					const material = plan.materials.find(m => m.index === p.material);
					const texture = material ? textures.get(material.index) : null;
					return {texture: texture ? texture.name : null, material: material ? material.key : null};
				})});
		}
		node[NODE_PROP] = marker;
		if (entry.extras) node[EXTRAS_PROP] = JSON.parse(JSON.stringify(entry.extras));
		node.addTo(parent).init();
		built.push(node);
	}
	// Keys after init: elementKey reads the Blockbench faces as built.
	built.forEach(node => {
		if (node instanceof Mesh) node[NODE_PROP].key = elementKey(node);
	});

	Project.ma_clips = {};
	for (const clip of plan.clips) {
		const animation = new Animation({name: clip.name, length: clip.length, loop: 'once'}).add(false);
		const record = Project.ma_clips[animation.uuid] = {name: clip.name, channels: {}};
		for (const channel of clip.channels) {
			const animator = animation.getBoneAnimator(built[channel.entry]);
			// Slerp between keys like GemRender; Blockbench's >180 deg resampling then stays on that path.
			animator.quaternion_interpolation = true;
			for (const key of channel.keys) {
				animator.addKeyframe({channel: channel.channel, time: key.time, interpolation: channel.interpolation,
					data_points: [{x: molang(key.value[0]), y: molang(key.value[1]), z: molang(key.value[2])}]});
			}
			record.channels[`${built[channel.entry].uuid}|${channel.channel}`] = channelKey(animator, channel.channel);
		}
	}
	Canvas.updateAll();
	BarItems.focus_on_selection.trigger();
	const counts = ['group', 'mesh', 'locator'].map(k => `${plan.entries.filter(e => e.kind === k).length} ${k}s`).join(', ');
	if ((gltf.skins || []).length) plan.warnings.push('skins kept verbatim: skinned meshes cannot be edited here (Blender)');
	showReport('MineAssault: imported', [], plan.warnings,
		`<p>${escapeHtml(path)}</p><p>${counts}, ${byFile.size} textures, ${plan.clips.length} animations.</p>`
		+ '<p>Export to pack writes back to the same file; textures stay where they are; untouched meshes are copied as they were.</p>');
	return plan;
}

// ---------------------------------------------------------------- registration

Plugin.register('mineassault', {
	title: 'MineAssault',
	author: 'mineassault',
	description: 'Author MineAssault gun, attachment and magazine models: roles, animations, checks, pack export with textures.',
	icon: 'gps_fixed',
	version: '1.0.0',
	min_version: '5.1.0',
	variant: 'desktop',
	onload() {
		for (const cls of NODE_CLASSES) {
			properties.push(new Property(cls, 'object', PROP, {exposed: false}));
			properties.push(new Property(cls, 'object', EXTRAS_PROP, {exposed: false}));
			properties.push(new Property(cls, 'object', NODE_PROP, {exposed: false}));
		}
		properties.push(new Property(MeshFace, 'string', FACE_MATERIAL, {exposed: false}));
		properties.push(new Property(MeshFace, 'object', FACE_NORMALS, {exposed: false}));
		for (const key of ['ma_materials', 'ma_source', 'ma_clips']) properties.push(new Property(ModelProject, 'object', key, {exposed: false}));
		for (const key of ['ma_pack_root', 'ma_namespace', 'ma_model_path']) properties.push(new Property(ModelProject, 'string', key, {exposed: false}));
		new Setting('mineassault_tools', {name: 'MineAssault tools folder', category: 'export', type: 'text',
			value: '', description: 'Folder holding ma.py; empty = found above the pack'});
		const validate = new Action('ma_validate', {
			name: 'Validate model', icon: 'fact_check', category: 'file', condition: () => !!Project,
			click() {
				const [errors, warnings, users] = checkProject();
				showReport('MineAssault check', errors, warnings,
					users.length ? `<p>Used by ${users.map(([k, id]) => `${k.slice(0, -1)} ${escapeHtml(id)}`).join(', ')}.</p>` : '');
			},
		});
		const importAction = new Action('ma_import', {name: 'Import pack model...', icon: 'file_open', category: 'file', click: importDialog});
		const exportAction = new Action('ma_export', {name: 'Export to pack...', icon: 'icon-gltf', category: 'file',
			condition: () => !!Project, click: exportDialog});
		const check = new Action('ma_check_file', {name: 'Check exported file (ma.py check)', icon: 'rule', category: 'file',
			condition: () => !!Project, click: () => checkFileAction(false)});
		const game = new Action('ma_check_game', {name: 'Game check (real loader, ~15 s)', icon: 'sports_esports', category: 'file',
			condition: () => !!Project, click: () => checkFileAction(true)});
		const frame = new Action('ma_add_frame', {name: 'Add role frame...', icon: 'my_location', category: 'edit',
			condition: () => !!Project, click: addFrameDialog});
		const player = new Action('ma_add_player', {name: 'Add player reference', icon: 'accessibility', category: 'edit',
			condition: () => !!Project, click: addPlayerReference});
		actions = [importAction, validate, exportAction, check, game, frame, player];
		menu = new BarMenu('mineassault', [importAction, exportAction, validate, check, game, '_', frame, player], {name: 'MineAssault'});
		MenuBar.update();
		buildPanel();
		// Scripting / batch entry points (console, remote debugging).
		window.MineAssaultTools = Object.assign({importPackModel, writePack, checkProject, runCheck, compileTagged, usedTextures, textureInfo,
			sourceOf, fs: scope => fsModule('fs', {scope}), force: FORCE}, api);
	},
	onunload() {
		Blockbench.removeListener('update_selection', selectionListener);
		if (panel) panel.delete();
		if (menu) {
			menu.delete();
			MenuBar.update();
		}
		if (settings.mineassault_tools) settings.mineassault_tools.delete();
		actions.forEach(a => a.delete());
		properties.forEach(p => p.delete());
		actions = [];
		properties = [];
		delete window.MineAssaultTools;
	},
});
})();
