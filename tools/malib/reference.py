"""Player size reference as boxes (metres, +Y up, facing -Z = MineAssault forward). Editors scale by
1 / metres_per_unit(definition); fists go on grip_right / grip_left frames.

Vanilla HumanoidModel 32 px drawn at 15/16 => 1.875 m; hitbox 0.6 x 1.8, eyes 1.62. Fist = malib/arms.py forearm end
(origin = fist end, +Y forearm -> fist).
"""
from __future__ import annotations

import json
import struct
from pathlib import Path

from glb_format import encode
from malib import arms
from malib.rig import THIRD_PERSON_UNIT

PX = 0.9375 / 16
HITBOX = (0.6, 1.8)
EYE = 1.62
COLOURS = {'head': (0.78, 0.6, 0.47), 'body': (0.0, 0.66, 0.66), 'arm': (0.78, 0.6, 0.47),
           'leg': (0.27, 0.22, 0.6), 'hitbox': (1.0, 0.2, 0.2), 'fist': (0.95, 0.75, 0.55)}
# Cube faces over corner indices (bit 0 = +x, bit 1 = +y, bit 2 = +z), outward winding.
FACES = [(0, 4, 6, 2), (1, 3, 7, 5), (0, 1, 5, 4), (2, 6, 7, 3), (0, 2, 3, 1), (4, 5, 7, 6)]


def box(lo, hi):
    return [tuple(hi[a] if i >> a & 1 else lo[a] for a in range(3)) for i in range(8)]


def player():
    """[(name, kind, lo, hi)]: standing player, feet at origin, facing -Z, right = +X."""
    out = [('head', 'head', (-4, 24, -4), (4, 32, 4)), ('body', 'body', (-4, 12, -2), (4, 24, 2)),
           ('arm_right', 'arm', (4, 12, -2), (8, 24, 2)), ('arm_left', 'arm', (-8, 12, -2), (-4, 24, 2)),
           ('leg_right', 'leg', (0, 0, -2), (4, 12, 2)), ('leg_left', 'leg', (-4, 0, -2), (0, 12, 2))]
    w, h = HITBOX
    return [(n, k, tuple(v * PX for v in lo), tuple(v * PX for v in hi)) for n, k, lo, hi in out] + \
        [('hitbox', 'hitbox', (-w / 2, 0, -w / 2), (w / 2, h, w / 2))]


def fist():
    """(lo, hi) forearm + fist in the hand frame: end at the origin, forearm along -Y."""
    _, width, depth = arms.PROFILE[-1]
    return (-width / 2, -arms.FOREARM, -depth / 2), (width / 2, 0.0, depth / 2)


def metres_per_unit(data, host=THIRD_PERSON_UNIT):
    """Java GunDef / AttachmentDef / MagazineDef.metresPerUnit; `hostUnits` attachment => host's."""
    if data.get('hostUnits'):
        return host
    scale = ((data.get('display') or {}).get('thirdPerson') or {}).get('scale', [1, 1, 1])
    return THIRD_PERSON_UNIT * scale[0]


def write(out_dir):
    """player_reference.glb + .obj: player at x 0, right fist at (1, 1.2, 0), left fist at (1.3, 1.2, 0)."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    parts = [(n, k, box(lo, hi)) for n, k, lo, hi in player()]
    for name, shift in (('fist_right', 1.0), ('fist_left', 1.3)):
        parts.append((name, 'fist', [(x + shift, y + 1.2, z) for x, y, z in box(*fist())]))
    data, nodes, meshes, accessors, views, materials, kinds = bytearray(), [], [], [], [], [], {}
    obj = ['# MineAssault player reference, metres, +Y up, faces -Z']
    base = 1
    for name, kind, points in parts:
        if kind not in kinds:
            kinds[kind] = len(materials)
            materials.append({'name': kind, 'pbrMetallicRoughness': {
                'baseColorFactor': list(COLOURS[kind]) + [0.35 if kind == 'hitbox' else 1.0],
                'metallicFactor': 0.0, 'roughnessFactor': 1.0},
                **({'alphaMode': 'BLEND'} if kind == 'hitbox' else {})})
        tris = [t for f in FACES for t in ((f[0], f[1], f[2]), (f[0], f[2], f[3]))]
        p_off = len(data)
        for p in points:
            data += struct.pack('<3f', *p)
        i_off = len(data)
        for t in tris:
            data += struct.pack('<3H', *t)
        while len(data) % 4:
            data += b'\0'
        views += [{'buffer': 0, 'byteOffset': p_off, 'byteLength': 96},
                  {'buffer': 0, 'byteOffset': i_off, 'byteLength': 72}]
        accessors += [{'bufferView': len(views) - 2, 'componentType': 5126, 'count': 8, 'type': 'VEC3',
                       'min': [min(p[a] for p in points) for a in range(3)],
                       'max': [max(p[a] for p in points) for a in range(3)]},
                      {'bufferView': len(views) - 1, 'componentType': 5123, 'count': 36, 'type': 'SCALAR'}]
        meshes.append({'name': name, 'primitives': [{'attributes': {'POSITION': len(accessors) - 2},
                                                     'indices': len(accessors) - 1, 'material': kinds[kind]}]})
        nodes.append({'name': name, 'mesh': len(meshes) - 1})
        obj.append('o ' + name)
        obj += ['v %.5f %.5f %.5f' % p for p in points]
        obj += ['f ' + ' '.join(str(base + i) for i in f) for f in FACES]
        base += 8
    nodes.append({'name': 'eye_height', 'translation': [0.0, EYE, 0.0]})
    gltf = {'asset': {'version': '2.0', 'generator': 'tools/ma.py player-reference'},
            'scene': 0, 'scenes': [{'nodes': list(range(len(nodes)))}], 'nodes': nodes, 'meshes': meshes,
            'materials': materials, 'accessors': accessors, 'bufferViews': views,
            'buffers': [{'byteLength': len(data)}]}
    (out_dir / 'player_reference.glb').write_bytes(encode(gltf, bytes(data)))
    (out_dir / 'player_reference.obj').write_text('\n'.join(obj) + '\n')
    (out_dir / 'player_reference.json').write_text(json.dumps(
        {'eye': EYE, 'player': [{'name': n, 'kind': k, 'lo': lo, 'hi': hi} for n, k, lo, hi in player()],
         'fist': dict(zip(('lo', 'hi'), fist())), 'colours': COLOURS}, indent=1) + '\n')
    return out_dir / 'player_reference.glb'
