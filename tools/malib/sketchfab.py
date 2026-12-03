"""Prepared Sketchfab guns (tools/sketchfab_prepare.py output) -> MAPack incoming candidate on family motions."""
from __future__ import annotations

from datetime import datetime, timezone
import json
from pathlib import Path
import re

import numpy as np

from glb_format import chunks, encode
from grenades import third_person, MW_UNIT
from malib import specfmt
from malib import barrelheat, irons, mounts, picatinny, policy
from malib.gltf import Gltf, compose, decompose, quaternion_from_rotation, quaternion_matrix
from malib.motion import HANDS, canonical_matrix, cut_sound, foley_event, load_spec
from malib.motion import sound_key as sound_key_of
from malib.rig import (ROOT, Pose, front_end, left_end, load_def, loops, metres_per_unit, rear_end, right_end, section,
                       standard_grip, stock_probe)
from malib.rig import feed_lips as rig_feed_lips

SKETCH = ROOT.parent / 'skech-models'
SPECS = Path(__file__).resolve().parent / 'specs'
TACZ = ROOT / 'content/T1/tz_tacz.tacz_default_gun'
FEATURES = {'right_end': right_end, 'rear_end': rear_end, 'front_end': front_end}
# metres
RAIL_TOLERANCE = 0.003
RAIL_GAP = 0.015
# sRGB; source metallic blacks lit by an environment map draw as silhouettes unlit
DARK_FLOOR = 0.1
GLASS_ALPHA = 0.08
# MIL-STD-1913 dovetail depth: rail section / clamp channel when the mesh shows none
DOVETAIL = 0.0056
# front post piece of a merged barrel mesh: z window about the tip, floor below it
POST_Z = (-0.015, 0.045)
POST_FLOOR = 0.05
POST_PIECE = 0.08
# ladder slider: line clearance over its top edge; post shows > 2 grid rows, < NOTCH_NEAR
SLIDER_CLEAR = 5e-4
# tangent leaf: hinge this far (m) behind the pieces' front end; notch searched in this rear fraction of their length
LEAF_HINGE = 0.004
LEAF_NOTCH = 0.25
COVER_HINGE = 0.3
# tube probe: section this far ahead of the pump; outline endpoints joined within TUBE_SNAP
TUBE_CLEAR = 0.02
TUBE_SNAP = 1e-5
# bipod clip keys (smoothstep swing about the hinge)
BIPOD_KEYS = 9
# family keys a gun entry may override (model-specific)
GUN_FAMILY_KEYS = ('boltGroup', 'irons', 'parts', 'partPivots', 'round', 'action', 'loadSocket', 'grab', 'leaf', 'rail',
                    'optic_hides', 'slots', 'railSlots', 'rocket')
# gun `frames` roles created when prepare predicted none (M320 standalone: no stocked-gun cheek / butt prior)
PLACED_NEW = ('cheek', 'butt')
# no cheek frame => ADS eye on sight_rear (camera mid-gun on forward BUIS); shipped butt -> cheek median 0.16 m,
# p10-p90 0.12-0.22, m82a1 / hecate2 0.24 / 0.23. Gun `cheekFromButt` overrides.
CHEEK_FROM_BUTT = 0.16
# prepare guesses replaced here
GUESSED = ('sight_rear', 'sight_front', 'mount_socket')


def glb_extent(path: Path) -> float:
    """Longest bounding-box side of a baked part GLB, source units."""
    doc = glb_doc(path)
    spans = [np.asarray(doc['accessors'][p['attributes']['POSITION']]['max'])
             - np.asarray(doc['accessors'][p['attributes']['POSITION']]['min'])
             for m in doc['meshes'] for p in m['primitives']]
    return float(np.max(spans))


def glb_doc(path: Path) -> dict:
    return json.loads(chunks(path)[0][1])


def flat_materials(doc: dict, binary: bytes, ns: str, key: str, textures: Path):
    """Untextured material => 4x4 base colour PNG (sRGB of baseColorFactor, factor 1): GemRender bakes the factor
    into the base texture only, factor-only materials draw white. Unlit => metallic PBR blacks floored at
    DARK_FLOOR; opaque `glass` => BLEND at GLASS_ALPHA (else a solid disc). Embedded base colour image => pack PNG
    (GemRender loads textures by resource location only)."""
    import io
    from PIL import Image
    gloss = 'KHR_materials_pbrSpecularGlossiness'
    for key_ in ('extensionsUsed', 'extensionsRequired'):
        if gloss in doc.get(key_, []):
            doc[key_].remove(gloss)
            if not doc[key_]:
                del doc[key_]
    for i, material in enumerate(doc.get('materials', [])):
        pbr = material.setdefault('pbrMetallicRoughness', {})
        spec = (material.get('extensions') or {}).pop(gloss, None)  # GemRender: metallic-roughness only
        if spec is not None:
            pbr.setdefault('baseColorFactor', spec.get('diffuseFactor', [1, 1, 1, 1]))
            if 'diffuseTexture' in spec:
                pbr.setdefault('baseColorTexture', spec['diffuseTexture'])
            if not material['extensions']:
                del material['extensions']
        if 'baseColorTexture' in pbr:
            image = doc['images'][doc['textures'][pbr['baseColorTexture']['index']]['source']]
            if 'bufferView' in image and 'resourceLocation' not in image.get('extras', {}):
                view = doc['bufferViews'][image.pop('bufferView')]
                start = view.get('byteOffset', 0)
                name = f'{key}_{i}.png'
                textures.mkdir(parents=True, exist_ok=True)
                Image.open(io.BytesIO(bytes(binary[start:start + view['byteLength']]))).save(textures / name)
                image.update(uri=f'../textures/sketchfab/{name}', mimeType='image/png',
                             extras={'resourceLocation': f'{ns}:textures/sketchfab/{name}'})
            continue
        linear = np.asarray(pbr.get('baseColorFactor', [1, 1, 1, 1]), float)
        if re.search('glass', material.get('name', ''), re.I) and material.get('alphaMode', 'OPAQUE') == 'OPAQUE':
            linear, material['alphaMode'] = np.r_[linear[:3], GLASS_ALPHA], 'BLEND'
        srgb = np.where(linear[:3] <= 0.0031308, 12.92 * linear[:3], 1.055 * linear[:3] ** (1 / 2.4) - 0.055)
        srgb = np.maximum(srgb, DARK_FLOOR)
        rgba = tuple(int(round(v * 255)) for v in (*np.clip(srgb, 0, 1), linear[3]))
        name = f'{key}_{i}.png'
        textures.mkdir(parents=True, exist_ok=True)
        Image.new('RGBA', (4, 4), rgba).save(textures / name)
        images = doc.setdefault('images', [])
        images.append({'uri': f'../textures/sketchfab/{name}', 'mimeType': 'image/png',
                       'extras': {'resourceLocation': f'{ns}:textures/sketchfab/{name}'}})
        samplers = doc.setdefault('samplers', [])
        if not samplers:
            samplers.append({'magFilter': 9728, 'minFilter': 9728})
        doc.setdefault('textures', []).append({'source': len(images) - 1, 'sampler': 0})
        pbr['baseColorTexture'] = {'index': len(doc['textures']) - 1}
        pbr.pop('baseColorFactor', None)
    for material in doc.get('materials', []):
        for key in ('normalTexture', 'occlusionTexture', 'emissiveTexture'):
            material.pop(key, None)
        material.get('pbrMetallicRoughness', {}).pop('metallicRoughnessTexture', None)  # unbaked, never packed
    prune_textures(doc)
    for mesh in doc.get('meshes', []):
        for prim in mesh['primitives']:
            if 'TEXCOORD_0' not in prim['attributes']:
                raise ValueError(f'mesh {mesh.get("name")}: no TEXCOORD_0 for the base colour texture')


def prune_textures(doc: dict):
    """Textures / images no material references dropped, indices remapped (GemRender: base colour only; other
    maps' embedded images have no resource location)."""
    used = sorted({m['pbrMetallicRoughness'][k]['index'] for m in doc.get('materials', [])
                   for k in ('baseColorTexture', 'metallicRoughnessTexture') if k in m.get('pbrMetallicRoughness', {})})
    textures = [doc['textures'][i] for i in used]
    for m in doc.get('materials', []):
        for k in ('baseColorTexture', 'metallicRoughnessTexture'):
            if k in m.get('pbrMetallicRoughness', {}):
                m['pbrMetallicRoughness'][k]['index'] = used.index(m['pbrMetallicRoughness'][k]['index'])
    images = sorted({t['source'] for t in textures})
    for t in textures:
        t['source'] = images.index(t['source'])
    if 'textures' in doc:
        doc['textures'] = textures
    if 'images' in doc:
        doc['images'] = [doc['images'][i] for i in images]


def flat_uvs(doc: dict, binary: bytearray):
    """Primitives without TEXCOORD_0 (factor-only sources) -> zero UVs: flat_materials' 4x4 texture samples one
    colour."""
    for mesh in doc['meshes']:
        for prim in mesh['primitives']:
            if 'TEXCOORD_0' in prim['attributes']:
                continue
            count = doc['accessors'][prim['attributes']['POSITION']]['count']
            binary.extend(b'\0' * (-len(binary) % 4))
            doc['bufferViews'].append({'buffer': 0, 'byteOffset': len(binary), 'byteLength': 8 * count,
                                       'target': 34962})
            binary.extend(b'\0' * (8 * count))
            doc['buffers'][0]['byteLength'] = len(binary)
            doc['accessors'].append({'bufferView': len(doc['bufferViews']) - 1, 'componentType': 5126,
                                     'count': count, 'type': 'VEC2'})
            prim['attributes']['TEXCOORD_0'] = len(doc['accessors']) - 1


class Body:
    """Prepared body GLB: root-frame mesh points by node name, role frames appended as root children."""

    def __init__(self, path: Path, metres: float):
        from sketchfab_prepare import Scene, norm_name
        self.scene = Scene(path)
        self.doc = glb_doc(path)
        self.metres = metres
        self.names = [norm_name(n.get('name')) for n in self.doc['nodes']]
        self.root = self.doc['scenes'][self.doc.get('scene', 0)]['nodes'][0]
        self.binary = bytearray(chunks(path)[1][1])

    def indices(self, tri: np.ndarray) -> int:
        """u32 index accessor appended to the BIN chunk."""
        self.binary.extend(b'\0' * (-len(self.binary) % 4))
        raw = np.asarray(tri, '<u4').reshape(-1).tobytes()
        self.doc['bufferViews'].append({'buffer': 0, 'byteOffset': len(self.binary), 'byteLength': len(raw),
                                        'target': 34963})
        self.binary.extend(raw)
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        self.doc['accessors'].append({'bufferView': len(self.doc['bufferViews']) - 1, 'componentType': 5125,
                                      'count': int(np.asarray(tri).size), 'type': 'SCALAR'})
        return len(self.doc['accessors']) - 1

    def encode(self) -> bytes:
        return encode(self.doc, self.binary)

    def rescan(self):
        """Scene + names after node / mesh edits."""
        from sketchfab_prepare import Scene, norm_name
        self.scene = Scene.of(self.scene.path, json.loads(json.dumps(self.doc)), self.binary)
        self.names = [norm_name(n.get('name')) for n in self.doc['nodes']]

    def graft(self, path: Path) -> list[tuple[int, list]]:
        """Meshes of GLB `path` (materials, textures, BIN) appended -> [(mesh index, world matrix column-major)]."""
        from sketchfab_prepare import Scene
        part, doc = Scene(path), glb_doc(path)
        self.binary.extend(b'\0' * (-len(self.binary) % 4))
        base = len(self.binary)
        self.binary.extend(chunks(path)[1][1])
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        shift = {k: len(self.doc.setdefault(k, [])) for k in
                 ('bufferViews', 'accessors', 'images', 'samplers', 'textures', 'materials', 'meshes')}
        for v in doc.get('bufferViews', []):
            self.doc['bufferViews'].append({**v, 'buffer': 0, 'byteOffset': v.get('byteOffset', 0) + base})
        for a in doc.get('accessors', []):
            self.doc['accessors'].append({**a, 'bufferView': a['bufferView'] + shift['bufferViews']})
        for i in doc.get('images', []):
            self.doc['images'].append({**i, 'bufferView': i['bufferView'] + shift['bufferViews']} if 'bufferView' in i
                                      else i)
        self.doc['samplers'].extend(doc.get('samplers', []))
        for t in doc.get('textures', []):
            self.doc['textures'].append({**t, 'source': t['source'] + shift['images'],
                                         **({'sampler': t['sampler'] + shift['samplers']} if 'sampler' in t else {})})
        for m in doc.get('materials', []):
            pbr = dict(m.get('pbrMetallicRoughness', {}))
            for key in ('baseColorTexture', 'metallicRoughnessTexture'):
                if key in pbr:
                    pbr[key] = {**pbr[key], 'index': pbr[key]['index'] + shift['textures']}
            self.doc['materials'].append({**m, 'pbrMetallicRoughness': pbr})
        for mesh in doc['meshes']:
            prims = [{**q, 'attributes': {k: v + shift['accessors'] for k, v in q['attributes'].items()},
                      **({'indices': q['indices'] + shift['accessors']} if 'indices' in q else {}),
                      **({'material': q['material'] + shift['materials']} if 'material' in q else {})}
                     for q in mesh['primitives']]
            self.doc['meshes'].append({**mesh, 'primitives': prims})
        return [(part.nodes[slot]['mesh'] + shift['meshes'], part.world[slot].T.reshape(-1).tolist())
                for slot in part.mesh_slots()]

    def floats(self, values, kind: str) -> int:
        """f32 accessor (`SCALAR` / `VEC3` / `VEC4`) appended to the BIN chunk; min / max for SCALAR (animation input)."""
        self.binary.extend(b'\0' * (-len(self.binary) % 4))
        a = np.asarray(values, '<f4')
        self.doc['bufferViews'].append({'buffer': 0, 'byteOffset': len(self.binary), 'byteLength': a.nbytes})
        self.binary.extend(a.tobytes())
        self.doc['buffers'][0]['byteLength'] = len(self.binary)
        accessor = {'bufferView': len(self.doc['bufferViews']) - 1, 'componentType': 5126, 'count': len(a),
                    'type': kind}
        if kind == 'SCALAR':
            accessor.update(min=[float(a.min())], max=[float(a.max())])
        self.doc['accessors'].append(accessor)
        return len(self.doc['accessors']) - 1

    def find(self, pattern) -> list[int]:
        """Regex on norm names; `raw:` prefix => raw glTF names (norm_name folds `Cube.013` into `cube`); list => union."""
        if isinstance(pattern, list):
            return sorted({i for p in pattern for i in self.find(p)})
        if pattern.startswith('raw:'):
            return [i for i, n in enumerate(self.doc['nodes']) if re.search(pattern[4:], n.get('name') or '')]
        return [i for i, n in enumerate(self.names) if re.search(pattern, n)]

    def one(self, pattern: str) -> int:
        found = self.find(pattern)
        if len(found) != 1:
            raise ValueError(f'{self.scene.path.name}: /{pattern}/ matched {[self.names[i] for i in found]}, need one')
        return found[0]

    def points(self, slots) -> np.ndarray:
        """Root-frame mesh vertices under `slots`; meshless subtree => its origin."""
        s = self.scene
        to_root = np.linalg.inv(s.world[self.root])
        return np.concatenate([s.positions(slot, prim)[s.triangles(prim).reshape(-1)] for top in slots
                               for slot in s.subtree(top) if 'mesh' in s.nodes[slot]
                               for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']]
                              + [(to_root @ s.world[top])[None, :3, 3] for top in slots
                                 if not any('mesh' in s.nodes[n] for n in s.subtree(top))])

    def triangles(self) -> irons.Mesh:
        """Every mesh under the root, root frame, owner = node name."""
        s = self.scene
        tris, owners = [], []
        for slot in s.subtree(self.root):
            if 'mesh' not in s.nodes[slot]:
                continue
            for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']:
                t = s.positions(slot, prim)[s.triangles(prim).reshape(-1, 3)]
                tris.append(t)
                owners += [self.names[slot]] * len(t)
        return irons.Mesh(np.concatenate(tris), owners)

    def role(self, node: dict) -> str | None:
        return (node.get('extras') or {}).get('mineassaultRole')

    def frame(self, name, role, at, interface=None, **extras):
        node = {'name': name, 'translation': [float(v) for v in at],
                'extras': {'mineassaultRole': role, **extras}}
        if interface:
            node['extras']['mineassaultInterface'] = interface
        self.doc['nodes'].append(node)
        self.doc['nodes'][self.root]['children'].append(len(self.doc['nodes']) - 1)
        return node

    def trs(self, slot: int):
        """GemRender: matrix node = fixed, not posable (pose, scale hide) => TRS."""
        node = self.doc['nodes'][slot]
        if 'matrix' in node:
            t, r, s = decompose(np.asarray(node.pop('matrix'), float).reshape(4, 4).T)
            node.update(translation=t.tolist(), rotation=r.tolist(), scale=s.tolist())

    def posable(self, slot: int, role: str):
        """Role on `slot` (TRS); non-uniform scale (role frames need uniform) => role on a TRS wrapper at its
        translation + rotation, `slot` keeps only the scale."""
        self.trs(slot)
        node = self.doc['nodes'][slot]
        scale = node.get('scale', [1, 1, 1])
        if max(scale) - min(scale) > 1e-6 * max(scale):
            parent = self.scene.parents[slot]
            siblings = self.doc['nodes'][parent]['children']
            wrapper = {'name': f'{node.get("name", "")}_pivot', 'translation': node.pop('translation', [0, 0, 0]),
                       'rotation': node.pop('rotation', [0, 0, 0, 1]), 'children': [slot]}
            self.doc['nodes'].append(wrapper)
            siblings[siblings.index(slot)] = len(self.doc['nodes']) - 1
            node = wrapper
        node.setdefault('extras', {})['mineassaultRole'] = role

    def roles(self) -> dict:
        return {self.role(n): n for n in self.doc['nodes']
                if self.role(n) and 'mineassaultInterface' not in n['extras']}


def pieces(body: Body, spec: dict):
    """Gun `pieces` {name: {node: regex, box: [[x, y, z], [x, y, z]] mm, root frame, scale: [x, y, z] about `about`
    mm, shift: [x, y, z] mm, exact: per-triangle instead of per-connected-component}}: welded pieces of each `node`
    match's mesh wholly inside the box -> own node `name` beside it (same local transform, then scaled + shifted in
    the root frame: misplaced / undersized sight piece); `drop` => removed. `exact`: single-mesh source where the
    piece shares one weld island with the rest (no component wholly inside the box) -> drop per triangle instead,
    raw edge at the box boundary. `node` matching several (per-material merged mesh) => 2nd+ node named `name` + ' N'
    (norm_name strips it, regex matching unaffected; raw glTF name stays unique). `rawNode`: regex on raw glTF names
    instead (norm_name folds `Object_12` / `Object_5` into one)."""
    from malib.sketchfab_attachments import components
    doc = body.doc
    for name, piece in spec.items():
        lo, hi = (np.asarray(piece['box'], float) / 1000 / body.metres)
        found = False
        dupe = 1  # node regex matching several per-material nodes => same `name` reused; norm_name strips " N"
        for slot in ([i for i, n in enumerate(doc['nodes']) if re.search(piece['rawNode'], n.get('name') or '')]
                     if 'rawNode' in piece else body.find(piece['node'])):
            s = body.scene
            if 'mesh' not in s.nodes[slot]:
                continue
            mesh = doc['meshes'][s.nodes[slot]['mesh']]
            if sum(n.get('mesh') == s.nodes[slot]['mesh'] for n in doc['nodes']) > 1:
                raise ValueError(f'{s.path.name}: {name}: mesh of {body.names[slot]} shared')
            split, emptied = [], set()
            for k, prim in enumerate(s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']):
                p, tri = s.positions(slot, prim), s.triangles(prim)
                groups = [np.array([i]) for i in range(len(tri))] if piece.get('exact') else components(tri, p)
                inside = [c for c in groups if np.all(p[tri[c]] >= lo) and np.all(p[tri[c]] <= hi)]
                if inside:
                    c = np.concatenate(inside)
                    split.append({**mesh['primitives'][k], 'indices': body.indices(tri[c])})
                    rest = np.setdiff1d(np.arange(len(tri)), c)
                    if len(rest):
                        mesh['primitives'][k] = {**mesh['primitives'][k], 'indices': body.indices(tri[rest])}
                    else:
                        emptied.add(k)
            if not split:
                continue
            mesh['primitives'] = [q for k, q in enumerate(mesh['primitives']) if k not in emptied]
            if not mesh['primitives']:  # wholly moved: empty primitive => gltfpack drops it, compress check fails
                del doc['nodes'][slot]['mesh']
            found = True
            dupe += 1
            if not piece.get('drop'):  # drop: welded magazine of a merged mesh, the gun's magazine item draws it
                node_name = name if dupe == 2 else f'{name} {dupe - 1}'
                doc['meshes'].append({'name': node_name, 'primitives': split})
                node = {'name': node_name, 'mesh': len(doc['meshes']) - 1,
                        **{k: doc['nodes'][slot][k] for k in ('matrix', 'translation', 'rotation', 'scale')
                           if k in doc['nodes'][slot]}}
                if 'shift' in piece or 'scale' in piece:
                    parent = np.linalg.inv(s.world[body.root]) @ s.world[s.parents[slot]]
                    local = np.asarray(node.pop('matrix'), float).reshape(4, 4).T if 'matrix' in node else compose(
                        node.pop('translation', [0, 0, 0]), node.pop('rotation', [0, 0, 0, 1]),
                        node.pop('scale', [1, 1, 1]))
                    about = np.asarray(piece.get('about', [0, 0, 0]), float) / 1000 / body.metres
                    move = np.diag([*piece.get('scale', [1, 1, 1]), 1.0])
                    shift = np.asarray(piece.get('shift', [0, 0, 0]), float) / 1000 / body.metres
                    move[:3, 3] = about - move[:3, :3] @ about + shift
                    node['matrix'] = (np.linalg.inv(parent) @ move @ parent @ local).T.reshape(-1).tolist()
                doc['nodes'].append(node)
                doc['nodes'][s.parents[slot]]['children'].append(len(doc['nodes']) - 1)
            body.rescan()
        if not found:
            raise ValueError(f'{body.scene.path.name}: {name}: nothing of /{piece.get("rawNode", piece.get("node"))}/ '
                             f'inside {piece["box"]} mm')


def unfold(body: Body, spec: dict):
    """Gun `unfold` {node: regex, pivot: mm root frame, deg, axis (root frame, default +Y)}: every matching node swung
    about the pivot (folded stock -> open)."""
    s = body.scene
    to_root = np.linalg.inv(s.world[body.root])
    axis = np.asarray(spec.get('axis', [0, 1, 0]), float)
    axis /= np.linalg.norm(axis)
    a = np.radians(spec['deg'])
    k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
    swing = np.eye(4)
    swing[:3, :3] = np.eye(3) + np.sin(a) * k + (1 - np.cos(a)) * k @ k
    pivot = np.asarray(spec['pivot'], float) / 1000 / body.metres
    swing[:3, 3] = pivot - swing[:3, :3] @ pivot
    slots = body.find(spec['node'])
    if not slots:
        raise ValueError(f'{s.path.name}: unfold /{spec["node"]}/ matched nothing')
    for slot in slots:
        body.trs(slot)
        node = body.doc['nodes'][slot]
        parent = to_root @ s.world[s.parents[slot]]
        t, r, sc = decompose(np.linalg.inv(parent) @ swing @ parent @ compose(
            node.get('translation', [0, 0, 0]), node.get('rotation', [0, 0, 0, 1]), node.get('scale', [1, 1, 1])))
        node.update(translation=t.tolist(), rotation=r.tolist(), scale=sc.tolist())
    body.rescan()


def moving_parts(body: Body, family: dict):
    """Family part roles on the matching nodes (several: per-material bakes => re-parented, world kept, under
    `ma_<role>` at their bounds centre, `partPivots.<role>` mm root frame when given: rotating part's axle);
    charging_grab at the handle's grab feature, mag_release_grab at the release's left end."""
    for role, pattern in family['parts'].items():
        found = body.find(pattern)
        scale = np.linalg.norm((np.linalg.inv(body.scene.world[body.root]) @ body.scene.world[found[0]])[:3, :3], axis=0) \
            if found else np.ones(3)
        at = family.get('partPivots', {}).get(role)
        if len(found) > 1 or at or np.ptp(scale) > 1e-6 * scale.max():  # non-uniform parent scale: role frame needs uniform
            pts = body.points(found)
            centre = np.asarray(at, float) / 1000 / body.metres if at else (pts.min(0) + pts.max(0)) / 2
            pivot = body.frame(f'ma_{role}', role, centre)
            for slot in found:
                reparent(body, slot, pivot, centre)
            body.rescan()
        else:
            body.posable(body.one(pattern), role)
            pts = body.points(found)
        if role == 'charging_handle':
            body.frame('ma_charging_grab', 'charging_grab', FEATURES[family['grab']](pts),
                       sketchfabGuess=f'charging handle {family["grab"]}')
        if role == 'mag_release':  # left hand taps it
            body.frame('ma_mag_release_grab', 'mag_release_grab', left_end(pts), sketchfabGuess='mag release left_end')


def bolt_group(body: Body, family: dict):
    """`boltGroup` (node regex): matched nodes re-parented, world kept, under `ma_bolt` (role bolt) on the bore axis
    at their mid length (turning bolt: source rotation is about the bore); `ma_bolt_grab` at the group's `grab`
    feature (knob), if any."""
    s, doc = body.scene, body.doc
    slots = body.find(family['boltGroup'])
    if not slots:
        raise ValueError(f'{s.path.name}: /{family["boltGroup"]}/ matched nothing')
    pts = body.points(slots)
    muzzle = body.roles()['muzzle']['translation']
    to_root = np.linalg.inv(s.world[body.root])
    pivot = np.array((muzzle[0], muzzle[1], (pts[:, 2].min() + pts[:, 2].max()) / 2))
    node = body.frame('ma_bolt', 'bolt', pivot)
    node['children'] = []
    for slot in slots:
        parent = s.parents[slot]
        doc['nodes'][parent]['children'].remove(slot)
        local = to_root @ s.world[slot]
        local[:3, 3] -= pivot
        for key in ('translation', 'rotation', 'scale'):
            doc['nodes'][slot].pop(key, None)
        doc['nodes'][slot]['matrix'] = local.T.reshape(-1).tolist()
        node['children'].append(slot)
    if 'grab' in family and 'bolt_manipulation' in family['operations']:  # bolt_grab requires the operation
        body.frame('ma_bolt_grab', 'bolt_grab', FEATURES[family['grab']](pts))


def mag_hold(motion: dict, socket, metres: float) -> np.ndarray:
    """`grips.left: mag_socket` left hand (root frame): source hand offset from its magazine's feed lips, from
    `socket`."""
    source = motion['source']
    reference, sm = source_reference(motion)
    hand = reference.hand(source['hands'][source['contacts']['grip_left']['hand']])[:3, 3] * sm
    mag = reference.mesh_points(source['contacts']['mag_socket']['meshes']) * sm
    return np.asarray(socket) + (hand - rig_feed_lips(mag, 1.0, insert(motion))) / metres


def stock_grips(body: Body, family: dict, motion: dict):
    """Family `grips` {trigger, muzzle: source node names}: grip_right / grip_left = motion source hand frames moved
    onto this stock: z from the trigger (left: hand span kept), height from the section bottom under the bore,
    lateral from the face on the hand's side; source rotation. `left: mag_socket` => left hand on the magazine: its
    source offset from the magazine feed lips, from this gun's mag_socket (TACZ RPK)."""
    source = motion['source']
    reference, sm = source_reference(motion)
    tris = reference.triangles(source['body']['meshes'], source['body'].get('exclude', ())) * sm
    bore = reference.point(family['grips']['muzzle']) * sm
    at = family['grips'].get('triggerAt')  # donor weapon frame m (rig without a trigger node)
    trigger = ((reference.node(source['weapon']) @ np.r_[np.asarray(at) / sm, 1])[:3] if at
               else reference.mesh_points([family['grips']['trigger']]).mean(0)) * sm
    m = body.metres
    roles = body.roles()
    target_tris = body.triangles().tris * m
    target_bore = np.asarray(roles['muzzle']['translation']) * m
    target_trigger = body.points([body.one(family['parts']['trigger'])]).mean(0) * m
    target_z_lo, target_z_hi = target_tris[..., 2].min() + 0.005, target_tris[..., 2].max() - 0.005
    right_z = None
    for role in ('grip_right', 'grip_left'):
        if role not in roles:  # prepare guessed none (one-handed pistol prior)
            body.frame(f'ma_{role}', role, (0, 0, 0))
            roles = body.roles()
        frame = reference.hand(source['hands'][source['contacts'][role]['hand']])
        p = frame[:3, 3] * sm
        rotation = [float(v) for v in quaternion_from_rotation(frame[:3, :3])]
        if role == 'grip_left' and family['grips'].get('left') == 'mag_socket':
            roles[role].update(translation=mag_hold(motion, roles['mag_socket']['translation'], m).tolist(),
                               rotation=rotation)
            continue
        if family['grips'].get('offset'):  # bullpup: source hands off the stock section => trigger z, bore x / y
            at = (target_bore[0] + p[0] - bore[0], target_bore[1] + p[1] - bore[1], target_trigger[2] + p[2] - trigger[2])
            roles[role].update(translation=[v / m for v in at], rotation=rotation)
            continue
        bottom, faces = stock_probe(tris, bore[0], p[2], p[1])
        side = 1 if p[0] > bore[0] else 0
        z = target_trigger[2] + p[2] - trigger[2] if role == 'grip_right' else right_z + p[2] - right_p[2]
        z = float(np.clip(z, target_z_lo, target_z_hi))  # source offset may overshoot a shorter target body
        y = stock_probe(target_tris, target_bore[0], z)[0] + p[1] - bottom
        x = stock_probe(target_tris, target_bore[0], z, y)[1][side] + p[0] - faces[side]
        roles[role].update(translation=[v / m for v in (x, y, z)], rotation=rotation)
        if role == 'grip_right':
            right_z, right_p = z, p


def iron_line(body: Body, rear: str | dict | None) -> np.ndarray:
    """Irons on the bore's vertical plane (`atTip`: the tip's): front post tip = highest point of the front third (muzzle device
    excluded); rear = `rear` sight nodes' top-cluster rear end at the tip height (AR, line parallel to the bore),
    `{window: [a, b], front: [a, b]}` => highest point a..b of the length behind the muzzle (receiver-top aperture;
    `front`: post window, default 0..0.33; `level`: notch at the post height; `notch`: floor of a notch cut on the
    bore column through that point; `hood`: post under a hood; `onDevice`: post on the muzzle device (M14); `align`
    false: no notch / aperture modelled => line kept, irons.align skipped), else highest
    point within 15 % of the length ahead of `mag_socket` (AK leaf). -> post tip vertex."""
    roles = body.roles()
    muzzle = np.asarray(roles['muzzle']['translation'])
    every = body.points([body.root])
    length = every[:, 2].max() - every[:, 2].min()
    on_device = isinstance(rear, dict) and rear.get('onDevice')
    devices = [] if on_device else body.find(r'flash hider|muzzle device|compensator|muzzle nut')
    behind = body.points(devices)[:, 2].max() if devices else muzzle[2]
    window = rear.get('front', (0, 0.33)) if isinstance(rear, dict) else (0, 0.33)
    front = every[(every[:, 2] > max(behind + 1e-6, muzzle[2] + window[0] * length))
                  & (every[:, 2] < muzzle[2] + window[1] * length)]
    tip = front[np.argmax(front[:, 1])]
    if isinstance(rear, dict) and rear.get('hood'):
        tip = hooded_post(body, muzzle[0], front[:, 2].min(), front[:, 2].max(), tip)
    if isinstance(rear, dict):
        z0 = muzzle[2] + np.asarray(rear['window']) * length
        leaf = every[(every[:, 2] > z0[0]) & (every[:, 2] < z0[1])]
        top = leaf[np.argmax(leaf[:, 1])]
        if not rear.get('align', True):
            # flat top: line grazes its front edge (descends toward the post)
            edge = leaf[leaf[:, 1] > top[1] - 1e-4 / body.metres]
            top = np.array((top[0], top[1] + SLIDER_CLEAR / body.metres, edge[:, 2].min()))
        notch, guess = (tip[1] if rear.get('level') else top[1], top[2]), \
            f'highest point {rear["window"]} of the length behind the muzzle'
        if rear.get('notch'):
            # notched blade: floor = highest hit on the bore column through the blade top
            z = leaf[leaf[:, 1] > top[1] - 1e-3 / body.metres][:, 2].mean()
            hits = column_hits(body.triangles().tris, muzzle[0], z)
            notch, guess = (hits[-1] + SLIDER_CLEAR / body.metres, z), guess + ', notch floor on the bore'
    elif rear:
        sight = body.points(body.find(rear))
        sight = sight[sight[:, 2] > tip[2] + 0.25 * length]
        top = sight[sight[:, 1] > sight[:, 1].max() - 0.004 / body.metres]
        notch, guess = (tip[1], top[:, 2].max()), 'rear sight top rear end, front tip height'
    else:
        mag = roles['mag_socket']['translation'][2]
        leaf = every[(every[:, 2] < mag) & (every[:, 2] > mag - 0.15 * length)]
        top = leaf[np.argmax(leaf[:, 1])]
        notch, guess = (top[1], top[2]), 'highest point ahead of the magazine'
    # `atTip`: irons off the bore plane (RPG-7: left of the tube); else the tip may be an ear (AK) => bore plane.
    x = tip[0] if isinstance(rear, dict) and rear.get('atTip') else muzzle[0]
    body.frame('ma_sight_front', 'sight_front', (x, tip[1], tip[2]), sketchfabGuess="front third highest point")
    body.frame('ma_sight_rear', 'sight_rear', (x, *notch), sketchfabGuess=guess)
    return tip


STOCK_IRONS = 'ma_stock_irons'
"""Pack of `tools/malib/specs/stock_irons.json` (BUIS halves: origin = clamp rear at channel mid height)."""


def rail_top_line(body: Body, rail: str, x: float, z0: float, z1: float):
    """Least-squares `y = m*z + c` through the rail's top band (within `RAIL_TOLERANCE` of its own max height)
    over `z0..z1` (raw units, either order; padded 10 %), over the rail's full width (`x` unused; a narrow
    column can land entirely on one isolated boss/screw and fit a degenerate zero-length line). None if the
    rail can't be found or the band is too thin to fit (caller falls back to a single-ray height). Seats BUIS
    bases on this line instead of two independent single-ray heights, which land on different tooth/slot faces
    of a picatinny rail and fake a pitch the rail doesn't have."""
    found = body.find(rail)
    if not found:
        return None
    pts = body.points(found)
    if not len(pts):
        return None
    lo, hi = sorted((z0, z1))
    margin = max((hi - lo) * 0.1, 1e-6)
    band = pts[(pts[:, 2] >= lo - margin) & (pts[:, 2] <= hi + margin)]
    if len(band) < 2:
        return None
    top = band[band[:, 1] > band[:, 1].max() - RAIL_TOLERANCE / body.metres]
    if len(top) < 2 or np.ptp(top[:, 2]) < 1e-6 / body.metres:
        return None
    m, c = np.polyfit(top[:, 2], top[:, 1], 1)
    return float(m), float(c)


def buis_irons(body: Body, spec: dict, rail: str | None = None) -> np.ndarray:
    """Irons `buis` {set, rear, front: mm root z of the sight point, level}: no sights modelled (bare rail) => stock
    `<set>_rear` / `<set>_front` grafted on the rail top over the bore (mount at DOVETAIL mid depth) + sight frames
    from theirs. -> (post tip, grafted node names: optic-hidden). `rail` (family's rail pattern, when it has one): bases seated on `rail_top_line`'s
    fit instead of each side's own single-ray `column_hits` height, so both sides land on the rail's real
    (near-flat) top plane rather than on whichever tooth or slot face a single ray happens to hit."""
    from sketchfab_prepare import Scene
    source = json.loads((policy.CONTENT / 'pack-policy.json').read_text())['packs'][STOCK_IRONS]['source']
    parts = policy.CONTENT / source / 'assets' / STOCK_IRONS / 'models' / 'irons'
    muzzle = np.asarray(body.roles()['muzzle']['translation'])
    tris = body.triangles().tris
    sights, zs = {}, {}
    for side in ('rear', 'front'):
        sight = next(np.asarray(n['translation']) for n in Scene(parts / f'{spec["set"]}_{side}.glb').nodes
                     if (n.get('extras') or {}).get('mineassaultRole') == f'sight_{side}')
        sights[side] = sight
        zs[side] = spec[side] / 1000 / body.metres - sight[2] / body.metres
    line = rail_top_line(body, rail, muzzle[0], zs['rear'], zs['front']) if rail else None
    frames, grafted = {}, []
    bases = {}
    for side in ('rear', 'front'):
        z = zs[side]
        top_y = line[0] * z + line[1] if line else column_hits(tris, muzzle[0], z)[-1]
        bases[side] = np.array((muzzle[0], top_y - DOVETAIL / 2 / body.metres, z))
    if spec.get('level'):  # `ads.ladder`: rear shimmed to the post height => bore-parallel line (rail tilt out)
        bases['rear'][1] = bases['front'][1] + (sights['front'][1] - sights['rear'][1]) / body.metres
    for side in ('rear', 'front'):
        path = parts / f'{spec["set"]}_{side}.glb'
        role = f'sight_{side}'
        sight, base = sights[side], bases[side]
        place = np.eye(4)
        place[:3, :3] /= body.metres
        place[:3, 3] = base
        for k, (mesh, matrix) in enumerate(body.graft(path)):
            m = place @ np.asarray(matrix, float).reshape(4, 4).T
            body.doc['nodes'].append({'name': f'{spec["set"]} {side} sight {k}', 'mesh': mesh,
                                      'matrix': m.T.reshape(-1).tolist()})
            body.doc['nodes'][body.root]['children'].append(len(body.doc['nodes']) - 1)
            body.trs(len(body.doc['nodes']) - 1)
            grafted.append(body.doc['nodes'][-1]['name'])
        frames[role] = base + sight / body.metres
    body.rescan()
    for role, at in frames.items():
        body.frame(f'ma_{role}', role, at, sketchfabGuess=f'stock irons {spec["set"]}')
    return frames['sight_front'], grafted


def column_hits(tris: np.ndarray, x: float, z: float) -> np.ndarray:
    """Heights where the vertical line (x, z) crosses `tris` (n, 3, 3), ascending."""
    a, b, c = tris[:, 0, [0, 2]], tris[:, 1, [0, 2]], tris[:, 2, [0, 2]]
    v0, v1, v2 = b - a, c - a, np.array((x, z)) - a
    den = v0[:, 0] * v1[:, 1] - v0[:, 1] * v1[:, 0]
    ok = np.abs(den) > 1e-12
    u = np.where(ok, (v2[:, 0] * v1[:, 1] - v2[:, 1] * v1[:, 0]) / np.where(ok, den, 1), -1)
    v = np.where(ok, (v0[:, 0] * v2[:, 1] - v0[:, 1] * v2[:, 0]) / np.where(ok, den, 1), -1)
    inside = (u >= 0) & (v >= 0) & (u + v <= 1)
    t = tris[inside]
    return np.sort(t[:, 0, 1] + u[inside] * (t[:, 1, 1] - t[:, 0, 1]) + v[inside] * (t[:, 2, 1] - t[:, 0, 1]))


def hooded_post(body: Body, x: float, z0: float, z1: float, tip: np.ndarray) -> np.ndarray:
    """Hooded front sight (`irons.hood`): highest point under the hood on the bore column. Per z in z0..z1 the column
    crosses hood outer + inner first (top two hits); post top = the next one down."""
    tris = body.triangles().tris
    tris = tris[(tris[:, :, 2].max(1) >= z0) & (tris[:, :, 2].min(1) <= z1)]
    best = None
    for z in np.linspace(z0, z1, 200):
        hits = column_hits(tris, x, z)
        hits = hits[hits < tip[1] + 1e-9]
        if len(hits) >= 3 and (best is None or hits[-3] > best[1]):
            best = np.array((x, hits[-3], z))
    if best is None:
        raise ValueError(f'{body.scene.path.name}: no hooded post on the bore column')
    return best


def align_irons(body: Body, move_front: bool = True):
    """Guessed irons -> irons.align (aperture centre, post top seen from the cheek eye); remaining problem => error."""
    roles = body.roles()
    at = {k: np.asarray(n['translation'], float) for k, n in roles.items()
          if k in ('sight_rear', 'sight_front', 'cheek', 'breech', 'muzzle')}
    rear, front, report, _ = irons.align(body.triangles(), at['sight_rear'], (0, 1, 0), at['sight_front'],
                                         at.get('cheek'), at.get('breech'), at.get('muzzle'), body.metres,
                                         move_front=move_front)
    errors, _ = irons.problems(report)
    if errors:
        raise ValueError(f'{body.scene.path.name}: irons after align: {errors}')
    for role, position in (('sight_rear', rear), ('sight_front', front)):
        roles[role]['translation'] = position.tolist()
        roles[role]['extras']['sketchfabGuess'] += '; irons.align'


def section_width(tris: np.ndarray, z: float, y: float, xc: float, half: float) -> float:
    """Width of the mesh cross-section at plane z along line y, within |x - xc| < half; 0 => none."""
    d = tris[:, :, 2] - z
    xs = []
    for t, e in zip(tris[(d.min(1) <= 0) & (d.max(1) >= 0)], d[(d.min(1) <= 0) & (d.max(1) >= 0)]):
        cut = [t[i] + (t[j] - t[i]) * (e[i] / (e[i] - e[j])) for i, j in ((0, 1), (1, 2), (2, 0))
               if (e[i] <= 0 < e[j]) or (e[j] <= 0 < e[i])]
        if len(cut) == 2 and (cut[0][1] - y) * (cut[1][1] - y) <= 0 and cut[0][1] != cut[1][1]:
            x = cut[0][0] + (cut[1][0] - cut[0][0]) * (y - cut[0][1]) / (cut[1][1] - cut[0][1])
            if abs(x - xc) < half:
                xs.append(x)
    return float(np.ptp(xs)) if len(xs) > 1 else 0.0


def rail_section(tris: np.ndarray, height: float, x: float, rear: float, front: float, metres: float) -> float:
    """Dovetail depth below the rail top (m): narrowest section under the widest of the top 5 mm, sliced across
    the rail; no undercut => DOVETAIL."""
    depths = np.arange(0, 0.012, 0.00025)
    widths = np.median([[section_width(tris, front + (rear - front) * f, height - d / metres, x, 0.03 / metres)
                         for d in depths] for f in (0.2, 0.35, 0.5, 0.65, 0.8)], axis=0)
    top = depths <= 0.005
    widest = int(np.argmax(np.where(top, widths, -1)))
    below = (depths > depths[widest]) & (depths <= depths[widest] + 0.006)
    under = int(np.argmin(np.where(below, widths, np.inf)))
    return float(depths[under]) if widths[under] < 0.95 * widths[widest] else DOVETAIL


def top_rail(body: Body, receiver: str, extension: str | None, gap: float = RAIL_GAP) -> tuple[float, float, float]:
    """Picatinny top: z span of triangles touching the receiver's top height, merged across gaps < `gap` (family `railGap` m, default RAIL_GAP),
    over receiver + `extension` meshes; span holding the receiver's top; x = top band centre. Frames at the rail
    section's mid depth (attachments seat their clamp channel's middle there). -> (length m, section depth m, cheek
    depth along the rail mm = game face limit, `GunDef.railEyeMm`; no `eye` written: it would pin the ADS eye)."""
    tolerance = RAIL_TOLERANCE / body.metres
    upper = body.points(body.find(receiver)).reshape(-1, 3, 3)
    height = upper[:, :, 1].max()
    tris = upper if not extension else np.concatenate(
        [upper, body.points(body.find(extension)).reshape(-1, 3, 3)])
    top = tris[tris[:, :, 1].max(1) > height - tolerance]
    spans = sorted(zip(top[:, :, 2].min(1), top[:, :, 2].max(1)), reverse=True, key=lambda span: span[1])
    rear, front = spans[0][1], spans[0][0]
    for lo, hi in spans[1:]:
        if hi < front - gap / body.metres:
            break
        front = min(front, lo)
    band = top[(top[:, :, 2].min(1) >= front) & (top[:, :, 2].max(1) <= rear)][:, :, 0]
    x = float((band.min() + band.max()) / 2)
    depth = rail_section(body.points([body.root]).reshape(-1, 3, 3), height, x, rear, front, body.metres)
    y = height - depth / 2 / body.metres
    body.frame('ma_rail_top_start', 'rail_start', (x, y, rear), 'top')
    body.frame('ma_rail_top_end', 'rail_end', (x, y, front), 'top')
    eye = (rear - body.roles()['cheek']['translation'][2]) * body.metres * 1000
    return float((rear - front) * body.metres), depth, float(eye)


def front_post(body: Body, tip: np.ndarray, hidden: str) -> str | None:
    """Node holding the front post (optic placement hides it): `hidden`-matched node => None; post mesh node of a
    small piece (z extent <= POST_PIECE) => that node; else the post split off its merged mesh: triangles of the
    tip's welded piece inside POST_Z about the tip, reaching above tip - POST_FLOOR -> child node `ma_front_post`."""
    from malib.sketchfab_attachments import components
    s, doc = body.scene, body.doc
    for slot in s.mesh_slots():
        for k, prim in enumerate(doc['meshes'][s.nodes[slot]['mesh']]['primitives']):
            p = s.positions(slot, prim)
            hit = np.nonzero(np.linalg.norm(p - tip, axis=1) < 1e-6 / body.metres)[0]
            hit = hit[np.isin(hit, s.triangles(prim))]  # split-off pieces keep their vertices in the buffer
            if not len(hit):
                continue
            chain, a = [], slot
            while a >= 0:
                chain.append(a)
                a = s.parents[a]
            if any(re.search(hidden, body.names[a]) for a in chain):
                return None
            if np.ptp(p[:, 2]) * body.metres <= POST_PIECE:
                return doc['nodes'][slot]['name']
            tri = s.triangles(prim)
            piece = next(c for c in components(tri, p) if hit[0] in tri[c])
            v = p[tri[piece]]
            z, floor = (tip[2] + np.asarray(POST_Z) / body.metres), tip[1] - POST_FLOOR / body.metres
            post = piece[(v[:, :, 2].min(1) >= z[0]) & (v[:, :, 2].max(1) <= z[1]) & (v[:, :, 1].max(1) >= floor)]
            if not len(post):
                raise ValueError(f'{s.path.name}: front post window empty')
            keep = np.setdiff1d(np.arange(len(tri)), post)
            mesh = doc['meshes'][s.nodes[slot]['mesh']]
            if sum(n.get('mesh') == s.nodes[slot]['mesh'] for n in doc['nodes']) > 1:
                raise ValueError(f'{s.path.name}: post mesh shared')
            split = {**prim, 'indices': body.indices(tri[post])}
            mesh['primitives'][k] = {**prim, 'indices': body.indices(tri[keep])}
            doc['meshes'].append({'name': 'ma_front_post', 'primitives': [split]})
            doc['nodes'].append({'name': 'ma_front_post', 'mesh': len(doc['meshes']) - 1})
            doc['nodes'][slot].setdefault('children', []).append(len(doc['nodes']) - 1)
            print(f'{s.path.name}: front post split {len(post)} of {len(tri)} triangles,',
                  np.round(np.ptp(p[np.unique(tri[post])], 0) * body.metres * 1000).astype(int), 'mm')
            return 'ma_front_post'
    raise ValueError(f'{s.path.name}: front post tip vertex not found')


def sockets(body: Body, family: dict, gun: dict):
    """`barrel` socket on the bore at the muzzle; `grip` socket (family `handguard`) under the handguard (`gripAt` of
    its length back from its front) or, `underbarrel` (m, GP-25 mount -> muzzle), on the barrel underside that far behind the front post."""
    roles = body.roles()
    muzzle = roles['muzzle']['translation']
    body.frame('ma_mount_socket_barrel', 'mount_socket', muzzle, 'barrel')
    if 'underbarrel' in family:
        z = roles['sight_front']['translation'][2] + family['underbarrel'] / body.metres
        barrel = body.points(body.find(r'\bbarrel$'))
        contact = z - 0.26 / body.metres  # GP-25 bracket bears 0.204..0.317 m ahead of its mount
        near = barrel[np.abs(barrel[:, 2] - contact) < 0.02 / body.metres]
        body.frame('ma_mount_socket_grip', 'mount_socket', (muzzle[0], near[:, 1].min(), z), 'grip')
        return
    pattern = gun.get('handguard', family.get('handguard'))
    if pattern is None:  # gun `handguard: null`: welded into the body => no grip socket
        return
    guard = body.points(body.find(pattern))
    front, rear = guard[:, 2].min(), guard[:, 2].max()
    body.frame('ma_mount_socket_grip', 'mount_socket',
               (float(np.median(guard[:, 0])), guard[:, 1].min(), front + family['gripAt'] * (rear - front)), 'grip')


def booster(spec: dict) -> float:
    """`rocket` {model (WFLib round glTF: metres, base at origin, nose +Z), boreM}: booster length (m) = base to the
    first section wider than the bore => seated depth inside the tube; `{depthM}` (no model: round wholly inside)."""
    if 'depthM' in spec:
        return spec['depthM']
    path = ROOT / spec['model']
    doc = json.loads(path.read_text())
    blob = (path.parent / doc['buffers'][0]['uri']).read_bytes()
    pts = []
    for prim in doc['meshes'][0]['primitives']:
        a = doc['accessors'][prim['attributes']['POSITION']]
        v = doc['bufferViews'][a['bufferView']]
        pts.append(np.frombuffer(blob, '<f4', a['count'] * 3, v.get('byteOffset', 0)).reshape(-1, 3))
    pts = np.concatenate(pts)
    length = pts[:, 2].max()
    for z in np.linspace(0, length, 200):
        sl = pts[np.abs(pts[:, 2] - z) < length / 100]
        if len(sl) and np.hypot(sl[:, 0], sl[:, 1]).max() > spec['boreM'] / 2 * 1.15:
            return float(z)
    raise ValueError(f'{path}: never wider than the bore')


def source_reference(motion: dict) -> tuple[Pose, float]:
    """Motion source reference pose + its metres per unit."""
    source = motion['source']
    reference = Pose(Gltf(ROOT / source['model']), canonical_matrix(source['forward'], source['up']),
                     source['reference']['clip'], source['reference']['time'])
    return reference, metres_per_unit(load_def(ROOT / source['def']))


def tube_socket(body: Body, family: dict, motion: dict) -> np.ndarray:
    """`loadSocket.tube` (part key): load_socket on the magazine tube's axis (centre of the lowest outline under the
    bore, TUBE_CLEAR ahead of that part), as far ahead of the trigger centre as the motion source's seated round centre
    (`grips.trigger`)."""
    reference, sm = source_reference(motion)
    source_trigger = reference.mesh_points([family['grips']['trigger']]).mean(0)
    # seated source round's mesh centre: held_round meshes are centred on their origin
    seated = reference.mesh_points([motion['source']['contacts']['load_socket']['node']])
    source_socket = (seated.min(0) + seated.max(0)) / 2
    m = body.metres
    trigger = body.points(body.find(family['parts']['trigger']))
    z = (trigger[:, 2].min() + trigger[:, 2].max()) / 2 + (source_socket[2] - source_trigger[2]) * sm / m
    bore = np.asarray(body.roles()['muzzle']['translation'])
    front = body.points([body.one(family['parts'][family['loadSocket']['tube']])])[:, 2].min() - TUBE_CLEAR / m
    outlines = [o for o in loops(section(body.triangles().tris, front), TUBE_SNAP / m)
                if o[:, 1].max() < bore[1] and o[:, 0].min() < bore[0] < o[:, 0].max()]
    if not outlines:
        raise ValueError(f'{body.scene.path.name}: no tube outline under the bore at z {front * m:.3f} m')
    tube = min(outlines, key=lambda o: o[:, 1].mean())
    return np.array((bore[0], (tube[:, 1].min() + tube[:, 1].max()) / 2, z))


def loader(body: Body, family: dict, motion: dict, prepared: Path):
    """`loadSocket`: `{at: muzzle}`, {@link #tube_socket} `{tube}` or {ahead, below} m (ahead of the trigger centre, below
    the bore). held_round there:
    carrying the prepared `round` part (nose -Z, origin at its rim => shell centred), or empty with `rocket` + empty
    seat `ma_rocket` (gun `roundNodes`; booster inside the tube); pump_grab at grip_left for a `pump` part."""
    roles = body.roles()
    bore = np.asarray(roles['muzzle']['translation'])
    spec = family['loadSocket']
    if spec.get('at') == 'muzzle':
        at = bore
    elif 'tube' in spec:
        at = tube_socket(body, family, motion)
    else:
        trigger = body.points(body.find(family['parts']['trigger']))
        at = np.array((bore[0], bore[1] - spec['below'] / body.metres,
                       (trigger[:, 2].min() + trigger[:, 2].max()) / 2 - spec['ahead'] / body.metres))
    body.frame('ma_load_socket', 'load_socket', at)
    doc = body.doc
    held = body.frame('ma_held_round', 'held_round', at)
    if 'rocket' in family:
        # empty held_round + empty seat => the loaded / incoming round's own model (WFLib's per variant)
        seat = {'name': 'ma_rocket', 'translation': [float(at[0]), float(at[1]),
                                                     float(at[2] + booster(family['rocket']) / body.metres)],
                'rotation': [0.0, 1.0, 0.0, 0.0], 'scale': [1 / body.metres] * 3}
        doc['nodes'].append(seat)
        doc['nodes'][body.root]['children'].append(len(doc['nodes']) - 1)
    else:
        held['children'] = []
        for k, (mesh, m) in enumerate(round_part(body, family, prepared)):
            pts = doc['accessors'][doc['meshes'][mesh]['primitives'][0]['attributes']['POSITION']]
            centre = (np.asarray(pts['min']) + np.asarray(pts['max'])) / 2
            m[:3, 3] -= m[:3, :3] @ centre + m[:3, 3]
            doc['nodes'].append({'name': f'ma_held_round_mesh{k}', 'mesh': mesh, 'matrix': m.T.reshape(-1).tolist()})
            held['children'].append(len(doc['nodes']) - 1)
    if 'pump' in family['parts']:
        body.frame('ma_pump_grab', 'pump_grab', roles['grip_left']['translation'])


def round_part(body: Body, family: dict, prepared: Path) -> list[tuple[int, np.ndarray]]:
    """Family `round` grafted: own prepared part, or `{gun, part, scale}` (another gun's, scaled) -> [(mesh, matrix)]."""
    path = family['roundPart'] if 'roundPart' in family else prepared / 'parts' / f'{family["round"]}.glb'
    out = []
    for mesh, matrix in body.graft(path):
        m = np.asarray(matrix, float).reshape(4, 4).T
        m[:3, :3] *= family.get('roundScale', 1.0)
        out.append((mesh, m))
    return out


def feed_cover(body: Body, pattern: str):
    """Gun `cover` (node regex): top cover re-parented under `ma_feed_cover` (role feed_cover) at its front hinge:
    front end, COVER_HINGE of its height up (TACZ M249 `cap` pivot)."""
    slot = body.one(pattern)
    pts = body.points([slot])
    bore = np.asarray(body.roles()['muzzle']['translation'])
    hinge = np.array([bore[0], pts[:, 1].min() + COVER_HINGE * np.ptp(pts[:, 1]), pts[:, 2].min()])
    reparent(body, slot, body.frame('ma_feed_cover', 'feed_cover', hinge), hinge)
    return pts


def belt_frames(body: Body, cover: np.ndarray, side: str):
    """`belt_feed` on the bore under the cover's middle, X = belt leaving toward `side` (left: -X), Z = cartridge
    axis (+Z); `belt_box_socket` at the box seat (mag_socket)."""
    bore = np.asarray(body.roles()['muzzle']['translation'])
    feed = body.frame('ma_belt_feed', 'belt_feed', (bore[0], bore[1], (cover[:, 2].min() + cover[:, 2].max()) / 2))
    if side == 'left':
        feed['rotation'] = [0.0, 0.0, 1.0, 0.0]
    body.frame('ma_belt_box_socket', 'belt_box_socket', body.roles()['mag_socket']['translation'])


def hanging_belt(body: Body, pattern: str) -> dict:
    """Gun `belt` (norm-name regex): modelled belt between feed and box -> dropped from the gun (drawn belt replaces
    it); rounds = welded pieces of its longest-along-z primitive, ordered from the one nearest the bore; `belt_feed`
    moved onto the first (X toward the second, Z = +Z). -> {pitch m, parts: [(material, p m link frame, n, uv, tri)]}
    of the first round's pieces (centroid within half a pitch), path: round centres feed first (root)}."""
    from malib.sketchfab_attachments import components
    body.rescan()  # flat_uvs added accessors
    s, doc = body.scene, body.doc
    merged = {}  # material -> pieces: one node per round (joint bakes, per-round nodes) => one primitive
    for slot in sorted({n for top in body.find(pattern) for n in s.subtree(top) if 'mesh' in s.nodes[n]}):
        to_root = np.linalg.inv(s.world[body.root]) @ s.world[slot]
        for prim in doc['meshes'][s.nodes[slot]['mesh']]['primitives']:
            p = s.positions(slot, prim)  # root frame (Body.points)
            a = prim['attributes']
            n = s.floats(a['NORMAL']) @ np.linalg.inv(to_root[:3, :3]) if 'NORMAL' in a \
                else np.tile((0.0, 1, 0), (len(p), 1))
            uv = s.floats(a['TEXCOORD_0']) if 'TEXCOORD_0' in a else np.zeros((len(p), 2))
            merged.setdefault(prim.get('material'), []).append((p, n, uv, s.triangles(prim)))
    prims = []
    for material, pieces in merged.items():
        offsets = np.cumsum([0] + [len(q[0]) for q in pieces[:-1]])
        p, n, uv = (np.concatenate([q[k] for q in pieces]) for k in range(3))
        tri = np.concatenate([q[3] + o for q, o in zip(pieces, offsets)])
        prims.append((material, p, n / np.linalg.norm(n, axis=1, keepdims=True), uv, tri, components(tri, p)))
    if not prims:
        raise ValueError(f'belt /{pattern}/: no meshes')
    cases = max(prims, key=lambda q: np.median([np.ptp(q[1][q[4][c]].reshape(-1, 3)[:, 2]) for c in q[5]]))
    centres = [cases[1][cases[4][c]].reshape(-1, 3) for c in cases[5]]
    centres = np.array([(q.min(0) + q.max(0)) / 2 for q in centres])
    bore = np.asarray(body.roles()['muzzle']['translation'])
    order = [int(np.argmin(np.abs(centres[:, 0] - bore[0])))]
    while len(order) < len(centres):
        rest = [i for i in range(len(centres)) if i not in order]
        order.append(min(rest, key=lambda i: np.linalg.norm(centres[i, :2] - centres[order[-1], :2])))
    path = centres[order]
    pitch = float(np.mean(np.linalg.norm(np.diff(path[:, :2], axis=0), axis=1)))
    x = np.r_[path[1, :2] - path[0, :2], 0.0]
    x /= np.linalg.norm(x)
    z = np.array((0.0, 0.0, 1.0))
    basis = np.column_stack((x, np.cross(z, x), z))
    parts = []
    for material, p, n, uv, tri, comps in prims:
        for c in comps:
            q = p[tri[c]].reshape(-1, 3)
            if np.linalg.norm((q.min(0) + q.max(0))[:2] / 2 - path[0, :2]) < pitch / 2:
                used, inverse = np.unique(tri[c].reshape(-1), return_inverse=True)
                parts.append((material, (p[used] - path[0]) @ basis * body.metres, n[used] @ basis, uv[used],
                              inverse.reshape(-1, 3)))
    feed = body.roles()['belt_feed']
    feed['translation'] = path[0].tolist()
    feed['rotation'] = quaternion_from_rotation(basis).tolist()
    for slot in body.find(pattern):
        for node in doc['nodes']:
            if slot in node.get('children', []):
                node['children'].remove(slot)
    return {'pitch': pitch * body.metres, 'parts': parts, 'path': path}


def reparent(body: Body, slot: int, pivot: dict, at: np.ndarray):
    """`slot` moved under frame `pivot` (at `at`, root frame), world kept; matrix node."""
    s, doc = body.scene, body.doc
    local = np.linalg.inv(s.world[body.root]) @ s.world[slot]
    local[:3, 3] -= at
    for n in doc['nodes']:
        if slot in n.get('children', []):
            n['children'].remove(slot)
    node = doc['nodes'][slot]
    for key in ('translation', 'rotation', 'scale'):
        node.pop(key, None)
    node['matrix'] = local.T.reshape(-1).tolist()
    pivot.setdefault('children', []).append(slot)


def break_open(body: Body, family: dict, prepared: Path):
    """`chamber` {node, frame (raw node-name regexes), with (regexes riding along), below | hinge, back m}: barrel `node`
    re-parented under `ma_chamber` (role chamber) at the hinge (x, y: bore x `below` the bore, or `hinge` (x, y) cylinder
    radii off the family `cylinder` axis; z: `back` behind the `frame` node's front); `ma_round` (gun `roundNodes`) =
    the prepared `round` part seated in the chamber (base at the barrel's rear face), load_socket at its centre."""
    spec, doc, s = family['chamber'], body.doc, body.scene
    bore = np.asarray(body.roles()['muzzle']['translation'])
    raw = lambda rx: next(i for i, n in enumerate(doc['nodes']) if re.search(rx, n.get('name') or ''))
    slot = raw(spec['node'])
    frame = body.points([raw(spec['frame'])])
    if 'hinge' in spec:
        drum = body.points([raw(family['cylinder']['node'])])
        lo, hi = drum.min(0), drum.max(0)
        xy = (lo[:2] + hi[:2]) / 2 + (hi[1] - lo[1]) / 2 * np.asarray(spec['hinge'])
    else:
        xy = np.array([bore[0], bore[1] - spec['below'] / body.metres])
    hinge = np.r_[xy, frame[:, 2].min() + spec['back'] / body.metres]
    pivot = body.frame('ma_chamber', 'chamber', hinge)
    reparent(body, slot, pivot, hinge)
    for rx in spec.get('with', []):
        reparent(body, raw(rx), pivot, hinge)
    rear = body.points([slot])[:, 2].max()
    holder = {'name': 'ma_round', 'children': []}
    grafted = round_part(body, family, prepared)
    corners = np.concatenate([np.array([[x, y, z, 1] for x in (a['min'][0], a['max'][0])
                                        for y in (a['min'][1], a['max'][1]) for z in (a['min'][2], a['max'][2])]) @ m.T
                              for mesh, m in grafted for a in
                              (doc['accessors'][q['attributes']['POSITION']] for q in doc['meshes'][mesh]['primitives'])])
    lo, hi = corners[:, :3].min(0), corners[:, :3].max(0)
    seat = np.array([bore[0], bore[1], rear - (hi[2] - lo[2]) / 2])
    for k, (mesh, m) in enumerate(grafted):
        m[:3, 3] += seat - (lo + hi) / 2 - hinge
        doc['nodes'].append({'name': f'ma_round_mesh{k}', 'mesh': mesh, 'matrix': m.T.reshape(-1).tolist()})
        holder['children'].append(len(doc['nodes']) - 1)
    doc['nodes'].append(holder)
    pivot['children'].append(len(doc['nodes']) - 1)
    body.frame('ma_load_socket', 'load_socket', seat)


HAMMER_PIN = (0.5, 0.15, 0.2)
"""Hammer pin in its bounds (x, y up, z rear fractions): low front of the hammer."""


def pivot_in_place(body: Body, slots: list[int], name: str, role: str, at: np.ndarray):
    """`slots` moved under a new TRS frame `name` (role) at `at` (root frame), parented to `slots[0]`'s nearest role
    ancestor (a cylinder stays on its `ma_chamber` crane; source nodes may be mirrored => mirrored role), world kept."""
    s, doc = body.scene, body.doc
    parent = s.parents[slots[0]]
    while not body.role(doc['nodes'][parent]):
        parent = s.parents[parent]
    frame = np.linalg.inv(s.world[body.root]) @ s.world[parent]
    t, r, sc = decompose(np.linalg.inv(frame) @ compose(at, (0, 0, 0, 1), (1, 1, 1)))
    pivot = {'name': name, 'translation': t.tolist(), 'rotation': r.tolist(), 'scale': sc.tolist(),
             'extras': {'mineassaultRole': role}}
    doc['nodes'].append(pivot)
    doc['nodes'][parent]['children'].append(len(doc['nodes']) - 1)
    for slot in slots:
        reparent(body, slot, pivot, at)
    body.rescan()


def revolver_parts(body: Body, family: dict):
    """Family `cylinder` {node, with: regexes riding it} => `ma_cylinder` on its bounds' axis (x, y centre); `hammer`
    {node} => `ma_hammer` at HAMMER_PIN. Raw node-name regexes."""
    doc = body.doc
    raw = lambda rx: next(i for i, n in enumerate(doc['nodes']) if re.search(rx, n.get('name') or ''))
    if 'cylinder' in family:
        spec = family['cylinder']
        slots = [raw(spec['node']), *map(raw, spec.get('with', []))]
        pts = body.points(slots[:1])
        lo, hi = pts.min(0), pts.max(0)
        pivot_in_place(body, slots, 'ma_cylinder', 'cylinder', np.r_[(lo[:2] + hi[:2]) / 2, (lo[2] + hi[2]) / 2])
    if 'hammer' in family:
        slot = raw(family['hammer']['node'])
        pts = body.points([slot])
        lo, hi = pts.min(0), pts.max(0)
        pivot_in_place(body, [slot], 'ma_hammer', 'hammer', lo + (hi - lo) * np.asarray(HAMMER_PIN))


def leaf_slider(body: Body, spec: dict):
    """Ladder leaf `{window: [a, b] of the length behind the muzzle, above: [lo, hi] m over the bore}`: welded pieces
    wholly inside -> `ma_sight_slider` under `ma_sight_rear` (re-parented to the pieces' mesh node: +Y = travel,
    gun `ads.ladder`); aperture SLIDER_CLEAR over the pieces' top centre, on the bore plane."""
    from malib.sketchfab_attachments import components
    s, doc = body.scene, body.doc
    muzzle = np.asarray(body.roles()['muzzle']['translation'])
    every = body.points([body.root])
    z = muzzle[2] + np.asarray(spec['window']) * (every[:, 2].max() - every[:, 2].min())
    y = muzzle[1] + np.asarray(spec['above']) / body.metres
    hits = []
    for slot in s.mesh_slots():
        for k, prim in enumerate(doc['meshes'][s.nodes[slot]['mesh']]['primitives']):
            p, tri = s.positions(slot, prim), s.triangles(prim)
            inside = [c for c in components(tri, p) if
                      (p[tri[c]][..., 2].min() > z[0]) & (p[tri[c]][..., 2].max() < z[1])
                      & (p[tri[c]][..., 1].min() > y[0]) & (p[tri[c]][..., 1].max() < y[1])]
            if inside:
                hits.append((slot, k, prim, tri, np.concatenate(inside), p))
    if len({h[0] for h in hits}) != 1:
        raise ValueError(f'{s.path.name}: leaf slider pieces in {[body.names[h[0]] for h in hits]}, need one mesh node')
    slot = hits[0][0]
    if sum(n.get('mesh') == s.nodes[slot]['mesh'] for n in doc['nodes']) > 1:
        raise ValueError(f'{s.path.name}: slider mesh shared')
    pts = np.concatenate([p[np.unique(tri[c])] for _, _, _, tri, c, p in hits])
    # No peephole modelled: line over the slider's top edge (post tip on it).
    aperture = np.array([body.roles()['sight_front']['translation'][0], pts[:, 1].max() + SLIDER_CLEAR / body.metres,
                         (pts[:, 2].min() + pts[:, 2].max()) / 2])
    world = np.linalg.inv(s.world[body.root]) @ s.world[slot]
    leaf = np.eye(4)
    leaf[:3, 3] = aperture
    leaf = np.linalg.inv(world) @ leaf  # unit-scale, unrotated travel frame under the slider's node
    t, r, k = decompose(leaf)
    if not np.allclose(compose(t, r, k), leaf, atol=1e-6):
        raise ValueError(f'{s.path.name}: slider node scale not axis-aligned, no TRS travel frame')
    post = np.asarray(body.roles()['sight_front']['translation'])
    z = (aperture - post) / np.linalg.norm(aperture - post)
    look = np.eye(4)
    look[:3, :3] = np.column_stack([[1, 0, 0], np.cross(z, [1, 0, 0]), z])  # -Z at the post (iron line check)
    mesh = doc['meshes'][s.nodes[slot]['mesh']]
    split = []
    for _, i, prim, tri, c, _ in hits:
        split.append({**prim, 'indices': body.indices(tri[c])})
        mesh['primitives'][i] = {**prim, 'indices': body.indices(tri[np.setdiff1d(np.arange(len(tri)), c)])}
    doc['meshes'].append({'name': 'ma_sight_slider', 'primitives': split})
    doc['nodes'].append({'name': 'ma_sight_slider', 'mesh': len(doc['meshes']) - 1,
                         'matrix': np.linalg.inv(leaf @ look).T.reshape(-1).tolist()})
    rear = next(i for i, n in enumerate(doc['nodes']) if n.get('name') == 'ma_sight_rear')
    doc['nodes'][body.root]['children'].remove(rear)
    _, q, _ = decompose(look)
    doc['nodes'][rear].update(translation=[0.0, 0.0, 0.0], rotation=q.tolist(), children=[len(doc['nodes']) - 1])
    doc['nodes'][rear]['extras']['sketchfabGuess'] = 'leaf slider centre'
    doc['nodes'].append({'name': 'ma_sight_leaf', 'translation': t.tolist(), 'rotation': r.tolist(),
                         'scale': k.tolist(), 'children': [rear]})
    doc['nodes'][slot].setdefault('children', []).append(len(doc['nodes']) - 1)
    print(f'{s.path.name}: leaf slider {sum(len(h[4]) for h in hits)} triangles, aperture',
          np.round((aperture - muzzle) * body.metres * 1000).astype(int), 'mm from the muzzle')


def tangent_leaf(body: Body, spec: dict):
    """Gun `leaf` {window: [a, b] of the length behind the muzzle, above: [lo, hi] m over the bore; node: mesh node
    raw name regex; cut: triangles (else welded pieces) wholly inside; slide: pieces ride sight_rear (aperture on a drum, +Y
    of its parent = travel); notch True: sight_rear onto the notch (mid floor..top) in their rear LEAF_NOTCH,
    rear-only irons.align; notch [x, y, z] mm: that position verbatim, no align (aperture ring, no notch floor)}. Else
    pieces + sight_rear -> `ma_sight_leaf` (role sight_leaf) at the hinge: `hinge` [x, y, z] mm verbatim, else pieces'
    front end, LEAF_HINGE behind it, mid height of that slab; X = root X. Whole mesh node inside => re-parented, else
    its pieces split off."""
    from malib.sketchfab_attachments import components
    body.rescan()
    s, doc = body.scene, body.doc
    roles = body.roles()
    if 'sight_leaf' in roles:
        raise ValueError(f'{s.path.name}: sight_leaf exists')
    muzzle = np.asarray(roles['muzzle']['translation'])
    every = body.points([body.root])
    z = muzzle[2] + np.asarray(spec['window']) * (every[:, 2].max() - every[:, 2].min())
    y = muzzle[1] + np.asarray(spec['above']) / body.metres
    to_root = np.linalg.inv(s.world[body.root])
    nodes = [i for i, n in enumerate(doc['nodes']) if re.search(spec.get('node', ''), n.get('name') or '')]
    hits = {}
    for slot in s.mesh_slots():
        if slot not in nodes:
            continue
        for k, prim in enumerate(doc['meshes'][s.nodes[slot]['mesh']]['primitives']):
            p, tri = s.positions(slot, prim) @ to_root[:3, :3].T + to_root[:3, 3], s.triangles(prim)
            t = p[tri]
            box = ((t[..., 2].min(1) > z[0]) & (t[..., 2].max(1) < z[1]) & (t[..., 1].min(1) > y[0])
                   & (t[..., 1].max(1) < y[1]))
            inside = np.nonzero(box)[0] if spec.get('cut') else np.concatenate(
                [c for c in components(tri, p) if box[c].all()] or [np.zeros(0, int)])
            if len(inside):
                hits.setdefault(slot, []).append((k, tri, inside, p))
    if not hits:
        raise ValueError(f'{s.path.name}: no leaf pieces in {spec}')
    pts = np.concatenate([p[np.unique(tri[c])] for h in hits.values() for _, tri, c, p in h])
    rear = next(i for i, n in enumerate(doc['nodes']) if n is roles['sight_rear'])
    if isinstance(spec.get('notch'), list):  # explicit mm [x, y, z] (aperture ring: floor/top heuristic assumes
        roles['sight_rear']['translation'] = [v / 1000 / body.metres for v in spec['notch']]  # an open notch)
        roles['sight_rear']['extras']['sketchfabGuess'] = 'leaf notch: explicit'
    elif spec.get('notch'):
        tail = pts[pts[:, 2] > pts[:, 2].max() - LEAF_NOTCH * np.ptp(pts[:, 2])]
        top = tail[np.argmax(tail[:, 1])]
        x = roles['sight_rear']['translation'][0]
        column = column_hits(np.concatenate([p[tri[c]] for h in hits.values() for _, tri, c, p in h]), x, top[2])
        floor = column[column < top[1] - 1e-4 / body.metres]
        y = (top[1] + floor.max()) / 2 if len(floor) else top[1]
        roles['sight_rear']['translation'] = [x, float(y), float(top[2])]
        roles['sight_rear']['extras']['sketchfabGuess'] = 'leaf notch: mid floor..top of its rear end'
        align_irons(body, False)
    if spec.get('slide'):
        if s.parents[rear] != body.root or doc['nodes'][rear].get('children'):
            raise ValueError(f'{s.path.name}: slide leaf needs a childless sight_rear under the root')
        carrier, name = rear, 'ma_sight_slider'
    else:
        if isinstance(spec.get('hinge'), list):  # explicit mm [x, y, z]: off the leaf-piece front-edge midpoint
            hinge = np.asarray(spec['hinge'], float) / 1000 / body.metres
            guess = 'leaf hinge: explicit'
        else:
            front = pts[pts[:, 2] < pts[:, 2].min() + LEAF_HINGE / body.metres]
            hinge = np.array((muzzle[0], (front[:, 1].min() + front[:, 1].max()) / 2,
                              pts[:, 2].min() + LEAF_HINGE / 2 / body.metres))
            guess = 'leaf front end'
        body.frame('ma_sight_leaf', 'sight_leaf', hinge, sketchfabGuess=guess)
        carrier, name = len(doc['nodes']) - 1, 'ma_sight_leaf_mesh'
    wrappers = {}
    for slot, pieces in hits.items():
        node = doc['nodes'][slot]
        parent = s.parents[slot]
        if parent not in wrappers:
            wrappers[parent] = chain_copy(body, carrier, parent, name, wrappers)
        mesh = doc['meshes'][node['mesh']]
        if all(len(c) == len(tri) for _, tri, c, _ in pieces) and len(pieces) == len(mesh['primitives']):
            doc['nodes'][parent]['children'].remove(slot)
            doc['nodes'][wrappers[parent]].setdefault('children', []).append(slot)
            continue
        if sum(n.get('mesh') == node['mesh'] for n in doc['nodes']) > 1:
            raise ValueError(f'{s.path.name}: leaf mesh of {node.get("name")} shared')
        split = []
        for k, tri, c, _ in pieces:
            prim = mesh['primitives'][k]
            split.append({**prim, 'indices': body.indices(tri[c])})
            mesh['primitives'][k] = {**prim, 'indices': body.indices(tri[np.setdiff1d(np.arange(len(tri)), c)])}
        doc['meshes'].append({'name': f'{name}_{node.get("name", slot)}', 'primitives': split})
        doc['nodes'].append({'name': f'{name}_{node.get("name", slot)}', 'mesh': len(doc['meshes']) - 1,
                             **{k: node[k] for k in ('matrix', 'translation', 'rotation', 'scale') if k in node}})
        doc['nodes'][wrappers[parent]].setdefault('children', []).append(len(doc['nodes']) - 1)
    if carrier != rear:
        doc['nodes'][body.root]['children'].remove(rear)
        sight = doc['nodes'][rear]
        t = np.linalg.inv(local_of(doc['nodes'][carrier])) @ local_of(sight)
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            sight.pop(key, None)
        tt, r, _ = decompose(t)
        sight.update(translation=tt.tolist(), rotation=r.tolist())
        doc['nodes'][carrier].setdefault('children', []).append(rear)
    body.rescan()
    print(f'{s.path.name}: leaf {"slide" if carrier == rear else "hinge"}: {len(pts)} vertices of',
          [doc['nodes'][i].get('name') for i in hits])


def chain_copy(body: Body, carrier: int, slot: int, prefix: str, cache: dict | None = None) -> int:
    """`slot`'s root-to-`slot` ancestor chain copied under `carrier` (a root child), locals verbatim except the top
    (carrier offset folded in): the source's matrix / TRS evaluation (mirrored matrices) stays as authored. `cache`
    (source slot -> its copy): shared across calls so chains with a common ancestor beyond their immediate parent
    (e.g. two pieces under siblings of the same grandparent) don't each re-copy it (duplicate glTF node names). ->
    copy of `slot`."""
    doc, s = body.doc, body.scene
    cache = {} if cache is None else cache
    chain = []
    while slot != body.root and slot not in cache:
        chain.append(slot)
        slot = s.parents[slot]
    at = cache.get(slot, carrier)
    for source in reversed(chain):
        node = {'name': f'{prefix}_{doc["nodes"][source].get("name", source)}'}
        if at == carrier:
            top = np.linalg.inv(local_of(doc['nodes'][carrier])) @ local_of(doc['nodes'][source])
            node['matrix'] = top.T.reshape(-1).tolist()
        else:
            node.update({key: doc['nodes'][source][key] for key in ('matrix', 'translation', 'rotation', 'scale')
                         if key in doc['nodes'][source]})
        doc['nodes'].append(node)
        doc['nodes'][at].setdefault('children', []).append(len(doc['nodes']) - 1)
        at = len(doc['nodes']) - 1
        cache[source] = at
    return at


def local_of(node: dict) -> np.ndarray:
    if 'matrix' in node:
        return np.asarray(node['matrix'], float).reshape(4, 4).T
    return compose(node.get('translation', [0, 0, 0]), node.get('rotation', [0, 0, 0, 1]), node.get('scale', [1, 1, 1]))


def level_irons(body: Body, hide=()):
    """Ladder irons judged as the game draws them (irons.ladder_level), gun `hide` nodes left out; remaining problem
    => error."""
    from malib.gltf import Gltf
    found = irons.check_model(Gltf(body.scene.path, body.doc, bytes(body.binary)),
                              {'ads': {'ladder': True}, 'hide': list(hide)}, body.metres)
    errors, _ = irons.problems(found[0])
    if errors:
        raise ValueError(f'{body.scene.path.name}: ladder irons: {errors}')


def bipod(body: Body, spec: dict):
    """Gun `bipod` {hinge, left, right (node regexes), deg, splayDeg, seconds}: stowed legs (rest) swung `deg` about
    the root X axis through the `hinge` bounds centre, feet splayed out `splayDeg` -> clip `bipod` (BIPOD_KEYS keys:
    linear TRS keys would let the pivot drift); roles `bipod` at the hinge, `bipod_<side>_contact` at each foot (leg
    child => follows the clip)."""
    s, doc = body.scene, body.doc
    to_root = np.linalg.inv(s.world[body.root])
    hinge = body.points([body.one(spec['hinge'])])
    pivot = (hinge.min(0) + hinge.max(0)) / 2
    body.frame('ma_bipod', 'bipod', pivot)
    times = np.linspace(0, spec['seconds'], BIPOD_KEYS)
    samplers, channels = [], []
    for side, sign in (('left', -1), ('right', 1)):
        slot = body.one(spec[side])
        body.trs(slot)
        leg = doc['nodes'][slot]
        local = compose(leg['translation'], leg['rotation'], leg['scale'])
        parent = to_root @ s.world[s.parents[slot]]
        pts = body.points([slot])
        foot_root = pts[np.argmax(np.linalg.norm(pts - pivot, axis=1))]
        t_keys, r_keys = [], []
        for f in times / spec['seconds']:
            e = f * f * (3 - 2 * f)
            rx, rz = np.radians(spec['deg'] * e), np.radians(sign * spec['splayDeg'] * e)
            swing = np.eye(4)
            swing[:3, :3] = np.array([[np.cos(rz), -np.sin(rz), 0], [np.sin(rz), np.cos(rz), 0], [0, 0, 1]]) @ \
                np.array([[1, 0, 0], [0, np.cos(rx), -np.sin(rx)], [0, np.sin(rx), np.cos(rx)]])
            swing[:3, 3] = pivot - swing[:3, :3] @ pivot
            t, r, _ = decompose(np.linalg.inv(parent) @ swing @ parent @ local)
            t_keys.append(t)
            r_keys.append(r if not r_keys or np.dot(r, r_keys[-1]) >= 0 else -r)
        inp = body.floats(times, 'SCALAR')
        for path, keys, kind in (('translation', t_keys, 'VEC3'), ('rotation', r_keys, 'VEC4')):
            samplers.append({'input': inp, 'output': body.floats(keys, kind), 'interpolation': 'LINEAR'})
            channels.append({'sampler': len(samplers) - 1, 'target': {'node': slot, 'path': path}})
        foot = np.linalg.inv(parent @ local) @ np.r_[foot_root, 1]
        doc['nodes'].append({'name': f'ma_bipod_{side}_contact', 'translation': foot[:3].tolist(),
                             'extras': {'mineassaultRole': f'bipod_{side}_contact'}})
        leg.setdefault('children', []).append(len(doc['nodes']) - 1)
    doc.setdefault('animations', []).append({'name': 'bipod', 'samplers': samplers, 'channels': channels})


def body_model(path: Path, metres: float, family: dict, motion: dict, gun: dict, colour) \
        -> tuple[bytes, dict, tuple | None, list, dict | None]:
    """Root (role root) = motion target weapon; hand targets its direct children at identity; mag_drop at mag_socket;
    family parts, irons, rails, sockets; gun `frames` ({@link #place}). -> (glb, roles, top rail
    (length, section depth) m, extra optic-hidden node names)."""
    body = Body(path, metres)
    doc = body.doc
    root = doc['nodes'][body.root]
    if body.role(root) != 'root':
        raise ValueError(f'{path}: scene root lacks role root')
    # `stockless` (handguns): prepare's long-gun `butt` prior => client shoulder pocket, gun at the eye
    dropped = GUESSED + (('butt',) if family.get('stockless') else ())
    replaced = [i for i, n in enumerate(doc['nodes']) if body.role(n) in dropped]
    root['children'] = [c for c in root['children'] if c not in replaced]
    for i in replaced:
        doc['nodes'][i].update(name=doc['nodes'][i]['name'] + '_guess', extras={'replaced': doc['nodes'][i]['extras']})
    pieces(body, gun.get('pieces', {}))
    if 'unfold' in gun:
        unfold(body, gun['unfold'])
    if 'triggerAt' in gun:  # trigger welded into its guard: empty pull node
        doc['nodes'].append({'name': 'trigger', 'translation': [v / 1000 / metres for v in gun['triggerAt']]})
        root['children'].append(len(doc['nodes']) - 1)
        body.rescan()
    for name, at in gun.get('nodes', {}).items():  # family part with no own mesh (handle on the bolt): empty node
        doc['nodes'].append({'name': name, 'translation': [v / 1000 / metres for v in at]})
        root['children'].append(len(doc['nodes']) - 1)
        body.rescan()
    if 'breech' not in body.roles():  # prepare found none: bore axis at the barrel's (else slide's) rear end
        muzzle = body.roles()['muzzle']['translation']
        tube = body.find(r'\bbarrel') or body.find(family['parts'].get('slide', '(?!)'))
        rear = body.points(tube)[:, 2].max() if tube else muzzle[2] + gun['barrelMm'] / 1000 / body.metres  # unnamed meshes
        body.frame('ma_breech', 'breech', (muzzle[0], muzzle[1], rear))
    moving_parts(body, family)
    if 'boltGroup' in family:
        bolt_group(body, family)
    if 'grips' in family:
        stock_grips(body, family, motion)
    place(body, gun, False)
    buis = isinstance(family.get('irons'), dict) and 'buis' in family['irons']
    tip, grafted = buis_irons(body, family['irons']['buis'], family.get('rail')) if buis \
        else (iron_line(body, family.get('irons')), [])
    if 'eyeBehind' in family and 'cheek' not in gun.get('frames', {}):  # pistol: eye on the line, arm's length back
        rear, front = (np.asarray(body.roles()[k]['translation']) for k in ('sight_rear', 'sight_front'))
        eye = rear - (front - rear) / np.linalg.norm(front - rear) * family['eyeBehind'] / metres
        if 'cheek' in body.roles():  # prepare prior (shared per title), not measured
            body.roles()['cheek']['translation'] = eye.tolist()
        else:
            body.frame('ma_cheek', 'cheek', eye)
    elif 'cheek' not in body.roles() and not family.get('stockless'):  # butt = muzzle + lengthM (`butt` role later)
        rear, front = (np.asarray(body.roles()[k]['translation']) for k in ('sight_rear', 'sight_front'))
        line = (front - rear) / np.linalg.norm(front - rear)
        z = body.roles()['muzzle']['translation'][2] + (gun['lengthM'] - gun.get('cheekFromButt', CHEEK_FROM_BUTT)) / metres
        body.frame('ma_cheek', 'cheek', rear + line * (z - rear[2]) / line[2])
    if not buis and (not isinstance(family.get('irons'), dict) or family['irons'].get('align', True)):
        align_irons(body)
    rail = top_rail(body, family['rail'], gun.get('railExtension'), family.get('railGap', RAIL_GAP)) \
        if 'rail' in family else None
    post = front_post(body, tip, family['optic_hides']) if 'optic_hides' in family and not buis else None
    if 'optic_hides' in family:
        from sketchfab_prepare import norm_name
        for slot, node in enumerate(doc['nodes']):
            if re.search(family['optic_hides'], norm_name(node.get('name') or '')) or node.get('name') == post:
                body.trs(slot)
    sockets(body, family, gun)
    if 'loadSocket' in family:
        loader(body, family, motion, path.parent)
    if 'chamber' in family:
        break_open(body, family, path.parent)
        body.rescan()
    revolver_parts(body, family)
    cover = feed_cover(body, gun['cover']) if 'cover' in gun else None
    if 'slider' in (family.get('irons') or {}):
        leaf_slider(body, family['irons']['slider'])
        level_irons(body)
    if 'bipod' in gun:
        bipod(body, gun['bipod'])
    root['extras']['mineassaultMotionTarget'] = 'weapon'
    for channel in HANDS:
        doc['nodes'].append({'name': f'mineassault_{channel}_target', 'extras': {'mineassaultMotionTarget': channel}})
        root['children'].append(len(doc['nodes']) - 1)
    flat_uvs(doc, body.binary)
    colour(doc, body.binary)
    if 'magSocket' in gun:  # merged mesh, welded magazine dropped: feed lips point, mm root frame
        body.frame('ma_mag_socket', 'mag_socket', [v / 1000 / metres for v in gun['magSocket']])
    if 'mag_socket' in body.roles():
        socket = body.roles()['mag_socket']
        if any(q['category'] == 'magazine' and q['placement'] == 'attached' for q in report_row(path.parent)['parts']):
            lips = feed_lips(seated_magazine(path.parent, report_row(path.parent)), metres, insert(motion))
            socket['translation'] = (np.asarray(socket['translation']) + lips).tolist()
            if family.get('grips', {}).get('left') == 'mag_socket' and 'grip_left' not in gun.get('frames', {}):
                held = body.roles()['grip_left']  # stock_grips placed it off the pre-lips socket
                held['translation'] = (np.asarray(held['translation']) + lips).tolist()
        body.frame('ma_mag_drop', 'mag_drop', socket['translation'])['rotation'] = socket.get('rotation', [0, 0, 0, 1])
    belt = None
    if family.get('feed') == 'belt':
        belt_frames(body, cover, gun.get('beltSide', 'left'))
        belt = hanging_belt(body, gun['belt']) if 'belt' in gun else None
    place(body, gun, True)
    if 'leaf' in family:  # after `frames`: sight_rear becomes leaf-local
        tangent_leaf(body, family['leaf'])
        level_irons(body)
    standard_grips(body, motion)
    return body.encode(), body.roles(), rail, ([post] if post else []) + grafted, belt


def standard_grips(body: Body, motion: dict):
    """grip_right / grip_left (root frame) -> `rig.standard_grip` of the motion source hand: priors (canonical MW grips)
    and `frames` rotations keep only their +Y."""
    reference, _ = source_reference(motion)
    source = motion['source']
    for role, node in body.roles().items():
        if role in ('grip_right', 'grip_left'):
            hand = reference.hand(source['hands'][source['contacts'][role]['hand']])[:3, :3]
            node['rotation'] = [float(v) for v in quaternion_from_rotation(
                standard_grip(hand, quaternion_matrix(node.get('rotation', [0, 0, 0, 1]))))]


def place(body: Body, gun: dict, final: bool):
    """Gun `frames` role -> mm [x, y, z] | {at, rotation [x, y, z, w]} (root frame) over generated frames; applied
    before derived frames (eye, pump grab) and again last over late ones (sights, align). `belt_guide_<n>` = new
    belt_guide frame, interface of that name; `<role>:<interface>` = that interface's frame, new if missing (fixed
    `mount_socket:sight` of a welded optic); PLACED_NEW roles without a prepare prior created. Unknown role at the end
    raises."""
    roles = body.roles() | {body.role(n): n for n in body.doc['nodes']
                            if (n.get('extras') or {}).get('mineassaultInterface') == 'top'} \
        | {n['extras']['mineassaultInterface']: n for n in body.doc['nodes']
           if body.role(n) == 'belt_guide'} \
        | {f'{body.role(n)}:{n["extras"]["mineassaultInterface"]}': n for n in body.doc['nodes']
           if (n.get('extras') or {}).get('mineassaultInterface')}
    for role, f in gun.get('frames', {}).items():
        if re.fullmatch(r'belt_guide_\d+', role) and role not in roles:
            roles[role] = body.frame(f'ma_{role}', 'belt_guide', (0, 0, 0), interface=role)
        if ':' in role and role not in roles:
            base, interface = role.split(':')
            name = f'ma_rail_{interface}_{base[5:]}' if base.startswith('rail_') else f'ma_{base}_{interface}'
            roles[role] = body.frame(name, base, (0, 0, 0), interface=interface)
        if role in PLACED_NEW and role not in roles:
            roles[role] = body.frame(f'ma_{role}', role, (0, 0, 0))
        if role not in roles and not final:
            continue
        at, rotation = (f['at'], f.get('rotation')) if isinstance(f, dict) else (f, None)
        roles[role]['translation'] = [v / 1000 / body.metres for v in at]
        if rotation:
            roles[role]['rotation'] = rotation


def insert(motion: dict) -> str:
    """Motion family's magazine insertion axis (`mag_socket` contact `insert`)."""
    return motion['source']['contacts'].get('mag_socket', {}).get('insert', '+Y')


def feed_lips(part: Path, metres: float, axis: str) -> np.ndarray:
    """Seated magazine part (origin = bounds top centre) -> its {@link rig.feed_lips}."""
    from sketchfab_prepare import Scene
    s = Scene(part)
    pts = np.concatenate([s.positions(slot, prim)[s.triangles(prim).reshape(-1)] for slot in s.mesh_slots()
                          for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']])
    return rig_feed_lips(pts, metres, axis)


def report_row(prepared: Path) -> dict:
    report = prepared.parent / 'report.jsonl'
    return next(r for r in map(json.loads, report.read_text().splitlines()) if r['model'] == prepared.name)


def flat_gui(path: Path) -> dict | None:
    """Magazine `display.gui` for a flat box magazine (thinnest / middle extent <= 0.6): broad face to the camera,
    feed lips up-right on a 45 deg diagonal, scaled so the rotated box keeps the unrotated longest side; round
    (long / middle < 1.3) => face-on only. Not flat => None (default view)."""
    body = Body(path, 1.0)
    pts = body.points([body.root])
    centre, extent = (pts.min(0) + pts.max(0)) / 2, pts.max(0) - pts.min(0)
    thin, mid, long = (int(i) for i in np.argsort(extent))
    if extent[thin] > 0.6 * extent[mid]:
        return None
    mount = next(i for i, n in enumerate(body.doc['nodes']) if body.role(n) == 'mount')
    top = (np.linalg.inv(body.scene.world[body.root]) @ body.scene.world[mount])[:3, 3] - centre
    axis = lambda i, sign: np.eye(3)[i] * sign
    ln = axis(long, 1 if top[long] >= 0 else -1)
    mi = axis(mid, 1)
    round_ = extent[long] < 1.3 * extent[mid]
    angle = 0 if round_ else np.radians(45)
    u = np.array([np.cos(angle), np.sin(angle), 0.0]) if not round_ else np.array([1.0, 0.0, 0.0])
    w = np.array([-u[1], u[0], 0.0])
    model = np.stack([ln, mi, np.cross(ln, mi)], 1)
    m = np.stack([u, w, [0.0, 0.0, 1.0]], 1) @ model.T
    corners = np.array([[x, y, z] for x in (-1, 1) for y in (-1, 1) for z in (-1, 1)]) * extent / 2
    shown = np.abs(corners @ m.T)[:, :2].max() * 2
    scale = min(1.0, extent.max() / shown)
    b = np.degrees(np.arcsin(np.clip(m[0, 2], -1, 1)))
    a = np.degrees(np.arctan2(-m[1, 2], m[2, 2]))
    c = np.degrees(np.arctan2(-m[0, 1], m[0, 0]))
    return {'rotate': [round(float(v), 3) + 0.0 for v in (a, b, c)], 'scale': [round(float(scale), 4)] * 3}


def seated_magazine(prepared: Path, row: dict) -> Path:
    """Largest attached magazine part (bounds volume)."""
    mags = [p for p in row['parts'] if p['category'] == 'magazine' and p['placement'] == 'attached']
    if not mags:
        raise ValueError(f'{prepared.name}: no seated magazine split')
    seated = max(mags, key=lambda p: np.prod(np.subtract(p['bounds'][1], p['bounds'][0])))
    return prepared / 'parts' / f'{seated["name"]}.glb'


def rl_def(rl: str) -> dict:
    ns, path = rl.split(':', 1)
    return json.loads((TACZ / 'mineassault' / ns / 'magazines' / f'{path}.json').read_text())


def pack_requires(spec: dict, families: dict, fitted: bool) -> list[str]:
    return [*spec['requires'], *sorted({m['motion']['family'].split(':')[0] for _, m, _, _ in families.values()}),
            *([a['id'] for a in attachment_packs(spec)] if fitted else [])]


def attachment_packs(spec: dict) -> list[dict]:
    """Spec `attachments`: {id, pack} or a list of them."""
    entry = spec.get('attachments', [])
    return entry if isinstance(entry, list) else [entry]


def attachments(spec: dict) -> dict:
    """slot -> [(RL, def)] of the spec's attachment packs."""
    out = {}
    for entry in attachment_packs(spec):
        for f in sorted((ROOT / entry['pack']).glob('mineassault/*/attachments/*.json')):
            d = json.loads(f.read_text())
            out.setdefault(d['slot'], []).append((f'{f.parts[-3]}:{f.stem}', d))
    return out


def slots(spec: dict, family_key: str, family: dict, body_nodes: list[str], fitted: dict, irons: list[str]) -> dict:
    """Family `slots`: slot -> attachment ids of any kind (`*` = every one of the slot's kind); rail slot on `top`;
    optics hide `optic_hides` nodes + `irons` (rail or mount socket)."""
    from sketchfab_prepare import norm_name
    out = {}
    for slot, ids in family.get('slots', {}).items():
        pool = fitted.get(slot, []) if ids == '*' else [x for kind in fitted.values() for x in kind]
        accepts = [rl for rl, _ in pool if ids == '*' or rl.split(':', 1)[1] in ids]
        if not accepts:
            continue
        entry = {'accepts': accepts}
        if slot in family.get('railSlots', ()):
            entry['rail'] = 'top'
        hide = [n for n in body_nodes if slot == 'sight' and 'optic_hides' in family
                and re.search(family['optic_hides'], norm_name(n))] + (irons if slot == 'sight' else [])
        if hide:
            entry['placement'] = {rl: {'hide': hide} for rl in accepts}
        out[slot] = entry
    return out


def family_setup(spec: dict) -> dict:
    """Spec family key -> (family, motion spec, reference def, gun sounds)."""
    foleys = [m for m in (load_spec(SPECS / f'{f["spec"]}.json') for f in spec['families'].values()) if 'foley' in m]

    def owner(event: str, own: dict) -> dict:
        """Family motion spec whose foley pack copies `event` (fire sounds of another gun's reference); `own` (the
        family's motion) first, else spec order decides a shared event (`dry_fire`)."""
        path = event.split(':', 1)[1]
        for m in ((own, *foleys) if 'foley' in own else foleys):
            prefix = m['foley']['prefix']
            if path.startswith(tuple(prefix) if isinstance(prefix, list) else prefix) or path in m['foley'].get('events', []):
                return m
        raise ValueError(f'sound {event}: in no family foley pack of this spec')

    families = {}
    for key, f in spec['families'].items():
        motion = load_spec(SPECS / f'{f["spec"]}.json')
        reference = json.loads((ROOT / f['reference']).read_text())
        # `soundReference`: handling foley of the motion source; fire sounds stay the reference gun's
        handling = json.loads((ROOT / f['soundReference']).read_text()) if 'soundReference' in f else reference
        sounds = {}
        for named, source_key in motion['sounds'].items():
            sound_key = sound_key_of(motion, named)
            if isinstance(source_key, dict):  # literal gun sound (keyed families: no foley pack of their own)
                sounds[sound_key] = source_key
                continue
            if source_key in motion.get('foley', {}).get('cuts', {}):
                sounds[sound_key] = cut_sound(motion, source_key)[0]
                continue
            sound = dict((reference if sound_key.startswith(('fire', 'dryFire')) else handling)['sounds'][source_key])
            sound['event'] = foley_event(owner(sound['event'], motion), sound['event'])
            sounds[sound_key] = sound
        if 'casing' in reference['sounds']:
            sounds['casing'] = reference['sounds']['casing']
        families[key] = (f, motion, reference, sounds)
    return families


def build(spec: dict, out_root: Path) -> Path:
    ns = spec['namespace']
    out = out_root / spec['pack']
    models = out / 'assets' / ns / 'models'
    models.mkdir(parents=True, exist_ok=True)
    defs, lang, credits = {}, {}, []
    for cal, entry in spec['calibres'].items():
        if entry.get('round') is None:  # WFLib's variants as they are
            continue
        source = TACZ / 'mineassault/tz_tacz/rounds/round' / f'{entry["round"]}.json'
        variant = entry.get('variant', f'wflib:{cal}/ball')
        defs[f'rounds/{entry["round"]}'] = {**json.loads(source.read_text()), **({'variant': variant} if variant else {})}
    families = family_setup(spec)
    fitted = attachments(spec)
    mount_spec = mounts.load()
    textures = out / 'assets' / ns / 'textures' / 'sketchfab'
    seats, rails, belts = {}, {}, {}
    for gun_id, g in spec['guns'].items():
        mount = mounts.entry(mount_spec, spec['pack'], gun_id)
        g = {**g, 'frames': {**g.get('frames', {}), **mount.get('frames', {})}} if mount else g
        family, motion, reference, sounds = families[g['family']]
        family = {**family, **{k: g[k] for k in GUN_FAMILY_KEYS if k in g}}
        prepared = SKETCH / f'prepared_{g.get("creator", spec["creator"])}' / g['model']
        if isinstance(family.get('round'), dict) and 'donor' in family['round']:
            donor = family['round']  # prepared part of a model outside the spec, scaled to its cartridge length
            part = SKETCH / f'prepared_{donor["donor"]["creator"]}' / donor['donor']['model'] / 'parts' / f'{donor["part"]}.glb'
            extent = glb_extent(part)
            family['roundPart'] = part
            family['roundScale'] = donor['lengthMm'] / 1000 / (extent * g['lengthM'] / report_row(prepared)['length'])
        elif isinstance(family.get('round'), dict):  # another gun's prepared part, scaled
            other = spec['guns'][family['round']['gun']]
            source = SKETCH / f'prepared_{other.get("creator", spec["creator"])}' / other['model']
            family['roundScale'] = family['round']['scale'] * (other['lengthM'] / report_row(source)['length']) / (
                g['lengthM'] / report_row(prepared)['length'])
            family['roundPart'] = source / 'parts' / f'{family["round"]["part"]}.glb'
        row = report_row(prepared)
        metres = g['lengthM'] / row['length']
        try:
            body, roles, rail, irons, belt = body_model(prepared / f'{g["model"]}.glb', metres, family, motion, g,
                                                        lambda d, b: flat_materials(d, b, ns, gun_id, textures))
        except Exception as e:
            e.add_note(f'gun {gun_id}')
            raise
        (models / f'{gun_id}.glb').write_bytes(body)
        if belt is not None:
            belts[gun_id] = (models / f'{gun_id}.glb', belt, np.asarray(roles['mag_socket']['translation']))
        third = third_person(roles['grip_right']['translation'], metres / MW_UNIT)
        seats[gun_id] = (prepared, row, third)
        rails[gun_id] = rail
        display = {'thirdPerson': third, 'gui': {'rotate': [0, -90, 0]}, 'ground': {'scale': [10 * metres] * 3},
                   'frame': {'scale': [20 * metres] * 3}}
        feed = family.get('feed', 'magazine')
        accepts = list(dict.fromkeys(m.get('duplicateOf', f'{ns}:mag/{key}') for key, m in spec.get('magazines', {}).items()
                                     if spec['guns'][m.get('model', m.get('gun'))]['calibre'] == g['calibre']
                                     and m.get('feed', 'magazine') == feed))
        gun_recoil = {**g['recoil'], **{k: v for k, v in reference['recoil'].items() if k in RECOIL_SHOOTER}}
        gun = {
            'feed': g['feed'] if 'feed' in g else {feed: {'accepts': accepts}},
            'action': family.get('action', 'closed'),
            'fireModes': g.get('fireModes', ['auto', 'semi']),
            'operations': family['operations'],
            'rpm': g['rpm'],
            'ballistics': {'barrelLength': g['barrelMm']},
            'spread': reference['spread'],
            'recoil': gun_recoil,
            'ads': {**{k: reference['ads'][k] for k in ('time', 'zoom')}, **g.get('ads', {})},
            'massKg': g['massKg'],
            'model': f'{ns}:models/{gun_id}.glb',
            'display': display,
            'flash': family.get('flash', 'rifle'),
            'animationFamily': motion['motion']['family'],
            'sounds': sounds,
        }
        if family.get('shoulder'):
            gun['thirdPerson'] = {'animation': 'rpg'}
        if 'bipod' in g:
            gun['bipod'] = True
            gun['animations'] = {'bipod': {'clip': 'bipod', 'start': 0, 'end': g['bipod']['seconds']}}
        if 'burst' in g:
            gun['burst'] = g['burst']
        if 'cycle' in g or feed == 'belt':
            gun['cycle'] = g.get('cycle', {'load': 0.012, 'jitter': 0.02})
        if 'rocket' in family or 'chamber' in family:
            gun['roundNodes'] = {'ma_rocket' if 'rocket' in family else 'ma_round': 0}
        if rail is not None:
            gun['rails'] = {'top': {}}
        names = [n.get('name') for n in glb_doc(models / f'{gun_id}.glb')['nodes'] if n.get('name')]
        gun_slots = slots(spec, g['family'], family, names, fitted, irons)
        for slot, rl in g.get('defaults', {}).items():  # fitted when crafted
            gun_slots[slot]['default'] = rl
        if gun_slots:
            gun['slots'] = gun_slots
        heat = barrelheat.spec(gun_id, g['calibre'], g['massKg'])
        if heat:
            gun['barrel'] = heat
        gun = mounts.merged(gun, mount_spec, mount, fitted)
        gun.update(g.get('def', {}))
        defs[f'guns/{gun_id}'] = gun
        credit = glb_doc(prepared / f'{g["model"]}.glb')['asset']['copyright']
        credits.append(f'- `models/{gun_id}.glb`: {credit}')
        lang[f'item.{ns}.{gun_id}'] = g['name']
    for key, m in spec.get('magazines', {}).items():
        calibre = spec['guns'][m.get('model', m.get('gun'))]['calibre']
        model = {}
        if 'model' in m:  # else loose belt (`gun` = calibre): no model, drawn by its `link` alone
            prepared, row, third = seats[m['model']]
            part = seated_magazine(prepared, row)
            lips = feed_lips(part, spec['guns'][m['model']]['lengthM'] / row['length'],
                             insert(families[spec['guns'][m['model']]['family']][1])).tolist()

            gun_metres = spec['guns'][m['model']]['lengthM'] / row['length']

            def mag_doc(d, b, key=key, lips=lips, m=m, gun_metres=gun_metres):
                flat_materials(d, b, ns, f'mag_{key}', textures)
                mount = [n for n in d['nodes'] if (n.get('extras') or {}).get('mineassaultRole') == 'mount']
                if len(mount) != 1:
                    raise ValueError(f'{part}: {len(mount)} mount frames, need one')
                mount[0]['translation'] = lips
                if 'link' in m:
                    d['nodes'].append({'name': 'ma_belt_spawn', 'extras': {'mineassaultRole': 'belt_spawn'},
                                       **(belt_mouth(belts[m['model']], lips) if m['model'] in belts else {
                                           'translation': [a + v / 1000 / gun_metres
                                                           for a, v in zip(lips, m.get('spawn', (0, 0, 0)))],
                                           'rotation': [0.0, 0.0, 0.7071068, 0.7071068]})})
                    next(n for n in d['nodes'] if mount[0] in [d['nodes'][c] for c in n.get('children', [])])[
                        'children'].append(len(d['nodes']) - 1)
            doc, binary = glb_doc(part), bytearray(chunks(part)[1][1])
            flat_uvs(doc, binary)
            mag_doc(doc, binary)
            (models / f'mag_{key}.glb').write_bytes(encode(doc, binary))
            gui = flat_gui(models / f'mag_{key}.glb')
            model = {'model': f'{ns}:models/mag_{key}.glb',
                     'display': {'thirdPerson': third, **({'gui': gui} if gui else {})}}
            credits.append(f'- `models/mag_{key}.glb` ({m["model"]} magazine): '
                           + glb_doc(prepared / f'{prepared.name}.glb')['asset']['copyright'])
        belt = None
        if 'link' in m:  # `link` {gun, scale}: that gun's belt link, scaled
            gun_glb, source, _ = belts[m['link']['gun']]
            scale = m['link'].get('scale', 1.0)
            (models / f'mag_{key}_link.glb').write_bytes(link_glb(gun_glb, source, scale))
            belt = {'link': f'{ns}:models/mag_{key}_link.glb', 'pitch': round(source['pitch'] * scale, 5)}
        hud = spec['calibres'][calibre].get('hud')
        defs[f'magazines/mag/{key}'] = {'calibre': f'wflib:{calibre}', 'capacity': m['capacity'],
                                        **{k: m[k] for k in ('feed', 'maxLinks') if k in m},
                                        **({'hudShape': rl_def(hud)['hudShape']} if hud else {}),
                                        'massKg': m.get('massKg', 0.33), **model, **({'belt': belt} if belt else {})}
        lang[f'item.{ns}.mag.{key}'] = m['name']
    for path, d in defs.items():
        f = out / 'mineassault' / ns / f'{path}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(d, indent=2) + '\n')
    (out / 'assets' / ns / 'lang').mkdir(parents=True, exist_ok=True)
    (out / 'assets' / ns / 'lang' / 'en_us.json').write_text(json.dumps(lang, indent=1) + '\n')
    (out / 'CREDITS.md').write_text('# Credit required\n\n' + '\n'.join(credits) + '\n')
    (out / 'pack.mcmeta').write_text(json.dumps({
        'pack': {'pack_format': 34, 'description': spec['description']},
        'mineassault': {'id': spec['pack'], **({'tab': spec['tab']} if 'tab' in spec else {}),
                        'requires': pack_requires(spec, families, fitted)}}, indent=2) + '\n')
    print('top rails (length, section depth, eye mm):',
          {k: (round(v[0], 3), round(v[1] * 1000, 2), round(v[2], 1)) for k, v in rails.items() if v is not None})
    return out


def belt_mouth(gun_belt: tuple, lips: list) -> dict:
    """Box's `belt_spawn` TRS: the gun's modelled belt (`path`, feed first) crossing the box top (mag_socket height)
    -> box frame (mag_socket -> `lips`), X back along the path (out of the box), Z = +Z."""
    _, belt, socket = gun_belt
    path = belt['path']
    k = next(i for i in range(1, len(path)) if path[i, 1] < socket[1])
    a, b = path[k - 1], path[k]
    at = a + (b - a) * (a[1] - socket[1]) / (a[1] - b[1])
    x = np.r_[(a - b)[:2], 0.0]
    x /= np.linalg.norm(x)
    z = np.array((0.0, 0.0, 1.0))
    return {'translation': (at - socket + np.asarray(lips)).tolist(),
            'rotation': quaternion_from_rotation(np.column_stack((x, np.cross(z, x), z))).tolist()}


def link_glb(gun: Path, belt: dict, scale: float) -> bytes:
    """Gun `belt` link pieces (see hanging_belt) x `scale` -> standalone GLB, metres, the gun's materials / images."""
    from malib.gltf import Writer
    src = glb_doc(gun)
    used = sorted({m for m, *_ in belt['parts']})
    materials = [json.loads(json.dumps(src['materials'][i])) for i in used]
    textures = sorted({m['pbrMetallicRoughness']['baseColorTexture']['index'] for m in materials
                       if 'baseColorTexture' in m.get('pbrMetallicRoughness', {})})
    for m in materials:
        if 'baseColorTexture' in m.get('pbrMetallicRoughness', {}):
            m['pbrMetallicRoughness']['baseColorTexture']['index'] = textures.index(
                m['pbrMetallicRoughness']['baseColorTexture']['index'])
    images = sorted({src['textures'][t]['source'] for t in textures})
    doc = {'asset': src['asset'], 'scene': 0, 'scenes': [{'nodes': [0]}],
           'nodes': [{'name': 'belt link', 'mesh': 0}], 'materials': materials,
           'textures': [{**src['textures'][t], 'source': images.index(src['textures'][t]['source'])} for t in textures],
           'images': [src['images'][i] for i in images], **({'samplers': src['samplers']} if 'samplers' in src else {})}
    writer = Writer(doc)
    prims = []
    for material, p, n, uv, tri in belt['parts']:
        p = p * scale
        prims.append({'attributes': {'POSITION': writer.accessor(p, 'VEC3', p.min(0), p.max(0)),
                                     'NORMAL': writer.accessor(n, 'VEC3'), 'TEXCOORD_0': writer.accessor(uv, 'VEC2')},
                      'indices': writer.accessor(tri.reshape(-1), 'SCALAR', component=5125),
                      'material': used.index(material)})
    doc['meshes'] = [{'name': 'belt link', 'primitives': prims}]
    return writer.encode()


def hand_edits(pack_id: str) -> list[Path]:
    """Models of the policy's current `pack_id` source saved by the Blender add-on (regen replaces the source)."""
    from glb_format import read_doc
    entry = json.loads((policy.CONTENT / 'pack-policy.json').read_text())['packs'].get(pack_id)
    if entry is None:
        return []
    return sorted(m for m in (policy.CONTENT / entry['source']).glob('assets/*/models/*.glb')
                  if 'mineassaultEditedBy' in read_doc(m).get('extras', {}))


def leaf_command(spec_path: Path, guns: list[str], out: Path | None = None) -> list[Path]:
    """Spec guns' `pieces` + `frames` + `leaf` (tangent_leaf, level_irons) applied in place to `content/packs` models
    (regen-free path for packs carrying Blender edits; previous file -> `.mineassault_backups`); `out`: written there
    instead."""
    import shutil
    from malib.rig import metres_per_unit
    spec = json.loads(spec_path.read_text())
    view = policy.CONTENT / 'packs' / spec['pack']
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    written = []
    for gun_id, g in spec['guns'].items():
        leaf = g.get('leaf', spec['families'][g['family']].get('leaf'))
        if leaf is None or (guns and gun_id not in guns):
            continue
        definition = json.loads((view / 'mineassault' / spec['namespace'] / 'guns' / f'{gun_id}.json').read_text())
        ns, rel = definition['model'].split(':', 1)
        model = (view / 'assets' / ns / rel).resolve()
        body = Body(model, metres_per_unit(definition))
        pieces(body, g.get('pieces', {}))
        place(body, g, True)
        tangent_leaf(body, leaf)
        level_irons(body, definition.get('hide', ()))
        target = model if out is None else out / model.name
        if out is None:
            backup = policy.CONTENT / 'client' / '.mineassault_backups' / spec['pack'] / 'assets' / ns / f'{rel}.{stamp}'
            backup.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(model, backup)
        target.write_bytes(body.encode())
        written.append(target)
    return written


def mags_command(spec_path: Path, guns: list[str], out: Path | None = None) -> list[Path]:
    """Regen-free (no prepared corpus) magazine pivot of the `content/packs` pack, in place (previous file ->
    `.mineassault_backups`; `out`: written there instead): spec magazines' mount = {@link rig.feed_lips} along their
    gun family's `insert`, every seating gun's mag_socket / mag_drop shifted with it (seated magazine unmoved);
    `grips.left: mag_socket` hold ({@link #mag_hold}); spec family vs def `animationFamily` => def family keys +
    motion sounds (gun `fire*` kept) + {@link #standard_grips}; gun `feed` => def `feed`; missing family packs =>
    `pack.mcmeta` requires. Accepted magazines whose mounts shift differently => ValueError (one socket cannot keep
    both seats). `guns` empty => all."""
    import shutil
    from malib.rig import THIRD_PERSON_UNIT
    spec = json.loads(spec_path.read_text())
    families = family_setup(spec)
    ns, view = spec['namespace'], policy.CONTENT / 'packs' / spec['pack']
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    written = []

    def save(path: Path, data: bytes):
        target = path if out is None else out / path.name
        if out is None:
            backup = (policy.CONTENT / 'client' / '.mineassault_backups' / spec['pack']
                      / path.resolve().relative_to(view.resolve()))
            backup = backup.with_name(f'{backup.name}.{stamp}')
            backup.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, backup)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        written.append(target)

    def model(definition: dict) -> Path:
        mns, rel = definition['model'].split(':', 1)
        return (view / 'assets' / mns / rel).resolve()

    shifts = {}  # magazine id -> (mount shift, mag units; magazine metres per unit)
    for key, m in spec.get('magazines', {}).items():
        if 'model' not in m:
            continue
        mag_path = view / 'mineassault' / ns / 'magazines' / 'mag' / f'{key}.json'
        mag_def = json.loads(mag_path.read_text())
        mag_metres = metres_per_unit(mag_def) if 'display' in mag_def else THIRD_PERSON_UNIT
        mag = Body(model(mag_def), mag_metres)
        mount = mag.roles()['mount']
        lips = rig_feed_lips(mag.points([mag.root]), mag_metres, insert(families[spec['guns'][m['model']]['family']][1]))
        shift = lips - np.asarray(mount['translation'])
        shifts[f'{ns}:mag/{key}'] = (shift, mag_metres)
        if np.abs(shift).max() * mag_metres > 1e-6:
            mount['translation'] = lips.tolist()
            save(model(mag_def), mag.encode())
    for gun_id, g in spec['guns'].items():
        if guns and gun_id not in guns:
            continue
        def_path = view / 'mineassault' / ns / 'guns' / f'{gun_id}.json'
        definition = json.loads(def_path.read_text())
        metres = metres_per_unit(definition)
        body = Body(model(definition), metres)
        family, motion, _, sounds = families[g['family']]
        family = {**family, **{k: g[k] for k in GUN_FAMILY_KEYS if k in g}}
        roles, changed = body.roles(), False
        if 'feed' in g and definition['feed'] != g['feed']:
            definition['feed'] = g['feed']
            save(def_path, (json.dumps(definition, indent=2) + '\n').encode())
        accepts = [a for a in definition.get('feed', {}).get('magazine', {}).get('accepts', []) if a in shifts]
        if accepts and 'magSocket' not in g and 'mag_socket' in roles:
            socket = roles['mag_socket']
            moves = {a: quaternion_matrix(socket.get('rotation', [0, 0, 0, 1])) @ shifts[a][0] * shifts[a][1] / metres
                     for a in accepts}
            move = next(iter(moves.values()))
            if any(np.abs(v - move).max() * metres > 1e-4 for v in moves.values()):
                raise ValueError(f'{gun_id}: accepted magazines shift apart {moves}')
            if np.abs(move).max() * metres > 1e-6:
                socket['translation'] = (np.asarray(socket['translation']) + move).tolist()
                roles['mag_drop']['translation'] = socket['translation']
                changed = True
        if family.get('grips', {}).get('left') == 'mag_socket' and 'grip_left' not in g.get('frames', {}):
            held = mag_hold(motion, roles['mag_socket']['translation'], metres)
            if np.abs(held - roles['grip_left']['translation']).max() * metres > 1e-6:
                roles['grip_left']['translation'] = held.tolist()
                changed = True
        if definition['animationFamily'] != motion['motion']['family']:
            definition.update(animationFamily=motion['motion']['family'], operations=family['operations'],
                              action=family.get('action', 'closed'), flash=family.get('flash', 'rifle'),
                              sounds={**sounds, **{k: v for k, v in definition['sounds'].items()
                                                   if k.startswith('fire')}})
            standard_grips(body, motion)
            save(def_path, (json.dumps(definition, indent=2) + '\n').encode())
            changed = True
        if changed:
            save(model(definition), body.encode())
    mcmeta_path = view / 'pack.mcmeta'
    mcmeta = json.loads(mcmeta_path.read_text())
    requires = mcmeta['mineassault']['requires']
    missing = [r for r in pack_requires(spec, families, False) if r not in requires]
    if missing:
        requires += missing
        save(mcmeta_path, (json.dumps(mcmeta, indent=2) + '\n').encode())
    return written


def mounts_command(guns: list[str], out: Path | None = None) -> list[Path]:
    """`specs/mounts.json` rail frames + slots applied in place to the default packs (regen-free;
    previous file -> `.mineassault_backups`; `out`: written there instead); missing attachment pack =>
    `pack.mcmeta` requires. Idempotent. `guns` empty => all."""
    import shutil
    spec = mounts.load()
    fitted = attachments(spec)
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    written = []

    def save(view: Path, path: Path, data: bytes):
        if path.read_bytes() == data:
            return
        target = path if out is None else out / path.name
        if out is None:
            backup = policy.CONTENT / 'client' / '.mineassault_backups' / view.name / path.resolve().relative_to(
                view.resolve())
            backup = backup.with_name(f'{backup.name}.{stamp}')
            backup.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, backup)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        written.append(target)

    for pack, entries in spec['guns'].items():
        view = policy.CONTENT / 'packs' / pack
        for gun_id, mount in entries.items():
            if guns and gun_id not in guns:
                continue
            def_path = next((view / 'mineassault').glob(f'*/guns/{gun_id}.json'))
            definition = json.loads(def_path.read_text())
            ns, rel = definition['model'].split(':', 1)
            model = (view / 'assets' / ns / rel).resolve()
            if mount.get('frames'):
                body = Body(model, metres_per_unit(definition))
                place(body, {'frames': mount['frames']}, True)
                save(view, model, body.encode())
            save(view, def_path, (json.dumps(mounts.merged(definition, spec, mount, fitted), indent=2) + '\n').encode())
        mcmeta_path = view / 'pack.mcmeta'
        mcmeta = json.loads(mcmeta_path.read_text())
        requires = mcmeta['mineassault']['requires']
        missing = [r for r in mounts.requires(spec, entries, fitted) if r not in requires]
        if missing:
            requires += missing
            save(view, mcmeta_path, (json.dumps(mcmeta, indent=2) + '\n').encode())
    return written


IRON_NODE = re.compile(r'\b(?:r[e]*ar|front) ?(?:iron )?sight|iron sight|carry ?handle|\bgb [rf]sight|\bbuis\b')


def sight_hides_command(guns: list[str], out: Path | None = None) -> list[Path]:
    """Iron-sight nodes (`IRON_NODE`, topmost per subtree; made TRS) of every client-view default gun with a rail `sight`
    slot -> `hide` in each accepted optic's placement (regen-free; previous file -> `.mineassault_backups`; `out`:
    written there instead). Idempotent. Welded sights (no node of their own) need a `pieces` split."""
    import shutil
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    written = []

    def save(view: Path, path: Path, data: bytes):
        if path.read_bytes() == data:
            return
        target = path if out is None else out / path.name
        if out is None:
            backup = policy.CONTENT / 'client' / '.mineassault_backups' / view.name / path.resolve().relative_to(
                view.resolve())
            backup = backup.with_name(f'{backup.name}.{stamp}')
            backup.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, backup)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        written.append(target)

    for view in sorted((policy.CONTENT / 'packs').glob('ma_defaults_*')):
        for def_path in sorted((view / 'mineassault').glob('*/guns/*.json')):
            if guns and def_path.stem not in guns:
                continue
            definition = json.loads(def_path.read_text())
            sight = definition.get('slots', {}).get('sight')
            if not sight or 'rail' not in sight:
                continue
            ns, rel = definition['model'].split(':', 1)
            model = (view / 'assets' / ns / rel).resolve()
            body = Body(model, metres_per_unit(definition))
            nodes, parents = body.doc['nodes'], body.scene.parents

            def matched(slot: int) -> bool:
                name = nodes[slot].get('name') or ''
                return not name.startswith('ma_') and bool(IRON_NODE.search(norm_name(name)))

            def covered(slot: int) -> bool:
                while (slot := parents[slot]) >= 0:
                    if matched(slot):
                        return True
                return False

            from sketchfab_prepare import norm_name
            found = [i for i in range(len(nodes)) if matched(i) and not covered(i)]
            names = [nodes[i]['name'] for i in found]
            if len(set(names)) != len(names):
                raise ValueError(f'{def_path.stem}: duplicate iron sight node names {names}')
            if not found:
                continue
            for i in found:
                body.trs(i)
            placement = sight.setdefault('placement', {})
            for rl in sight['accepts']:
                entry = placement.setdefault(rl, {})
                entry['hide'] = [*entry.get('hide', []), *(n for n in names if n not in entry.get('hide', []))]
            save(view, model, body.encode())
            save(view, def_path, (json.dumps(definition, indent=2) + '\n').encode())
    return written


# rail mount point -> attachment classes (`specs/mounts.json`); `optics`: the gun's top `sight` list
RAIL_SLOTS = {'top': ['accessories'], 'top_front': ['optics', 'accessories'], 'top_rear': ['optics', 'accessories'],
              'bottom': ['grips', 'accessories'], 'left': ['accessories'], 'right': ['accessories']}
# gun `recoil`: spec facts (mechanism / device / brace / character / feel) + the donor's shooter factors
RECOIL_SHOOTER = ('kneel', 'prone', 'rested', 'bipod', 'fatigue', 'firstShot', 'wander')
RAIL_PACKS_SKIPPED = ('ma_defaults_launchers', 'ma_defaults_ww2')
GRIPS = ('magpul_afg', 'magpul_rvg')


def footprint_mm(rl: str) -> float:
    """Attachment MOUNT -> MOUNT_END, mm; 0 = fixed-socket only."""
    ns, name = rl.split(':', 1)
    d = json.loads(next((policy.CONTENT / 'packs' / ns / 'mineassault').glob(f'*/attachments/{name}.json')).read_text())
    mns, rel = d['model'].split(':', 1)
    r = picatinny.roles(policy.CONTENT / 'packs' / ns / 'assets' / mns / rel, metres_per_unit(d))
    return float(np.linalg.norm(r[('mount_end', None)] - r[('mount', None)])) if ('mount_end', None) in r else 0.0


def rails_command(guns: list[str], write: bool) -> dict:
    """`picatinny.propose` over the default guns -> `specs/mounts.json` entries: new rail frames + one
    slot per rail (`rail_<name>`, RAIL_SLOTS, attachments longer than the rail dropped, bottom `excludes` a fixed
    `grip`; `railsIgnored`: false detections); `laser` -> `rail_top`; rail grips off fixed `grip` sockets (their MOUNT
    faces out of a rail). `write`
    False => report only. Apply with `sketchfab-mounts`."""
    spec = mounts.load()
    fitted = attachments(spec)
    pool = {rl.split(':', 1)[1]: rl for kind in fitted.values() for rl, _ in kind}
    sizes = {}
    report = {}
    for view in sorted((policy.CONTENT / 'packs').glob('ma_defaults_*')):
        if view.name in RAIL_PACKS_SKIPPED:
            continue
        for def_path in sorted((view / 'mineassault').glob('*/guns/*.json')):
            gun_id = def_path.stem
            if guns and gun_id not in guns:
                continue
            definition = json.loads(def_path.read_text())
            metres = metres_per_unit(definition)
            ns, rel = definition['model'].split(':', 1)
            model = view / 'assets' / ns / rel
            roles = picatinny.roles(model, metres)
            if ('grip_right', None) not in roles:
                continue
            found = {k: v for k, v in picatinny.propose(picatinny.triangles(model, metres), roles).items()
                     if k not in spec.get('railsIgnored', {}).get(gun_id, [])}
            live = definition.get('slots', {})
            entry = spec['guns'].setdefault(view.name, {}).get(gun_id, {})
            frames, slots = dict(entry.get('frames', {})), dict(entry.get('slots', {}))
            if 'laser' in live:
                slots['laser'] = None
                slots['rail_top'] = {'accepts': 'accessories', 'rail': live['laser']['rail']}
            grip = [rl.split(':', 1)[1] for rl in live.get('grip', {}).get('accepts', [])]
            if any(g in GRIPS for g in grip):
                kept = [g for g in grip if g not in GRIPS]
                slots['grip'] = {'accepts': kept} if kept else None
            has_grip = 'grip' in live and slots.get('grip', live['grip']) is not None
            optics = [rl.split(':', 1)[1] for rl in live.get('sight', {}).get('accepts', [])] \
                if live.get('sight', {}).get('rail') == 'top' else []
            for name, rail in found.items():
                if name == 'top' and 'top' in definition.get('rails', {}):
                    continue
                length = rail['rear'] - rail['front']
                ids = [i for c in RAIL_SLOTS[name] for i in (optics if c == 'optics' else spec['classes'][c])]
                for i in ids:
                    if i not in sizes:
                        sizes[i] = footprint_mm(pool[i])
                ids = sorted({i for i in ids if 0 < sizes[i] <= length})
                if not ids:
                    continue
                frames.update(picatinny.frames(rail, name))
                slots[f'rail_{name}'] = {'accepts': ids, 'rail': name,
                                         **({'excludes': ['grip']} if name == 'bottom' and has_grip else {})}
            if frames == entry.get('frames', {}) and slots == entry.get('slots', {}):
                continue
            new = {**({'frames': frames} if frames else {}), **({'slots': slots} if slots else {})}
            spec['guns'][view.name][gun_id] = new
            report[f'{view.name}/{gun_id}'] = {k: v['accepts'] if v else None for k, v in slots.items()
                                               if k.startswith('rail_') or v is None}
    if write:
        specfmt.save(mounts.SPEC, spec)
    return report


def command(spec_path: Path, drop_edits: bool = False) -> Path:
    spec = json.loads(spec_path.read_text())
    edited = hand_edits(spec['pack'])
    if edited and not drop_edits:
        raise SystemExit('Blender edits in the current pack (port to gun `frames` / mesh, then --drop-edits):\n'
                         + '\n'.join(map(str, edited)))
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    out = build(spec, ROOT / 'content/incoming' / f'{stamp}-sketchfab-{spec_path.stem}' / 'MAPack' / 'sketchfab')
    policy.register(out, 'T2', f'tools/ma.py sketchfab-pack {spec_path.stem}')
    return out
