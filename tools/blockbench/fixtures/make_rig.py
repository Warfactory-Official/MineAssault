#!/usr/bin/env python3
"""fixtures/pack/assets/matest/models/bb/rig.glb: uniform / uneven / zero node scales, own meshes, locators, optic
interface, skin, LINEAR + STEP clips (one turning past 180 deg). Rerun after editing; then recapture
fixtures/rig-blockbench.json (test_mineassault.mjs header)."""
import json
import math
from pathlib import Path
import struct
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from glb_format import encode  # noqa: E402

HERE = Path(__file__).resolve().parent
data = bytearray()
views, accessors = [], []


def add(fmt, rows, kind, target=None, bounds=False):
    while len(data) % 4:
        data.append(0)
    start = len(data)
    for r in rows:
        data.extend(struct.pack('<' + fmt * len(r), *r))
    views.append({'buffer': 0, 'byteOffset': start, 'byteLength': len(data) - start, **({'target': target} if target else {})})
    a = {'bufferView': len(views) - 1, 'componentType': {'f': 5126, 'H': 5123, 'B': 5121}[fmt], 'count': len(rows),
         'type': kind}
    if bounds:
        a['min'] = [min(r[i] for r in rows) for i in range(len(rows[0]))]
        a['max'] = [max(r[i] for r in rows) for i in range(len(rows[0]))]
    accessors.append(a)
    return len(accessors) - 1


def box(sx, sy, sz, skinned=False):
    corners = [(x * sx, y * sy, z * sz) for x in (-1, 1) for y in (-1, 1) for z in (-1, 1)]
    faces = [(0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)]
    normals = [(-1, 0, 0), (1, 0, 0), (0, -1, 0), (0, 1, 0), (0, 0, -1), (0, 0, 1)]
    pos, nor, uv, idx = [], [], [], []
    for f, n in zip(faces, normals):
        b = len(pos)
        for k, c in enumerate(f):
            pos.append(corners[c])
            nor.append(n)
            uv.append(((k in (1, 2)) * 1.0, (k >= 2) * 1.0))
        idx += [(b,), (b + 1,), (b + 2,), (b,), (b + 2,), (b + 3,)]
    attributes = {'POSITION': add('f', pos, 'VEC3', 34962, True), 'NORMAL': add('f', nor, 'VEC3', 34962),
                  'TEXCOORD_0': add('f', uv, 'VEC2', 34962)}
    if skinned:
        attributes['JOINTS_0'] = add('B', [(0, 1, 0, 0)] * len(pos), 'VEC4', 34962)
        attributes['WEIGHTS_0'] = add('f', [(0.75, 0.25, 0, 0)] * len(pos), 'VEC4', 34962)
    return {'primitives': [{'attributes': attributes, 'indices': add('H', idx, 'SCALAR', 34963), 'material': 0}]}


def quat(axis, deg):
    s = math.sin(math.radians(deg) / 2)
    return [axis[0] * s, axis[1] * s, axis[2] * s, math.cos(math.radians(deg) / 2)]


meshes = [box(4, 1, 0.5), box(0.5, 0.25, 1), box(0.1, 0.1, 0.1), box(0.4, 0.4, 0.05), box(0.3, 0.3, 0.3, True)]
for i, m in enumerate(meshes):
    m['name'] = f'mesh{i}'
nodes = [
    {'name': 'gun', 'children': [1, 2, 3, 5, 6, 9], 'scale': [0.5, 0.5, 0.5], 'extras': {'mineassaultRole': 'root'}},
    {'name': 'body', 'mesh': 0, 'translation': [0, 0.5, -1], 'rotation': quat((1, 0, 0), 10)},
    {'name': 'bolt', 'mesh': 1, 'children': [4], 'translation': [0, 1.5, 0.5], 'extras': {'mineassaultRole': 'bolt'}},
    {'name': 'muzzle', 'translation': [0, 0.5, -5], 'rotation': quat((0, 1, 0), 3),
     'extras': {'mineassaultRole': 'muzzle', 'note': 'kept'}},
    {'name': 'bolt_grab', 'translation': [0.6, 0, 0], 'extras': {'mineassaultRole': 'bolt_grab'}},
    {'name': 'round', 'mesh': 2, 'translation': [0, 0.2, 0], 'scale': [0, 0, 0]},
    {'name': 'sight', 'children': [7, 8], 'translation': [0, 2, 0], 'scale': [1, 2, 1]},
    {'name': 'lens', 'mesh': 3, 'rotation': quat((0, 1, 0), 30),
     'extras': {'mineassaultRole': 'sight_lens', 'mineassaultInterface': 'main'}},
    {'name': 'eye', 'translation': [0, 0, 2], 'extras': {'mineassaultRole': 'sight_eye', 'mineassaultInterface': 'main'}},
    {'name': 'skinned', 'mesh': 4, 'skin': 0, 'translation': [1, 0, 0]},
]
ibm = add('f', [[1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, -1.5, -0.5, 1], [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, -0.5, 5, 1]],
          'MAT4')
times = add('f', [(0.0,), (0.25,), (0.5,)], 'SCALAR', bounds=True)
bolt = add('f', [(0, 1.5, 0.5), (0, 1.5, 1.5), (0, 1.5, 0.5)], 'VEC3')
step_times = add('f', [(0.0,), (0.1,), (0.4,)], 'SCALAR', bounds=True)
shown = add('f', [(0, 0, 0), (1, 1, 1), (0, 0, 0)], 'VEC3')
spin_times = add('f', [(t / 4,) for t in range(5)], 'SCALAR', bounds=True)
spin = add('f', [quat((0, 1, 0), 3 + 100 * t) for t in range(5)], 'VEC4')
animations = [
    {'name': 'fire', 'samplers': [{'input': times, 'output': bolt}, {'input': step_times, 'output': shown,
                                                                       'interpolation': 'STEP'}],
     'channels': [{'sampler': 0, 'target': {'node': 2, 'path': 'translation'}},
                  {'sampler': 1, 'target': {'node': 5, 'path': 'scale'}}]},
    {'name': 'inspect', 'samplers': [{'input': spin_times, 'output': spin}],
     'channels': [{'sampler': 0, 'target': {'node': 3, 'path': 'rotation'}}]},
]
gltf = {'asset': {'version': '2.0', 'generator': 'tools/blockbench/fixtures/make_rig.py'},
        'extras': {'mineassaultGlbSourceSha256': 'fixture'},
        'scene': 0, 'scenes': [{'name': 'rig', 'nodes': [0]}], 'nodes': nodes, 'meshes': meshes,
        'skins': [{'name': 'rig_skin', 'joints': [2, 3], 'inverseBindMatrices': ibm}],
        'materials': [{'name': 'rig', 'pbrMetallicRoughness': {'baseColorTexture': {'index': 0}, 'metallicFactor': 0.0,
                                                               'roughnessFactor': 1.0}, 'alphaMode': 'MASK',
                       'alphaCutoff': 0.5}],
        'textures': [{'source': 0, 'sampler': 0}], 'samplers': [{'magFilter': 9728, 'minFilter': 9728}],
        'images': [{'uri': '../../textures/bb/rig.png', 'mimeType': 'image/png',
                    'extras': {'resourceLocation': 'matest:textures/bb/rig.png'}}],
        'accessors': accessors, 'bufferViews': views, 'animations': animations,
        'buffers': [{'byteLength': len(data)}]}
out = HERE / 'pack/assets/matest/models/bb/rig.glb'
out.parent.mkdir(parents=True, exist_ok=True)
out.write_bytes(encode(gltf, bytes(data)))
definition = HERE / 'pack/mineassault/matest/guns/bb/rig.json'
definition.parent.mkdir(parents=True, exist_ok=True)
definition.write_text(json.dumps({'model': 'matest:models/bb/rig.glb', 'hide': ['round', 'gone'],
                                  'animations': {'fire': {'clip': 'fire', 'start': 0, 'end': 0.5},
                                                 'inspect': {'clip': 'missing_clip', 'start': 0, 'end': 1}}},
                                 indent=1) + '\n')
print(out)
