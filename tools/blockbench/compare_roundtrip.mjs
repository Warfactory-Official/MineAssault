// node tools/blockbench/compare_roundtrip.mjs <original packs dir> <exported packs dir> [model path filter]  (env REENCODED=1)
// Every model under <exported>/*/assets/*/models/ vs its original: node order, names, extras, local rest TRS, mesh data,
// materials, images, skins, root extras; every clip sampled at its keys and midpoints (local TRS per node).
// Prints one line per model with problems, then a summary; exit 1 on any problem.
import fs from 'node:fs';
import path from 'node:path';
import {createRequire} from 'node:module';

const ma = createRequire(import.meta.url)('./mineassault.js');
const [originalDir, exportedDir, filter] = process.argv.slice(2);
const TOLERANCE = 1e-4;
// REENCODED=1: exports forced through Blockbench's own meshes: surface area per primitive instead of bytes.
const REENCODED = process.env.REENCODED === '1';

function models(dir) {
	const out = [];
	const walk = d => {
		for (const name of fs.readdirSync(d)) {
			const p = path.join(d, name);
			if (fs.statSync(p).isDirectory()) walk(p);
			else if (/\.(glb|gltf)$/.test(name) && p.includes('/models/')) out.push(p);
		}
	};
	for (const pack of fs.readdirSync(dir)) {
		const assets = path.join(dir, pack, 'assets');
		if (fs.existsSync(assets)) walk(assets);
	}
	return out;
}

function load(file) {
	const {gltf, bin} = ma.parseModel(fs.readFileSync(file));
	const buffers = (gltf.buffers || []).map((b, i) => {
		if (i === 0 && bin && b.uri === undefined) return bin;
		if (b.uri && b.uri.startsWith('data:')) return Buffer.from(b.uri.slice(b.uri.indexOf(',') + 1), 'base64');
		return fs.readFileSync(path.join(path.dirname(file), decodeURIComponent(b.uri)));
	});
	return {gltf, buffers};
}

const trs = node => node.matrix ? ma.decompose(node.matrix)
	: {t: node.translation || [0, 0, 0], q: node.rotation || [0, 0, 0, 1], s: node.scale || [1, 1, 1]};

/** Largest component difference, q ~ -q. */
function qdiff(a, b) {
	return Math.min(Math.max(...a.map((v, j) => Math.abs(v - b[j]))), Math.max(...a.map((v, j) => Math.abs(v + b[j]))));
}

const vdiff = (a, b) => Math.max(...a.map((v, j) => Math.abs(v - b[j])));

/** clip -> {node index -> {path -> sampler fn(t)}}; GemRender: LINEAR lerp / slerp (shortest), STEP hold. */
function sampler(model, clip) {
	const out = new Map();
	for (const c of clip.channels) {
		const s = clip.samplers[c.sampler];
		const times = ma.readAccessor(model.gltf, model.buffers, s.input).map(r => r[0]);
		const values = ma.readAccessor(model.gltf, model.buffers, s.output);
		const rotation = c.target.path === 'rotation';
		const f = t => {
			if (t <= times[0]) return values[0];
			if (t >= times[times.length - 1]) return values[values.length - 1];
			let k = 0;
			while (times[k + 1] < t) k++;
			const a = values[k];
			const b = values[k + 1];
			if (s.interpolation === 'STEP') return a;
			const u = (t - times[k]) / (times[k + 1] - times[k]);
			if (!rotation) return a.map((v, j) => v + (b[j] - v) * u);
			let d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
			const bb = d < 0 ? b.map(v => -v) : b;
			d = Math.abs(d);
			if (d > 0.9995) {
				const r = a.map((v, j) => v + (bb[j] - v) * u);
				const n = Math.hypot(...r);
				return r.map(v => v / n);
			}
			const th = Math.acos(d);
			const s0 = Math.sin((1 - u) * th) / Math.sin(th);
			const s1 = Math.sin(u * th) / Math.sin(th);
			return a.map((v, j) => v * s0 + bb[j] * s1);
		};
		if (!out.has(c.target.node)) out.set(c.target.node, {});
		out.get(c.target.node)[c.target.path] = {f, times};
	}
	return out;
}

/** Total triangle area of a primitive (re-encoded meshes reorder and weld vertices). */
function triangles(model, p) {
	const pos = ma.readAccessor(model.gltf, model.buffers, p.attributes.POSITION);
	const idx = p.indices !== undefined ? ma.readAccessor(model.gltf, model.buffers, p.indices).map(r => r[0]) : pos.map((_, i) => i);
	let area = 0;
	for (let k = 0; k + 2 < idx.length; k += 3) {
		const [a, b, c] = [pos[idx[k]], pos[idx[k + 1]], pos[idx[k + 2]]];
		const u = b.map((v, j) => v - a[j]);
		const w = c.map((v, j) => v - a[j]);
		area += Math.hypot(u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0]) / 2;
	}
	return area;
}

function accessorKey(model, index) {
	return index === undefined ? null : ma.accessorBytes(model.gltf, model.buffers, index).toString('base64');
}

function compare(a, b) {
	const problems = [];
	const na = a.gltf.nodes;
	const nb = b.gltf.nodes;
	if (na.length !== nb.length) problems.push(`nodes ${na.length} -> ${nb.length}`);
	let worstRest = 0;
	for (let i = 0; i < Math.min(na.length, nb.length); i++) {
		const x = na[i];
		const y = nb[i];
		if ((x.name || '') !== (y.name || '')) {
			problems.push(`node ${i}: name ${x.name} -> ${y.name}`);
			continue;
		}
		if (JSON.stringify(x.extras || {}) !== JSON.stringify(y.extras || {})) problems.push(`node ${x.name}: extras differ`);
		if (JSON.stringify(x.children || []) !== JSON.stringify(y.children || [])) problems.push(`node ${x.name}: children ${JSON.stringify(x.children)} -> ${JSON.stringify(y.children)}`);
		if (('matrix' in x) !== ('matrix' in y)) problems.push(`node ${x.name}: matrix form differs`);
		const p = trs(x);
		const q = trs(y);
		worstRest = Math.max(worstRest, vdiff(p.t, q.t), qdiff(p.q, q.q), vdiff(p.s, q.s));
		if ((x.mesh === undefined) !== (y.mesh === undefined)) problems.push(`node ${x.name}: mesh presence differs`);
		else if (x.mesh !== undefined) {
			const ma_ = a.gltf.meshes[x.mesh];
			const mb = b.gltf.meshes[y.mesh];
			if (ma_.primitives.length !== mb.primitives.length) problems.push(`node ${x.name}: primitives ${ma_.primitives.length} -> ${mb.primitives.length}`);
			else ma_.primitives.forEach((pa, k) => {
				const pb = mb.primitives[k];
				const keys = Object.keys(pa.attributes).sort();
				if (keys.join() !== Object.keys(pb.attributes).sort().join()) problems.push(`node ${x.name}: attributes differ`);
				if (REENCODED) {
					const area = (m, p) => triangles(m, p).toFixed(4);
					if (area(a, pa) !== area(b, pb)) problems.push(`node ${x.name}: surface ${area(a, pa)} -> ${area(b, pb)}`);
				} else {
					for (const key of keys) {
						if (accessorKey(a, pa.attributes[key]) !== accessorKey(b, pb.attributes[key])) problems.push(`node ${x.name}: ${key} data differs`);
					}
					if (accessorKey(a, pa.indices) !== accessorKey(b, pb.indices)) problems.push(`node ${x.name}: indices differ`);
				}
				const material = (g, m) => {
					if (m === undefined) return null;
					const c = JSON.parse(JSON.stringify(g.materials[m]));
					const base = c.pbrMetallicRoughness && c.pbrMetallicRoughness.baseColorTexture;
					if (base) {
						const tex = g.textures[base.index];
						base.index = (g.images[tex.source].extras || {}).resourceLocation;
						base.sampler = tex.sampler !== undefined ? g.samplers[tex.sampler] : null;
					}
					for (const k of ['normalTexture', 'occlusionTexture', 'emissiveTexture']) {
						if (c[k]) c[k].index = (g.images[g.textures[c[k].index].source].extras || {}).resourceLocation;
					}
					return JSON.stringify(c, Object.keys(c).sort());
				};
				const ka = material(a.gltf, pa.material);
				const kb = material(b.gltf, pb.material);
				if (ka !== kb) problems.push(`node ${x.name}: material ${ka} -> ${kb}`);
			});
		}
		if ((x.skin === undefined) !== (y.skin === undefined)) problems.push(`node ${x.name}: skin presence differs`);
	}
	if (worstRest > TOLERANCE) problems.push(`rest TRS differs by ${worstRest.toExponential(2)}`);
	// Meshes: per node above (sources hold unused / shared meshes; export writes one per node).
	for (const key of ['materials', 'textures', 'images', 'samplers', 'skins', 'animations']) {
		const x = (a.gltf[key] || []).length;
		const y = (b.gltf[key] || []).length;
		if (x !== y) problems.push(`${key} ${x} -> ${y}`);
	}
	for (const [k, v] of Object.entries({extras: a.gltf.extras, skins: (a.gltf.skins || []).map(s => s.joints)})) {
		const w = k === 'extras' ? b.gltf.extras : (b.gltf.skins || []).map(s => s.joints);
		if (JSON.stringify(v || null) !== JSON.stringify(w || null)) problems.push(`${k} differ`);
	}
	(a.gltf.skins || []).forEach((s, i) => {
		const t = (b.gltf.skins || [])[i];
		if (t && accessorKey(a, s.inverseBindMatrices) !== accessorKey(b, t.inverseBindMatrices)) problems.push(`skin ${i}: inverse bind matrices differ`);
	});
	const ca = new Map((a.gltf.animations || []).map(x => [x.name, x]));
	const cb = new Map((b.gltf.animations || []).map(x => [x.name, x]));
	if ([...ca.keys()].join() !== [...cb.keys()].join()) problems.push(`clips ${[...ca.keys()]} -> ${[...cb.keys()]}`);
	let worstClip = 0;
	for (const [name, clip] of ca) {
		if (!cb.has(name)) continue;
		const sa = sampler(a, clip);
		const sb = sampler(b, cb.get(name));
		const driven = [...sa.keys()].map(n => [n, Object.keys(sa.get(n)).sort().join()]).join(';');
		const drivenB = [...sb.keys()].sort((x, y) => x - y).map(n => [n, Object.keys(sb.get(n)).sort().join()]);
		if ([...sa.keys()].sort((x, y) => x - y).map(n => [n, Object.keys(sa.get(n)).sort().join()]).join(';') !== drivenB.join(';')) {
			problems.push(`clip ${name}: driven channels differ`);
			void driven;
			continue;
		}
		for (const [n, paths] of sa) {
			for (const [p, {f, times}] of Object.entries(paths)) {
				const g = sb.get(n)[p].f;
				const samples = times.flatMap((t, k) => k + 1 < times.length ? [t, (t + times[k + 1]) / 2] : [t]);
				for (const t of samples) {
					const d = p === 'rotation' ? qdiff(f(t), g(t)) : vdiff(f(t), g(t));
					if (d > worstClip) worstClip = d;
					if (d > TOLERANCE) {
						problems.push(`clip ${name}: node ${na[n].name} ${p} at ${t.toFixed(4)} off ${d.toExponential(2)}`);
						break;
					}
				}
			}
		}
	}
	return {problems, worstRest, worstClip};
}

let failed = 0;
let count = 0;
let worstRest = 0;
let worstClip = 0;
for (const file of models(exportedDir)) {
	if (filter && !file.includes(filter)) continue;
	const original = path.join(originalDir, path.relative(exportedDir, file));
	if (!fs.existsSync(original)) continue;
	count++;
	try {
		const r = compare(load(original), load(file));
		worstRest = Math.max(worstRest, r.worstRest);
		worstClip = Math.max(worstClip, r.worstClip);
		if (r.problems.length) {
			failed++;
			console.log(`${path.relative(exportedDir, file)}: ${r.problems.slice(0, 6).join('; ')}${r.problems.length > 6 ? ` (+${r.problems.length - 6})` : ''}`);
		}
	} catch (err) {
		failed++;
		console.log(`${path.relative(exportedDir, file)}: ${err.message}`);
	}
}
console.log(`${count} models, ${failed} with problems; worst rest ${worstRest.toExponential(2)}, worst clip ${worstClip.toExponential(2)}`);
process.exitCode = failed ? 1 : 0;
