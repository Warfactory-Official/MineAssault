#!/usr/bin/env python3
"""Bake audited iron-sight frames into converted glTFs.

Only geometry verified by anchor_audit.py is written. A changed source model,
ambiguous shared model, missing capture, or palette overflow is a hard failure
for that gun. This is an intermediate asset bake: it does not enable the full
full gun anchor frame set, which also needs bore, cheek, grip and sight models.

usage: bake_anchors.py <converted-packs> <audit.json> --out <report.json> [--write] [--gate]
"""
import argparse
import collections
import hashlib
import json
import pathlib

import numpy as np

from verify_baked_assets import axis, frames


MAX_PALETTE = 256
ANCHORS = ('sight_rear', 'sight_front')


def guns(root):
    result = {}
    for meta in root.glob('*/*/pack.mcmeta'):
        pack = meta.parent
        for path in (pack / 'mineassault').glob('*/guns/**/*.json'):
            ns = path.relative_to(pack / 'mineassault').parts[0]
            rid = f'{ns}:{path.relative_to(pack / "mineassault" / ns / "guns").with_suffix("").as_posix()}'
            data = json.loads(path.read_text())
            model = data.get('model')
            if model:
                mns, rel = model.split(':', 1)
                result[rid] = pack / 'assets' / mns / rel
    return result


def pose_frame(row):
    rear = np.asarray(row['rear']['point'], float)
    front = np.asarray(row['front']['point'], float)
    forward = front - rear
    forward /= np.linalg.norm(forward)
    z = -forward
    y = np.array([0.0, 1.0, 0.0])
    y -= y.dot(z) * z
    y /= np.linalg.norm(y)
    x = np.cross(y, z)
    frame = np.eye(4)
    frame[:3, :3] = np.stack((x, y, z), axis=1)
    return frame


def local_node(name, feature, frame):
    parent = np.asarray(feature['parentPose'], float)
    world = frame.copy()
    world[:3, 3] = np.asarray(feature['point'], float)
    local = np.linalg.inv(parent) @ world
    # Keep the full affine frame. glTF matrix storage is column major. This
    # preserves the orientation under a scaled parent without decomposing shear.
    node = {'name': name, 'matrix': [float(f'{v:.9g}') for v in local.T.reshape(-1)]}
    got = parent @ np.asarray(node['matrix']).reshape(4, 4).T
    if np.linalg.norm(got[:3, 3] - world[:3, 3]) > 1e-5 or \
            np.linalg.norm(got[:3, :3] - world[:3, :3]) > 1e-4:
        raise ValueError(f'{name}: baked frame differs from audited pose')
    return node


def verify_model(model, row):
    frame = pose_frame(row)
    slots = len(model['nodes']) + sum(len(s['joints']) for s in model.get('skins', []))
    if slots > MAX_PALETTE:
        raise ValueError(f'verification: palette uses {slots} slots')
    for name, feature in zip(ANCHORS, (row['rear'], row['front'])):
        found = [i for i, n in enumerate(model['nodes']) if n.get('name') == name]
        if len(found) != 1:
            raise ValueError(f'verification: {name} occurs {len(found)} times')
        i = found[0]
        node = model['nodes'][i]
        if 'mesh' in node or i not in model['nodes'][feature['node']].get('children', []):
            raise ValueError(f'verification: {name} is not a meshless child of the audited feature')
        parent = np.asarray(feature['parentPose'], float)
        world = parent @ np.asarray(node['matrix'], float).reshape(4, 4).T
        if np.linalg.norm(world[:3, 3] - feature['point']) > 1e-4 or \
                np.linalg.norm(world[:3, :3] - frame[:3, :3]) > 1e-3:
            raise ValueError(f'verification: {name} frame misses the rendered feature')
    rest = frames(model['nodes'])
    index = {n.get('name'): i for i, n in enumerate(model['nodes'])}
    if any(abs(np.linalg.det(rest[index[name]][:3, :3])) < 1e-8 for name in ANCHORS) or \
            not axis(rest, index, 'sight_rear', 'sight_rear', 'sight_front'):
        raise ValueError('verification: iron frame is degenerate or disagrees with the line in the rest pose')


def bake_model(path, row, write):
    raw = path.read_bytes()
    model = json.loads(raw)
    if any('skin' in model['nodes'][row[a]['node']] for a in ('rear', 'front')):
        raise ValueError('rendered sight feature is skinned; rigid parent frame cannot follow its vertices')
    sha = hashlib.sha256(raw).hexdigest()
    prior = model.get('extras', {}).get('mineassaultIronAuditSha256')
    if prior == row['modelSha256'] and all(any(n.get('name') == a for n in model['nodes']) for a in ANCHORS):
        verify_model(model, row)
        return 'already baked'
    if sha != row['modelSha256']:
        raise ValueError('model changed since geometry audit')
    if any(n.get('name') in ANCHORS for n in model['nodes']):
        raise ValueError('iron anchor already exists; cannot overwrite authored geometry')
    slots = len(model['nodes']) + sum(len(s['joints']) for s in model.get('skins', []))
    if slots + len(ANCHORS) > MAX_PALETTE:
        raise ValueError(f'palette needs {slots + len(ANCHORS)} slots (max {MAX_PALETTE})')
    frame = pose_frame(row)
    for name, feature in zip(ANCHORS, (row['rear'], row['front'])):
        parent_index = feature['node']
        if model['nodes'][parent_index].get('name') != feature['owner']:
            raise ValueError(f'{name}: owner node changed since capture')
        node = local_node(name, feature, frame)
        model['nodes'].append(node)
        model['nodes'][parent_index].setdefault('children', []).append(len(model['nodes']) - 1)
    model.setdefault('extras', {})['mineassaultIronAuditSha256'] = sha
    verify_model(model, row)
    if write:
        path.write_text(json.dumps(model, separators=(',', ':')))
        verify_model(json.loads(path.read_text()), row)
    return 'baked' if write else 'ready'


def run(root, audit, write):
    models = guns(root)
    rows = {r['gun']: r for r in audit['guns']}
    result = {}
    shared = collections.defaultdict(list)
    for rid, path in models.items():
        shared[path].append(rid)
    for rid, path in models.items():
        row = rows.get(rid)
        if row is None:
            result[rid] = 'no iron capture'
        elif 'error' in row:
            result[rid] = f'audit error: {row["error"]}'
        elif row.get('reasons'):
            result[rid] = '; '.join(row['reasons'])
        elif not row.get('front') or not row.get('rear'):
            result[rid] = 'missing verified front/rear pair'
        elif not path.is_file():
            result[rid] = 'model missing'
        else:
            aliases = shared[path]
            # The same geometry can be referenced by several gun definitions;
            # require identical audited points for every reference.
            candidates = [rows.get(x) for x in aliases]
            if any(x is None or x.get('reasons') or 'error' in x or not x.get('front') or not x.get('rear')
                   for x in candidates):
                result[rid] = 'shared model has an unverified gun'
            elif any(np.linalg.norm(np.asarray(x[a]['point']) - row[a]['point']) > 1e-3
                     for x in candidates for a in ('front', 'rear')):
                result[rid] = 'shared model has conflicting sight points'
            else:
                try:
                    result[rid] = bake_model(path, row, write)
                except (ValueError, KeyError, IndexError, np.linalg.LinAlgError) as exc:
                    result[rid] = str(exc)
    return result


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('packs', type=pathlib.Path)
    ap.add_argument('audit', type=pathlib.Path)
    ap.add_argument('--out', required=True, type=pathlib.Path)
    ap.add_argument('--write', action='store_true')
    ap.add_argument('--gate', action='store_true')
    args = ap.parse_args()
    result = run(args.packs, json.loads(args.audit.read_text()), args.write)
    counts = collections.Counter(result.values())
    args.out.write_text(json.dumps({'summary': dict(counts), 'guns': result}, indent=2))
    print(f'{len(result)} guns:', counts)
    if args.gate and any(v not in ('baked', 'already baked') for v in result.values()):
        raise SystemExit(1)


if __name__ == '__main__':
    main()
