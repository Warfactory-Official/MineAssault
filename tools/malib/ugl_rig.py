"""Underbarrel launcher models <- an underbarrel motion family's `under:` contacts, in place (spec `targets`).

Breech B = rear centre of the `barrel` group mesh (bore axis = its x / y bounds centre). `load_socket` + `held_round`
at B; `grip_left`, `pump_grab` (on the barrel): x / y = family offset from `under:load_socket` placed from B (hand
around the tube), z = family spacing from `under:grip_right` / `under:grip_left` (FN2000 GL breech sits 0.15 m ahead
of its trigger hand, M203 0.07 m). `grip_right` keeps its position. Grip rotations = the family's (grip roll 0:
binding turns no hand; mount socket unrotated). Roles `pump` / `trigger` on the `barrel` / `trigger` groups.
Target `sight` {leaf, carry, split?}: `sight_fold` hinge at the leaf's lowest front edge holds leaf + `carry`;
`sight_stowed` = the family `switchOut` end offset of `under:sight`. `split` n: leaf mesh primitives >= n -> `base`
node (one-time; grafted leaf + base mesh). Model clips dropped (family motions replace them).
"""
from __future__ import annotations

from pathlib import Path

import numpy as np

from malib.glbedit import Glb
from malib.gltf import Gltf
from malib.motion import motion_paths
from malib.rig import ROOT

ADDED = 'ugl_'


def contacts(spec: dict) -> dict:
    """`under:` contact frames of the family's idle motion (pivot frame, metres, canonical axes)."""
    glb, _ = motion_paths(spec, 'idle')
    g = Gltf(glb)
    world = g.world()
    out = {}
    for slot, node in enumerate(g.nodes):
        role = (node.get('extras') or {}).get('mineassaultMotionContact', '')
        if role.startswith('under:'):
            frame = world[slot].copy()
            frame[:3, :3] /= np.linalg.norm(frame[:3, :3], axis=0)
            out[role.removeprefix('under:')] = frame
    return out


def stowed(spec: dict) -> np.ndarray:
    """`under:sight` offset at the end of the family's switchOut (canonical axes)."""
    glb, _ = motion_paths(spec, 'switchOut')
    g = Gltf(glb)
    name = g.doc['animations'][0]['name']
    world = g.world(name, g.key_times(name, 0, float('inf'))[-1])
    channel = next(i for i in range(len(g.nodes)) if g.extras(i).get('mineassaultMotionChannel') == 'under:sight')
    weapon = next(i for i in range(len(g.nodes)) if g.extras(i).get('mineassaultMotionChannel') == 'weapon')
    offset = np.linalg.inv(world[weapon]) @ world[channel]
    offset[:3, :3] /= np.linalg.norm(offset[:3, :3], axis=0)
    return offset


def unwrap(glb: Glb):
    """Drops `ugl_` nodes; their other children move to the dropped node's parent, world kept."""
    parents = glb.parents()
    added = {i for i, n in enumerate(glb.nodes) if n.get('name', '').startswith(ADDED)}
    for slot in added:
        world = Gltf(glb.path, glb.doc, glb.binary).world()
        for child in [c for c in glb.nodes[slot].get('children', []) if c not in added]:
            parent = parents[slot]
            glb.set_local(child, np.linalg.inv(world[parent]) @ world[child])
            glb.nodes[parent].setdefault('children', []).append(child)
            glb.nodes[slot]['children'].remove(child)
    glb.remove(added)


def fold(glb: Glb, sight: dict, offset: np.ndarray):
    leaf = glb.slot(sight['leaf'])
    mesh = glb.doc['meshes'][glb.nodes[leaf]['mesh']]
    split = sight.get('split')
    if split is not None and len(mesh['primitives']) > split:
        glb.doc['meshes'].append({'name': sight['base'], 'primitives': mesh['primitives'][split:]})
        mesh['primitives'] = mesh['primitives'][:split]
        base = glb.add_node(sight['base'], glb.parents()[leaf])
        glb.nodes[base]['mesh'] = len(glb.doc['meshes']) - 1
        glb.set_local(base, Gltf(glb.path, glb.doc, glb.binary).world()[leaf])
    g = Gltf(glb.path, glb.doc, glb.binary)
    world = g.world()
    points = g.mesh_points(glb.nodes[leaf]['mesh'])
    points = (np.c_[points, np.ones(len(points))] @ world[leaf].T)[:, :3]
    low = points[points[:, 1] < points[:, 1].min() + 0.004]
    hinge = np.eye(4)
    hinge[:3, 3] = [(points[:, 0].min() + points[:, 0].max()) / 2, points[:, 1].min(), low[:, 2].min()]
    parent = glb.parents()[leaf]
    if np.abs(world[parent] - np.eye(4)).max() > 1e-9:
        raise ValueError(f'{glb.path}: leaf parent not at the model origin')
    slot = glb.add_node(ADDED + 'sight_fold', parent, hinge, {'mineassaultRole': 'sight_fold'})
    for name in [sight['leaf'], *sight['carry']]:
        child = glb.slot(name)
        glb.nodes[glb.parents()[child]]['children'].remove(child)
        glb.nodes[slot].setdefault('children', []).append(child)
        glb.set_local(child, np.linalg.inv(hinge) @ world[child])
    glb.add_node(ADDED + 'sight_stowed', parent, hinge @ np.block([[offset[:3, :3], np.zeros((3, 1))], [0, 0, 0, 1]]),
                 {'mineassaultRole': 'sight_stowed'})


def rig(spec: dict) -> list[Path]:
    c = contacts(spec)
    offset = stowed(spec)
    paths = []
    for rel, target in spec['targets'].items():
        path = ROOT / rel
        glb = Glb(path)
        unwrap(glb)
        glb.doc.pop('animations', None)
        fold(glb, target['sight'], offset)
        g = Gltf(path, glb.doc, glb.binary)
        world = g.world()
        barrel = glb.slot(target['barrel'])
        points = g.mesh_points(glb.nodes[barrel]['mesh'])
        points = (np.c_[points, np.ones(len(points))] @ world[barrel].T)[:, :3]
        lo, hi = points.min(0), points.max(0)
        breech = np.array([(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, hi[2]])
        socket = c['load_socket'][:3, 3]
        root = glb.parents()[barrel]
        right = next(i for i, n in enumerate(glb.nodes)
                     if (n.get('extras') or {}).get('mineassaultRole') == 'grip_right')
        for name, role in (('load_socket', 'load_socket'), ('held_round', 'held_round')):
            frame = np.eye(4)
            frame[:3, 3] = breech
            glb.add_node(ADDED + name, root, frame, {'mineassaultRole': role})
        left = c['grip_left'].copy()
        left[:3, 3] = breech + left[:3, 3] - socket
        left[2, 3] = world[right][2, 3] + c['grip_left'][2, 3] - c['grip_right'][2, 3]
        glb.add_node(ADDED + 'grip_left', root, left, {'mineassaultRole': 'grip_left'})
        grab = np.eye(4)
        grab[:3, 3] = breech + c['pump_grab'][:3, 3] - socket
        grab[2, 3] = left[2, 3] + c['pump_grab'][2, 3] - c['grip_left'][2, 3]
        grab[:3, 3] -= world[barrel][:3, 3]
        glb.add_node(ADDED + 'pump_grab', barrel, grab, {'mineassaultRole': 'pump_grab'})
        frame = c['grip_right'].copy()
        frame[:3, 3] = world[right][:3, 3]
        glb.set_local(right, np.linalg.inv(world[glb.parents()[right]]) @ frame)
        glb.nodes[barrel].setdefault('extras', {})['mineassaultRole'] = 'pump'
        glb.nodes[glb.slot(target['trigger'])].setdefault('extras', {})['mineassaultRole'] = 'trigger'
        path.write_bytes(glb.encode())
        paths.append(path)
    return paths
