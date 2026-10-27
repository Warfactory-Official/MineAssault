"""Integrated gun bipod -> `bipod` attachment, in place on the baked pack.

Clamp + legs of the gun GLB (nodes named `bipod`, legs = targets of its `bipod` clip) keep their root-space geometry
and gun model units (`hostUnits`); gun loses nodes, clip, `bipod` flag and gains `mount_socket` `bipod` at the hinge
frame + slot. Idempotent: gun without a `bipod` clip => skipped."""
from __future__ import annotations

import copy
import json
from pathlib import Path
import re

import numpy as np

from glb_format import BIN, chunks, encode
from malib.glbedit import Glb
from malib.gltf import compose, decompose

CONTENT = Path(__file__).resolve().parents[2] / 'content/packs'
ATTACHMENTS = 'ma_attachments'
BIPOD = re.compile('bipod', re.I)
MASS_KG = 0.4


def local(node) -> np.ndarray:
    if 'matrix' in node:
        return np.array(node['matrix'], float).reshape(4, 4).T
    return compose(node.get('translation', [0, 0, 0]), node.get('rotation', [0, 0, 0, 1]), node.get('scale', [1, 1, 1]))


def world(g: Glb, slot: int, root: int) -> np.ndarray:
    """Node -> gun root space (root itself excluded)."""
    parents = g.parents()
    m = np.eye(4)
    while slot != root and slot >= 0:
        m = local(g.nodes[slot]) @ m
        slot = parents[slot]
    return m


def descendants(g: Glb, slot: int) -> list[int]:
    out = [slot]
    for child in g.nodes[slot].get('children', []):
        out += descendants(g, child)
    return out


def role(node) -> str | None:
    return (node.get('extras') or {}).get('mineassaultRole')


class Parts:
    """Gun bipod nodes: `legs` {left, right}, static clamp `bases`, hinge `frame`, every node of them in `all`."""

    def __init__(self, g: Glb):
        self.g = g
        clip = next((a for a in g.doc.get('animations', []) if a['name'] == 'bipod'), None)
        self.root = g.doc['scenes'][0]['nodes'][0]
        self.frame = next((i for i, n in enumerate(g.nodes) if role(n) == 'bipod'), None)
        if clip is None or self.frame is None:
            raise LookupError('no bipod clip / frame')
        targets = sorted({c['target']['node'] for c in clip['channels']})
        self.legs = {}
        for leg in targets:
            sides = {role(g.nodes[d]) for d in descendants(g, leg)} & {'bipod_left_contact', 'bipod_right_contact'}
            if len(sides) != 1:
                raise ValueError(f'{g.path}: leg {g.nodes[leg].get("name")} has {len(sides)} contacts')
            self.legs['left' if 'bipod_left_contact' in sides else 'right'] = leg
        if sorted(self.legs) != ['left', 'right']:
            raise ValueError(f'{g.path}: bipod clip drives {len(targets)} nodes, expected left + right legs')
        inside = {d for leg in self.legs.values() for d in descendants(g, leg)}
        self.bases = [i for i, n in enumerate(g.nodes)
                      if BIPOD.search(n.get('name') or '') and role(n) is None and i not in inside
                      and not any(BIPOD.search(g.nodes[p].get('name') or '') and p != i for p in ancestors(g, i))]
        self.all = sorted(inside | {d for b in self.bases for d in descendants(g, b)} | {self.frame})


def ancestors(g: Glb, slot: int) -> list[int]:
    parents = g.parents()
    out = []
    while parents[slot] >= 0:
        slot = parents[slot]
        out.append(slot)
    return out


class Subset:
    """New GLB doc holding copies of the referenced buffer views / accessors / materials / textures of `src`."""

    def __init__(self, src: Glb, extras: dict, image=None):
        self.src = src
        self.image = image
        self.doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py bipod-attachments',
                              **({'copyright': src.doc['asset']['copyright']} if 'copyright' in src.doc['asset']
                                 else {})},
                    'scene': 0, 'scenes': [{'nodes': [0]}], 'nodes': [{'name': 'bipod', 'children': [],
                                                                       'extras': extras}],
                    'buffers': [{'byteLength': 0}]}
        self.binary = bytearray()
        self.maps = {k: {} for k in ('bufferViews', 'accessors', 'materials', 'textures', 'images', 'samplers',
                                     'meshes')}

    def copy(self, kind: str, index: int):
        """Index of `src.<kind>[index]` in the new doc, copied (and its references) on first use."""
        done = self.maps[kind]
        if index in done:
            return done[index]
        item = copy.deepcopy(self.src.doc[kind][index])
        if kind == 'bufferViews':
            while len(self.binary) % 4:
                self.binary.append(0)
            at = item.get('byteOffset', 0)
            data = self.src.binary[at:at + item['byteLength']]
            item['buffer'], item['byteOffset'] = 0, len(self.binary)
            self.binary.extend(data)
        elif kind == 'accessors':
            if 'sparse' in item:
                raise ValueError(f'{self.src.path}: sparse accessor')
            if 'bufferView' in item:
                item['bufferView'] = self.copy('bufferViews', item['bufferView'])
        elif kind == 'images':
            if self.image is not None and 'uri' in item:
                item = self.image(item)
            if 'bufferView' in item:
                item['bufferView'] = self.copy('bufferViews', item['bufferView'])
        elif kind == 'textures':
            if 'source' in item:
                item['source'] = self.copy('images', item['source'])
            if 'sampler' in item:
                item['sampler'] = self.copy('samplers', item['sampler'])
        elif kind == 'materials':
            for holder in [item.get('pbrMetallicRoughness', {}), item]:
                for key, tex in holder.items():
                    if isinstance(tex, dict) and 'index' in tex:
                        tex['index'] = self.copy('textures', tex['index'])
        elif kind == 'meshes':
            for prim in item['primitives']:
                prim['attributes'] = {k: self.copy('accessors', v) for k, v in prim['attributes'].items()}
                if 'indices' in prim:
                    prim['indices'] = self.copy('accessors', prim['indices'])
                if 'material' in prim:
                    prim['material'] = self.copy('materials', prim['material'])
                if prim.get('targets'):
                    raise ValueError(f'{self.src.path}: morph targets')
        target = self.doc.setdefault(kind, [])
        target.append(item)
        done[index] = len(target) - 1
        return done[index]

    def node(self, slot: int, parent: int, matrix: np.ndarray | None = None) -> int:
        """Clone of src node `slot` (subtree) under `parent`; `matrix` => its local transform replaced."""
        src = self.src.nodes[slot]
        node = {k: copy.deepcopy(v) for k, v in src.items() if k not in ('children', 'mesh', 'skin')}
        if 'mesh' in src:
            node['mesh'] = self.copy('meshes', src['mesh'])
        if matrix is not None:
            for key in ('matrix', 'translation', 'rotation', 'scale'):
                node.pop(key, None)
            t, r, s = decompose(matrix)
            node['translation'] = [float(v) for v in t]
            node['rotation'] = [float(v) for v in r]
            if np.abs(s - 1).max() > 1e-9:
                node['scale'] = [float(v) for v in s]
        self.doc['nodes'].append(node)
        index = len(self.doc['nodes']) - 1
        self.doc['nodes'][parent].setdefault('children', []).append(index)
        for child in src.get('children', []):
            self.node(child, index)
        return index

    def frame(self, name: str, extras: dict, translation) -> int:
        self.doc['nodes'].append({'name': name, 'translation': [float(v) for v in translation], 'extras': extras})
        self.doc['nodes'][0]['children'].append(len(self.doc['nodes']) - 1)
        return len(self.doc['nodes']) - 1

    def encode(self) -> bytes:
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        return encode(self.doc, self.binary)


def attachment_glb(parts: Parts, image=None) -> bytes:
    g = parts.g
    root_extras = {'mineassaultRole': 'root'}
    credits = (g.nodes[parts.root].get('extras') or {}).get('credits')
    if credits:
        root_extras['credits'] = credits
    sub = Subset(g, root_extras, image)
    pivot = world(g, parts.frame, parts.root)[:3, 3]
    sub.frame('ma_mount', {'mineassaultRole': 'mount'}, pivot)
    sub.frame('ma_bipod', {'mineassaultRole': 'bipod'}, pivot)
    for i in parts.bases:
        sub.node(i, 0, world(g, i, parts.root))
    for side, leg in parts.legs.items():
        index = sub.node(leg, 0, world(g, leg, parts.root))
        sub.doc['nodes'][index].setdefault('extras', {})['mineassaultRole'] = f'bipod_leg_{side}'
    return sub.encode()


def convert(gun_glb: Path, gun_json: Path, write: bool) -> str | None:
    """-> attachment id, or None when the gun has no integrated bipod."""
    g = Glb(gun_glb)
    try:
        parts = Parts(g)
    except LookupError:
        return None
    gun = json.loads(gun_json.read_text())
    key = gun_json.stem
    ident = f'{ATTACHMENTS}:bipod_{key}'
    pack = CONTENT / ATTACHMENTS
    textures = pack / 'assets' / ATTACHMENTS / 'textures' / 'sketchfab'

    def image(item):
        """Texture file into the attachment pack's namespace."""
        name = f'bipod_{key}_{Path(item["uri"]).name}'
        if write:
            textures.mkdir(parents=True, exist_ok=True)
            (textures / name).write_bytes((gun_glb.parent / item['uri']).read_bytes())
        item['uri'] = f'../textures/sketchfab/{name}'
        item.setdefault('extras', {})['resourceLocation'] = f'{ATTACHMENTS}:textures/sketchfab/{name}'
        return item

    att = attachment_glb(parts, image)
    lang_key = f'item.{gun_json.parents[1].name}.{key}'
    if write:
        (pack / 'assets' / ATTACHMENTS / 'models' / f'bipod_{key}.glb').write_bytes(att)
        definition = {'slot': 'bipod', 'model': f'{ATTACHMENTS}:models/bipod_{key}.glb', 'display': gun['display'],
                      'massKg': MASS_KG, 'hostUnits': True}
        out = pack / 'mineassault' / ATTACHMENTS / 'attachments' / f'bipod_{key}.json'
        out.write_text(json.dumps(definition, indent=2) + '\n')
        add_lang(pack, f'item.{ATTACHMENTS}.bipod_{key}', f'{gun_name(gun_glb, lang_key, key)} Bipod')
        add_credit(pack, f'models/bipod_{key}.glb', g.doc['asset'].get('copyright', ''))
        tmp = gun_glb.with_suffix('.glb.tmp')
        tmp.write_bytes(strip_glb(gun_glb))
        tmp.replace(gun_glb)
        gun.pop('bipod', None)
        animations = gun.get('animations', {})
        animations.pop('bipod', None)
        if not animations:
            gun.pop('animations', None)
        gun['massKg'] = round(gun['massKg'] - MASS_KG, 3)
        gun.setdefault('slots', {})['bipod'] = {'accepts': [ident], 'default': ident}
        gun_json.write_text(json.dumps(gun, indent=2) + '\n')
    return ident


def strip_glb(path: Path) -> bytes:
    g = Glb(path)
    parts = Parts(g)
    pivot = world(g, parts.frame, parts.root)[:3, 3]
    g.remove(set(parts.all))
    root = g.doc['scenes'][0]['nodes'][0]
    g.doc['animations'] = [a for a in g.doc.get('animations', []) if a['name'] != 'bipod']
    if not g.doc['animations']:
        del g.doc['animations']
    local_matrix = np.eye(4)
    local_matrix[:3, 3] = pivot
    g.add_node('ma_mount_socket_bipod', root, local_matrix,
               {'mineassaultRole': 'mount_socket', 'mineassaultInterface': 'bipod'})
    return g.encode()


def gun_name(gun_glb: Path, lang_key: str, key: str) -> str:
    lang = gun_glb.parents[1] / 'lang' / 'en_us.json'
    names = json.loads(lang.read_text()) if lang.exists() else {}
    return names.get(lang_key, key.upper())


def add_lang(pack: Path, key: str, name: str):
    path = pack / 'assets' / ATTACHMENTS / 'lang' / 'en_us.json'
    text = path.read_text()
    if f'"{key}"' in text:
        return
    body = text.rstrip().removesuffix('}').rstrip()
    path.write_text(f'{body},\n "{key}": {json.dumps(name)}\n}}\n')


def add_credit(pack: Path, model: str, copyright_: str):
    path = pack / 'CREDITS.md'
    line = f'- `{model}`: {copyright_}\n'
    text = path.read_text()
    if f'`{model}`' not in text:
        path.write_text(text.rstrip('\n') + '\n' + line)


def command(guns: list[str], write: bool) -> list[str]:
    """Every default pack gun (or the named ones) with an integrated bipod -> attachment."""
    done = []
    for gun_json in sorted(CONTENT.glob('ma_defaults_*/mineassault/*/guns/*.json')):
        if guns and gun_json.stem not in guns:
            continue
        data = json.loads(gun_json.read_text())
        if not data.get('bipod'):
            continue
        ns = gun_json.parents[1].name
        pack = gun_json.parents[3]
        model = pack / 'assets' / ns / 'models' / f'{gun_json.stem}.glb'
        found = convert(model, gun_json, write)
        if found:
            done.append(found)
    return done
