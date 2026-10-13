"""Placeholder WFLib PDA GLB until the authored model lands: body, `screen` texture-slot quad, grips."""
from __future__ import annotations

import numpy as np

from malib.gltf import Writer
from malib.rig import ROOT

OUT = ROOT.parent / 'WF-Ballistics/src/main/resources/assets/wflib/models/pda/pda.glb'

# Model space, m: +X right, +Y up, screen faces +Z.
BODY = (0.232, 0.148, 0.022)
SCREEN = ((0.0, 0.0), (0.224, 0.14))  # centre xy, size; 1024 x 640, 4 mm bezel
GRIPS = {'grip_left': (-0.112, -0.03, 0.004), 'grip_right': (0.112, -0.03, 0.004)}
MATERIALS = [('pda_body', [0.20, 0.21, 0.20, 1.0], None), ('screen', [1.0, 1.0, 1.0, 1.0], 'screen')]


def box(centre, size):
    c, h = np.asarray(centre, float), np.asarray(size, float) / 2
    positions, normals, uvs, triangles = [], [], [], []
    for axis in range(3):
        for sign in (-1, 1):
            n = np.zeros(3)
            n[axis] = sign
            u, v = [a for a in range(3) if a != axis]
            base = len(positions)
            for du, dv in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
                p = c.copy()
                p[axis] += sign * h[axis]
                p[u] += du * h[u]
                p[v] += dv * h[v]
                positions.append(p)
                normals.append(n)
                uvs.append(((du + 1) / 2, (dv + 1) / 2))
            a, b, d, e = base, base + 1, base + 2, base + 3
            tri = [(a, b, d), (a, d, e)]
            if np.dot(np.cross(positions[b] - positions[a], positions[d] - positions[a]), n) < 0:
                tri = [(a, d, b), (a, e, d)]
            triangles.extend(tri)
    return positions, normals, uvs, triangles


def screen():
    (cx, cy), (w, h) = SCREEN
    z = BODY[2] / 2 + 0.0005
    positions = [(cx - w / 2, cy + h / 2, z), (cx + w / 2, cy + h / 2, z), (cx + w / 2, cy - h / 2, z),
                 (cx - w / 2, cy - h / 2, z)]
    uvs = [(0, 0), (1, 0), (1, 1), (0, 1)]
    return positions, [(0, 0, 1)] * 4, uvs, [(0, 3, 2), (0, 2, 1)]


def build() -> bytes:
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py pda-placeholder'}, 'scene': 0,
           'nodes': [{'name': 'pda', 'children': []}], 'meshes': [],
           'materials': [{'name': name, 'pbrMetallicRoughness': {'baseColorFactor': colour, 'metallicFactor': 0.0,
                                                                 'roughnessFactor': 1.0},
                          **({'extras': {'textureSlot': slot}} if slot else {})} for name, colour, slot in MATERIALS]}
    writer = Writer(doc)
    primitives = []
    for material, (positions, normals, uvs, triangles) in enumerate(
            (box((0, 0, 0), BODY), screen())):
        points = np.asarray(positions, float)
        primitives.append({
            'attributes': {
                'POSITION': writer.accessor(points, 'VEC3', points.min(0), points.max(0)),
                'NORMAL': writer.accessor(np.asarray(normals, float), 'VEC3'),
                'TEXCOORD_0': writer.accessor(np.asarray(uvs, float), 'VEC2')},
            'indices': writer.accessor(np.asarray(triangles).reshape(-1), 'SCALAR', component=5123),
            'material': material})
    doc['meshes'].append({'name': 'pda', 'primitives': primitives})
    nodes = doc['nodes']
    nodes.append({'name': 'pda_mesh', 'mesh': 0})
    nodes[0]['children'].append(1)
    for name, at in GRIPS.items():
        nodes.append({'name': name, 'translation': list(at)})
        nodes[0]['children'].append(len(nodes) - 1)
    doc['scenes'] = [{'nodes': [0]}]
    return writer.encode()


def write():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(build())
    return OUT
