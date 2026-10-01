#!/usr/bin/env python3
"""Merge Blender Empty frames into staged gun models without re-exporting clips.

Patch JSONs live in anchor-work/overlays and are replayed on every restage.
Only node transforms and hierarchy change; glTF/GLB meshes, skins, buffers,
materials, animation names/channels and existing node indices stay intact.
"""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

import numpy as np

from glb_format import read_doc, replace_doc
from merge_blender_anchors import name_index, parents, move_parent
from verify_baked_assets import axis, frames


ROOT = Path(__file__).resolve().parents[1]
CLIENT = ROOT / 'run/client/mineassault/packs'
SERVER = ROOT / 'run/server/mineassault/packs'
OVERLAYS = ROOT / 'anchor-work/overlays'


def gun_model(gun_id):
    ns, path = gun_id.split(':', 1)
    for pack in CLIENT.iterdir():
        definition = pack / 'mineassault' / ns / 'guns' / (path + '.json')
        if definition.is_file():
            model = json.loads(definition.read_text())['model']
            mns, mpath = model.split(':', 1)
            return pack / 'assets' / mns / mpath
    raise ValueError(f'gun not found in client run: {gun_id}')


def base_sha(path, doc, raw):
    extra = doc.get('extras', {})
    return extra.get('mineassaultAnchorBaseSha256') or extra.get('mineassaultGlbSourceSha256') or \
        hashlib.sha256(raw).hexdigest()


def merge(path, patch):
    raw = path.read_bytes()
    doc = read_doc(path)
    if base_sha(path, doc, raw) != patch['baseSourceSha256']:
        raise ValueError(f'{path}: workbench model changed; prepare a new workbench')
    nodes = doc['nodes']
    doc.setdefault('extras', {})['mineassaultAnchorBaseSha256'] = patch['baseSourceSha256']
    names = name_index(nodes)
    scene = doc['scenes'][doc.get('scene', 0)]
    wanted = patch['anchors']
    report = {}
    for name in wanted:
        entry = wanted[name]
        desired = np.array(entry['matrix'], float).reshape(4, 4).T
        if not np.isfinite(desired).all() or abs(np.linalg.det(desired[:3, :3])) < 1e-8:
            raise ValueError(f'{name}: bad Blender world frame')
        parent_name = entry.get('parent')
        parent_i = names.get(parent_name)
        if parent_name is not None and parent_i is None:
            raise ValueError(f'{name}: parent {parent_name} absent from staged model')
        existing = names.get(name)
        old_parent = parents(nodes)
        if existing is None:
            existing = len(nodes)
            nodes.append({'name': name})
            names[name] = existing
            scene['nodes'].append(existing)
        elif 'mesh' in nodes[existing]:
            raise ValueError(f'{name}: existing anchor carries a mesh')
        if parent_i == existing:
            raise ValueError(f'{name}: anchor cannot parent to itself')
        if any(ch['target'].get('node') == existing for a in doc.get('animations', [])
               for ch in a.get('channels', [])):
            raise ValueError(f'{name}: animated anchor needs a parent edit, not a static frame rewrite')
        move_parent(nodes, existing, old_parent.get(existing), parent_i, scene)
        current = frames(nodes)
        local = np.linalg.inv(current[parent_i]) @ desired if parent_i is not None else desired
        node = nodes[existing]
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            node.pop(key, None)
        node['matrix'] = [float(f'{v:.9g}') for v in local.T.reshape(-1)]
        actual = frames(nodes)[existing]
        if np.linalg.norm(actual - desired) > 1e-4:
            raise ValueError(f'{name}: frame moved during merge')
        report[name] = {'parent': parent_name, 'point': desired[:3, 3].round(6).tolist()}
    slots = len(nodes) + sum(len(s['joints']) for s in doc.get('skins', []))
    if slots > 256:
        raise ValueError(f'{path}: GemRender palette {slots} exceeds 256')
    world = frames(nodes)
    for anchor, first, second in (('socket_muzzle', 'socket_breech', 'socket_muzzle'),
                                  ('sight_rear', 'sight_rear', 'sight_front')):
        if all(n in names for n in (anchor, first, second)) and not axis(world, names, anchor, first, second):
            raise ValueError(f'{path}: {anchor} axis disagrees with authored points')
    output = replace_doc(path, doc) if path.suffix == '.glb' else \
        json.dumps(doc, separators=(',', ':')).encode()
    return raw, output, report


def apply(patch_file, write):
    patch = json.loads(patch_file.read_text())
    if patch.get('version') != 1 or not patch.get('anchors'):
        raise ValueError(f'{patch_file}: unsupported or empty anchor patch')
    client = gun_model(patch['gunId'])
    server = SERVER / client.relative_to(CLIENT)
    if not server.is_file() or server.read_bytes() != client.read_bytes():
        raise ValueError(f'{client}: client/server model bytes differ before merge')
    prior, output, report = merge(client, patch)
    print(json.dumps({'gun': patch['gunId'], 'anchors': report}, indent=2))
    if not write:
        return
    backup = ROOT / 'anchor-work/backups' / client.relative_to(CLIENT)
    backup = backup.with_name(backup.name + '.' + hashlib.sha256(prior).hexdigest()[:16] + '.bak')
    backup.parent.mkdir(parents=True, exist_ok=True)
    if not backup.exists():
        backup.write_bytes(prior)
    client.write_bytes(output)
    server.write_bytes(output)
    report_file = ROOT / 'reports/GLB_conversion.json'
    if client.suffix == '.glb' and report_file.is_file():
        state = json.loads(report_file.read_text())
        key = client.relative_to(CLIENT).as_posix()
        state['models'][key]['sha256'] = hashlib.sha256(output).hexdigest()
        state['models'][key]['bytes'] = len(output)
        report_file.write_text(json.dumps(state, indent=2) + '\n')
    if (ROOT / 'reports/Gun_icon_bake.json').is_file():
        subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'), '--reindex'], check=True)
    print(f'wrote both run models; previous bytes saved at {backup}')


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('patch', nargs='?', type=Path)
    ap.add_argument('--all', action='store_true', help='replay every saved Blender patch')
    ap.add_argument('--write-run', action='store_true')
    args = ap.parse_args()
    if args.all == (args.patch is not None):
        raise ValueError('choose one patch file or --all')
    patches = sorted(OVERLAYS.rglob('*.json')) if args.all else [args.patch]
    for patch in patches:
        apply(patch, args.write_run)
    print(f'{len(patches)} anchor patches {"applied" if args.write_run else "previewed"}')


if __name__ == '__main__':
    main()
