const MAGIC = 0x46546c67;
const JSON_CHUNK = 0x4e4f534a;
const BIN_CHUNK = 0x004e4942;
const ALLOWED_REQUIRED = new Set(['KHR_mesh_quantization', 'EXT_meshopt_compression']);

export function chunks(buf) {
  if (buf.readUInt32LE(0) !== MAGIC) throw new Error('not a glb');
  const jl = buf.readUInt32LE(12);
  if (buf.readUInt32LE(16) !== JSON_CHUNK) throw new Error('first chunk is not JSON');
  const json = JSON.parse(buf.toString('utf8', 20, 20 + jl));
  let bin = null;
  if (20 + jl < buf.length) {
    if (buf.readUInt32LE(24 + jl) !== BIN_CHUNK) throw new Error('second chunk is not BIN');
    bin = buf.subarray(28 + jl, 28 + jl + buf.readUInt32LE(20 + jl));
  }
  return { json, bin };
}

export function assemble({ json, bin }) {
  const j = Buffer.from(JSON.stringify(json), 'utf8');
  const jp = Buffer.concat([j, Buffer.alloc((4 - (j.length % 4)) % 4, 0x20)]);
  const parts = [Buffer.alloc(20), jp];
  if (bin) {
    const head = Buffer.alloc(8);
    head.writeUInt32LE(bin.length, 0);
    head.writeUInt32LE(BIN_CHUNK, 4);
    parts.push(head, bin);
  }
  const out = Buffer.concat(parts);
  out.writeUInt32LE(MAGIC, 0);
  out.writeUInt32LE(2, 4);
  out.writeUInt32LE(out.length, 8);
  out.writeUInt32LE(jp.length, 12);
  out.writeUInt32LE(JSON_CHUNK, 16);
  return out;
}

const INDEXED_EXTRAS = ['images', 'scenes', 'animations'];

/** gltfpack -ke drops extras outside nodes / materials / meshes; -tr puts a placeholder data: uri on images without one; alphaMode BLEND dropped when baseColor alpha is 1. */
export function restoreExtras(from, to) {
  if (from.extras) to.extras = from.extras;
  if (from.asset?.extras) to.asset.extras = from.asset.extras;
  for (const key of INDEXED_EXTRAS) {
    (from[key] ?? []).forEach((e, i) => {
      if (e.extras && to[key]?.[i]) to[key][i].extras = e.extras;
    });
  }
  (from.materials ?? []).forEach((m, i) => {
    if (m.alphaMode) to.materials[i].alphaMode = m.alphaMode;
    if (m.alphaCutoff !== undefined) to.materials[i].alphaCutoff = m.alphaCutoff;
  });
  (from.images ?? []).forEach((image, i) => {
    if (image.uri === undefined) delete to.images[i].uri;
    if (image.mimeType) to.images[i].mimeType = image.mimeType;
  });
}

function local(n) {
  if (n.matrix) return n.matrix;
  const [x, y, z, w] = n.rotation ?? [0, 0, 0, 1];
  const [sx, sy, sz] = n.scale ?? [1, 1, 1];
  const [tx, ty, tz] = n.translation ?? [0, 0, 0];
  return [
    (1 - 2 * (y * y + z * z)) * sx, 2 * (x * y + z * w) * sx, 2 * (x * z - y * w) * sx, 0,
    2 * (x * y - z * w) * sy, (1 - 2 * (x * x + z * z)) * sy, 2 * (y * z + x * w) * sy, 0,
    2 * (x * z + y * w) * sz, 2 * (y * z - x * w) * sz, (1 - 2 * (x * x + y * y)) * sz, 0,
    tx, ty, tz, 1,
  ];
}

const close = (a, b) => a.every((v, i) => Math.abs(v - b[i]) <= 1e-5 * Math.max(1, Math.abs(v)));
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

function named(json) {
  const nodes = json.nodes ?? [];
  const parent = new Map();
  nodes.forEach((n, i) => (n.children ?? []).forEach((c) => parent.set(c, i)));
  const out = new Map();
  nodes.forEach((n, i) => {
    if (!n.name) return;
    let p = parent.get(i);
    while (p !== undefined && !nodes[p].name) p = parent.get(p);
    const mesh = n.mesh === undefined ? null : json.meshes[n.mesh];
    out.set(n.name, {
      parent: p === undefined ? null : nodes[p].name,
      hasMesh: mesh !== null && mesh.primitives.length > 0,
      skinned: n.skin !== undefined,
      matrix: local(n),
      extras: n.extras ?? null,
    });
  });
  return out;
}

/** Per animation: longest sampler input; gltfpack collapses constant clips to one key (duration 0). */
export function durations(json) {
  return (json.animations ?? []).map((a) => Math.max(0, ...a.samplers.map((s) => json.accessors[s.input].max?.[0] ?? 0)));
}

/** gltfpack collapses constant clips to one key (duration 0): reason, else null. Coincident / degenerate triangles are dropped on purpose. */
export function lossy(a, b) {
  const da = durations(a);
  const db = durations(b);
  return da.every((d, i) => Math.abs(d - db[i]) < 1e-6) ? null : 'clip duration collapses';
}

export function verify(a, b) {
  const bad = [];
  const required = (b.extensionsRequired ?? []).filter((e) => !ALLOWED_REQUIRED.has(e) && !(a.extensionsRequired ?? []).includes(e));
  if (required.length) bad.push(`new required extensions ${required}`);
  const na = named(a);
  const nb = named(b);
  for (const [name, x] of na) {
    const y = nb.get(name);
    if (!y) bad.push(`node ${name} dropped`);
    else if (x.parent !== y.parent) bad.push(`node ${name} parent ${x.parent} -> ${y.parent}`);
    else if (x.hasMesh !== y.hasMesh || x.skinned !== y.skinned) bad.push(`node ${name} mesh/skin changed`);
    else if (!close(x.matrix, y.matrix)) bad.push(`node ${name} transform changed`);
    else if (!same(x.extras, y.extras)) bad.push(`node ${name} extras changed`);
  }
  for (const name of nb.keys()) if (!na.has(name)) bad.push(`node ${name} added`);
  if ((a.skins ?? []).length !== (b.skins ?? []).length) bad.push('skin count changed');
  const names = (g, k) => (g[k] ?? []).map((e) => e.name ?? null);
  if (!same(names(a, 'animations'), names(b, 'animations'))) bad.push('animation names changed');
  const channels = (g) => (g.animations ?? []).map((x) => x.channels.length);
  if (!same(channels(a), channels(b))) bad.push('animation channel counts changed');
  if (!same(names(a, 'materials'), names(b, 'materials'))) bad.push('material names changed');
  const uris = (g) => (g.images ?? []).map((i) => i.uri ?? null);
  if (!same(uris(a), uris(b))) bad.push('image uris changed');
  if (!same(a.extras ?? null, b.extras ?? null)) bad.push('root extras changed');
  if (!same(a.asset?.extras ?? null, b.asset?.extras ?? null)) bad.push('asset extras changed');
  for (const key of INDEXED_EXTRAS) {
    if (!same((a[key] ?? []).map((e) => e.extras ?? null), (b[key] ?? []).map((e) => e.extras ?? null))) bad.push(`${key} extras changed`);
  }
  const looks = (g) => (g.materials ?? []).map((m) => [m.alphaMode ?? 'OPAQUE', !!m.doubleSided]);
  if (!same(looks(a), looks(b))) bad.push('material alphaMode / doubleSided changed');
  const matExtras = (g) => (g.materials ?? []).map((m) => m.extras ?? null);
  if (!same(matExtras(a), matExtras(b))) bad.push('material extras changed');
  return bad;
}
