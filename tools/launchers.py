#!/usr/bin/env python3
"""
Built-in launcher pack ``ma_launchers`` (content/T1/ma_launchers): FIM-92 Stinger model, textures, defs, lang.

Source: user FBX at the workspace root (``Stinger.fbx``; single mesh, 18.04 u long). Front = big end cap + IFF cage
(user 2026-10-14), i.e. Blender -Y; Blender glTF export => MA frame after 180 deg about Y (``FLIP``). Scaled to the
real 1.52 m launcher; origin = bore over the pistol grip. Frames below in exported glTF units (pre-``FLIP``): iron line
level over the left-hand sight slab; cage on the right.

  python3 tools/launchers.py [--out DIR] [--source FBX]
"""
from __future__ import annotations

import argparse
import json
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path

import numpy as np

from grenades import Doc, Mesh, quat_axis, third_person, GRIP_ROT, MW_UNIT
from malib.vudu import BLENDER

ROOT = Path(__file__).resolve().parents[1]
WORKSPACE = ROOT.parent
PACK = 'ma_launchers'
NS = 'ma_launchers'
LENGTH_M = 1.52
SOURCE_LENGTH = 18.038
SCALE = LENGTH_M / SOURCE_LENGTH
FLIP = np.array([-1.0, 1.0, -1.0])
ORIGIN = np.array([0.0, 0.0, -5.78])
FRAMES = {
    'muzzle': (0.0, 0.0, -0.088),
    'breech': (0.0, 0.0, -18.126),
    'sight_rear': (1.0, 1.35, -5.9),
    'sight_front': (1.0, 1.35, -1.9),
    'cheek': (1.0, 1.35, -6.8),
    'butt': (0.0, -0.47, -6.6),
    'grip_right': (0.0, -1.02, -5.78),
    'grip_left': (0.0, -1.0, -2.3),
}
# Lower, swap tube, raise: s, body translation m, body rotation (axis, deg).
RELOAD = [(0.0, (0, 0, 0), ((1, 0, 0), 0)), (0.7, (0.06, -0.2, 0.05), ((1, 0.3, 0.5), -35)),
          (4.3, (0.06, -0.2, 0.05), ((1, 0.3, 0.5), -35)), (5.0, (0, 0, 0), ((1, 0, 0), 0))]


def read_glb(path: Path):
    d = path.read_bytes()
    jl = struct.unpack('<I', d[12:16])[0]
    g = json.loads(d[20:20 + jl])
    b = d[20 + jl + 8:]

    def acc(i):
        a = g['accessors'][i]
        v = g['bufferViews'][a['bufferView']]
        n = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4}[a['type']]
        dt = {5126: np.float32, 5123: np.uint16, 5125: np.uint32}[a['componentType']]
        arr = np.frombuffer(b, dt, a['count'] * n, v.get('byteOffset', 0) + a.get('byteOffset', 0))
        return arr.reshape(-1, n) if n > 1 else arr

    def image(tex):
        im = g['images'][g['textures'][tex['index']]['source']]
        v = g['bufferViews'][im['bufferView']]
        return b[v.get('byteOffset', 0):v.get('byteOffset', 0) + v['byteLength']]

    (prim,) = g['meshes'][0]['primitives']
    mat = g['materials'][prim['material']]
    maps = {'base': image(mat['pbrMetallicRoughness']['baseColorTexture']),
            'mr': image(mat['pbrMetallicRoughness']['metallicRoughnessTexture']),
            'normal': image(mat['normalTexture'])}
    a = prim['attributes']
    return acc(a['POSITION']), acc(a['NORMAL']), acc(a['TEXCOORD_0']), acc(prim['indices']), maps


def metric(p):
    return (np.asarray(p, np.float64) - ORIGIN) * FLIP * SCALE


def model(out: Path, fbx: Path):
    with tempfile.TemporaryDirectory() as tmp:
        raw = Path(tmp) / 'raw.glb'
        subprocess.run([str(BLENDER), '-b', '--python', str(ROOT / 'tools/blender_fbx_to_glb.py'), '--', str(fbx),
                        str(raw)], check=True, capture_output=True)
        p, n, uv, idx, maps = read_glb(raw)
    length = p[:, 2].max() - p[:, 2].min()
    if abs(length - SOURCE_LENGTH) > 1e-2:
        raise ValueError(f'{fbx}: length {length:.3f} u != {SOURCE_LENGTH}; frames measured on another source')
    tex = out / 'assets' / NS / 'textures' / 'fim92'
    tex.mkdir(parents=True, exist_ok=True)
    for k, data in maps.items():
        (tex / f'{k}.png').write_bytes(data)
    doc = Doc('ma tools/launchers.py (from Stinger.fbx)')
    for k in maps:
        doc.doc['images'].append({'uri': f'../textures/fim92/{k}.png', 'mimeType': 'image/png',
                                  'extras': {'resourceLocation': f'{NS}:textures/fim92/{k}.png'}})
        doc.doc['textures'].append({'source': len(doc.doc['images']) - 1, 'sampler': 0})
    doc.doc['samplers'] = [{'magFilter': 9729, 'minFilter': 9987}]
    doc.doc['materials'].append({'name': 'fim92', 'doubleSided': True, 'normalTexture': {'index': 2},
                                 'pbrMetallicRoughness': {'baseColorTexture': {'index': 0},
                                                          'metallicRoughnessTexture': {'index': 1}}})
    m = Mesh()
    m.add(metric(p), n * FLIP, uv, idx)
    root = doc.node('fim92', role='root')
    body = doc.node('body', root)
    doc.node('tube', body, mesh=doc.mesh(m, 0, 'fim92'))
    for role, at in FRAMES.items():
        doc.node(role, body, t=metric(at), r=GRIP_ROT if role.startswith('grip') else None, role=role)
    reload_clip(doc, body)
    doc.write(out / 'assets' / NS / 'models' / 'fim92.glb')


def reload_clip(doc: Doc, body: int):
    times = np.array([k[0] for k in RELOAD], np.float32)
    t_in = doc.accessor(times.reshape(-1, 1), 'SCALAR', 5126, None, True)
    move = doc.accessor(np.array([k[1] for k in RELOAD], np.float32), 'VEC3', 5126, None)
    turn = doc.accessor(np.array([quat_axis(*k[2]) for k in RELOAD], np.float32), 'VEC4', 5126, None)
    doc.doc['animations'] = [{'name': 'loadStart',
                              'samplers': [{'input': t_in, 'output': move, 'interpolation': 'LINEAR'},
                                           {'input': t_in, 'output': turn, 'interpolation': 'LINEAR'}],
                              'channels': [{'sampler': 0, 'target': {'node': body, 'path': 'translation'}},
                                           {'sampler': 1, 'target': {'node': body, 'path': 'rotation'}}]}]


def defs():
    rl = f'{NS}:stinger'
    calibre = {'name': 'FIM-92 Stinger', 'kind': 'rocket', 'bulletMm': 70, 'caseLengthMm': 1, 'caseMm': 70,
               'overallMm': 1520, 'projectileLengthMm': 1520, 'caseMaterial': 'none', 'massKg': 10.1,
               'stackSize': 1}
    round_ = {'calibre': rl, 'name': 'missile', 'speed': 28, 'projectileMassKg': 10.1, 'damagePerKJ': 0}
    hand = 1 / MW_UNIT
    gun = {
        'feed': {'internal': {'capacity': 1, 'calibres': [rl], 'perRound': False}},
        'action': 'open',
        'fireModes': ['semi'],
        'rpm': 20,
        'spread': {'stand': 1.0, 'kneel': 0.8, 'prone': 0.6, 'move': 3.0, 'ads': 0.3},
        'recoil': {'pitch': [{'time': 0, 'value': [1.5, 2.0]}], 'yaw': [{'time': 0, 'value': [-0.5, 0.5]}]},
        'ads': {'time': 0.6},
        # Rifle pocket: tube 0.2 m right, 0.18 below eye, front 0.3 ahead => steep climb to the crosshair (user:
        # "angled up"). Clamp bound: shoulder beside the head, front forward.
        'pose': {'hip': {'offset': [0.1, 0.1, -0.1]}},
        'massKg': 5.1,
        'flash': 'launcher',
        'smoke': 3,
        'guided': {'seeker': 'infrared', 'missile': 'wflib:fim_92', 'lockTime': 2.0, 'lockCone': 4,
                   'lockRange': 1200, 'targets': 'air', 'seekerFov': 30, 'launchSpeed': 28},
        'model': f'{NS}:models/fim92.glb',
        'display': {'thirdPerson': third_person(metric(FRAMES['grip_right']), hand), 'ground': {'scale': [10, 10, 10]},
                    'frame': {'scale': [20, 20, 20]}},
        'animations': {'loadStart': [{'clip': 'loadStart', 'start': 0, 'end': RELOAD[-1][0]}]},
        'sounds': {'fire': {'event': 'ma_synth:fire.launcher', 'range': 160},
                   'fireDistant': {'event': 'ma_synth:fire_distant.launcher', 'range': 1500}},
    }
    return {'calibres/stinger': calibre, 'rounds/stinger/missile': round_, 'guns/fim92': gun}


def write(out: Path, fbx: Path):
    if out.exists():
        shutil.rmtree(out)
    model(out, fbx)
    for path, d in defs().items():
        f = out / 'mineassault' / NS / f'{path}.json'
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(d, indent=2) + '\n')
    lang = out / 'assets' / NS / 'lang' / 'en_us.json'
    lang.parent.mkdir(parents=True, exist_ok=True)
    lang.write_text(json.dumps({f'item.{NS}.fim92': 'FIM-92 Stinger'}, indent=1) + '\n')
    (out / 'pack.mcmeta').write_text(json.dumps({'pack': {'pack_format': 34, 'description': '[MA] Launchers'},
                                                 'mineassault': {'id': PACK, 'requires': ['ma_synth']}},
                                                indent=2) + '\n')


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=ROOT / 'content' / 'T1' / PACK)
    ap.add_argument('--source', type=Path, default=WORKSPACE / 'Stinger.fbx')
    args = ap.parse_args()
    write(args.out, args.source)


if __name__ == '__main__':
    main()
