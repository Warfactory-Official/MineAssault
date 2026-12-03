#!/usr/bin/env python3
"""Sketchfab creator download -> MineAssault groundwork GLBs. One creator per run.

prepare <creator>: ../skech-models/sketchfab_<creator>/<model>/gltf/ -> ../skech-models/prepared_<creator>/<model>/
  <model>.glb        body; canonical axes (+X right, +Y up, -Z forward); guessed role frames `ma_<role>`
  parts/<cat>_<n>.glb one magazine / round / optic / prop each, baked static; roles root (+ mount: magazine, optic);
                     origin = part frame, `extras.bodyFrame` = its matrix in the body root frame; `sameAs` = identical
  preview.png        side + top view, parts coloured, frames dotted
  run: report.jsonl, sheets/sheet_NN.png; hand-edited outputs kept unless --force
  overrides.json (optional, hand-written): {"<model>": {"kind", "forward", "up", "names": {"<node>": "<name>"},
                     "categories": {"<node>": "<cat>"}, "regions": [{node, box, category, with}], "bake", "pitch",
                     "merge", "skinScale"}}
    forward/up: source axes "+X".."-Z"; names: source node renamed first (`Object_9` -> part name); cat: body
    magazine round optic prop; regions: node triangles inside a source-world box joined to node `with`'s item; bake:
    blended skin -> static mesh per dominant joint (rigid skins always); merge: categories whose items join one object
    (welded pan pieces, floorplate)
    pitch: deg about canonical +X after forward/up (source modelled tilted)
    skinScale "uniform": joint world x IBM column scales -> their median (FBX armature with non-uniform object scale
                     => skinned mesh stretched; Boys 8.37/12.40/8.37 = 1.48x tall). Report note `skin anisotropy` flags.
verify <file>...: credit carriers present; --restore rewrites them from the uid in the root node name.
variants: every prepared_* report -> ../skech-models/VARIANTS.md (same model across creators, families, calibres).
"""
from __future__ import annotations

import argparse
import hashlib
import json
from multiprocessing import Pool
import os
from pathlib import Path
import re
import sys

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from glb_format import BIN, buffer_bytes, chunks, encode, replace_doc  # noqa: E402
from malib.gltf import compose, quaternion_from_rotation, quaternion_matrix  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
SKETCH = ROOT.parent / 'skech-models'
CANONICAL = ROOT / 'content' / 'client'
PRIORS = SKETCH / '.role_priors.json'

COMPONENT = {5120: '<i1', 5121: '<u1', 5122: '<i2', 5123: '<u2', 5125: '<u4', 5126: '<f4'}
WIDTH = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT2': 4, 'MAT3': 9, 'MAT4': 16}
SKIN_ATTRIBUTES = ('JOINTS_0', 'JOINTS_1', 'WEIGHTS_0', 'WEIGHTS_1')

BODY, MAGAZINE, ROUND, OPTIC, PROP = range(5)
CATEGORIES = ('body', 'magazine', 'round', 'optic', 'prop')

# Blender suffix `.001`, Sketchfab node suffix `_12` stripped before matching.
EXCLUDE_RE = re.compile(r'mag(azine)?\s*(release|catch|well|button|lever|latch)|magrelease|magcatch|magwell'
                        r'|adjust\w*\s*drum|launch|shell\s*(deflector|latch|stop|lifter|carrier|catch)'
                        r'|case\s*deflector|bullet\s*button|clip\s*(guide|slot)')
MAG_RE = re.compile(r'\bmags?\b|magazine|\bclip\b|stripper|\bdrum\b|\d+\s*rnd|pmag|stanag|belt\s*box|ammo\s*box')
OPTIC_RE = re.compile(r'scope|optic|acog|eotech|aimpoint|holo|reflex|red\s*dot|\brmr\b|deltapoint|romeo|vudu|elcan'
                      r'|specter|\bpso\b|kobra|leupold|nightforce|trijicon|hensoldt|schmidt|vortex|magnifier'
                      r'|collimator')
ROUND_RE = re.compile(r'bullet|cartridge|\bround\b|\bshells?\d*\b|\bcase\b|casing|\bammo\b|grenade|granade|warhead'
                      r'|missile|rocket|projectile|\bslug\b|buckshot|\d+(\.\d+)?\s*[x×]\s*\d+|\d*acp\b|\bgauge\b'
                      r'|^\.?\d{3,5}(n\d)?(\s*(case|mm))?$')
# DU1701 caliber codes (55645, 919, 1270n1) match the last ROUND_RE branch.
FRONT_RE = re.compile(r'muzzle|barrel|suppressor|silencer|flash\s*hider|compensator|\bbrake\b|front\s*sight|frontsight'
                      r'|hand\s*guard|fore\s*grip|forend|fore\s*end|forearm|\bpump\b|gas\s*block')
REAR_RE = re.compile(r'\bstock\b|butt|cheek|recoil\s*pad|pistol\s*grip|\bhammer\b|rear\s*sight|rearsight|\bbolt\b'
                     r'|charging|selector|safety')
WRAPPER_RE = re.compile(r'^(sketchfab model|root|rootnode|gltf scenerootnode|armature|_?rootjoint)$'
                        r'|\.(fbx|obj|blend|dae|gltf|glb|3ds|max|stl|c4d|ma|mb)$')
CANONICAL_SKIP_RE = re.compile(r'hand|\barm\b|shelleffect|attachment|default(scope|barrel)|muzzle default'
                               r'|illuminated|lens|reticle|ocular')

KIND_RULES = (
    ('other', re.compile(r'\b(bmw|daewoo|toyota|skoda|škoda|volkswagen|zaz|kraz|kv-1|churchill|pz\.?\s*kpfw|wagon'
                         r'|tripod|katana|axe|shashka|bayonet|km2000|knife|machete|sword)\b', re.I)),
    ('attachment', re.compile(r'suppressor|silencer|bipod|\bafg\b|iron sight|rail mounted|scopeswitch', re.I)),
    ('optic', re.compile(OPTIC_RE.pattern + r'|\bsight\b|\bxm157\b|\biws\b', re.I)),
    ('ammo', re.compile(r'grenade(?!\s*launcher)|granade|missile|\brgd-5|\bvog-25|\brgo\b|\bm67\b', re.I)),
)

PART_COLOURS = {MAGAZINE: '#e8862a', ROUND: '#d8c22a', OPTIC: '#2ab6d8', PROP: '#9a5ad8'}
AXES = ('X', 'Y', 'Z')


def norm_name(name):
    s = (name or '').lower().replace('_', ' ').replace('-', ' ').strip()
    prev = None
    while prev != s:
        prev = s
        s = re.sub(r'(\s\d+|\.\d{3})$', '', s).strip()
    return s


def classify(name):
    s = norm_name(name)
    if not s or WRAPPER_RE.search(s) or EXCLUDE_RE.search(s):
        return BODY
    for category, pattern in ((MAGAZINE, MAG_RE), (OPTIC, OPTIC_RE), (ROUND, ROUND_RE)):
        if pattern.search(s):
            return category
    return BODY


def model_kind(title):
    return next((kind for kind, pattern in KIND_RULES if pattern.search(title)), 'gun')


# ---------------------------------------------------------------------------------------------------- source scene

class Scene:
    """glTF / GLB document, rest-pose world matrices, raw accessor access, skinned rest positions."""

    def __init__(self, path):
        self.path = Path(path)
        if self.path.suffix == '.glb':
            parts = chunks(self.path)
            self.doc = json.loads(parts[0][1].decode('utf-8'))
            self.buffers = [next((data for kind, data in parts if kind == BIN), b'')]
        else:
            self.doc = json.loads(self.path.read_text())
            self.buffers = [buffer_bytes(self.path, entry) for entry in self.doc.get('buffers', [])]
        self._index()

    @classmethod
    def of(cls, path, doc, binary):
        """In-memory GLB (`path` names it)."""
        scene = cls.__new__(cls)
        scene.path, scene.doc, scene.buffers = Path(path), doc, [bytes(binary)]
        scene._index()
        return scene

    def _index(self):
        self.nodes = self.doc.get('nodes', [])
        self.parents = [-1] * len(self.nodes)
        for slot, node in enumerate(self.nodes):
            for child in node.get('children', []):
                self.parents[child] = slot
        self.roots = list(self.doc['scenes'][self.doc.get('scene', 0)]['nodes'])
        self.world = [None] * len(self.nodes)
        for root in self.roots:
            self._resolve(root, np.eye(4))
        self.joints = {j for skin in self.doc.get('skins', []) for j in skin['joints']}
        self._skins = {}
        self.uniform_skin = False

    def _resolve(self, slot, parent):
        node = self.nodes[slot]
        if 'matrix' in node:
            local = np.asarray(node['matrix'], dtype=np.float64).reshape((4, 4), order='F')
        else:
            local = compose(node.get('translation', [0, 0, 0]), node.get('rotation', [0, 0, 0, 1]),
                            node.get('scale', [1, 1, 1]))
        self.world[slot] = parent @ local
        for child in node.get('children', []):
            self._resolve(child, self.world[slot])

    def subtree(self, slot):
        stack = [slot]
        while stack:
            current = stack.pop()
            yield current
            stack.extend(self.nodes[current].get('children', []))

    def raw(self, index):
        a = self.doc['accessors'][index]
        dtype = np.dtype(COMPONENT[a['componentType']])
        width = WIDTH[a['type']]
        if 'bufferView' in a:
            view = self.doc['bufferViews'][a['bufferView']]
            stride = view.get('byteStride') or dtype.itemsize * width
            out = np.ndarray((a['count'], width), dtype, self.buffers[view['buffer']],
                             view.get('byteOffset', 0) + a.get('byteOffset', 0), (stride, dtype.itemsize)).copy()
        else:
            out = np.zeros((a['count'], width), dtype)
        sparse = a.get('sparse')
        if sparse:
            iv, vv = sparse['indices'], sparse['values']
            idx_view, val_view = self.doc['bufferViews'][iv['bufferView']], self.doc['bufferViews'][vv['bufferView']]
            rows = np.frombuffer(self.buffers[idx_view['buffer']], COMPONENT[iv['componentType']], sparse['count'],
                                 idx_view.get('byteOffset', 0) + iv.get('byteOffset', 0))
            out[rows] = np.frombuffer(self.buffers[val_view['buffer']], dtype, sparse['count'] * width,
                                      val_view.get('byteOffset', 0) + vv.get('byteOffset', 0)).reshape(-1, width)
        return out

    def floats(self, index):
        a = self.doc['accessors'][index]
        out = self.raw(index).astype(np.float64)
        if a.get('normalized') and a['componentType'] != 5126:
            info = np.iinfo(np.dtype(COMPONENT[a['componentType']]))
            out = np.maximum(out / info.max, -1.0)
        return out

    def triangles(self, prim):
        if prim.get('mode', 4) != 4:
            raise ValueError(f'{self.path}: primitive mode {prim.get("mode")} (only TRIANGLES)')
        if 'indices' in prim:
            return self.raw(prim['indices']).astype(np.int64).reshape(-1, 3)
        count = self.doc['accessors'][prim['attributes']['POSITION']]['count']
        return np.arange(count - count % 3).reshape(-1, 3)

    def skin_matrices(self, skin_index):
        if skin_index not in self._skins:
            skin = self.doc['skins'][skin_index]
            count = len(skin['joints'])
            ibm = (self.floats(skin['inverseBindMatrices']).reshape(count, 4, 4).transpose(0, 2, 1)
                   if 'inverseBindMatrices' in skin else np.tile(np.eye(4), (count, 1, 1)))
            mats = np.stack([self.world[j] for j in skin['joints']]) @ ibm
            if self.uniform_skin:
                cols = np.linalg.norm(mats[:, :3, :3], axis=1)
                unit = mats[:, :3, :3] / cols[:, None, :]
                gram = np.einsum('nki,nkj->nij', unit, unit)
                if not np.allclose(gram, np.eye(3), atol=1e-4):
                    raise ValueError(f'{self.path}: skinScale uniform needs scale-then-rotate skin matrices')
                mats[:, :3, :3] = unit * np.median(cols, axis=1)[:, None, None]
            self._skins[skin_index] = mats
        return self._skins[skin_index]

    def skin_weights(self, prim):
        a = prim['attributes']
        joints = [self.raw(a[k]).astype(np.int64) for k in ('JOINTS_0', 'JOINTS_1') if k in a]
        weights = [self.floats(a[k]) for k in ('WEIGHTS_0', 'WEIGHTS_1') if k in a]
        joints, weights = np.concatenate(joints, 1), np.concatenate(weights, 1)
        weights = weights / np.maximum(weights.sum(1, keepdims=True), 1e-12)
        return joints, weights

    def vertex_matrices(self, slot, prim):
        """Per-vertex rest matrix (skinned: weight blend of joint world x IBM; rigid: node world)."""
        node = self.nodes[slot]
        count = self.doc['accessors'][prim['attributes']['POSITION']]['count']
        if 'skin' in node and 'JOINTS_0' in prim['attributes']:
            joints, weights = self.skin_weights(prim)
            return np.einsum('vk,vkij->vij', weights, self.skin_matrices(node['skin'])[joints])
        return np.broadcast_to(self.world[slot], (count, 4, 4))

    def positions(self, slot, prim, matrices=None):
        p = self.floats(prim['attributes']['POSITION'])
        m = self.vertex_matrices(slot, prim) if matrices is None else matrices
        return np.einsum('vij,vj->vi', m[:, :3, :3], p) + m[:, :3, 3]

    def mesh_slots(self):
        return [s for root in self.roots for s in self.subtree(root) if 'mesh' in self.nodes[s]]


def transform(m, points):
    return points @ m[:3, :3].T + m[:3, 3]


def surface_samples(triangle_sets, count=20000, seed=0):
    """Area-weighted points on triangles [(n,3,3)...]; deterministic."""
    tris = np.concatenate([t for t in triangle_sets if len(t)]) if triangle_sets else np.zeros((0, 3, 3))
    if not len(tris):
        return np.zeros((0, 3))
    area = 0.5 * np.linalg.norm(np.cross(tris[:, 1] - tris[:, 0], tris[:, 2] - tris[:, 0]), axis=1)
    rng = np.random.default_rng(seed)
    if area.sum() <= 0:
        return tris.reshape(-1, 3)
    pick = rng.choice(len(tris), count, p=area / area.sum())
    u, v = rng.random(count), rng.random(count)
    flip = u + v > 1
    u[flip], v[flip] = 1 - u[flip], 1 - v[flip]
    t = tris[pick]
    return t[:, 0] + u[:, None] * (t[:, 1] - t[:, 0]) + v[:, None] * (t[:, 2] - t[:, 0])


# ---------------------------------------------------------------------------------------------------- credits

LICENSE_FIELD = re.compile(r'^\* (title|source|author|license type):\t(.+)$', re.M)
UID_RE = re.compile(r'[0-9a-f]{32}')
CREDIT_NODE_RE = re.compile(r'^cc-by_\w*_([0-9a-f]{32})$')


def read_credit(model_dir: Path):
    """Sketchfab license.txt (credit line verbatim) + importer ATTRIBUTION.txt (account username)."""
    text = (model_dir / 'gltf' / 'license.txt').read_text()
    fields = dict(LICENSE_FIELD.findall(text))
    display, display_url = re.fullmatch(r'(.+) \((\S+)\)', fields['author']).groups()
    licence, licence_url = re.fullmatch(r'(.+) \((\S+)\)', fields['license type']).groups()
    attribution = (model_dir / 'ATTRIBUTION.txt').read_text().splitlines()
    username, profile = re.fullmatch(r'by (.+) \((\S+)\)', attribution[1]).groups()
    return {
        'title': fields['title'], 'author': display, 'authorUrl': display_url,
        'sketchfabUser': username, 'sketchfabProfile': profile,
        'license': licence, 'licenseUrl': licence_url, 'source': fields['source'],
        'uid': UID_RE.findall(fields['source'])[-1],
        'credit': next(line for line in text.splitlines() if line.startswith('This work is based on')),
    }


def credit_node_name(credit):
    # Blender object names cap at 63 bytes; the uid alone restores the rest.
    return f"cc-by_{re.sub(r'[^A-Za-z0-9]+', '', credit['sketchfabUser'])[:20]}_{credit['uid']}"


def stamp_credit(doc, root_slot, credit):
    """Carriers: asset.copyright (glTF standard), asset/scene/root extras, root node name (survives any exporter)."""
    doc['asset']['copyright'] = credit['credit']
    doc['asset'].setdefault('extras', {})['credits'] = [credit]
    doc['scenes'][doc.get('scene', 0)].setdefault('extras', {})['credits'] = [credit]
    root = doc['nodes'][root_slot]
    root['name'] = credit_node_name(credit)
    root.setdefault('extras', {})['credits'] = [credit]


def credit_problems(doc):
    names = [n.get('name', '') for n in doc.get('nodes', [])]
    uids = {m.group(1) for m in map(CREDIT_NODE_RE.match, names) if m}
    credits = (doc.get('asset', {}).get('extras') or {}).get('credits') or []
    problems = []
    if not doc.get('asset', {}).get('copyright'):
        problems.append('asset.copyright missing')
    if not credits:
        problems.append('asset.extras.credits missing')
    if not uids:
        problems.append('no cc-by_<user>_<uid> node')
    elif credits and {c.get('uid') for c in credits} != uids:
        problems.append(f'credit uid mismatch: nodes {sorted(uids)} vs extras')
    return problems, uids


def credit_index():
    index = {}
    for licence in SKETCH.glob('sketchfab_*/*/gltf/license.txt'):
        credit = read_credit(licence.parents[1])
        index[credit['uid']] = credit
    return index


def run_verify(args):
    index = credit_index() if args.restore else {}
    bad = 0
    for path in args.files:
        doc = Scene(path).doc if path.suffix == '.glb' else json.loads(path.read_text())
        problems, uids = credit_problems(doc)
        if problems and args.restore:
            if len(uids) != 1 or next(iter(uids)) not in index:
                print(f'{path}: cannot restore ({"; ".join(problems)})')
                bad += 1
                continue
            uid = next(iter(uids))
            slot = next(i for i, n in enumerate(doc['nodes']) if (CREDIT_NODE_RE.match(n.get('name', '')) or [0, 0])[1] == uid)
            stamp_credit(doc, slot, index[uid])
            data = replace_doc(path, doc) if path.suffix == '.glb' else (json.dumps(doc, indent=1) + '\n').encode()
            tmp = path.with_name(path.name + '.tmp')
            tmp.write_bytes(data)
            tmp.replace(path)
            print(f'{path}: restored {uid}')
        elif problems:
            print(f'{path}: {"; ".join(problems)}')
            bad += 1
    sys.exit(1 if bad else 0)


# ---------------------------------------------------------------------------------------------------- output

class Out:
    """New glTF built from a Scene: materials/textures/images copied (images embedded), geometry rewritten."""

    def __init__(self, src: Scene):
        self.src = src
        self.doc = {'asset': {'version': '2.0', 'generator': 'MineAssault sketchfab_prepare'},
                    'scene': 0, 'scenes': [{'nodes': []}], 'nodes': [], 'meshes': [], 'accessors': [],
                    'bufferViews': [], 'buffers': []}
        self.bin = bytearray()
        self.maps = {'materials': {}, 'textures': {}, 'images': {}, 'samplers': {}}
        used = set(src.doc.get('extensionsUsed', [])) - {'KHR_lights_punctual'}
        if used:
            self.doc['extensionsUsed'] = sorted(used)
        required = set(src.doc.get('extensionsRequired', [])) & used
        if required:
            self.doc['extensionsRequired'] = sorted(required)

    def view(self, data: bytes, target=None):
        self.bin.extend(b'\0' * (-len(self.bin) % 4))
        view = {'buffer': 0, 'byteOffset': len(self.bin), 'byteLength': len(data)}
        if target:
            view['target'] = target
        self.bin.extend(data)
        self.doc['bufferViews'].append(view)
        return len(self.doc['bufferViews']) - 1

    def accessor(self, values, component, type_name, normalized=False, target=None, bounds=False):
        values = np.ascontiguousarray(values, dtype=COMPONENT[component]).reshape(-1, WIDTH[type_name])
        a = {'bufferView': self.view(values.tobytes(), target), 'componentType': component,
             'count': len(values), 'type': type_name}
        if normalized:
            a['normalized'] = True
        if bounds and len(values):
            a['min'] = [float(v) for v in values.min(0)]
            a['max'] = [float(v) for v in values.max(0)]
        self.doc['accessors'].append(a)
        return len(self.doc['accessors']) - 1

    def copy_accessor(self, index, rows=None, target=None):
        a = self.src.doc['accessors'][index]
        data = self.src.raw(index)
        if rows is not None:
            data = data[rows]
        return self.accessor(data, a['componentType'], a['type'], a.get('normalized', False), target, 'min' in a)

    def _list(self, key):
        return self.doc.setdefault(key, [])

    def _remap(self, value):
        if isinstance(value, dict):
            for key, item in value.items():
                if key.endswith('Texture') and isinstance(item, dict) and 'index' in item:
                    item['index'] = self.texture(item['index'])
                self._remap(item)
        elif isinstance(value, list):
            for item in value:
                self._remap(item)

    def material(self, index):
        if index is None:
            return None
        if index not in self.maps['materials']:
            m = json.loads(json.dumps(self.src.doc['materials'][index]))
            self._remap(m)
            self._list('materials').append(m)
            self.maps['materials'][index] = len(self.doc['materials']) - 1
        return self.maps['materials'][index]

    def texture(self, index):
        if index not in self.maps['textures']:
            t = json.loads(json.dumps(self.src.doc['textures'][index]))
            if 'source' in t:
                t['source'] = self.image(t['source'])
            if 'sampler' in t:
                if t['sampler'] not in self.maps['samplers']:
                    self._list('samplers').append(dict(self.src.doc['samplers'][t['sampler']]))
                    self.maps['samplers'][t['sampler']] = len(self.doc['samplers']) - 1
                t['sampler'] = self.maps['samplers'][t['sampler']]
            self._list('textures').append(t)
            self.maps['textures'][index] = len(self.doc['textures']) - 1
        return self.maps['textures'][index]

    def image(self, index):
        if index not in self.maps['images']:
            img = self.src.doc['images'][index]
            if 'bufferView' in img:
                view = self.src.doc['bufferViews'][img['bufferView']]
                start = view.get('byteOffset', 0)
                data = self.src.buffers[view['buffer']][start:start + view['byteLength']]
                mime = img['mimeType']
            else:
                data = buffer_bytes(self.src.path, {'uri': img['uri']})
                mime = img.get('mimeType') or ('image/png' if data[:4] == b'\x89PNG' else 'image/jpeg')
            entry = {'bufferView': self.view(bytes(data)), 'mimeType': mime}
            name = img.get('name') or Path(img.get('uri', '')).stem
            if name:
                entry['name'] = name
            self._list('images').append(entry)
            self.maps['images'][index] = len(self.doc['images']) - 1
        return self.maps['images'][index]

    def primitive(self, prim, triangles, baked=None):
        """Subset of a source primitive; baked = (positions, normal matrices) => static, skin attributes dropped."""
        used, inverse = np.unique(triangles, return_inverse=True)
        out = {'attributes': {}, 'mode': 4}
        component = 5123 if len(used) < 65536 else 5125
        out['indices'] = self.accessor(inverse.reshape(-1), component, 'SCALAR', target=34963)
        for name, index in prim['attributes'].items():
            if baked is not None and name in SKIN_ATTRIBUTES:
                continue
            if baked is not None and name == 'POSITION':
                out['attributes'][name] = self.accessor(baked[0][used], 5126, 'VEC3', target=34962, bounds=True)
            elif baked is not None and name in ('NORMAL', 'TANGENT'):
                values = self.src.floats(index)[used]
                rotated = np.einsum('vij,vj->vi', baked[1][used], values[:, :3])
                rotated /= np.maximum(np.linalg.norm(rotated, axis=1, keepdims=True), 1e-12)
                if name == 'TANGENT':
                    rotated = np.c_[rotated, values[:, 3]]
                out['attributes'][name] = self.accessor(rotated, 5126, 'VEC3' if name == 'NORMAL' else 'VEC4',
                                                        target=34962)
            else:
                out['attributes'][name] = self.copy_accessor(index, used, target=34962)
        if baked is None and prim.get('targets'):
            out['targets'] = [{k: self.copy_accessor(v, used, target=34962) for k, v in t.items()}
                              for t in prim['targets']]
        if 'material' in prim:
            out['material'] = self.material(prim['material'])
        return out

    def add_node(self, node, parent=None):
        self.doc['nodes'].append(node)
        slot = len(self.doc['nodes']) - 1
        if parent is None:
            self.doc['scenes'][0]['nodes'].append(slot)
        else:
            self.doc['nodes'][parent].setdefault('children', []).append(slot)
        return slot

    def encode(self):
        for key in ('meshes', 'accessors', 'bufferViews'):
            if not self.doc[key]:
                del self.doc[key]
        self.doc['buffers'] = [{'byteLength': len(self.bin)}]
        return encode(self.doc, self.bin)


def frame_node(name, matrix, role=None, interface=None, method=None):
    rotation = quaternion_from_rotation(matrix[:3, :3])
    node = {'name': name, 'translation': [float(v) for v in matrix[:3, 3]],
            'rotation': [float(v) for v in rotation]}
    extras = {}
    if role:
        extras['mineassaultRole'] = role
    if interface:
        extras['mineassaultInterface'] = interface
    if method:
        extras['sketchfabGuess'] = method
    if extras:
        node['extras'] = extras
    return node


# ---------------------------------------------------------------------------------------------------- analysis

class Mesh:
    """One (node, primitive): world positions, triangles, per-triangle category / item key."""

    def __init__(self, scene: Scene, slot, index, prim, node_category):
        self.slot, self.index, self.prim = slot, index, prim
        self.matrices = scene.vertex_matrices(slot, prim)
        self.points = scene.positions(slot, prim, self.matrices)
        self.triangles = scene.triangles(prim)
        self.skinned = 'skin' in scene.nodes[slot] and 'JOINTS_0' in prim['attributes']
        self.category = np.full(len(self.triangles), BODY)
        self.item = np.full(len(self.triangles), -1)
        self.method = 'name'
        if self.skinned:
            joints, weights = scene.skin_weights(prim)
            skin_joints = scene.doc['skins'][scene.nodes[slot]['skin']]['joints']
            dominant = np.asarray(skin_joints)[joints[np.arange(len(joints)), weights.argmax(1)]]
            cat = np.array([node_category[j][0] for j in dominant])
            key = np.array([node_category[j][1] for j in dominant])
            first = self.triangles[:, 0]
            vote = np.where(cat[self.triangles[:, 1]] == cat[self.triangles[:, 2]], self.triangles[:, 1], first)
            self.category, self.item = cat[vote], key[vote]
            self.method = 'joint'
        else:
            self.category[:], self.item[:] = node_category[slot]

    def tris(self, mask=None):
        t = self.triangles if mask is None else self.triangles[mask]
        return self.points[t]


def node_categories(scene: Scene, overrides, guard):
    """(category, item root slot) per node: outermost keyword wins; a keyword over > `guard` of all triangles is ignored."""
    counts = np.zeros(len(scene.nodes))
    for slot in scene.mesh_slots():
        counts[slot] = sum(len(scene.triangles(p)) for p in scene.doc['meshes'][scene.nodes[slot]['mesh']]['primitives']
                           if p.get('mode', 4) == 4)
    total = max(counts.sum(), 1)
    share = {}

    def subtree_share(slot):
        if slot not in share:
            share[slot] = sum(counts[s] for s in scene.subtree(slot)) / total
        return share[slot]

    out = {}
    notes = []

    def visit(slot, inherited):
        node = scene.nodes[slot]
        name = node.get('name', '')
        if inherited[0] != BODY and name not in overrides:
            current = inherited
        else:
            cat = overrides.get(name)
            if cat is None:
                cat = classify(name)
                if cat == BODY and 'mesh' in node:
                    cat = classify(scene.doc['meshes'][node['mesh']].get('name'))
                if cat != BODY and slot not in scene.joints and subtree_share(slot) > guard:
                    notes.append(f'ignored {CATEGORIES[cat]} keyword on {name!r}: {subtree_share(slot):.0%} of triangles')
                    cat = BODY
            current = (cat, slot) if cat != BODY else (BODY, -1)
        out[slot] = current
        for child in node.get('children', []):
            visit(child, current)

    for root in scene.roots:
        visit(root, (BODY, -1))
    return out, notes


NEIGHBOURS = np.array([(i, j, k) for i in (-1, 0, 1) for j in (-1, 0, 1) for k in (-1, 0, 1)])


def voxels(tris, cell, dilate=False):
    """Occupied cells of a triangle set's surface (int64 keys); dilate => + 26-neighbourhood."""
    if not len(tris):
        return np.zeros(0, np.int64)
    area = 0.5 * np.linalg.norm(np.cross(tris[:, 1] - tris[:, 0], tris[:, 2] - tris[:, 0]), axis=1).sum()
    count = int(np.clip(4 * area / cell ** 2, 64, 20000))
    cells = np.floor(np.concatenate([surface_samples([tris], count), tris.reshape(-1, 3)]) / cell).astype(np.int64)
    if dilate:
        cells = (cells[:, None, :] + NEIGHBOURS[None]).reshape(-1, 3)
    return np.unique((cells[:, 0] + (1 << 20)) << 42 | (cells[:, 1] + (1 << 20)) << 21 | (cells[:, 2] + (1 << 20)))


def contact_cell(meshes):
    """Contact resolution: 0.4% of the scene diagonal."""
    everything = np.concatenate([m.points[np.unique(m.triangles)] for m in meshes])
    return 0.004 * max(float(np.linalg.norm(np.ptp(everything, axis=0))), 1e-9)


def loose_shape(points):
    d = np.sort(np.ptp(points, axis=0))
    if d[1] / max(d[0], 1e-9) < 1.25 and d[2] / max(d[1], 1e-9) > 1.6:
        return ROUND
    if d[2] / max(d[1], 1e-9) >= 1.4:
        return MAGAZINE
    return PROP


def split_geometry(scene: Scene, meshes, notes):
    """Gun scenes: clusters not touching the main body => loose props; body nodes twinned with a loose part => part."""
    candidates = [m for m in meshes if not m.skinned and np.all(m.category == BODY)]
    anchored = [m for m in meshes if m.skinned or not np.all(m.category == BODY)]
    if not candidates:
        return
    cell = contact_cell(meshes)
    members = candidates + [m for m in anchored if m.skinned]
    cells = [voxels(m.tris(m.category == BODY), cell) for m in members]
    parent = list(range(len(members)))

    def find(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    owner = {}
    for i, keys in enumerate(cells):
        for key in keys.tolist():
            j = owner.setdefault(key, i)
            if j != i:
                parent[find(i)] = find(j)
    keys = np.fromiter(owner, np.int64, len(owner))
    for i, m in enumerate(members):
        grown = voxels(m.tris(m.category == BODY), cell, dilate=True)
        for key in grown[np.isin(grown, keys)].tolist():
            parent[find(i)] = find(owner[key])
    clusters = {}
    for i in range(len(members)):
        if len(cells[i]):
            clusters.setdefault(find(i), []).append(i)

    def area(m):
        t = m.tris(m.category == BODY)
        return 0.5 * np.linalg.norm(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), axis=1).sum()

    weight = {c: sum(area(members[i]) for i in idx) for c, idx in clusters.items()}
    main = max(weight, key=weight.get)
    main_length = np.ptp(np.concatenate([members[i].points for i in clusters[main]]), axis=0).max()
    loose_signature = []
    for c, idx in clusters.items():
        if c == main:
            continue
        points = np.concatenate([members[i].points for i in idx])
        cat = PROP if np.ptp(points, axis=0).max() > 0.55 * main_length else loose_shape(points)
        for i in idx:
            m = members[i]
            if m.skinned:
                continue
            m.category[:], m.item[:], m.method = cat, members[idx[0]].slot, 'loose'
            if cat != PROP:
                loose_signature.append((signature(scene, m.slot), cat))
    variants = sum(1 for c, idx in clusters.items() if c != main and all(members[i].category[0] == PROP for i in idx))
    if variants:
        notes.append(f'REVIEW: {variants} full-size extra model(s) in scene; twin matching off')
        loose_signature = []
    for i in clusters[main]:
        m = members[i]
        if m.skinned:
            continue
        mine = signature(scene, m.slot)
        twin = next((cat for sig, cat in loose_signature if twins(mine, sig)), None)
        if twin is not None:
            m.category[:], m.item[:], m.method = twin, unit(scene, m.slot), 'twin'
    twinned = {unit(scene, members[i].slot): members[i] for i in clusters[main]
               if not members[i].skinned and members[i].method == 'twin'}
    for i in clusters[main]:
        m = members[i]
        source = twinned.get(unit(scene, m.slot))
        if not m.skinned and m.method != 'twin' and source is not None:
            m.category[:], m.item[:], m.method = source.category[0], unit(scene, m.slot), 'twin'
    if len(clusters) > 1:
        notes.append(f'{len(clusters) - 1} loose cluster(s)')


def separate(parts, cell, fine):
    """[(mesh, mask)] -> [[(mesh, mask)]], one per object: welded components; a component inside another's bounds,
    or touching a non-twin one (case + bullet, shell + baseplate), merges. Touching twins (a pile of rounds) stay apart.
    fine => contact cell <= 5% of the median component diagonal (rounds: bullet grazing the next case)."""
    picked = [np.flatnonzero(mask) for _, mask in parts]
    offsets = np.cumsum([0] + [len(m.points) for m, _ in parts])
    points = np.concatenate([m.points for m, _ in parts])
    welded = np.unique(np.round(points / (0.02 * cell)).astype(np.int64), axis=0, return_inverse=True)[1].reshape(-1)
    owner = np.concatenate([np.full(len(i), k) for k, i in enumerate(picked)])
    raw = np.concatenate([m.triangles[i] + o for (m, _), i, o in zip(parts, picked, offsets)])
    tris = welded[raw]
    label = np.arange(welded.max() + 1)
    while True:
        new = label.copy()
        np.minimum.at(new, tris.reshape(-1), np.repeat(label[tris].min(1), 3))
        new = new[new]
        if np.array_equal(new, label):
            break
        label = new
    comp = np.unique(label[tris[:, 0]], return_inverse=True)[1].reshape(-1)
    n = comp.max() + 1
    corner = points[raw]
    sets = [corner[comp == c] for c in range(n)]
    lo = np.array([s.reshape(-1, 3).min(0) for s in sets])
    hi = np.array([s.reshape(-1, 3).max(0) for s in sets])
    size = hi - lo
    shape = np.sort(size, axis=1)
    count = np.array([len(s) for s in sets])
    parent = list(range(n))

    def find(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    def twin(a, b):
        return (abs(count[a] - count[b]) <= 0.02 * max(count[a], count[b])
                and np.abs(shape[a] - shape[b]).max() <= 0.02 * max(np.linalg.norm(shape[a]), 1e-12))

    if n > 1:
        slack = 0.02 * np.linalg.norm(size, axis=1)
        diag = np.linalg.norm(size, axis=1)
        for a in range(n):
            inside = np.all(lo[a] >= lo - slack[:, None], axis=1) & np.all(hi[a] <= hi + slack[:, None], axis=1) \
                & (diag > diag[a])
            for b in np.flatnonzero(inside):
                parent[find(a)] = find(b)
        if fine:
            cell = min(cell, 0.05 * float(np.median(diag)))
        plain = [voxels(s, cell) for s in sets]
        keys = np.concatenate(plain)
        who = np.repeat(np.arange(n), [len(p) for p in plain])
        order = np.argsort(keys, kind='stable')
        keys, who = keys[order], who[order]
        multiplicity = np.unique(keys, return_counts=True)[1].max()
        for a in range(n):
            grown = voxels(sets[a], cell, dilate=True)
            start, stop = np.searchsorted(keys, grown, 'left'), np.searchsorted(keys, grown, 'right')
            hits, contact = np.unique(np.concatenate([who[(start + k)[start + k < stop]]
                                                      for k in range(multiplicity)]), return_counts=True)
            best = [(c, b) for b, c in zip(hits, contact) if b != a and diag[b] >= diag[a] and not twin(a, b)]
            # Best contact only: a bullet grazing the neighbouring case must not chain a pile of rounds together.
            if best:
                parent[find(a)] = find(max(best)[1])
    groups = {}
    for c in range(n):
        groups.setdefault(find(c), []).append(c)
    out = []
    for members in groups.values():
        hit = np.isin(comp, members)
        piece = []
        for k, (m, _) in enumerate(parts):
            mask = np.zeros(len(m.triangles), bool)
            mask[picked[k][hit[owner == k]]] = True
            if mask.any():
                piece.append((m, mask))
        out.append(piece)
    return out


def round_frame(tris):
    """Round-local frame in its parent's axes: origin base centre, -Z towards the thinner end, +Y nearest parent up.
    Axis = principal axis of the exact surface second moment, snapped to a parent axis within 3 deg."""
    area = 0.5 * np.linalg.norm(np.cross(tris[:, 1] - tris[:, 0], tris[:, 2] - tris[:, 0]), axis=1)
    total = tris.sum(1)
    centre = (area[:, None] * total).sum(0) / (3 * area.sum())
    q = tris - centre
    s = q.sum(1)
    moment = np.einsum('t,tvi,tvj->ij', area, q, q) + np.einsum('t,ti,tj->ij', area, s, s)
    axis = np.linalg.eigh(moment)[1][:, -1]
    if np.abs(axis).max() > np.cos(np.radians(3)):
        axis = np.sign(axis) * (np.abs(axis) == np.abs(axis).max())
    points = tris.reshape(-1, 3)
    t = (points - centre) @ axis
    radial = np.linalg.norm((points - centre) - np.outer(t, axis), axis=1)
    span = np.ptp(t)
    if radial[t > t.max() - 0.1 * span].max() > radial[t < t.min() + 0.1 * span].max():
        axis = -axis
    z = -axis
    y = np.array([0, 1.0, 0]) if abs(z[1]) < 0.9 else np.array([1.0, 0, 0])
    y = y - (y @ z) * z
    y /= np.linalg.norm(y)
    m = np.eye(4)
    m[:3, :3] = np.c_[np.cross(y, z), y, z]
    m[:3, 3] = centre + z * ((points - centre) @ z).max()
    return m


def unit(scene: Scene, slot):
    """Sketchfab splits one source object into `Object_<n>` children, one per material."""
    parent = scene.parents[slot]
    return parent if parent >= 0 and re.fullmatch(r'Object_\d+', scene.nodes[slot].get('name', '')) else slot


def signature(scene: Scene, slot):
    """(vertex count, local bounds) of a mesh node; world scale folded in."""
    mesh = scene.doc['meshes'][scene.nodes[slot]['mesh']]
    lo, hi, count = np.full(3, np.inf), np.full(3, -np.inf), 0
    for p in mesh['primitives']:
        a = scene.doc['accessors'][p['attributes']['POSITION']]
        lo, hi, count = np.minimum(lo, a['min']), np.maximum(hi, a['max']), count + a['count']
    scale = np.linalg.norm(scene.world[slot][:3, :3], axis=0)
    return count, lo * scale, hi * scale


def twins(a, b):
    """Same part up to small edits (loaded vs empty magazine): bounds within 1%, vertex count within 10%."""
    tolerance = 0.01 * max(np.linalg.norm(a[2] - a[1]), 1e-12)
    return (0.9 <= a[0] / max(b[0], 1) <= 1.1 and np.abs(a[1] - b[1]).max() <= tolerance
            and np.abs(a[2] - b[2]).max() <= tolerance)


def axis_vector(text):
    v = np.zeros(3)
    v[AXES.index(text[1])] = 1.0 if text[0] == '+' else -1.0
    return v


def axis_text(v):
    i = int(np.argmax(np.abs(v)))
    return ('+' if v[i] > 0 else '-') + AXES[i]


def canonical_matrix(forward, up, origin):
    """Source world -> canonical: rows right, up, back."""
    back = -forward
    right = np.cross(up, back)
    m = np.eye(4)
    m[:3, :3] = np.vstack((right, up, back))
    m[:3, 3] = -m[:3, :3] @ origin
    return m


def end_runs(heights, threshold):
    thin = heights < threshold
    plus = next((i for i, t in enumerate(thin[::-1]) if not t), len(thin))
    minus = next((i for i, t in enumerate(thin) if not t), len(thin))
    return plus, minus


def orient(samples, named, kind):
    """(forward, up, confidence, votes) in source axes from body surface samples + named front/rear node centroids."""
    ext = np.ptp(samples, axis=0)
    f = int(np.argmax(ext))
    rest = [a for a in range(3) if a != f]
    other = rest[0] if rest[1] == 1 else rest[1]
    u = 1 if 1 in rest and ext[1] >= 0.6 * ext[other] else max(rest, key=lambda a: ext[a])
    lateral = next(a for a in range(3) if a not in (f, u))
    a, h = samples[:, f], samples[:, u]
    centre, half = (a.min() + a.max()) / 2, max(ext[f] / 2, 1e-9)
    bins = np.clip(((a - a.min()) / max(ext[f], 1e-9) * 30).astype(int), 0, 29)
    votes = {}
    if kind == 'optic':
        def section(sel):
            return np.ptp(samples[sel][:, u]) * np.ptp(samples[sel][:, lateral]) if sel.any() else 0.0
        plus, minus = section(bins >= 27), section(bins <= 2)
        votes['objective'] = (plus - minus) / max(plus, minus, 1e-12)
        score = votes['objective']
    else:
        front = [(p[f] - centre) / half for p, sign in named if sign > 0]
        rear = [(p[f] - centre) / half for p, sign in named if sign < 0]
        votes['names'] = (np.mean(front) if front else 0.0) - (np.mean(rear) if rear else 0.0)
        lower = h < h.min() + 0.4 * ext[u]
        votes['hang'] = float(-(a[lower].mean() - centre) / half) if lower.any() else 0.0
        heights = np.array([np.ptp(h[bins == b]) if (bins == b).any() else 0.0 for b in range(30)])
        plus, minus = end_runs(heights, 0.3 * heights.max())
        votes['barrel'] = (plus - minus) / max(plus + minus, 1)
        score = 2 * votes['names'] + votes['hang'] + votes['barrel']
    forward = np.zeros(3)
    forward[f] = 1.0 if score >= 0 else -1.0
    up = np.zeros(3)
    up[u] = 1.0
    if u != 1:
        front_slab = (a - a.min() > 0.95 * ext[f]) if forward[f] > 0 else (a - a.min() < 0.05 * ext[f])
        if front_slab.any() and h[front_slab].mean() < (h.min() + h.max()) / 2:
            up[u] = -1.0
    weight = 4.0 if kind != 'optic' else 1.0
    return forward, up, min(abs(score) / weight, 1.0), {k: round(float(v), 3) for k, v in votes.items()}


class Profile:
    """Canonical body samples: slab extremes along z; muzzle at the front slab centre."""

    def __init__(self, samples):
        self.s = samples
        self.zmin, self.zmax = samples[:, 2].min(), samples[:, 2].max()
        self.length = max(self.zmax - self.zmin, 1e-9)
        self.height = np.ptp(samples[:, 1])
        front = samples[samples[:, 2] <= self.zmin + 0.015 * self.length]
        self.bore = ((front[:, 0].min() + front[:, 0].max()) / 2, (front[:, 1].min() + front[:, 1].max()) / 2)
        z = (samples[:, 2] - self.zmin) / self.length
        window = (z > 0.3) & (z < 0.9)
        self.grip = float(samples[window][samples[window][:, 1].argmin(), 2]) if window.any() else None

    def slab(self, z):
        for width in (0.02, 0.04, 0.08):
            sel = np.abs(self.s[:, 2] - z) <= width * self.length
            if sel.any():
                return self.s[sel]
        return None

    def refs(self, z):
        """Reference values (canonical units) per axis at slab z."""
        slab = self.slab(z)
        y = {'bore': self.bore[1]}
        x = {'bore': self.bore[0]}
        if slab is not None:
            y.update(top=slab[:, 1].max(), bottom=slab[:, 1].min())
            x.update(right=slab[:, 0].max(), left=slab[:, 0].min())
        return x, y


def gun_class(profile):
    return 'pistol' if profile.length / max(profile.height, 1e-9) < 2.0 else 'long'


def z_refs(profile, mag_z):
    refs = {'front': profile.zmin, 'rear': profile.zmax}
    if mag_z is not None:
        refs['mag'] = mag_z
    if profile.grip is not None:
        refs['grip'] = profile.grip
    return refs


def features(profile, matrix, mag_z):
    """Role frame in muzzle-origin canonical coords -> per-axis {ref: offset / length} + quaternion."""
    p = matrix[:3, 3]
    x_refs, y_refs = profile.refs(p[2])
    length = profile.length
    return {
        'z': {k: (p[2] - v) / length for k, v in z_refs(profile, mag_z).items()},
        'y': {k: (p[1] - v) / length for k, v in y_refs.items()},
        'x': {k: (p[0] - v) / length for k, v in x_refs.items()},
        'q': quaternion_from_rotation(matrix[:3, :3] / np.linalg.norm(matrix[:3, :3], axis=0)).tolist(),
    }


def average_quaternion(qs):
    q = np.asarray(qs)
    w, v = np.linalg.eigh(q.T @ q)
    out = v[:, -1]
    return (out if out[3] >= 0 else -out).tolist()


# ---------------------------------------------------------------------------------------------------- priors

def canonical_guns():
    for pack in sorted(CANONICAL.iterdir()):
        yield from sorted(pack.resolve().rglob('*.glb'))


def prior_fingerprint(paths):
    h = hashlib.sha256()
    for p in paths:
        st = p.stat()
        h.update(f'{p}\0{st.st_size}\0{st.st_mtime_ns}\n'.encode())
    return h.hexdigest()


def gun_features(path):
    scene = Scene(path)
    roles = {}
    for slot, node in enumerate(scene.nodes):
        extras = node.get('extras') or {}
        role = extras.get('mineassaultRole')
        if role:
            key = role if role != 'mount_socket' else f'mount_socket:{extras.get("mineassaultInterface")}'
            roles.setdefault(key, slot)
    if 'muzzle' not in roles or 'grip_right' not in roles:
        return None
    muzzle = scene.world[roles['muzzle']].copy()
    muzzle[:3, :3] /= np.linalg.norm(muzzle[:3, :3], axis=0)
    inverse = np.linalg.inv(muzzle)
    tris = []
    for slot in scene.mesh_slots():
        name = scene.nodes[slot].get('name', '')
        if classify(name) != BODY or CANONICAL_SKIP_RE.search(norm_name(name)):
            continue
        if np.linalg.det(scene.world[slot][:3, :3]) < 1e-12:
            continue
        for prim in scene.doc['meshes'][scene.nodes[slot]['mesh']]['primitives']:
            p = transform(inverse, scene.positions(slot, prim))
            tris.append(p[scene.triangles(prim)])
    samples = surface_samples(tris)
    if len(samples) < 100:
        return None
    profile = Profile(samples)
    profile.bore = (0.0, 0.0)
    mag_z = (inverse @ scene.world[roles['mag_socket']])[2, 3] if 'mag_socket' in roles else None
    return gun_class(profile), {role: features(profile, inverse @ scene.world[slot], mag_z)
                                for role, slot in roles.items()}


def build_priors():
    paths = list(canonical_guns())
    fingerprint = prior_fingerprint(paths)
    if PRIORS.exists():
        cached = json.loads(PRIORS.read_text())
        if cached.get('fingerprint') == fingerprint:
            return cached['classes']
    rows = {}
    for path in paths:
        result = gun_features(path)
        if result:
            rows.setdefault(result[0], []).append(result[1])
    classes = {}
    for cls, guns in rows.items():
        roles = {}
        for role in sorted({r for g in guns for r in g}):
            values = [g[role] for g in guns if role in g]
            entry = {'n': len(values), 'q': average_quaternion([v['q'] for v in values])}
            for axis in ('z', 'y', 'x'):
                ranked = []
                for ref in sorted({k for v in values for k in v[axis]}):
                    column = np.array([v[axis][ref] for v in values if ref in v[axis]])
                    if len(column) >= 0.6 * len(values):
                        med = float(np.median(column))
                        ranked.append([ref, med, float(np.median(np.abs(column - med))), len(column)])
                entry[axis] = sorted(ranked, key=lambda r: r[2])
            roles[role] = entry
        classes[cls] = {'guns': len(guns), 'roles': roles}
    PRIORS.write_text(json.dumps({'fingerprint': fingerprint, 'classes': classes}, indent=1) + '\n')
    return classes


PREDICTED_ROLES = ('breech', 'eject', 'butt', 'cheek', 'grip_right', 'grip_left', 'sight_rear', 'sight_front',
                   'mount_socket:sight', 'mount_socket:barrel', 'mount_socket:grip')


def sight_post(profile):
    """(z, top y) of the highest surface in the front 2-30% (front sight post / gas block): the iron sight line."""
    z = (profile.s[:, 2] - profile.zmin) / profile.length
    sel = (z > 0.02) & (z < 0.3)
    if not sel.any():
        return None
    top = profile.s[sel][profile.s[sel][:, 1].argmax()]
    return float(top[2]), float(top[1])


PISTOL_SKIP ={'cheek', 'butt', 'mount_socket:grip'}


def predict(profile, prior, mag_z, pistol):
    """role -> (canonical matrix, method) from the lowest-MAD available reference per axis."""
    out = {}
    zr = z_refs(profile, mag_z)
    for role in PREDICTED_ROLES:
        if pistol and role in PISTOL_SKIP:
            continue
        entry = prior['roles'].get(role)
        if not entry or entry['n'] < 0.5 * prior['guns']:
            continue
        z_pick = next((r for r in entry['z'] if r[0] in zr), None)
        if z_pick is None:
            continue
        z = zr[z_pick[0]] + z_pick[1] * profile.length
        x_refs, y_refs = profile.refs(z)
        y_pick = next(r for r in entry['y'] if r[0] in y_refs)
        x_pick = next(r for r in entry['x'] if r[0] in x_refs)
        m = np.eye(4)
        m[:3, :3] = quaternion_matrix(entry['q'])
        m[:3, 3] = (x_refs[x_pick[0]] + x_pick[1] * profile.length, y_refs[y_pick[0]] + y_pick[1] * profile.length, z)
        out[role] = (m, f'prior z:{z_pick[0]} y:{y_pick[0]} x:{x_pick[0]}')
    return out


# ---------------------------------------------------------------------------------------------------- model

class Model:
    def __init__(self, model_dir: Path, out_dir: Path, override, priors):
        self.dir, self.out, self.override, self.priors = model_dir, out_dir, override or {}, priors
        self.notes = []

    def run(self):
        gltf = self.dir / 'gltf' / 'scene.gltf'
        self.credit = read_credit(self.dir)
        if self.credit['license'] != 'CC-BY-4.0':
            return {'status': 'refused-license', 'license': self.credit['license']}
        self.kind = self.override.get('kind') or model_kind(self.credit['title'])
        scene = self.scene = Scene(gltf)
        scene.uniform_skin = self.override.get('skinScale') == 'uniform'
        for k in range(len(scene.doc.get('skins', []))):
            cols = np.linalg.norm(scene.skin_matrices(k)[:, :3, :3], axis=1)
            spread = float((cols.max(1) / cols.min(1)).max())
            if spread > 1.02:
                self.notes.append(f'skin anisotropy {spread:.2f} (skinScale)')
        renames = self.override.get('names', {})
        for node in scene.nodes:
            if node.get('name') in renames:
                node['name'] = renames.pop(node['name'])
        if renames:
            raise ValueError(f'override names: no source nodes {sorted(renames)}')
        names = self.override.get('categories', {})
        overrides = {k: CATEGORIES.index(v) for k, v in names.items()}
        if self.kind == 'gun':
            categories, notes = node_categories(scene, overrides, guard=0.6)
            self.notes += notes
        else:
            categories = {s: (BODY, -1) for s in range(len(scene.nodes))}
        self.meshes = []
        for slot in scene.mesh_slots():
            for i, prim in enumerate(scene.doc['meshes'][scene.nodes[slot]['mesh']]['primitives']):
                if prim.get('mode', 4) == 4:
                    self.meshes.append(Mesh(scene, slot, i, prim, categories))
                else:
                    self.notes.append(f'dropped mode {prim["mode"]} primitive on {scene.nodes[slot].get("name")!r}')
        self.regions(categories)
        if self.kind == 'gun':
            split_geometry(scene, self.meshes, self.notes)
        body = [m.tris(m.category == BODY) for m in self.meshes]
        samples = surface_samples(body)
        if not len(samples):
            raise ValueError('no body geometry left after the split')
        self.orient(samples, categories)
        canonical = transform(self.matrix, samples)
        self.items = self.collect_items()
        self.frames = self.guess_frames(canonical) if self.kind in ('gun', 'optic') else {}
        written = self.write()
        return {'status': 'ok', 'kind': self.kind, 'files': written, 'orientation': self.orientation,
                'length': round(float(np.ptp(canonical[:, 2])), 4),
                'parts': [{k: v for k, v in item.items() if k not in ('meshes', 'frame')} for item in self.items],
                'frames': {name: method for name, (_, method, _, _) in self.frames.items()},
                'notes': self.notes}

    def regions(self, categories):
        """Override `regions` [{node, box: source world [[x, y, z], [x, y, z]], category, with}]: `node`'s triangles
        inside the box -> `category`, one item with node `with` (per-material bakes: AUG floorplate in the body); no
        `with` => own item (magazine welded into the receiver mesh)."""
        for k, region in enumerate(self.override.get('regions', [])):
            lo, hi = np.asarray(region['box'], float)
            cat = CATEGORIES.index(region['category'])
            if 'with' in region:
                key = next(s for s, n in enumerate(self.scene.nodes) if n.get('name') == region['with'])
                if categories[key][0] != cat:
                    raise ValueError(f'region with {region["with"]!r}: not {region["category"]}')
                item = categories[key][1]
            else:
                item = -2 - k
            hits = 0
            for m in self.meshes:
                if self.scene.nodes[m.slot].get('name') == region['node']:
                    inside = np.all((m.tris() >= lo) & (m.tris() <= hi), axis=(1, 2))
                    m.category[inside], m.item[inside] = cat, item
                    hits += int(inside.sum())
            if not hits:
                raise ValueError(f'region {region}: no triangles')

    def orient(self, samples, categories):
        origin = (samples.min(0) + samples.max(0)) / 2
        if self.kind in ('gun', 'optic'):
            named = []
            for slot, node in enumerate(self.scene.nodes):
                s = norm_name(node.get('name'))
                sign = 1 if FRONT_RE.search(s) else -1 if REAR_RE.search(s) else 0
                if sign and categories.get(slot, (BODY,))[0] == BODY:
                    pts = [m.points for m in self.meshes if m.slot in set(self.scene.subtree(slot))]
                    named.append((np.concatenate(pts).mean(0) if pts else self.scene.world[slot][:3, 3], sign))
            forward, up, confidence, votes = orient(samples, named, self.kind)
        else:
            forward, up, confidence, votes = np.array([0, 0, -1.0]), np.array([0, 1.0, 0]), None, {}
        method = 'guess' if self.kind in ('gun', 'optic') else 'source'
        if 'forward' in self.override:
            forward, method = axis_vector(self.override['forward']), 'override'
        if 'up' in self.override:
            up, method = axis_vector(self.override['up']), 'override'
        if abs(forward @ up) > 1e-9:
            raise ValueError(f'forward {axis_text(forward)} and up {axis_text(up)} not perpendicular')
        self.matrix = canonical_matrix(forward, up, origin)
        if 'pitch' in self.override:  # source modelled tilted: deg about canonical +X
            t = np.radians(self.override['pitch'])
            turn = np.eye(4)
            turn[1:3, 1:3] = [[np.cos(t), -np.sin(t)], [np.sin(t), np.cos(t)]]
            self.matrix = turn @ self.matrix
        self.orientation = {'forward': axis_text(forward), 'up': axis_text(up), 'method': method,
                            'confidence': None if confidence is None else round(float(confidence), 3),
                            'votes': votes}

    def collect_items(self):
        items = {}
        for m in self.meshes:
            for cat in np.unique(m.category):
                if cat == BODY:
                    continue
                for key in np.unique(m.item[m.category == cat]):
                    mask = (m.category == cat) & (m.item == key)
                    item = items.setdefault((int(cat), int(key)), {
                        'category': CATEGORIES[cat], 'method': m.method, 'nodes': [], 'meshes': []})
                    item['meshes'].append((m, mask))
                    name = self.scene.nodes[m.slot].get('name', '')
                    if name not in item['nodes']:
                        item['nodes'].append(name)
        merge = {CATEGORIES.index(c) for c in self.override.get('merge', [])}
        for cat in merge:
            groups = [k for k in sorted(items) if k[0] == cat]
            for k in groups[1:]:
                items[groups[0]]['meshes'] += items.pop(k)['meshes']
        out = []
        counters = {}
        cell = contact_cell(self.meshes) if items else 1.0
        body = voxels(np.concatenate([m.tris(m.category == BODY) for m in self.meshes]), cell)
        for (cat, key), group in sorted(items.items()):
            for meshes in [group['meshes']] if cat in merge else separate(group['meshes'], cell, cat == ROUND):
                n = counters[cat] = counters.get(cat, 0) + 1
                item = {**group, 'nodes': [], 'meshes': meshes, 'name': f'{CATEGORIES[cat]}_{n}'}
                for m, _ in meshes:
                    name = self.scene.nodes[m.slot].get('name', '')
                    if name not in item['nodes']:
                        item['nodes'].append(name)
                tris = np.concatenate([m.tris(mask) for m, mask in meshes])
                points = transform(self.matrix, tris.reshape(-1, 3))
                item['bounds'] = [np.round(points.min(0), 5).tolist(), np.round(points.max(0), 5).tolist()]
                touching = np.isin(voxels(tris, cell, dilate=True), body).any()
                item['placement'] = 'loose' if item['method'] == 'loose' or not touching else 'attached'
                item['triangles'] = int(sum(mask.sum() for _, mask in meshes))
                if key >= 0 and item['method'] in ('name', 'joint'):
                    item['root'] = self.scene.nodes[key].get('name', '')
                item['frame'] = self.part_frame(item, points)
                item['file'] = f'parts/{item["name"]}.glb'
                shape = np.sort(np.ptp(points, axis=0))
                item['_twin'] = (cat, item['triangles'], shape)
                same = next((o for o in out if o['_twin'][:2] == item['_twin'][:2]
                             and np.abs(o['_twin'][2] - shape).max() <= 0.01 * np.linalg.norm(shape)), None)
                if same is not None:
                    item['sameAs'] = same.get('sameAs', same['name'])
                out.append(item)
        for item in out:
            del item['_twin']
        return out

    def part_frame(self, item, points):
        """Part file origin in the body frame: magazine top centre, optic bottom centre, round base, prop centre."""
        lo, hi = points.min(0), points.max(0)
        m = np.eye(4)
        if item['category'] == 'round':
            return round_frame(points.reshape(-1, 3, 3))
        m[:3, 3] = ((lo[0] + hi[0]) / 2, hi[1] if item['category'] == 'magazine' else lo[1] if
                    item['category'] == 'optic' else (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2)
        return m

    def guess_frames(self, canonical):
        """name -> (canonical matrix, method, role, interface)."""
        profile = Profile(canonical)
        frames = {}
        muzzle = np.eye(4)
        muzzle[:3, 3] = (profile.bore[0], profile.bore[1], profile.zmin)
        if self.kind == 'optic':
            rear = profile.slab(profile.zmax)
            eye = np.eye(4)
            eye[:3, 3] = ((rear[:, 0].min() + rear[:, 0].max()) / 2, (rear[:, 1].min() + rear[:, 1].max()) / 2,
                          profile.zmax)
            mount = np.eye(4)
            mount[:3, 3] = ((canonical[:, 0].min() + canonical[:, 0].max()) / 2, canonical[:, 1].min(),
                            (profile.zmin + profile.zmax) / 2)
            return {'ma_mount': (mount, 'bounds bottom centre', 'mount', None),
                    'guess_sight_eye': (eye, 'rear slab centre; sight_eye role needs a sight_lens mesh pair', None, None)}
        frames['ma_muzzle'] = (muzzle, 'front slab centre', 'muzzle', None)
        mags = [i for i in self.items if i['category'] == 'magazine' and i['placement'] == 'attached']
        mag_z = None
        shift = np.eye(4)
        shift[:3, 3] = -muzzle[:3, 3]
        local = Profile(transform(shift, canonical))
        local.bore = (0.0, 0.0)
        if mags:
            lo, hi = (np.asarray(v) for v in mags[0]['bounds'])
            socket = np.eye(4)
            socket[:3, 3] = ((lo[0] + hi[0]) / 2, hi[1], (lo[2] + hi[2]) / 2)
            frames['ma_mag_socket'] = (socket, f'{mags[0]["name"]} top centre', 'mag_socket', None)
            mag_z = socket[2, 3] - muzzle[2, 3]
        prior = self.priors.get(gun_class(profile))
        if prior is None:
            self.notes.append(f'no {gun_class(profile)} priors')
            return frames
        predicted = predict(local, prior, mag_z, gun_class(profile) == 'pistol')
        post = sight_post(local)
        if post is not None:
            for role in ('sight_front', 'sight_rear', 'cheek'):
                if role in predicted:
                    m = predicted[role][0].copy()
                    m[1, 3] = post[1]
                    if role == 'sight_front':
                        m[2, 3] = post[0]
                    elif role == 'sight_rear':
                        m[2, 3] = max(m[2, 3], post[0] + 0.1 * local.length)
                    predicted[role] = (m, 'front post' if role == 'sight_front' else predicted[role][1] + ' y:post')
        for role, (m, method) in predicted.items():
            role, _, interface = role.partition(':')
            m = np.linalg.inv(shift) @ m
            frames[f'ma_{role}' + (f'_{interface}' if interface else '')] = (m, method, role, interface or None)
        optics = [i for i in self.items if i['category'] == 'optic' and i['placement'] == 'attached']
        if optics:
            lo, hi = (np.asarray(v) for v in optics[0]['bounds'])
            m = np.eye(4)
            m[:3, 3] = ((lo[0] + hi[0]) / 2, lo[1], (lo[2] + hi[2]) / 2)
            frames['ma_mount_socket_sight'] = (m, f'{optics[0]["name"]} bottom centre', 'mount_socket', 'sight')
        self.class_ = gun_class(profile)
        return frames

    # ------------------------------------------------------------------------------------------------ writing

    def write(self):
        slug = self.dir.name
        self.out.mkdir(parents=True, exist_ok=True)
        files = {f'{slug}.glb': self.body_glb()}
        for item in self.items:
            files[item['file']] = self.part_glb(item)
        files['ATTRIBUTION.txt'] = (self.credit['credit'] + '\n').encode()
        parts = self.out / 'parts'
        for stale in [self.out / f'{slug}.parts.glb', *(parts.glob('*.glb') if parts.exists() else [])]:
            if stale.relative_to(self.out).as_posix() not in files and stale.exists():
                stale.unlink()
        if self.items:
            parts.mkdir(exist_ok=True)
        elif parts.exists():
            parts.rmdir()
        for name, data in files.items():
            tmp = self.out / (name + '.tmp')
            tmp.write_bytes(data)
            tmp.replace(self.out / name)
        preview(self.out / 'preview.png', self)
        hashes = {name: hashlib.sha256((self.out / name).read_bytes()).hexdigest() for name in [*files, 'preview.png']}
        (self.out / '.generated.json').write_text(json.dumps(hashes, indent=1) + '\n')
        return sorted(files)

    def body_glb(self):
        src, out = self.scene, Out(self.scene)
        body_masks = {(m.slot, m.index): m.category == BODY for m in self.meshes}
        keep = set()
        for root in src.roots:
            self._keep(root, body_masks, keep)
        root = out.add_node({'extras': {'mineassaultRole': 'root'}})
        stamp_credit(out.doc, root, self.credit)
        source = out.add_node({'name': 'sketchfab_source', 'matrix': self.matrix.flatten(order='F').tolist()}, root)
        remap = {}
        mesh_cache = {}

        def copy(slot, parent):
            node = src.nodes[slot]
            new = {k: v for k, v in node.items() if k in ('name', 'matrix', 'translation', 'rotation', 'scale',
                                                         'extras', 'weights')}
            ext = {k: v for k, v in (node.get('extensions') or {}).items() if k != 'KHR_lights_punctual'}
            if ext:
                new['extensions'] = ext
            if 'mesh' in node:
                prims = src.doc['meshes'][node['mesh']]['primitives']
                masks = [body_masks.get((slot, i), np.zeros(0, bool)) for i in range(len(prims))]
                key = (node['mesh'], tuple(hashlib.sha1(np.packbits(m).tobytes()).hexdigest() for m in masks))
                # override `bake`: blended skin baked per dominant joint as well (rest pose, joints never animated)
                if 'skin' in node and (self.override.get('bake') or all(
                        self.scene.skin_weights(p)[1].max(1).min() == 1.0 for p, m in zip(prims, masks)
                        if m.any() and 'JOINTS_0' in p['attributes'])):
                    rigid.append((slot, prims, masks))
                elif any(m.any() for m in masks):
                    if key not in mesh_cache:
                        mesh = {'primitives': [out.primitive(p, src.triangles(p)[m]) for p, m in zip(prims, masks)
                                               if m.any()]}
                        name = src.doc['meshes'][node['mesh']].get('name')
                        if name:
                            mesh['name'] = name
                        out.doc['meshes'].append(mesh)
                        mesh_cache[key] = len(out.doc['meshes']) - 1
                    new['mesh'] = mesh_cache[key]
                    if 'skin' in node:
                        new['skin'] = node['skin']
            remap[slot] = out.add_node(new, parent)
            for child in node.get('children', []):
                if child in keep:
                    copy(child, remap[slot])

        rigid = []
        for slot in src.roots:
            if slot in keep:
                copy(slot, source)
        for slot, prims, masks in rigid:
            self._rigid_skin(out, slot, prims, masks, remap)
        for skin in src.doc.get('skins', []) if any('skin' in n for n in out.doc['nodes']) else []:
            entry = {'joints': [remap[j] for j in skin['joints']]}
            if 'inverseBindMatrices' in skin:
                entry['inverseBindMatrices'] = out.copy_accessor(skin['inverseBindMatrices'])
            if 'skeleton' in skin and skin['skeleton'] in remap:
                entry['skeleton'] = remap[skin['skeleton']]
            out.doc.setdefault('skins', []).append(entry)
        for node in out.doc['nodes']:
            if 'skin' in node and 'mesh' not in node:
                del node['skin']
        for anim in src.doc.get('animations', []):
            channels, samplers = [], []
            for ch in anim['channels']:
                target = ch['target'].get('node')
                if target not in remap:
                    continue
                sampler = anim['samplers'][ch['sampler']]
                samplers.append({'input': out.copy_accessor(sampler['input']),
                                 'output': out.copy_accessor(sampler['output']),
                                 'interpolation': sampler.get('interpolation', 'LINEAR')})
                channels.append({'sampler': len(samplers) - 1, 'target': {**ch['target'], 'node': remap[target]}})
            if channels:
                entry = {'channels': channels, 'samplers': samplers}
                if anim.get('name'):
                    entry['name'] = anim['name']
                out.doc.setdefault('animations', []).append(entry)
        for name, (m, method, role, interface) in self.frames.items():
            out.add_node(frame_node(name, m, role, interface, method), root)
        return out.encode()

    def _rigid_skin(self, out, slot, prims, masks, remap):
        """Skinned mesh, every vertex on one joint => static mesh per joint, child of that joint."""
        src = self.scene
        node = src.nodes[slot]
        skin_joints = np.asarray(src.doc['skins'][node['skin']]['joints'])
        by_joint = {}
        for index, (prim, mask) in enumerate(zip(prims, masks)):
            if not mask.any():
                continue
            joints, weights = src.skin_weights(prim)
            dominant = skin_joints[joints[np.arange(len(joints)), weights.argmax(1)]]
            triangles = src.triangles(prim)[mask]
            vote = dominant[triangles[:, 0]]
            for joint in np.unique(vote):
                by_joint.setdefault(int(joint), []).append((prim, triangles[vote == joint]))
        for joint, pieces in by_joint.items():
            local = np.linalg.inv(src.world[joint])
            mesh = {'primitives': []}
            for prim, triangles in pieces:
                matrices = np.einsum('ij,vjk->vik', local, src.vertex_matrices(slot, prim))
                normal = np.linalg.inv(matrices[:, :3, :3]).transpose(0, 2, 1)
                positions = np.einsum('vij,vj->vi', matrices[:, :3, :3], src.floats(prim['attributes']['POSITION'])) \
                    + matrices[:, :3, 3]
                mesh['primitives'].append(out.primitive(prim, triangles, (positions, normal)))
            out.doc['meshes'].append(mesh)
            out.add_node({'name': f"{node.get('name', 'mesh')}.{src.nodes[joint].get('name', joint)}",
                          'mesh': len(out.doc['meshes']) - 1}, remap[joint])

    def _keep(self, slot, body_masks, keep):
        """Kept: joints, animated nodes, nodes with body geometry, ancestors of kept, plain source empties."""
        node = self.scene.nodes[slot]
        kept_child = False
        for child in node.get('children', []):
            kept_child |= self._keep(child, body_masks, keep)
        has_body = 'mesh' in node and any(body_masks.get((slot, i), np.zeros(0, bool)).any() for i in
                                          range(len(self.scene.doc['meshes'][node['mesh']]['primitives'])))
        lost = 'mesh' in node or 'camera' in node or 'KHR_lights_punctual' in (node.get('extensions') or {}) \
            or bool(node.get('children'))
        animated = any(ch['target'].get('node') == slot for a in self.scene.doc.get('animations', [])
                       for ch in a['channels'])
        if kept_child or has_body or slot in self.scene.joints or animated or not lost:
            keep.add(slot)
            return True
        return False

    def part_glb(self, item):
        """One object; geometry baked in its own frame (item['frame'] = that frame in the body file's root frame)."""
        out = Out(self.scene)
        root = out.add_node({'extras': {'mineassaultRole': 'root'}})
        stamp_credit(out.doc, root, self.credit)
        local = np.linalg.inv(item['frame']) @ self.matrix
        prims = []
        for m, mask in item['meshes']:
            matrices = np.einsum('ij,vjk->vik', local, m.matrices)
            normal = np.linalg.inv(matrices[:, :3, :3]).transpose(0, 2, 1)
            positions = np.einsum('vij,vj->vi', matrices[:, :3, :3], self.scene.floats(m.prim['attributes']['POSITION'])) \
                + matrices[:, :3, 3]
            prims.append(out.primitive(m.prim, m.triangles[mask], (positions, normal)))
        out.doc['meshes'].append({'name': item['name'], 'primitives': prims})
        extras = {'sketchfabPart': item['category'], 'placement': item['placement'], 'detectedBy': item['method'],
                  'sourceNodes': item['nodes'], 'bodyFrame': item['frame'].flatten(order='F').tolist()}
        if 'sameAs' in item:
            extras['sameAs'] = item['sameAs']
        out.add_node({'name': item['name'], 'mesh': 0, 'extras': extras}, root)
        if item['category'] in ('magazine', 'optic'):
            out.add_node(frame_node('ma_mount', np.eye(4), 'mount', method='magazine top centre'
                                    if item['category'] == 'magazine' else 'bottom centre'), root)
        return out.encode()


# ---------------------------------------------------------------------------------------------------- preview

def preview(path, model):
    import matplotlib
    matplotlib.use('Agg')
    import matplotlib.pyplot as plt
    from matplotlib.collections import PolyCollection

    groups = [(None, [transform(model.matrix, m.tris(m.category == BODY).reshape(-1, 3)).reshape(-1, 3, 3)
                      for m in model.meshes])]
    for item in model.items:
        groups.append((PART_COLOURS[CATEGORIES.index(item['category'])],
                       [transform(model.matrix, m.tris(mask).reshape(-1, 3)).reshape(-1, 3, 3)
                        for m, mask in item['meshes']]))
    fig, axes = plt.subplots(2, 1, figsize=(9, 7))
    light = np.array([0.3, 0.8, 0.5]) / np.linalg.norm([0.3, 0.8, 0.5])
    for ax, (h, v, depth, flip) in zip(axes, ((2, 1, 0, 1), (2, 0, 1, -1))):
        polys, colours, depths = [], [], []
        for colour, sets in groups:
            for t in sets:
                if not len(t):
                    continue
                n = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])
                n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
                shade = 0.45 + 0.55 * np.abs(n @ light)
                base = np.array(matplotlib.colors.to_rgb(colour or '#b4b4b4'))
                polys.append(np.stack([-t[:, :, h], flip * t[:, :, v]], axis=2))
                colours.append(np.clip(shade[:, None] * base, 0, 1))
                depths.append(t[:, :, depth].mean(1))
        if polys:
            order = np.argsort(np.concatenate(depths))
            ax.add_collection(PolyCollection(np.concatenate(polys)[order], facecolors=np.concatenate(colours)[order],
                                             edgecolors='none'))
        for name, (m, _, _, _) in model.frames.items():
            p = m[:3, 3]
            ax.plot(-p[h], flip * p[v], 'o', color='#d02020', ms=4)
            ax.annotate(name.split('_', 1)[1], (-p[h], flip * p[v]), fontsize=6, color='#901010', xytext=(2, 2),
                        textcoords='offset points')
        ax.autoscale()
        ax.set_aspect('equal')
        ax.set_xticks([])
        ax.set_yticks([])
    o = model.orientation
    axes[0].set_title(f'{model.dir.name}  [{model.kind}]  fwd {o["forward"]} up {o["up"]} conf {o["confidence"]}  '
                      f'(forward ->)', fontsize=8)
    axes[1].set_title('top (right side down)', fontsize=7)
    fig.tight_layout()
    fig.savefig(path, dpi=80)
    plt.close(fig)


def contact_sheets(out_root: Path, rows):
    from PIL import Image, ImageDraw
    sheets = out_root / 'sheets'
    sheets.mkdir(exist_ok=True)
    for old in sheets.glob('sheet_*.png'):
        old.unlink()
    pngs = [out_root / r['model'] / 'preview.png' for r in rows if (out_root / r['model'] / 'preview.png').exists()]
    per, cols, cell = 12, 3, (540, 420)
    for page in range(0, len(pngs), per):
        sheet = Image.new('RGB', (cols * cell[0], ((min(per, len(pngs) - page) + cols - 1) // cols) * cell[1]), 'white')
        for i, png in enumerate(pngs[page:page + per]):
            img = Image.open(png).convert('RGB')
            img.thumbnail(cell)
            sheet.paste(img, ((i % cols) * cell[0], (i // cols) * cell[1]))
        ImageDraw.Draw(sheet).text((4, 4), f'{page + 1}-{page + per}', fill='black')
        sheet.save(sheets / f'sheet_{page // per + 1:02d}.png')


# ---------------------------------------------------------------------------------------------------- driver

def edited(out_dir: Path):
    record = out_dir / '.generated.json'
    if not record.exists():
        return [p.name for p in out_dir.glob('*') if p.is_file()] if out_dir.exists() else []
    hashes = json.loads(record.read_text())
    return [name for name, digest in hashes.items()
            if (out_dir / name).exists() and hashlib.sha256((out_dir / name).read_bytes()).hexdigest() != digest]


def job(task):
    model_dir, out_dir, override, priors, force = task
    row = {'model': model_dir.name}
    if not (model_dir / 'gltf' / 'scene.gltf').exists():
        return {**row, 'status': 'missing-gltf'}
    changed = edited(out_dir)
    if changed and not force:
        return {**row, 'status': 'kept-edited', 'edited': changed}
    try:
        return {**row, **Model(model_dir, out_dir, override, priors).run()}
    except Exception as error:  # one broken download must not stop the creator run
        return {**row, 'status': 'error', 'error': f'{type(error).__name__}: {error}'}


def run_prepare(args):
    src = args.src or SKETCH / f'sketchfab_{args.creator.lower()}'
    out_root = args.out or SKETCH / f'prepared_{args.creator.lower()}'
    if not src.is_dir():
        sys.exit(f'{src}: no such creator folder')
    models = sorted(p for p in src.iterdir() if p.is_dir())
    for model_dir in models:
        attribution = model_dir / 'ATTRIBUTION.txt'
        if attribution.exists():
            user = re.fullmatch(r'by (.+) \((\S+)\)', attribution.read_text().splitlines()[1]).group(1)
            if user.lower() != args.creator.lower():
                sys.exit(f'{model_dir}: credited to {user}, not {args.creator}; one creator per run')
    if args.only:
        models = [m for m in models if m.name in set(args.only)]
    overrides_path = out_root / 'overrides.json'
    overrides = json.loads(overrides_path.read_text()) if overrides_path.exists() else {}
    unknown = set(overrides) - {m.name for m in models}
    if unknown and not args.only:
        sys.exit(f'{overrides_path}: unknown models {sorted(unknown)}')
    priors = build_priors()
    tasks = [(m, out_root / m.name, overrides.get(m.name), priors, args.force) for m in models]
    out_root.mkdir(parents=True, exist_ok=True)
    with Pool(args.workers) as pool:
        rows = []
        for row in pool.imap(job, tasks):
            rows.append(row)
            print(f'{row["model"]}: {row["status"]}' + (f' {row.get("error", "")}' if row['status'] == 'error' else ''),
                  flush=True)
    report = out_root / 'report.jsonl'
    previous = {}
    if args.only and report.exists():
        previous = {r['model']: r for r in map(json.loads, report.read_text().splitlines())}
    previous.update({r['model']: r for r in rows})
    report.write_text(''.join(json.dumps(r, ensure_ascii=False) + '\n' for _, r in sorted(previous.items())))
    contact_sheets(out_root, [r for _, r in sorted(previous.items()) if r['status'] == 'ok'])
    status = {}
    for r in previous.values():
        status[r['status']] = status.get(r['status'], 0) + 1
    print(f'{out_root}: {status}')


# ---------------------------------------------------------------------------------------------------- variants

TITLE_NOISE = re.compile(r'\b(low[\s-]?poly|cube|rifle|gun|pistol|sniper|submachine|machine|precision|marksman)\b'
                         r'|\(.*?\)|["\']', re.I)
MAKERS = {'fn', 'hk', 'h&k', 'heckler', 'koch', 'colt', 'sig', 'sauer', 'beretta', 'izhmash', 'kalashnikov', 'cz',
          'steyr', 'ruger', 'smith', 'wesson', 's&w', 'walther', 'glock', 'barrett', 'remington', 'winchester',
          'mossberg', 'benelli', 'franchi', 'iwi', 'imi', 'kac', 'magpul', 'zastava', 'norinco', 'taurus', 'kel',
          'tec', 'keltec', 'kel-tec', 'armalite', 'daewoo', 'howa', 'pgm', 'desert', 'tech', 'the'}
FAMILIES = (
    ('AK / Kalashnikov', r'^(ak|aks|akm|akms|akmsu|aek|an94|rpk|saiga|vepr|mpi|zastava m70|m70|m76|pap|wac|ak\d)'),
    ('AR-15 / AR-10', r'^(ar ?1[05]|m4|m16|car ?15|hk ?416|c[78]|sr ?25|m110|mk ?1[28]|dd|bcm|stm|uar|lr ?300|m5 scw'
                      r'|ar ?57|mk47|ar ?18|adar)'),
    ('Glock', r'^g ?\d{2}\b'),
    ('SCAR', r'scar'),
    ('MP5 / HK SMG', r'^mp ?5|^mp ?7|^ump'),
    ('G3 / HK roller', r'^g ?3\b|^hk ?33|^sl ?8|^g ?36|^hk ?433|^xm8|^mr ?762|^hk ?417'),
    ('1911', r'1911|m45a1'),
    ('SVD / Dragunov', r'svd|dragunov|svu|svch|svdk|svds'),
    ('FAL', r'fal\b'),
    ('Mosin / Kar98 / Mauser bolt', r'mosin|kar ?98|k98|gewehr ?98|karabiner'),
    ('MG42 / MG3', r'^mg ?42|^mg ?3\b'),
    ('Garand / M14', r'garand|^m ?14\b|^m ?21\b|mk ?14'),
    ('RPG-7', r'rpg ?7'),
    ('SPAS-12', r'spas'),
    ('Makarov', r'makarov|^pm\b|^pmm\b'),
    ('Python / Colt revolvers', r'python|anaconda|^1860'),
    ('SIG 55x', r'sg ?55\d|^sig ?5'),
)
CALIBER_CODES = {'55645': '5.56x45', '54539': '5.45x39', '76239': '7.62x39', '76251': '7.62x51', '76254': '7.62x54R',
                 '919': '9x19', '918': '9x18', '1270n1': '12/70', '1276': '12/76', '45acp': '.45 ACP'}
CALIBER_ALIASES = {'7.62x54': '7.62x54R', '12x70': '12/70', '12x76': '12/76'}
CALIBER_RE = re.compile(r'(\d+(?:\.\d+)?)\s*[x×]\s*(\d{2,3})\s*(r\b)?|\.?(\d{2,3})\s*acp|(\d+)\s*gauge')


def title_key(title):
    s = TITLE_NOISE.sub(' ', title.lower())
    s = re.sub(r'(?<=[a-z0-9])[-.](?=[a-z0-9])', '', s)
    tokens = [t for t in re.split(r'[^a-z0-9&]+', s) if t and t not in MAKERS]
    return ' '.join(sorted(tokens)), ' '.join(tokens)


FAMILY_EXCLUDE = {'Glock': r'\bhk\b|h&k', 'AR-15 / AR-10': r'benelli|m45a1', '1911': r'benelli'}


def family(spaced, title):
    return next((name for name, pattern in FAMILIES if re.search(pattern, spaced)
                 and not re.search(FAMILY_EXCLUDE.get(name, '$^'), title.lower())), None)


def caliber(name):
    s = norm_name(name)
    code = re.match(r'^\.?(\d{3,5}(?:n\d)?|\d+acp)', s)
    if code and code.group(1) in CALIBER_CODES:
        return CALIBER_CODES[code.group(1)]
    m = CALIBER_RE.search(s)
    if not m:
        return None
    if m.group(1):
        text = f'{m.group(1)}x{m.group(2)}'
        return CALIBER_ALIASES.get(text, text + ('R' if m.group(3) else ''))
    return f'.{m.group(4)} ACP' if m.group(4) else f'{m.group(5)} gauge'


def run_variants(args):
    models = []
    for report in sorted(SKETCH.glob('prepared_*/report.jsonl')):
        creator = report.parent.name.removeprefix('prepared_')
        for row in map(json.loads, report.read_text().splitlines()):
            if row['status'] != 'ok':
                continue
            title = read_credit(SKETCH / f'sketchfab_{creator}' / row['model'])['title']
            key, spaced = title_key(title)
            models.append({**row, 'creator': creator, 'title': title, 'key': key, 'family': family(spaced, title)})
    lines = ['# Sketchfab variants', '',
             f'Generated by `tools/sketchfab_prepare.py variants` from {len({m["creator"] for m in models})} '
             f'prepared creators ({len(models)} models). Pick one per group before import.', '']

    def link(m):
        return f'{m["title"]} ({m["creator"]}, `prepared_{m["creator"]}/{m["model"]}`)'

    same = {}
    for m in models:
        same.setdefault((m['kind'], m['key']), []).append(m)
    groups = sorted(((k, v) for k, v in same.items() if len(v) > 1), key=lambda kv: (-len(kv[1]), kv[0]))
    lines += ['## Same model, several authors / versions', '', '| model | kind | n | variants |', '|---|---|---:|---|']
    for (kind, key), members in groups:
        lines.append(f'| {members[0]["title"]} | {kind} | {len(members)} | '
                     + '<br>'.join(link(m) for m in members) + ' |')
    fams = {}
    for m in models:
        if m['family'] and m['kind'] == 'gun':
            fams.setdefault(m['family'], []).append(m)
    lines += ['', '## Gun families', '', '| family | n | creators | models |', '|---|---:|---|---|']
    for name, members in sorted(fams.items(), key=lambda kv: -len(kv[1])):
        creators = ', '.join(sorted({m['creator'] for m in members}))
        lines.append(f'| {name} | {len(members)} | {creators} | ' + ', '.join(m['title'] for m in members) + ' |')
    rounds, unknown_rounds, mags, optics = {}, [], {}, []
    for m in models:
        for part in m.get('parts', []):
            if part['category'] == 'round':
                cal = next((c for c in map(caliber, [part.get('root', '')] + part['nodes']) if c), None)
                (rounds.setdefault(cal, []) if cal else unknown_rounds).append(m)
            elif part['category'] == 'magazine':
                mags.setdefault(m['family'] or m['title'], []).append((m, part))
            elif part['category'] == 'optic':
                optics.append((m, part))
    lines += ['', '## Rounds by calibre (split parts)', '', '| calibre | parts | models |', '|---|---:|---|']
    for cal, members in sorted(rounds.items(), key=lambda kv: -len(kv[1])):
        titles = sorted({f'{m["title"]} ({m["creator"]})' for m in members})
        lines.append(f'| {cal} | {len(members)} | ' + ', '.join(titles) + ' |')
    if unknown_rounds:
        titles = sorted({f'{m["title"]} ({m["creator"]})' for m in unknown_rounds})
        lines.append(f'| unnamed | {len(unknown_rounds)} | ' + ', '.join(titles) + ' |')
    lines += ['', '## Magazines (split parts) per gun family', '', '| gun / family | parts | from |', '|---|---:|---|']
    singles = 0
    for name, entries in sorted(mags.items(), key=lambda kv: -len(kv[1])):
        if len({m['model'] for m, _ in entries}) < 2:
            singles += 1
            continue
        lines.append(f'| {name} | {len(entries)} | '
                     + ', '.join(sorted({f'{m["title"]} ({m["creator"]})' for m, _ in entries})) + ' |')
    lines.append(f'\n{singles} single-model guns also carry split magazines (`report.jsonl` parts).')
    lines += ['', '## Optics', '', '| optic | source |', '|---|---|']
    for m in models:
        if m['kind'] == 'optic':
            lines.append(f'| {m["title"]} | standalone, {link(m)} |')
    for m, part in optics:
        lines.append(f'| {part.get("root") or part["name"]} | attached to {link(m)} |')
    out = SKETCH / 'VARIANTS.md'
    out.write_text('\n'.join(lines) + '\n')
    print(f'{out}: {len(groups)} same-model groups, {len(fams)} families, {len(rounds)} calibres')


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='command', required=True)
    prep = sub.add_parser('prepare', help='process one creator folder')
    prep.add_argument('creator', help='Sketchfab username, e.g. DU1701')
    prep.add_argument('--src', type=Path, default=None)
    prep.add_argument('--out', type=Path, default=None)
    prep.add_argument('--only', nargs='+', default=None, help='model folder names')
    prep.add_argument('--workers', type=int, default=max(1, (os.cpu_count() or 2) // 2))
    prep.add_argument('--force', action='store_true', help='overwrite hand-edited outputs')
    prep.set_defaults(func=run_prepare)
    ver = sub.add_parser('verify', help='check credit carriers in GLB/glTF files')
    ver.add_argument('files', nargs='+', type=Path)
    ver.add_argument('--restore', action='store_true')
    ver.set_defaults(func=run_verify)
    var = sub.add_parser('variants', help='cross-creator duplicates -> ../skech-models/VARIANTS.md')
    var.set_defaults(func=run_variants)
    args = ap.parse_args()
    args.func(args)


if __name__ == '__main__':
    main()
