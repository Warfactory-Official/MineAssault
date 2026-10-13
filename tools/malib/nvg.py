"""Placeholder WFLib night-vision GLBs until authored models land: combat helmet + head harness carrying
`socket_nvg`, one goggle per item with a posable `pivot` hinge (rest = down over the eyes)."""
from __future__ import annotations

import numpy as np

from malib.gltf import Writer
from malib.pda import box
from malib.rig import ROOT

OUT = ROOT.parent / 'WF-Ballistics/src/main/resources/assets/wflib/models'

# Armour model space, blocks: `head` = neck pivot, +Y up, face at -Z (vanilla head cube y 0..0.5, |x|,|z| <= 0.25).
SOCKET = (0.0, 0.42, -0.30)
# Tube eyepiece centre relative to the socket (rest = down): eye height ~0.22, ~0.12 off the face.
EYES_Y, EYES_Z = 0.22 - SOCKET[1], -0.40 - SOCKET[2]
EYE_X = 0.08
TUBE = 0.075

DARK = [0.10, 0.11, 0.10, 1.0]
OLIVE = [0.30, 0.32, 0.22, 1.0]
LENS = [0.05, 0.10, 0.08, 1.0]

# item path -> tube centres (x, y offset) in the eyepiece plane
GOGGLES = {
    'nvg_gen1': [(-EYE_X, 0.0)],
    'nvg_pvs14': [(-EYE_X, 0.0)],
    'nvg_pvs7': [(0.0, 0.02)],
    'nvg_pvs31': [(-EYE_X, 0.0), (EYE_X, 0.0)],
    'nvg_gpnvg18': [(-0.045, 0.0), (0.045, 0.0), (-0.12, 0.0), (0.12, 0.0)],
}


def _mesh(writer, doc, name, parts):
    primitives = []
    for material, (positions, normals, uvs, triangles) in parts:
        points = np.asarray(positions, float)
        primitives.append({
            'attributes': {
                'POSITION': writer.accessor(points, 'VEC3', points.min(0), points.max(0)),
                'NORMAL': writer.accessor(np.asarray(normals, float), 'VEC3'),
                'TEXCOORD_0': writer.accessor(np.asarray(uvs, float), 'VEC2')},
            'indices': writer.accessor(np.asarray(triangles).reshape(-1), 'SCALAR', component=5123),
            'material': material})
    doc['meshes'].append({'name': name, 'primitives': primitives})
    return len(doc['meshes']) - 1


def _doc(generator, materials):
    return {'asset': {'version': '2.0', 'generator': f'MineAssault tools/ma.py {generator}'}, 'scene': 0,
            'nodes': [], 'meshes': [],
            'materials': [{'name': name, 'pbrMetallicRoughness': {'baseColorFactor': colour, 'metallicFactor': 0.0,
                                                                  'roughnessFactor': 1.0}}
                          for name, colour in materials]}


def head_piece(kind: str) -> bytes:
    """`combat_helmet` shell or `harness` straps; `head` root, `socket_nvg` child."""
    doc = _doc('nvg-placeholder', [('shell', OLIVE), ('mount', DARK)])
    writer = Writer(doc)
    if kind == 'helmet':
        parts = [(0, box((0, 0.46, 0.0), (0.60, 0.24, 0.60))), (0, box((0, 0.36, 0.06), (0.62, 0.10, 0.50)))]
    else:
        parts = [(0, box((0, 0.40, 0.0), (0.54, 0.04, 0.54))), (0, box((0, 0.48, 0.0), (0.06, 0.18, 0.54)))]
    parts.append((1, box((SOCKET[0], SOCKET[1], SOCKET[2] + 0.02), (0.08, 0.08, 0.04))))
    mesh = _mesh(writer, doc, kind, parts)
    doc['nodes'] = [{'name': 'head', 'mesh': mesh, 'children': [1]},
                    {'name': 'socket_nvg', 'translation': list(SOCKET)}]
    doc['scenes'] = [{'nodes': [0]}]
    return writer.encode()


def goggle(tubes) -> bytes:
    """`nvg` root at the socket; `pivot` hinge (+X rotation lifts the tubes); mount arm + tubes under it."""
    doc = _doc('nvg-placeholder', [('body', DARK), ('lens', LENS)])
    writer = Writer(doc)
    span = max(abs(x) for x, _ in tubes) + TUBE / 2 + 0.02
    parts = [(0, box((0, EYES_Y / 2, -0.02), (0.05, abs(EYES_Y), 0.04))),
             (0, box((0, EYES_Y + 0.05, EYES_Z + 0.06), (2 * span, 0.04, 0.10)))]
    for x, y in tubes:
        parts.append((0, box((x, EYES_Y + y, EYES_Z), (TUBE, TUBE, 0.16))))
        parts.append((1, box((x, EYES_Y + y, EYES_Z - 0.081), (TUBE * 0.8, TUBE * 0.8, 0.002))))
    mesh = _mesh(writer, doc, 'goggle', parts)
    doc['nodes'] = [{'name': 'nvg', 'children': [1]}, {'name': 'pivot', 'children': [2]},
                    {'name': 'goggle_mesh', 'mesh': mesh}]
    doc['scenes'] = [{'nodes': [0]}]
    return writer.encode()


def write():
    written = []
    for kind, path in (('helmet', 'armor/combat_helmet.glb'), ('harness', 'nvg/harness.glb')):
        out = OUT / path
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(head_piece(kind))
        written.append(out)
    for name, tubes in GOGGLES.items():
        out = OUT / f'nvg/{name}.glb'
        out.write_bytes(goggle(tubes))
        written.append(out)
    return '\n'.join(str(p) for p in written)
