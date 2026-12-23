#!/usr/bin/env python3
"""
Built-in grenade pack ``ma_grenades`` (content/packs/ma_grenades): models, textures, defs, lang.

Models are metric (1 unit = 1 m; display thirdPerson scale 1/0.09375, ground 10). Rig frames: ``root``,
``grip_right`` (body centre = fist end), ``pin`` (ring; mesh child), ``spoon`` (hinge at the
fuze; mesh child) + ``spoon_released`` (same parent, swung 110 deg about the hinge axis).

M84: the Blockbench asset at the workspace root (Flashbang.gltf + M82_flashbang_texture.png), scaled body diameter
0.726 u -> 44 mm and re-parented under the frames. M67 / M18 (+ AN-M14 recolour) / RGD-5: prepared Sketchfab models
(``skech-models/prepared_*``, CC-BY), split into body / pin / spoon. Procedural M67 = game-test grenade only.

  python3 tools/grenades.py [--out DIR] [--test-pack src/test/packs/matest_base]
"""
from __future__ import annotations

import argparse
import base64
import json
import math
import shutil
import struct
import zlib
from pathlib import Path

import numpy as np

import grenade_paint

ROOT = Path(__file__).resolve().parents[1]
WORKSPACE = ROOT.parent
PACK = 'ma_grenades'
NS = 'ma_grenades'
MW_UNIT = 0.09375
SWATCH = 4  # texels per swatch side; texture = 4 x 4 swatches
DYES = ['white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'light_gray', 'cyan',
        'purple', 'blue', 'brown', 'green', 'red', 'black']
DYE_RGB = {'white': 0xF9FFFE, 'orange': 0xF9801D, 'magenta': 0xC74EBD, 'light_blue': 0x3AB3DA, 'yellow': 0xFED83D,
           'lime': 0x80C71F, 'pink': 0xF38BAA, 'gray': 0x474F52, 'light_gray': 0x9D9D97, 'cyan': 0x169C9C,
           'purple': 0x8932B8, 'blue': 0x3C44AA, 'brown': 0x835432, 'green': 0x5E7C16, 'red': 0xB02E26,
           'black': 0x1D1D21}
OLIVE = 0x4B5320
STEEL = 0x7A7D80
DARK = 0x2E3030
GREY = 0x8C8F88
PURPLE = 0x6A3D8F
BRASS = 0xB59A55


# ---------------------------------------------------------------------------------------------- geometry

class Mesh:
    def __init__(self):
        self.p, self.n, self.uv, self.i = [], [], [], []

    def add(self, p, n, uv, idx):
        base = sum(len(a) for a in self.p)
        self.p.append(np.asarray(p, np.float32))
        self.n.append(np.asarray(n, np.float32))
        self.uv.append(np.asarray(uv, np.float32))
        self.i.append(np.asarray(idx, np.uint32) + base)

    def arrays(self):
        return (np.concatenate(self.p), np.concatenate(self.n), np.concatenate(self.uv),
                np.concatenate(self.i).astype(np.uint16))


def swatch_uv(k: int):
    """Centre of swatch k (row-major 4x4) in UV."""
    u = ((k % 4) * SWATCH + SWATCH / 2) / (4 * SWATCH)
    v = ((k // 4) * SWATCH + SWATCH / 2) / (4 * SWATCH)
    return (u, v)


def cylinder(m: Mesh, r, y0, y1, k, seg=20, centre=(0, 0)):
    uv = swatch_uv(k)
    a = np.linspace(0, 2 * math.pi, seg, endpoint=False)
    cx, cz = centre
    ring = np.c_[np.cos(a), np.zeros(seg), np.sin(a)]
    p = np.r_[ring * r + [cx, y0, cz], ring * r + [cx, y1, cz]]
    n = np.r_[ring, ring]
    idx = []
    for s in range(seg):
        t = (s + 1) % seg
        idx += [s, seg + s, seg + t, s, seg + t, t]
    m.add(p, n, [uv] * len(p), idx)
    for y, up in ((y0, -1), (y1, 1)):
        cap = np.r_[[[cx, y, cz]], ring * r + [cx, y, cz]]
        nn = [[0, up, 0]] * len(cap)
        ci = []
        for s in range(seg):
            t = (s + 1) % seg
            ci += [0, 1 + t, 1 + s] if up > 0 else [0, 1 + s, 1 + t]
        m.add(cap, nn, [uv] * len(cap), ci)


def sphere(m: Mesh, r, k, rings=12, seg=20, centre=(0, 0, 0)):
    uv = swatch_uv(k)
    p, n, idx = [], [], []
    for i in range(rings + 1):
        th = math.pi * i / rings
        for j in range(seg + 1):
            ph = 2 * math.pi * j / seg
            d = [math.sin(th) * math.cos(ph), math.cos(th), math.sin(th) * math.sin(ph)]
            n.append(d)
            p.append([centre[0] + r * d[0], centre[1] + r * d[1], centre[2] + r * d[2]])
    for i in range(rings):
        for j in range(seg):
            a = i * (seg + 1) + j
            b = a + seg + 1
            idx += [a, a + 1, b, b, a + 1, b + 1]
    m.add(p, n, [uv] * len(p), idx)


def box(m: Mesh, lo, hi, k):
    uv = swatch_uv(k)
    x0, y0, z0 = lo
    x1, y1, z1 = hi
    faces = [((1, 0, 0), [(x1, y0, z0), (x1, y1, z0), (x1, y1, z1), (x1, y0, z1)]),
             ((-1, 0, 0), [(x0, y0, z1), (x0, y1, z1), (x0, y1, z0), (x0, y0, z0)]),
             ((0, 1, 0), [(x0, y1, z0), (x0, y1, z1), (x1, y1, z1), (x1, y1, z0)]),
             ((0, -1, 0), [(x0, y0, z1), (x0, y0, z0), (x1, y0, z0), (x1, y0, z1)]),
             ((0, 0, 1), [(x1, y0, z1), (x1, y1, z1), (x0, y1, z1), (x0, y0, z1)]),
             ((0, 0, -1), [(x0, y0, z0), (x0, y1, z0), (x1, y1, z0), (x1, y0, z0)])]
    for nrm, q in faces:
        m.add(q, [nrm] * 4, [uv] * 4, [0, 1, 2, 0, 2, 3])


def torus(m: Mesh, big, small, k, seg=16, tube=8, centre=(0, 0, 0)):
    """Ring in the local Y-Z plane (axis X)."""
    uv = swatch_uv(k)
    p, n, idx = [], [], []
    for i in range(seg + 1):
        a = 2 * math.pi * i / seg
        c = np.array([0, math.cos(a), math.sin(a)])
        for j in range(tube + 1):
            b = 2 * math.pi * j / tube
            d = c * math.cos(b) + np.array([1, 0, 0]) * math.sin(b)
            n.append(d)
            p.append(np.array(centre) + c * big + d * small)
    for i in range(seg):
        for j in range(tube):
            a = i * (tube + 1) + j
            b = a + tube + 1
            idx += [a, b, a + 1, a + 1, b, b + 1]
    m.add(p, n, [uv] * len(p), idx)


# ---------------------------------------------------------------------------------------------- textures

def png(path: Path, rgb_rows):
    h = len(rgb_rows)
    w = len(rgb_rows[0])
    raw = b''.join(b'\x00' + bytes(c for px in row for c in ((px >> 16) & 255, (px >> 8) & 255, px & 255, 255))
                   for row in rgb_rows)

    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF)

    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


def swatch_png(path: Path, colours):
    size = 4 * SWATCH
    rows = []
    for y in range(size):
        row = []
        for x in range(size):
            k = (y // SWATCH) * 4 + x // SWATCH
            row.append(colours[k] if k < len(colours) else 0xFF00FF)
        rows.append(row)
    png(path, rows)


# ---------------------------------------------------------------------------------------------- glTF

class Doc:
    def __init__(self, generator='ma tools/grenades.py'):
        self.doc = {'asset': {'version': '2.0', 'generator': generator}, 'scene': 0, 'scenes': [{'nodes': []}],
                    'nodes': [], 'meshes': [], 'accessors': [], 'bufferViews': [], 'buffers': [],
                    'materials': [], 'textures': [], 'images': [], 'samplers': [{'magFilter': 9728,
                                                                                 'minFilter': 9728}]}
        self.bin = bytearray()

    def view(self, data: bytes, target=None):
        while len(self.bin) % 4:
            self.bin.append(0)
        v = {'buffer': 0, 'byteOffset': len(self.bin), 'byteLength': len(data)}
        if target:
            v['target'] = target
        self.bin += data
        self.doc['bufferViews'].append(v)
        return len(self.doc['bufferViews']) - 1

    def accessor(self, arr, kind, comp, target, minmax=False):
        a = {'bufferView': self.view(arr.tobytes(), target), 'componentType': comp, 'count': len(arr), 'type': kind}
        if minmax:
            a['min'] = arr.min(axis=0).tolist()
            a['max'] = arr.max(axis=0).tolist()
        self.doc['accessors'].append(a)
        return len(self.doc['accessors']) - 1

    def material(self, texture_rl: str, uri: str):
        self.doc['images'].append({'uri': uri, 'mimeType': 'image/png', 'extras': {'resourceLocation': texture_rl}})
        self.doc['textures'].append({'source': len(self.doc['images']) - 1, 'sampler': 0})
        self.doc['materials'].append({'name': 'skin', 'pbrMetallicRoughness': {
            'metallicFactor': 0.0, 'roughnessFactor': 1.0,
            'baseColorTexture': {'index': len(self.doc['textures']) - 1}}})
        return len(self.doc['materials']) - 1

    def mesh(self, m: Mesh, material: int, name: str):
        p, n, uv, i = m.arrays()
        prim = {'attributes': {'POSITION': self.accessor(p, 'VEC3', 5126, 34962, True),
                               'NORMAL': self.accessor(n, 'VEC3', 5126, 34962),
                               'TEXCOORD_0': self.accessor(uv, 'VEC2', 5126, 34962)},
                'indices': self.accessor(i, 'SCALAR', 5123, 34963), 'material': material}
        self.doc['meshes'].append({'name': name, 'primitives': [prim]})
        return len(self.doc['meshes']) - 1

    def node(self, name, parent=None, mesh=None, t=None, r=None, role=None):
        n = {'name': name}
        if mesh is not None:
            n['mesh'] = mesh
        if t is not None:
            n['translation'] = [float(x) for x in t]
        if r is not None:
            n['rotation'] = [float(x) for x in r]
        if role:
            n['extras'] = {'mineassaultRole': role}
        self.doc['nodes'].append(n)
        k = len(self.doc['nodes']) - 1
        if parent is None:
            self.doc['scenes'][0]['nodes'].append(k)
        else:
            self.doc['nodes'][parent].setdefault('children', []).append(k)
        return k

    def animation(self, name, channels):
        """``channels``: ``(node, 'translation' | 'rotation', [(t, value), ...])``, LINEAR."""
        samplers, targets = [], []
        for node, path, keys in channels:
            t = self.accessor(np.array([k[0] for k in keys], np.float32).reshape(-1, 1), 'SCALAR', 5126, None, True)
            v = self.accessor(np.array([k[1] for k in keys], np.float32), 'VEC4' if path == 'rotation' else 'VEC3',
                              5126, None)
            targets.append({'sampler': len(samplers), 'target': {'node': node, 'path': path}})
            samplers.append({'input': t, 'output': v, 'interpolation': 'LINEAR'})
        self.doc.setdefault('animations', []).append({'name': name, 'samplers': samplers, 'channels': targets})

    def write(self, path: Path):
        while len(self.bin) % 4:
            self.bin.append(0)
        self.doc['buffers'] = [{'byteLength': len(self.bin)}]
        js = json.dumps(self.doc, separators=(',', ':')).encode()
        js += b' ' * ((4 - len(js) % 4) % 4)
        out = struct.pack('<4sII', b'glTF', 2, 12 + 8 + len(js) + 8 + len(self.bin))
        out += struct.pack('<I4s', len(js), b'JSON') + js + struct.pack('<I4s', len(self.bin), b'BIN\x00') + self.bin
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(out)


def quat_axis(axis, deg):
    a = math.radians(deg) / 2
    ax = np.asarray(axis, float)
    ax = ax / np.linalg.norm(ax)
    return [ax[0] * math.sin(a), ax[1] * math.sin(a), ax[2] * math.sin(a), math.cos(a)]


# Hand frame, forward-raised arm: +Y forearm -> fist = model -Z, +Z (arm back) = down, +X = left.
GRIP_ROT = [0.0, -math.sqrt(0.5), math.sqrt(0.5), 0.0]
# display.thirdPerson: GRIP_ROT^-1 (= itself, 180 deg) in MW order; grip_right -> right fist end, arm frame blocks
# (vanilla arm cube centre x -1 px, end y 10 px).
THIRD_ROTATE = [-90, 0, 180]
FIST = np.array([-1 / 16, 10 / 16, 0.0])
# Shoulder-fired tube: `butt` (tube underside contact) on the arm cube top face over the pivot.
SHOULDER = np.array([-1 / 16, 1 / 16, -2 / 16])
# PackItemAppearance.MW_UNIT: arm frame blocks per model unit at hand 1 (!= MW_UNIT metres).
DRAW_UNIT = 0.1


def third_person(grip, hand, at=FIST):
    """MW `T S(DRAW_UNIT hand) Ry(-y) Rx(-x) Rz(-z)`; model point ``grip`` -> arm frame ``at``."""
    x, y, z = (math.radians(-a) for a in THIRD_ROTATE)
    rx = np.array([[1, 0, 0], [0, math.cos(x), -math.sin(x)], [0, math.sin(x), math.cos(x)]])
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rz = np.array([[math.cos(z), -math.sin(z), 0], [math.sin(z), math.cos(z), 0], [0, 0, 1]])
    offset = ry @ rx @ rz @ np.asarray(grip, np.float64) * (DRAW_UNIT * hand)
    return {'translate': [round(float(v), 5) + 0.0 for v in at - offset], 'rotate': THIRD_ROTATE, 'scale': [hand] * 3}


def frames(doc: Doc, root: int, grip, pin_at, spoon_hinge, spoon_axis):
    """grip_right + pin + spoon / spoon_released frames; returns (pin, spoon) node ids for mesh children."""
    doc.node('grip_right', root, t=grip, r=GRIP_ROT, role='grip_right')
    pin = doc.node('pin', root, t=pin_at, role='pin')
    spoon = doc.node('spoon', root, t=spoon_hinge, role='spoon')
    doc.node('spoon_released', root, t=spoon_hinge, r=quat_axis(spoon_axis, 110), role='spoon_released')
    return pin, spoon


# ---------------------------------------------------------------------------------------------- models

def procedural(out: Path, name: str, colours, body, ns=NS):
    """body(doc, root, material) builds geometry and frames."""
    tex_rel = f'textures/{name}.png'
    swatch_png(out / 'assets' / ns / tex_rel, colours)
    doc = Doc()
    mat = doc.material(f'{ns}:{tex_rel}', f'../{tex_rel}')
    root = doc.node(name, role='root')
    body(doc, root, mat)
    doc.write(out / 'assets' / ns / 'models' / f'{name}.glb')


M67_R = 0.032
CAN_R = 0.031
M84_R = 0.022


def m67(doc: Doc, root, mat):
    r = M67_R
    body = Mesh()
    sphere(body, r, 0)
    cylinder(body, 0.009, r * 0.85, r + 0.022, 1)
    doc.node('body', root, mesh=doc.mesh(body, mat, 'body'))
    pin, spoon = frames(doc, root, (0, 0, 0), (-0.016, r + 0.012, 0), (0.010, r + 0.020, 0), (0, 0, 1))
    ring = Mesh()
    torus(ring, 0.012, 0.0013, 2, centre=(-0.012, 0, 0))
    cylinder(ring, 0.0012, -0.001, 0.001, 2)
    doc.node('pin_mesh', pin, mesh=doc.mesh(ring, mat, 'pin'))
    lever = Mesh()
    box(lever, (0.000, -0.062, -0.007), (0.004, 0.0, 0.007), 3)
    box(lever, (-0.010, -0.002, -0.007), (0.004, 0.002, 0.007), 3)
    doc.node('spoon_mesh', spoon, mesh=doc.mesh(lever, mat, 'spoon'))


SKETCH = WORKSPACE / 'skech-models'


def srgb(linear) -> int:
    c = np.clip(np.asarray(linear[:3], float), 0, 1)
    c = np.where(c <= 0.0031308, 12.92 * c, 1.055 * c ** (1 / 2.4) - 0.055)
    r, g, b = (int(round(v * 255)) for v in c)
    return (r << 16) | (g << 8) | b


def components(points, triangles):
    """Welded connected component per triangle."""
    _, weld = np.unique(np.round(points, 5), axis=0, return_inverse=True)
    weld = weld.reshape(-1)
    parent = np.arange(weld.max() + 1)

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    for t in weld[triangles]:
        a = find(t[0])
        parent[find(t[1])] = a
        parent[find(t[2])] = a
    return np.unique([find(t[0]) for t in weld[triangles]], return_inverse=True)[1]


class Piece:
    """Source triangle group: material, welded component, dominant skin joint name, bounds (source frame)."""

    def __init__(self, material, joint, points):
        self.material, self.joint = material, joint
        self.lo, self.hi = points.min(axis=0), points.max(axis=0)


def sketchfab(out: Path, name: str, source: str, *, centre, radius, part, swing, colours=None):
    """Prepared Sketchfab grenade -> metric rig, +Y fuze, lever on +X. ``centre(pieces)`` = body centre and source
    radius, ``part(piece)`` -> 'body' | 'pin' | 'spoon', ``swing`` = source -> canonical Y rotation (deg);
    ``colours`` = material -> RGB override (else baseColorFactor). Base colours baked into a swatch texture."""
    from sketchfab_prepare import Scene
    prepared = SKETCH / source
    scene = Scene(prepared / f'{prepared.name}.glb')
    groups = []
    for slot in scene.mesh_slots():
        for prim in scene.doc['meshes'][scene.nodes[slot]['mesh']]['primitives']:
            matrices = scene.vertex_matrices(slot, prim)
            points = scene.positions(slot, prim, matrices)
            normals = np.einsum('vij,vj->vi', matrices[:, :3, :3], scene.floats(prim['attributes']['NORMAL']))
            triangles = scene.triangles(prim)
            if 'JOINTS_0' in prim['attributes']:
                joints, weights = scene.skin_weights(prim)
                skin = scene.doc['skins'][scene.nodes[slot]['skin']]['joints']
                dominant = [scene.nodes[skin[j]]['name'] for j in joints[np.arange(len(joints)), weights.argmax(1)]]
                keys = np.array([dominant[t[0]] for t in triangles])
            else:
                keys = components(points, triangles)
            for key in np.unique(keys):
                tris = triangles[keys == key]
                groups.append((Piece(prim['material'], key if isinstance(key, str) else None,
                                     points[tris.reshape(-1)]), points, normals, tris))
    origin, source_radius = centre([g[0] for g in groups])
    scale = radius / source_radius
    a = math.radians(swing)
    turn = np.array([[math.cos(a), 0, math.sin(a)], [0, 1, 0], [-math.sin(a), 0, math.cos(a)]])
    materials = scene.doc['materials']
    palette = [(colours or {}).get(k, srgb(m['pbrMetallicRoughness'].get('baseColorFactor', [1, 1, 1])))
               for k, m in enumerate(materials)]
    meshes = {k: Mesh() for k in ('body', 'pin', 'spoon')}
    for piece, points, normals, tris in groups:
        index = np.unique(tris.reshape(-1))
        remap = np.full(len(points), -1)
        remap[index] = np.arange(len(index))
        n = normals[index] @ turn.T
        meshes[part(piece)].add(((points[index] - origin) * scale) @ turn.T,
                                n / np.linalg.norm(n, axis=1, keepdims=True),
                                [swatch_uv(piece.material)] * len(index), remap[tris].reshape(-1))
    tex_rel = f'textures/{name}.png'
    swatch_png(out / 'assets' / NS / tex_rel, palette)
    doc = Doc(f'ma tools/grenades.py (from {prepared.name})')
    doc.doc['asset']['copyright'] = scene.doc['asset']['copyright']
    mat = doc.material(f'{NS}:{tex_rel}', f'../{tex_rel}')
    root = doc.node(name, role='root')
    pin_mesh, spoon_mesh = meshes['pin'].arrays()[0], meshes['spoon'].arrays()[0]
    pin_at = (pin_mesh.min(axis=0) + pin_mesh.max(axis=0)) / 2
    # hinge: lever bend (outermost +X of the top 3 mm) => spoon flies outward about +Z
    top = spoon_mesh[spoon_mesh[:, 1] > spoon_mesh[:, 1].max() - 0.003]
    hinge = np.array([top[:, 0].max(), top[:, 1].max(), (spoon_mesh[:, 2].min() + spoon_mesh[:, 2].max()) / 2])
    pin, spoon = frames(doc, root, (0, 0, 0), pin_at, hinge, (0, 0, 1))
    doc.node('body', root, mesh=doc.mesh(meshes['body'], mat, 'body'))
    for key, node, at in (('pin', pin, pin_at), ('spoon', spoon, hinge)):
        meshes[key].p = [p - at.astype(np.float32) for p in meshes[key].p]
        doc.node(f'{key}_mesh', node, mesh=doc.mesh(meshes[key], mat, key))
    doc.write(out / 'assets' / NS / 'models' / f'{name}.glb')
    return scene.doc['asset']['copyright']


def m67_source(out: Path):
    """M67 (GoldbergR): pin = material 3 (ring + split pin); spoon = narrow material 2 piece down the -Z side."""
    def centre(pieces):
        body = max((p for p in pieces if p.material == 2), key=lambda p: p.hi[0] - p.lo[0])
        return (body.lo + body.hi) / 2, (body.hi[0] - body.lo[0]) / 2

    def part(p):
        if p.material == 3:
            return 'pin'
        return 'spoon' if p.material == 2 and p.hi[0] - p.lo[0] < 0.03 and p.lo[2] < -0.03 else 'body'
    return sketchfab(out, 'm67', 'prepared_goldbergr/m67-grenade-low-poly-0080b2f0', centre=centre, radius=M67_R,
                     part=part, swing=-90)


M18_BAND = 0  # M18 material 0: band ring (factor-less white) => smoke colour


def m18_source(out: Path, name: str, body_rgb=None, band_rgb=None):
    """M18 (GoldbergR): pin = material 3 pieces wholly on the -Z side (ring + pin); spoon = narrow material 2 lever
    down -Z; material 0 = coloured band. AN-M14 = this canister recoloured (no Sketchfab AN-M14)."""
    def centre(pieces):
        can = [p for p in pieces if p.hi[0] - p.lo[0] > 0.05]
        lo, hi = np.min([p.lo for p in can], axis=0), np.max([p.hi for p in can], axis=0)
        return (lo + hi) / 2, (hi[0] - lo[0]) / 2

    def part(p):
        if p.material == 3 and p.hi[2] < 0:
            return 'pin'
        return 'spoon' if p.material == 2 and p.hi[0] - p.lo[0] < 0.03 and p.lo[2] < -0.03 else 'body'
    colours = {M18_BAND: band_rgb}
    if body_rgb is not None:
        colours[2] = body_rgb
    return sketchfab(out, name, 'prepared_goldbergr/m18-smoke-grenade-low-poly-83190844', centre=centre,
                     radius=CAN_R, part=part, swing=-90, colours=colours)


RGD5_R = 0.029


def rgd5_source(out: Path):
    """RGD-5 (TastyTony, skinned): pieces by dominant joint, Handle = spoon, pinpull / pinswing = pin."""
    def centre(pieces):
        egg = max((p for p in pieces if p.joint == 'Grenade_5'), key=lambda p: p.hi[2] - p.lo[2])
        return (egg.lo + egg.hi) / 2, (egg.hi[2] - egg.lo[2]) / 2

    def part(p):
        return {'Handle_2': 'spoon', 'pinpull_4': 'pin', 'pinswing_3': 'pin'}.get(p.joint, 'body')
    return sketchfab(out, 'rgd5', 'prepared_tastytony/low-poly-rgd-5-506f2318', centre=centre, radius=RGD5_R,
                     part=part, swing=180)


def m84(out: Path):
    """User asset -> metric, frames added, pin (node 4) and spoon (node 3) re-parented under their frames."""
    src = json.loads((WORKSPACE / 'Flashbang.gltf').read_text())
    buf = base64.b64decode(src['buffers'][0]['uri'].split(',', 1)[1])
    scale = 2 * M84_R / 0.726
    tex_rel = 'textures/m84.png'
    tex = out / 'assets' / NS / tex_rel
    tex.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(WORKSPACE / 'M82_flashbang_texture.png', tex)

    def read(acc_id):
        a = src['accessors'][acc_id]
        v = src['bufferViews'][a['bufferView']]
        comps = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3}[a['type']]
        dt = {5126: np.float32, 5123: np.uint16, 5125: np.uint32}[a['componentType']]
        stride = v.get('byteStride')
        off = v.get('byteOffset', 0) + a.get('byteOffset', 0)
        if stride and stride != comps * np.dtype(dt).itemsize:
            rows = [np.frombuffer(buf, dt, comps, off + k * stride) for k in range(a['count'])]
            return np.array(rows)
        return np.frombuffer(buf, dt, a['count'] * comps, off).reshape(-1, comps) if comps > 1 \
            else np.frombuffer(buf, dt, a['count'], off).copy()

    # Node world translation (no rotations / scales in the source) -> metric, centred on the bounds.
    pts = []
    parts = []
    for k in range(5):
        n = src['nodes'][k]
        prim = src['meshes'][n['mesh']]['primitives'][0]
        p = read(prim['attributes']['POSITION']).astype(np.float64) + n.get('translation', [0, 0, 0])
        parts.append((k, p, read(prim['attributes']['NORMAL']), read(prim['attributes']['TEXCOORD_0']),
                      read(prim['indices']).astype(np.uint32)))
        pts.append(p)
    allp = np.concatenate(pts)
    centre = (allp.min(axis=0) + allp.max(axis=0)) / 2
    doc = Doc('ma tools/grenades.py (from Flashbang.gltf)')
    mat = doc.material(f'{NS}:{tex_rel}', f'../{tex_rel}')
    doc.doc['materials'][mat].update({'alphaMode': 'MASK', 'alphaCutoff': 0.05, 'doubleSided': True})
    root = doc.node('m84', role='root')
    spoon_pts = parts[3][1]
    top = spoon_pts[:, 1].max()
    near_top = spoon_pts[spoon_pts[:, 1] > top - 0.1]
    hinge = (np.array([near_top[:, 0].max(), top, near_top[:, 2].mean()]) - centre) * scale
    ring_origin = (np.array(src['nodes'][4]['translation']) - centre) * scale
    pin, spoon = frames(doc, root, (0, 0, 0), ring_origin, hinge, (0, 0, 1))
    for k, p, n, uv, idx in parts:
        m = Mesh()
        m.add((p - centre) * scale, n, uv, idx)
        if k == 3:
            m.p[0] = m.p[0] - hinge.astype(np.float32)
            doc.node('spoon_mesh', spoon, mesh=doc.mesh(m, mat, 'spoon'))
        elif k == 4:
            m.p[0] = m.p[0] - ring_origin.astype(np.float32)
            doc.node('pin_mesh', pin, mesh=doc.mesh(m, mat, 'pin'))
        else:
            doc.node(f'body_{k}', root, mesh=doc.mesh(m, mat, f'body_{k}'))
    doc.write(out / 'assets' / NS / 'models' / 'm84.glb')


# ---------------------------------------------------------------------------------------------- defs

def display(radius):
    """Third person: body just past the fist (vanilla fist 4 px = 0.25 m wide buries a centred grenade)."""
    hand = 1 / MW_UNIT
    return {'thirdPerson': third_person((0, 0, radius), hand),
            'ground': {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [10, 10, 10]},
            'frame': {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [20, 20, 20]}}


def grenade_def(model, radius, weight, warhead, fuse, bounce=0.3, ns=NS, **extra):
    d = {'model': f'{ns}:models/{model}.glb', 'display': display(radius), 'weight': weight, 'bounce': bounce,
         'warhead': warhead, 'fuse': fuse}
    d.update(extra)
    return d


def write(out: Path):
    if out.exists():
        shutil.rmtree(out)
    credits = {'m67': m67_source(out), 'rgd5': rgd5_source(out)}
    credits['an_m14'] = m18_source(out, 'an_m14', GREY, PURPLE)
    for dye in DYES:
        credits[f'm18_{dye}'] = m18_source(out, f'm18_{dye}', band_rgb=DYE_RGB[dye])
    m84(out)
    defs = {'m67': grenade_def('m67', M67_R, 0.40, 'wflib:frag_grenade', '4.5s', 0.35, stack=4),
            'rgd5': grenade_def('rgd5', RGD5_R, 0.31, 'wflib:frag_grenade', '3.5s', 0.35, stack=4),
            'm84': grenade_def('m84', M84_R, 0.236, 'mineassault:flashbang', '1.5s', 0.3, stack=4),
            'an_m14': grenade_def('an_m14', CAN_R, 0.90, 'wflib:thermite', '2s', 0.15, stack=2)}
    for dye in DYES:
        defs[f'm18_{dye}'] = grenade_def(f'm18_{dye}', CAN_R, 0.54, f'wflib:smoke/{dye}', '1.5s', 0.25, stack=4)
    names = {'m67': 'M67 Fragmentation Grenade', 'm84': 'M84 Stun Grenade', 'an_m14': 'AN-M14 TH3 Incendiary',
             'rgd5': 'RGD-5 Fragmentation Grenade'}
    for dye in DYES:
        names[f'm18_{dye}'] = 'M18 Smoke Grenade (' + dye.replace('_', ' ').title() + ')'
    for path, d in defs.items():
        f = out / 'mineassault' / NS / 'grenades' / f'{path}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(d, indent=2) + '\n')
    lang = {f'item.{NS}.{k}': v for k, v in names.items()}
    (out / 'assets' / NS / 'lang').mkdir(parents=True, exist_ok=True)
    (out / 'assets' / NS / 'lang' / 'en_us.json').write_text(json.dumps(lang, indent=1) + '\n')
    (out / 'CREDITS.md').write_text('# Credit required\n\n' + ''.join(
        f'- `models/{k}.glb`: {v}\n' for k, v in credits.items()))
    (out / 'pack.mcmeta').write_text(json.dumps({'pack': {'pack_format': 34, 'description': '[MA] Grenades'},
                                                 'mineassault': {'id': PACK}}, indent=2) + '\n')
    assets = out / 'assets' / NS
    grenade_paint.paint_pack(assets, assets)


def test_grenades(pack: Path):
    """Game-test grenades in the tracked matest_base pack: one model, smoke + frag defs, 1 s fuse."""
    procedural(pack, 'test_grenade', [OLIVE, STEEL, BRASS, STEEL], m67, ns='matest')
    for name, warhead in (('grenade_smoke', 'wflib:smoke/red'), ('grenade_frag', 'wflib:frag_grenade')):
        f = pack / 'mineassault' / 'matest' / 'grenades' / f'{name}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(grenade_def('test_grenade', M67_R, 0.4, warhead, '1s', ns='matest'), indent=2) + '\n')
    lang = pack / 'assets' / 'matest' / 'lang' / 'en_us.json'
    data = json.loads(lang.read_text())
    data.update({'item.matest.grenade_smoke': 'Test Smoke Grenade', 'item.matest.grenade_frag': 'Test Frag Grenade'})
    lang.write_text(json.dumps(data, indent=1) + '\n')


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=ROOT / 'content' / 'packs' / PACK)
    ap.add_argument('--test-pack', type=Path, help='also write the game-test grenades into this matest pack')
    args = ap.parse_args()
    write(args.out)
    if args.test_pack:
        test_grenades(args.test_pack)


if __name__ == '__main__':
    main()
