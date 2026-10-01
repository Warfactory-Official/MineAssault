#!/usr/bin/env python3
"""Transfer selected Empty frames from a Blender glTF export into a staged model.

The edited export is used only for node world transforms. Meshes, binary data,
materials, skins, animation channels, and node indices stay in the staged glTF.
Use --write-run with a run/client model to update its matching run/server copy.

usage: merge_blender_anchors.py ORIGINAL EDITED --names NAME,NAME [--write-run]
"""
import argparse
import json
import pathlib
import sys

import numpy as np

ROOT = pathlib.Path(__file__).resolve().parents[1]


def name_index(nodes):
    names = {}
    for i, node in enumerate(nodes):
        name = node.get('name')
        if name:
            if name in names:
                raise ValueError(f'duplicate glTF node name {name}')
            names[name] = i
    return names


def parents(nodes):
    result = {}
    for i, node in enumerate(nodes):
        for child in node.get('children', []):
            if child in result:
                raise ValueError(f'node {child} has two parents')
            result[child] = i
    return result


def bounds(g):
    points = g.mesh_points(g.world(), lambda i: True)
    if not points:
        raise ValueError(f'{g.path}: no rendered mesh for coordinate check')
    lo = np.min([p.min(0) for p in points.values()], axis=0)
    hi = np.max([p.max(0) for p in points.values()], axis=0)
    return lo, hi


def comparable(original, edited):
    a, b = bounds(original), bounds(edited)
    size = max(1.0, float(np.linalg.norm(a[1] - a[0])))
    if max(np.linalg.norm(a[0] - b[0]), np.linalg.norm(a[1] - b[1])) > max(1e-3, size * 0.01):
        raise ValueError('Blender export moved/scaled the model; correct the import/export axes before merging')


def nearest_parent(i, edited, edited_parent, original_names):
    node = edited.g['nodes'][i]
    explicit = (node.get('extras') or {}).get('mineassaultParent')
    if explicit is not None:
        if explicit not in original_names:
            raise ValueError(f'{node["name"]}: mineassaultParent {explicit!r} is not in the staged model')
        return explicit
    j = edited_parent.get(i)
    while j is not None:
        name = edited.names[j]
        if name in original_names:
            return name
        j = edited_parent.get(j)
    return None


def move_parent(nodes, i, old_parent, new_parent, scene):
    if old_parent == new_parent:
        return
    if old_parent is None:
        roots = scene['nodes']
        if i in roots:
            roots.remove(i)
    else:
        nodes[old_parent]['children'].remove(i)
        if not nodes[old_parent]['children']:
            del nodes[old_parent]['children']
    if new_parent is None:
        scene['nodes'].append(i)
    else:
        nodes[new_parent].setdefault('children', []).append(i)


def merge(original, edited, wanted):
    from verify_baked_assets import frames
    comparable(original, edited)
    source = original.g
    nodes = source['nodes']
    names = name_index(nodes)
    edited_names = name_index(edited.g['nodes'])
    edited_parent = parents(edited.g['nodes'])
    edited_world = frames(edited.g['nodes'])
    scene = source['scenes'][source.get('scene', 0)]
    if len(set(wanted)) != len(wanted):
        raise ValueError('duplicate --names entry')
    for name in wanted:
        if name not in edited_names:
            raise ValueError(f'Blender export has no Empty named {name}')
        if 'mesh' in edited.g['nodes'][edited_names[name]]:
            raise ValueError(f'{name}: Blender export node has a mesh')
    # An anchor parent is written before its child, regardless of command order.
    def depth(name):
        i = edited_names[name]
        n = 0
        while i in edited_parent:
            i = edited_parent[i]
            n += 1
        return n
    report = {}
    for name in sorted(wanted, key=depth):
        edited_i = edited_names[name]
        desired = edited_world[edited_i]
        if abs(np.linalg.det(desired[:3, :3])) < 1e-8:
            raise ValueError(f'{name}: degenerate exported frame')
        current_parent = parents(nodes)
        i = names.get(name)
        parent_name = nearest_parent(edited_i, edited, edited_parent, names)
        if parent_name is None and i is not None and i in current_parent:
            parent_i = current_parent[i]
            parent_name = nodes[parent_i].get('name')
        parent_i = names.get(parent_name)
        if i is None:
            i = len(nodes)
            nodes.append({'name': name})
            names[name] = i
            scene['nodes'].append(i)
        if parent_i == i:
            raise ValueError(f'{name}: cannot parent an anchor to itself')
        move_parent(nodes, i, current_parent.get(i), parent_i, scene)
        world = frames(nodes)
        local = np.linalg.inv(world[parent_i]) @ desired if parent_i is not None else desired
        node = nodes[i]
        if 'mesh' in node:
            raise ValueError(f'{name}: existing anchor carries a mesh')
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            node.pop(key, None)
        node['matrix'] = [float(f'{x:.9g}') for x in local.T.reshape(-1)]
        actual = frames(nodes)[i]
        if np.linalg.norm(actual - desired) > 1e-4:
            raise ValueError(f'{name}: frame changed during merge')
        report[name] = {'parent': parent_name, 'point': desired[:3, 3].round(6).tolist()}
    slots = len(nodes) + sum(len(s['joints']) for s in source.get('skins', []))
    if slots > 256:
        raise ValueError(f'GemRender palette requires {slots} slots (max 256)')
    return report


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('original', type=pathlib.Path)
    ap.add_argument('edited', type=pathlib.Path)
    ap.add_argument('--names', required=True, help='comma-separated Empty names to transfer')
    ap.add_argument('--write-run', action='store_true', help='write client model and matching server model')
    args = ap.parse_args()
    sys.path.insert(0, str(ROOT.parent / 'modular-archive-gltf'))
    from gltf_pose import Gltf
    original = Gltf(args.original)
    edited = Gltf(args.edited)
    report = merge(original, edited, [n.strip() for n in args.names.split(',') if n.strip()])
    print(json.dumps(report, indent=2))
    if args.write_run:
        client = ROOT / 'run/client/mineassault/packs'
        if not args.original.resolve().is_relative_to(client.resolve()):
            raise ValueError('--write-run needs ORIGINAL under run/client/mineassault/packs')
        server = ROOT / 'run/server/mineassault/packs' / args.original.resolve().relative_to(client.resolve())
        if not server.is_file():
            raise ValueError(f'matching server model missing: {server}')
        # The two sides start with the same model; a stale server must be staged first.
        if server.read_bytes() != args.original.read_bytes():
            raise ValueError('client/server models differ before the merge')
        raw = json.dumps(original.g, separators=(',', ':')).encode()
        args.original.write_bytes(raw)
        server.write_bytes(raw)
        print(f'wrote {args.original} and {server}')


if __name__ == '__main__':
    main()
