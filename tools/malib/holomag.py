"""Warzone holomag: integrated flip magnifier split out of the fused mesh; raised => PiP channel `magnifier`."""
import math

import numpy as np

from malib import legacy

ID = 'mwwarzone:warzone0.1/mw19.holomag'
CHANNEL = 'magnifier'
ZOOM = 3.0
# Folded tube + arm right of the holo window, behind it (model units); base hinge barrel stays.
PART_X_MIN, PART_Z_MIN, PART_TRIANGLES = 0.0028, 0.004, 426
TUBE_Z_MIN = 0.017
HINGE_DEG = 90.0
# Eyepiece ring: inner vertex radius 2.6e-3 over z [0.0236, 0.0257]; disc edge hidden behind the ring face.
LENS_Z, LENS_RADIUS, LENS_SIDES = 0.0246, 0.0027, 24
# Opaque dark texel of mw19.holomag.png (inactive glass).
GLASS_UV = (0.1875, 0.459398)


def components(positions, triangles):
    key = np.unique(np.round(positions, 6), axis=0, return_inverse=True)[1].ravel()
    parent = list(range(key.max() + 1))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    for a, b, c in key[triangles]:
        parent[find(b)] = find(a)
        parent[find(c)] = find(a)
    return np.array([find(v) for v in key[triangles[:, 0]]])


def adapt(glb, root, d):
    from malib.canonical import GltfReader, role_extras
    read = GltfReader(glb).accessor
    body = glb.slot('attachmentModel')
    primitive = glb.doc['meshes'][glb.nodes[body]['mesh']]['primitives'][0]
    attributes = primitive['attributes']
    positions = read(attributes['POSITION'])
    triangles = read(primitive['indices']).astype(np.int64).reshape(-1, 3)
    owner = components(positions, triangles)
    part = np.zeros(len(triangles), bool)
    for c in np.unique(owner):
        points = positions[triangles[owner == c].ravel()]
        if points[:, 0].min() > PART_X_MIN and points[:, 2].min() > PART_Z_MIN:
            part |= owner == c
    if part.sum() != PART_TRIANGLES or 'translation' in glb.nodes[body] or 'rotation' in glb.nodes[body]:
        raise ValueError(f'{ID}: {part.sum()} magnifier triangles, expected {PART_TRIANGLES} in root space')

    eye = glb.nodes[glb.slot('ma_eye_main')]
    eye_world = legacy.t(eye.get('translation', [0, 0, 0])) @ quaternion(eye.get('rotation', [0, 0, 0, 1]))
    tube = positions[triangles[part].ravel()]
    tube = tube[tube[:, 2] > TUBE_Z_MIN]
    folded = (tube.min(0) + tube.max(0)) / 2
    forward = -eye_world[:3, 2]
    raised = eye_world[:3, 3] + forward * ((folded[2] - eye_world[2, 3]) / forward[2])
    half = (raised[:2] - folded[:2]) / 2
    pivot = np.r_[(folded[:2] + raised[:2]) / 2 + np.array([-half[1], half[0]]), folded[2]]
    hinge = legacy.t(pivot)
    up = hinge @ legacy.rz(HINGE_DEG)
    if np.abs((up @ np.linalg.inv(hinge) @ np.r_[folded, 1])[:2] - raised[:2]).max() > 1e-6:
        raise ValueError(f'{ID}: hinge misses the sight axis')

    moved = np.unique(triangles[part].ravel())
    remap = np.full(len(positions), -1)
    remap[moved] = np.arange(len(moved))
    mesh_attributes = {
        'POSITION': glb.accessor(positions[moved] - pivot, 'VEC3', (positions[moved] - pivot).min(0),
                                 (positions[moved] - pivot).max(0)),
        'NORMAL': glb.accessor(read(attributes['NORMAL'])[moved], 'VEC3'),
        'TEXCOORD_0': glb.accessor(read(attributes['TEXCOORD_0'])[moved], 'VEC2'),
    }
    primitive['indices'] = indices(glb, triangles[~part])
    glb.doc['meshes'].append({'name': CHANNEL, 'primitives': [
        {'attributes': mesh_attributes, 'indices': indices(glb, remap[triangles[part]]),
         'material': primitive['material']}]})

    magnifier = glb.add_node('ma_magnifier', root, hinge, role_extras('magnifier'))
    glb.add_node('ma_magnifier_up', root, up, role_extras('magnifier_up'))
    glb.nodes[glb.add_node('magnifierModel', magnifier)]['mesh'] = len(glb.doc['meshes']) - 1
    to_part = np.linalg.inv(up)
    glb.add_node('ma_eye_magnifier', magnifier, to_part @ eye_world, role_extras('sight_eye', CHANNEL))
    lens_world = eye_world @ legacy.t([0, 0, -(LENS_Z - eye_world[2, 3]) / forward[2]])
    lens = glb.add_node('ma_lens_magnifier', magnifier, to_part @ lens_world, role_extras('sight_lens', CHANNEL))
    glb.nodes[lens]['mesh'] = disc(glb, primitive['material'])

    d['sight']['channels'].append({'id': CHANNEL, 'zoom': [ZOOM], 'pip': True})
    d['magnifier'] = {'channel': CHANNEL}


def quaternion(q):
    from malib.gltf import quaternion_matrix
    m = np.eye(4)
    m[:3, :3] = quaternion_matrix(q)
    return m


def indices(glb, triangles):
    values = np.ascontiguousarray(triangles.ravel(), dtype='<u4')
    while len(glb.binary) % 4:
        glb.binary.append(0)
    offset = len(glb.binary)
    glb.binary.extend(values.tobytes())
    glb.doc['bufferViews'].append({'buffer': 0, 'byteOffset': offset, 'byteLength': values.nbytes})
    glb.doc['accessors'].append({'bufferView': len(glb.doc['bufferViews']) - 1, 'componentType': 5125,
                                 'count': int(values.size), 'type': 'SCALAR'})
    return len(glb.doc['accessors']) - 1


def disc(glb, material):
    angles = np.arange(LENS_SIDES) * 2 * math.pi / LENS_SIDES
    rim = np.c_[np.cos(angles), np.sin(angles), np.zeros(LENS_SIDES)] * LENS_RADIUS
    positions = np.r_[[[0, 0, 0]], rim]
    fan = np.array([[0, 1 + i, 1 + (i + 1) % LENS_SIDES] for i in range(LENS_SIDES)])
    attributes = {'POSITION': glb.accessor(positions, 'VEC3', positions.min(0), positions.max(0)),
                  'NORMAL': glb.accessor(np.tile([0, 0, 1.0], (len(positions), 1)), 'VEC3'),
                  'TEXCOORD_0': glb.accessor(np.tile(GLASS_UV, (len(positions), 1)), 'VEC2')}
    glb.doc['meshes'].append({'name': 'ma_lens_' + CHANNEL, 'primitives': [
        {'attributes': attributes, 'indices': indices(glb, fan), 'material': material}]})
    return len(glb.doc['meshes']) - 1
