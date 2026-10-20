"""Prepared Sketchfab guns (tools/sketchfab_prepare.py output) -> MAPack incoming candidate on family motions."""
from __future__ import annotations

from datetime import datetime, timezone
import json
from pathlib import Path
import re

import numpy as np

from glb_format import chunks, encode, replace_doc
from grenades import third_person, MW_UNIT
from malib.gltf import compose, decompose
from malib.motion import HANDS, foley_event, load_spec
from malib.rig import ROOT, rear_end, right_end

SKETCH = ROOT.parent / 'skech-models'
SPECS = Path(__file__).resolve().parent / 'specs'
TACZ = ROOT / 'content/T1/tz_tacz.tacz_default_gun'
FEATURES = {'right_end': right_end, 'rear_end': rear_end}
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
# prepare guesses replaced here
GUESSED = ('sight_rear', 'sight_front', 'mount_socket')


def glb_doc(path: Path) -> dict:
    return json.loads(chunks(path)[0][1])


def flat_materials(doc: dict, ns: str, key: str, textures: Path):
    """Untextured material => 4x4 base colour PNG (sRGB of baseColorFactor, factor 1): GemRender bakes the factor
    into the base texture only, factor-only materials draw white. Unlit => metallic PBR blacks floored at
    DARK_FLOOR; opaque `glass` => BLEND at GLASS_ALPHA (else a solid disc)."""
    from PIL import Image
    for i, material in enumerate(doc.get('materials', [])):
        pbr = material.setdefault('pbrMetallicRoughness', {})
        if 'baseColorTexture' in pbr:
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
    for mesh in doc.get('meshes', []):
        for prim in mesh['primitives']:
            if 'TEXCOORD_0' not in prim['attributes']:
                raise ValueError(f'mesh {mesh.get("name")}: no TEXCOORD_0 for the base colour texture')


def glb_with(path: Path, edit) -> bytes:
    doc = glb_doc(path)
    edit(doc)
    return replace_doc(path, doc)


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

    def find(self, pattern: str) -> list[int]:
        return [i for i, n in enumerate(self.names) if re.search(pattern, n)]

    def one(self, pattern: str) -> int:
        found = self.find(pattern)
        if len(found) != 1:
            raise ValueError(f'{self.scene.path.name}: /{pattern}/ matched {[self.names[i] for i in found]}, need one')
        return found[0]

    def points(self, slots) -> np.ndarray:
        s = self.scene
        return np.concatenate([s.positions(slot, prim)[s.triangles(prim).reshape(-1)] for top in slots
                               for slot in s.subtree(top) if 'mesh' in s.nodes[slot]
                               for prim in s.doc['meshes'][s.nodes[slot]['mesh']]['primitives']])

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

    def posable(self, slot: int, role: str):
        """GemRender: matrix node = fixed, not posable => TRS."""
        node = self.doc['nodes'][slot]
        if 'matrix' in node:
            t, r, s = decompose(np.asarray(node.pop('matrix'), float).reshape(4, 4).T)
            node.update(translation=t.tolist(), rotation=r.tolist(), scale=s.tolist())
        node.setdefault('extras', {})['mineassaultRole'] = role

    def roles(self) -> dict:
        return {self.role(n): n for n in self.doc['nodes']
                if self.role(n) and 'mineassaultInterface' not in n['extras']}


def moving_parts(body: Body, family: dict):
    """Family part roles on the matching nodes; charging_grab at the handle's grab feature."""
    for role, pattern in family['parts'].items():
        slot = body.one(pattern)
        body.posable(slot, role)
        if role == 'charging_handle':
            body.frame('ma_charging_grab', 'charging_grab', FEATURES[family['grab']](body.points([slot])),
                       sketchfabGuess=f'charging handle {family["grab"]}')


def iron_line(body: Body, rear: str | dict | None) -> np.ndarray:
    """Irons on the bore's vertical plane: front post tip = highest point of the front third (muzzle device
    excluded); rear = `rear` sight nodes' top-cluster rear end at the tip height (AR, line parallel to the bore),
    `{window: [a, b], front: [a, b]}` => highest point a..b of the length behind the muzzle (receiver-top aperture;
    `front`: post window, default 0..0.33; `level`: notch at the post height), else highest
    point within 15 % of the length ahead of `mag_socket` (AK leaf). -> post tip vertex."""
    roles = body.roles()
    muzzle = np.asarray(roles['muzzle']['translation'])
    every = body.points([body.root])
    length = every[:, 2].max() - every[:, 2].min()
    devices = body.find(r'flash hider|muzzle device|compensator|muzzle nut')
    behind = body.points(devices)[:, 2].max() if devices else muzzle[2]
    window = rear.get('front', (0, 0.33)) if isinstance(rear, dict) else (0, 0.33)
    front = every[(every[:, 2] > max(behind + 1e-6, muzzle[2] + window[0] * length))
                  & (every[:, 2] < muzzle[2] + window[1] * length)]
    tip = front[np.argmax(front[:, 1])]
    if isinstance(rear, dict):
        z0 = muzzle[2] + np.asarray(rear['window']) * length
        leaf = every[(every[:, 2] > z0[0]) & (every[:, 2] < z0[1])]
        top = leaf[np.argmax(leaf[:, 1])]
        notch, guess = (tip[1] if rear.get('level') else top[1], top[2]), \
            f'highest point {rear["window"]} of the length behind the muzzle'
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
    body.frame('ma_sight_front', 'sight_front', (muzzle[0], tip[1], tip[2]), sketchfabGuess="front third highest point")
    body.frame('ma_sight_rear', 'sight_rear', (muzzle[0], *notch), sketchfabGuess=guess)
    return tip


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


def top_rail(body: Body, receiver: str, extension: str | None) -> tuple[float, float]:
    """Picatinny top: z span of triangles touching the receiver's top height, merged across gaps < RAIL_GAP,
    over receiver + `extension` meshes; span holding the receiver's top; x = top band centre. Frames at the rail
    section's mid depth (attachments seat their clamp channel's middle there). -> (length m, section depth m)."""
    tolerance = RAIL_TOLERANCE / body.metres
    upper = body.points(body.find(receiver)).reshape(-1, 3, 3)
    height = upper[:, :, 1].max()
    tris = upper if not extension else np.concatenate(
        [upper, body.points(body.find(extension)).reshape(-1, 3, 3)])
    top = tris[tris[:, :, 1].max(1) > height - tolerance]
    spans = sorted(zip(top[:, :, 2].min(1), top[:, :, 2].max(1)), reverse=True, key=lambda span: span[1])
    rear, front = spans[0][1], spans[0][0]
    for lo, hi in spans[1:]:
        if hi < front - RAIL_GAP / body.metres:
            break
        front = min(front, lo)
    band = top[(top[:, :, 2].min(1) >= front) & (top[:, :, 2].max(1) <= rear)][:, :, 0]
    x = float((band.min() + band.max()) / 2)
    depth = rail_section(body.points([body.root]).reshape(-1, 3, 3), height, x, rear, front, body.metres)
    y = height - depth / 2 / body.metres
    body.frame('ma_rail_top_start', 'rail_start', (x, y, rear), 'top')
    body.frame('ma_rail_top_end', 'rail_end', (x, y, front), 'top')
    return float((rear - front) * body.metres), depth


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
    if 'handguard' not in family:
        return
    guard = body.points(body.find(gun.get('handguard', family['handguard'])))
    front, rear = guard[:, 2].min(), guard[:, 2].max()
    body.frame('ma_mount_socket_grip', 'mount_socket',
               (float(np.median(guard[:, 0])), guard[:, 1].min(), front + family['gripAt'] * (rear - front)), 'grip')


def booster(spec: dict) -> float:
    """`rocket` {model (WFLib round glTF: metres, base at origin, nose +Z), boreM}: booster length (m) = base to the
    first section wider than the bore => seated depth inside the tube."""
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


def loader(body: Body, family: dict, prepared: Path):
    """`loadSocket`: `{at: muzzle}` or {ahead, below} m (ahead of the trigger centre, below the bore). held_round there:
    carrying the prepared `round` part (nose -Z, origin at its rim => shell centred), or empty with `rocket` + empty
    seat `ma_rocket` (gun `roundNodes`; booster inside the tube); pump_grab at grip_left for a `pump` part."""
    roles = body.roles()
    bore = np.asarray(roles['muzzle']['translation'])
    spec = family['loadSocket']
    if spec.get('at') == 'muzzle':
        at = bore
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
        for k, (mesh, matrix) in enumerate(body.graft(prepared / 'parts' / f'{family["round"]}.glb')):
            pts = doc['accessors'][doc['meshes'][mesh]['primitives'][0]['attributes']['POSITION']]
            centre = (np.asarray(pts['min']) + np.asarray(pts['max'])) / 2
            m = np.asarray(matrix, float).reshape(4, 4).T
            m[:3, 3] -= m[:3, :3] @ centre + m[:3, 3]
            doc['nodes'].append({'name': f'ma_held_round_mesh{k}', 'mesh': mesh, 'matrix': m.T.reshape(-1).tolist()})
            held['children'].append(len(doc['nodes']) - 1)
    if 'pump' in family['parts']:
        body.frame('ma_pump_grab', 'pump_grab', roles['grip_left']['translation'])


def break_open(body: Body, family: dict, prepared: Path):
    """`chamber` {node, frame (raw node-name regexes), below, back m}: barrel `node` re-parented under `ma_chamber` (role chamber) at the hinge
    (bore x, `below` the bore, `back` behind the `frame` node's front); `ma_round` (gun `roundNodes`) = the prepared
    `round` part seated in the chamber (base at the barrel's rear face), load_socket at its centre."""
    spec, doc, s = family['chamber'], body.doc, body.scene
    bore = np.asarray(body.roles()['muzzle']['translation'])
    raw = lambda rx: next(i for i, n in enumerate(doc['nodes']) if re.search(rx, n.get('name') or ''))
    slot = raw(spec['node'])
    frame = body.points([raw(spec['frame'])])
    hinge = np.array([bore[0], bore[1] - spec['below'] / body.metres, frame[:, 2].min() + spec['back'] / body.metres])
    pivot = body.frame('ma_chamber', 'chamber', hinge)
    pivot['children'] = []
    local = np.linalg.inv(s.world[body.root]) @ s.world[slot]
    local[:3, 3] -= hinge
    for n in doc['nodes']:
        if slot in n.get('children', []):
            n['children'].remove(slot)
    node = doc['nodes'][slot]
    for key in ('translation', 'rotation', 'scale'):
        node.pop(key, None)
    node['matrix'] = local.T.reshape(-1).tolist()
    pivot['children'].append(slot)
    rear = body.points([slot])[:, 2].max()
    holder = {'name': 'ma_round', 'children': []}
    grafted = [(mesh, np.asarray(matrix, float).reshape(4, 4).T)
               for mesh, matrix in body.graft(prepared / 'parts' / f'{family["round"]}.glb')]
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


def leaf_slider(body: Body, spec: dict):
    """Ladder leaf `{window: [a, b] of the length behind the muzzle, above: [lo, hi] m over the bore}`: welded pieces
    wholly inside -> `ma_sight_slider` under `ma_sight_rear` (re-parented to the pieces' mesh node: +Y = travel,
    gun `ads.ladder`), aperture at the pieces' centre on the bore plane."""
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
    aperture = np.array([muzzle[0], *(pts[:, 1:].min(0) + pts[:, 1:].max(0)) / 2])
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


def body_model(path: Path, metres: float, family: dict, gun: dict, colour) -> tuple[bytes, dict, tuple | None, list]:
    """Root (role root) = motion target weapon; hand targets its direct children at identity; mag_drop at mag_socket;
    family parts, irons, rails, sockets; gun `frames` (role -> mm) move prepare guesses. -> (glb, roles, top rail
    (length, section depth) m, extra optic-hidden node names)."""
    body = Body(path, metres)
    doc = body.doc
    root = doc['nodes'][body.root]
    if body.role(root) != 'root':
        raise ValueError(f'{path}: scene root lacks role root')
    replaced = [i for i, n in enumerate(doc['nodes']) if body.role(n) in GUESSED]
    root['children'] = [c for c in root['children'] if c not in replaced]
    for i in replaced:
        doc['nodes'][i].update(name=doc['nodes'][i]['name'] + '_guess', extras={'replaced': doc['nodes'][i]['extras']})
    moving_parts(body, family)
    for role, mm in gun.get('frames', {}).items():
        body.roles()[role]['translation'] = [v / 1000 / metres for v in mm]
    tip = iron_line(body, family.get('irons'))
    rail = top_rail(body, family['rail'], gun.get('railExtension')) if 'rail' in family else None
    post = front_post(body, tip, family['optic_hides']) if 'optic_hides' in family else None
    sockets(body, family, gun)
    if 'loadSocket' in family:
        loader(body, family, path.parent)
    if 'chamber' in family:
        break_open(body, family, path.parent)
    if 'slider' in (family.get('irons') or {}):
        leaf_slider(body, family['irons']['slider'])
    root['extras']['mineassaultMotionTarget'] = 'weapon'
    for channel in HANDS:
        doc['nodes'].append({'name': f'mineassault_{channel}_target', 'extras': {'mineassaultMotionTarget': channel}})
        root['children'].append(len(doc['nodes']) - 1)
    colour(doc)
    if 'mag_socket' in body.roles():
        socket = body.roles()['mag_socket']
        body.frame('ma_mag_drop', 'mag_drop', socket['translation'])['rotation'] = socket.get('rotation', [0, 0, 0, 1])
    return body.encode(), body.roles(), rail, [post] if post else []


def report_row(prepared: Path) -> dict:
    report = prepared.parent / 'report.jsonl'
    return next(r for r in map(json.loads, report.read_text().splitlines()) if r['model'] == prepared.name)


def seated_magazine(prepared: Path, row: dict) -> Path:
    mags = [p for p in row['parts'] if p['category'] == 'magazine' and p['placement'] == 'attached']
    if not mags:
        raise ValueError(f'{prepared.name}: no seated magazine split')
    return prepared / 'parts' / f'{mags[0]["name"]}.glb'


def rl_def(rl: str) -> dict:
    ns, path = rl.split(':', 1)
    return json.loads((TACZ / 'mineassault' / ns / 'magazines' / f'{path}.json').read_text())


def attachments(spec: dict) -> dict:
    """slot -> [(RL, def)] of the spec's attachment pack."""
    if 'attachments' not in spec:
        return {}
    pack = ROOT / spec['attachments']['pack']
    out = {}
    for f in sorted(pack.glob('mineassault/*/attachments/*.json')):
        d = json.loads(f.read_text())
        out.setdefault(d['slot'], []).append((f'{f.parts[-3]}:{f.stem}', d))
    return out


def slots(spec: dict, family_key: str, family: dict, body_nodes: list[str], fitted: dict, irons: list[str]) -> dict:
    """Family `slots`: slot -> attachment ids (`*` = every one of that slot) ; rail slot on `top`; optics hide
    `optic_hides` nodes + `irons`."""
    from sketchfab_prepare import norm_name
    out = {}
    for slot, ids in family.get('slots', {}).items():
        pool = fitted.get(slot, [])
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
    families = {}
    for key, f in spec['families'].items():
        motion = load_spec(SPECS / f'{f["spec"]}.json')
        reference = json.loads((ROOT / f['reference']).read_text())
        # `soundReference`: handling foley of the motion source; fire sounds stay the reference gun's
        handling = json.loads((ROOT / f['soundReference']).read_text()) if 'soundReference' in f else reference
        sounds = {}
        for sound_key, source_key in motion['sounds'].items():
            sound = dict((reference if sound_key.startswith(('fire', 'dryFire')) else handling)['sounds'][source_key])
            sound['event'] = foley_event(motion, sound['event'])
            sounds[sound_key] = sound
        if 'casing' in reference['sounds']:
            sounds['casing'] = reference['sounds']['casing']
        families[key] = (f, motion, reference, sounds)
    fitted = attachments(spec)
    textures = out / 'assets' / ns / 'textures' / 'sketchfab'
    seats, rails = {}, {}
    for gun_id, g in spec['guns'].items():
        family, motion, reference, sounds = families[g['family']]
        prepared = SKETCH / f'prepared_{spec["creator"]}' / g['model']
        row = report_row(prepared)
        metres = g['lengthM'] / row['length']
        body, roles, rail, irons = body_model(prepared / f'{g["model"]}.glb', metres, family, g,
                                       lambda d: flat_materials(d, ns, gun_id, textures))
        (models / f'{gun_id}.glb').write_bytes(body)
        third = third_person(roles['grip_right']['translation'], metres / MW_UNIT)
        seats[gun_id] = (prepared, row, third)
        rails[gun_id] = rail
        display = {'thirdPerson': third, 'gui': {'rotate': [0, -90, 0]}, 'ground': {'scale': [10 * metres] * 3},
                   'frame': {'scale': [20 * metres] * 3}}
        accepts = [f'{ns}:mag/{key}' for key, m in spec.get('magazines', {}).items()
                   if spec['guns'][m['model']]['calibre'] == g['calibre']]
        gun = {
            'feed': g['feed'] if 'feed' in g else {'magazine': {'accepts': accepts}},
            'action': family.get('action', 'closed'),
            'fireModes': g.get('fireModes', ['auto', 'semi']),
            'operations': family['operations'],
            'rpm': g['rpm'],
            'ballistics': {'barrelLength': g['barrelMm']},
            'spread': reference['spread'],
            'recoil': reference['recoil'],
            'ads': {**{k: reference['ads'][k] for k in ('time', 'zoom')}, **g.get('ads', {})},
            'massKg': g['massKg'],
            'model': f'{ns}:models/{gun_id}.glb',
            'display': display,
            'flash': family.get('flash', 'rifle'),
            'animationFamily': motion['motion']['family'],
            'sounds': sounds,
        }
        if 'burst' in g:
            gun['burst'] = g['burst']
        if 'rocket' in family or 'chamber' in family:
            gun['roundNodes'] = {'ma_rocket' if 'rocket' in family else 'ma_round': 0}
        if rail is not None:
            gun['rails'] = {'top': {}}
        names = [n.get('name') for n in glb_doc(prepared / f'{g["model"]}.glb')['nodes'] if n.get('name')]
        gun_slots = slots(spec, g['family'], family, names, fitted, irons)
        if gun_slots:
            gun['slots'] = gun_slots
        defs[f'guns/{gun_id}'] = gun
        credit = glb_doc(prepared / f'{g["model"]}.glb')['asset']['copyright']
        credits.append(f'- `models/{gun_id}.glb`: {credit}')
        lang[f'item.{ns}.{gun_id}'] = g['name']
    for key, m in spec.get('magazines', {}).items():
        prepared, row, third = seats[m['model']]
        calibre = spec['guns'][m['model']]['calibre']
        (models / f'mag_{key}.glb').write_bytes(glb_with(
            seated_magazine(prepared, row), lambda d: flat_materials(d, ns, f'mag_{key}', textures)))
        defs[f'magazines/mag/{key}'] = {'calibre': f'wflib:{calibre}', 'capacity': m['capacity'],
                                        'hudShape': rl_def(spec['calibres'][calibre]['hud'])['hudShape'],
                                        'massKg': m.get('massKg', 0.33), 'model': f'{ns}:models/mag_{key}.glb',
                                        'display': {'thirdPerson': third}}
        credit = glb_doc(prepared / f'{prepared.name}.glb')['asset']['copyright']
        credits.append(f'- `models/mag_{key}.glb` ({m["model"]} magazine): {credit}')
        lang[f'item.{ns}.mag.{key}'] = m['name']
    for path, d in defs.items():
        f = out / 'mineassault' / ns / f'{path}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(d, indent=2) + '\n')
    (out / 'assets' / ns / 'lang').mkdir(parents=True, exist_ok=True)
    (out / 'assets' / ns / 'lang' / 'en_us.json').write_text(json.dumps(lang, indent=1) + '\n')
    (out / 'CREDITS.md').write_text('# Credit required\n\n' + '\n'.join(credits) + '\n')
    family_packs = sorted({m['motion']['family'].split(':')[0] for _, m, _, _ in families.values()})
    requires = [*spec['requires'], *family_packs, *([spec['attachments']['id']] if fitted else [])]
    (out / 'pack.mcmeta').write_text(json.dumps({
        'pack': {'pack_format': 34, 'description': spec['description']},
        'mineassault': {'id': spec['pack'], 'requires': requires}}, indent=2) + '\n')
    print('top rails (length, section depth mm):',
          {k: (round(v[0], 3), round(v[1] * 1000, 2)) for k, v in rails.items() if v is not None})
    return out


def command(spec_path: Path) -> Path:
    spec = json.loads(spec_path.read_text())
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    return build(spec, ROOT / 'content/incoming' / f'{stamp}-sketchfab-{spec_path.stem}' / 'MAPack' / 'sketchfab')
