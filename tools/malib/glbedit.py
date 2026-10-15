"""Editable GLB: nodes added / reparented / pruned; animation channels appended to the BIN chunk."""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from glb_format import BIN, chunks, encode
from malib.gltf import decompose


class Glb:
    def __init__(self, path):
        parts = chunks(path)
        self.path = Path(path)
        self.doc = json.loads(parts[0][1].decode('utf-8'))
        self.binary = bytearray(next((data for kind, data in parts if kind == BIN), b''))
        self.doc.setdefault('nodes', [])
        self.doc.setdefault('buffers', [{'byteLength': 0}])
        self.doc.setdefault('bufferViews', [])
        self.doc.setdefault('accessors', [])
        if len(self.doc['scenes']) != 1:
            raise ValueError(f'{path}: expected one scene')

    @property
    def nodes(self):
        return self.doc['nodes']

    def parents(self):
        result = [-1] * len(self.nodes)
        for slot, node in enumerate(self.nodes):
            for child in node.get('children', []):
                result[child] = slot
        return result

    def slot(self, name):
        found = [i for i, n in enumerate(self.nodes) if n.get('name') == name]
        if len(found) != 1:
            raise ValueError(f'{self.path}: expected one node {name!r}, found {len(found)}')
        return found[0]

    def find(self, name):
        found = [i for i, n in enumerate(self.nodes) if n.get('name') == name]
        return found[0] if len(found) == 1 else None

    def add_node(self, name, parent, local=None, extras=None):
        if any(n.get('name') == name for n in self.nodes):
            raise ValueError(f'{self.path}: node {name!r} exists')
        slot = len(self.nodes)
        node = {'name': name}
        if extras:
            node['extras'] = extras
        self.nodes.append(node)
        self.set_local(slot, np.eye(4) if local is None else local)
        if parent is None:
            self.doc['scenes'][0]['nodes'].append(slot)
        else:
            self.nodes[parent].setdefault('children', []).append(slot)
        return slot

    def set_local(self, slot, matrix):
        node = self.nodes[slot]
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            node.pop(key, None)
        t, r, s = decompose(np.asarray(matrix, dtype=np.float64))
        if np.linalg.norm(t) > 1e-12:
            node['translation'] = [float(v) for v in t]
        if abs(abs(r[3]) - 1) > 1e-12:
            node['rotation'] = [float(v) for v in r]
        if np.abs(s - 1).max() > 1e-12:
            node['scale'] = [float(v) for v in s]

    def wrap_root(self, name, extras=None):
        """New identity scene root holding every current scene root."""
        roots = self.doc['scenes'][0]['nodes']
        slot = len(self.nodes)
        node = {'name': name, 'children': list(roots)}
        if extras:
            node['extras'] = extras
        self.nodes.append(node)
        self.doc['scenes'][0]['nodes'] = [slot]
        return slot

    def accessor(self, values, type_name, minimum=None, maximum=None):
        values = np.ascontiguousarray(values, dtype='<f4')
        while len(self.binary) % 4:
            self.binary.append(0)
        offset = len(self.binary)
        raw = values.tobytes(order='C')
        self.binary.extend(raw)
        view = len(self.doc['bufferViews'])
        self.doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': len(raw)})
        spec = {'bufferView': view, 'componentType': 5126, 'count': int(values.shape[0]), 'type': type_name}
        if minimum is not None:
            spec['min'] = [float(v) for v in minimum]
            spec['max'] = [float(v) for v in maximum]
        self.doc['accessors'].append(spec)
        return len(self.doc['accessors']) - 1

    def add_channel(self, animation: int, slot, path, times, values):
        anim = self.doc['animations'][animation]
        times = np.asarray(times, dtype=np.float64).reshape(-1, 1)
        kind = {'translation': 'VEC3', 'rotation': 'VEC4', 'scale': 'VEC3'}[path]
        sampler = {'input': self.accessor(times, 'SCALAR', times.min(0), times.max(0)),
                   'output': self.accessor(values, kind), 'interpolation': 'LINEAR'}
        anim['samplers'].append(sampler)
        anim['channels'].append({'sampler': len(anim['samplers']) - 1, 'target': {'node': slot, 'path': path}})

    def prune(self, protected_names, only=None):
        """Fixed point: drops meshless, non-joint, extras-free leaves whose name isn't {@code protected_names},
        restricted to names matching {@code only} (a compiled regex) when given."""
        nodes = self.nodes
        joints = {j for skin in self.doc.get('skins', []) for j in skin['joints']}
        removed = set()
        changed = True
        while changed:
            changed = False
            for slot, node in enumerate(nodes):
                if slot in removed or 'mesh' in node or slot in joints or node.get('extras'):
                    continue
                if node.get('name') in protected_names:
                    continue
                if only is not None and not only.fullmatch(node.get('name') or ''):
                    continue
                if all(c in removed for c in node.get('children', [])):
                    removed.add(slot)
                    changed = True
        names = sorted(nodes[i].get('name') or f'#{i}' for i in removed)
        self.remove(removed)
        return names

    def remove(self, removed):
        """Drops {@code removed} node slots; indices, children, scene, skins and channels renumbered."""
        removed = set(removed)
        if not removed:
            return
        for skin in self.doc.get('skins', []):
            if removed & set(skin['joints']) or skin.get('skeleton') in removed:
                raise ValueError(f'{self.path}: skin joint removed')
        index = {}
        kept = []
        for slot, node in enumerate(self.nodes):
            if slot not in removed:
                index[slot] = len(kept)
                kept.append(node)
        for node in kept:
            if 'children' in node:
                node['children'] = [index[c] for c in node['children'] if c not in removed]
                if not node['children']:
                    del node['children']
        self.doc['nodes'] = kept
        scene = self.doc['scenes'][0]
        scene['nodes'] = [index[s] for s in scene['nodes'] if s not in removed]
        for skin in self.doc.get('skins', []):
            skin['joints'] = [index[j] for j in skin['joints']]
            if 'skeleton' in skin:
                skin['skeleton'] = index[skin['skeleton']]
        for anim in self.doc.get('animations', []):
            channels = [c for c in anim['channels'] if c['target'].get('node') not in removed]
            used = sorted({c['sampler'] for c in channels})
            remap = {old: new for new, old in enumerate(used)}
            anim['samplers'] = [anim['samplers'][i] for i in used]
            for c in channels:
                c['sampler'] = remap[c['sampler']]
                if 'node' in c['target']:
                    c['target']['node'] = index[c['target']['node']]
            anim['channels'] = channels

    def encode(self):
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        return encode(self.doc, self.binary)
