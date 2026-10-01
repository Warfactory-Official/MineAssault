#!/usr/bin/env python3
"""Apply verified RPG-7 sight and bore frames to the dev run packs.

The converter output is the immutable input; this script changes only
run/{client,server}/mineassault/packs. Legacy sight_aim follows the audited
sight_rear/sight_front line; the tube bore remains separate from that line.

usage: rpg_anchor_overlay.py [--verify-only] [--source ../modular-archive-gltf/mineassault]
"""
import argparse
import hashlib
import json
import pathlib
import sys

import numpy as np


ROOT = pathlib.Path(__file__).resolve().parents[1]
RPGS = {
    'tz_tacz:gun/rpg7': None,  # TACZ rear tube rim spans several mesh nodes.
    'mwlevka:levkapack_0.3.0_beta_3/lev.rpg7': 'gunModel',
    'mwarchive:s.t.a.l.k.e.r-pack__s.t.a.l.k.e.r._guns/rpg.7u': 'gunModel',
}
UP = np.array([0.0, 1.0, 0.0])


def model_paths(source):
    out = {}
    for meta in source.glob('*/*/pack.mcmeta'):
        pack = meta.parent
        pack_id = json.loads(meta.read_text())['mineassault']['id']
        for gun in (pack / 'mineassault').glob('*/guns/**/*.json'):
            ns = gun.relative_to(pack / 'mineassault').parts[0]
            rid = f'{ns}:{gun.relative_to(pack / "mineassault" / ns / "guns").with_suffix("").as_posix()}'
            if rid not in RPGS:
                continue
            data = json.loads(gun.read_text())
            mns, rel = data['model'].split(':', 1)
            out[rid] = (pack_id, pathlib.Path('assets') / mns / rel, pack / 'assets' / mns / rel, data)
    if set(out) != set(RPGS):
        raise ValueError(f'RPG definitions missing: {sorted(set(RPGS) - set(out))}')
    return out


def frame(point, forward):
    z = -np.asarray(forward, float)
    z /= np.linalg.norm(z)
    y = UP - UP.dot(z) * z
    y /= np.linalg.norm(y)
    x = np.cross(y, z)
    m = np.eye(4)
    m[:3, :3] = np.stack((x, y, z), axis=1)
    m[:3, 3] = point
    return m


def local_matrix(world, parent, desired):
    return (np.linalg.inv(world[parent]) @ desired) if parent is not None else desired


def write_frame(g, i, world, desired):
    parent = {child: p for p, n in enumerate(g.g['nodes']) for child in n.get('children', [])}
    local = local_matrix(world, parent.get(i), desired)
    node = g.g['nodes'][i]
    for key in ('translation', 'rotation', 'scale', 'matrix'):
        node.pop(key, None)
    node['matrix'] = [float(f'{v:.9g}') for v in local.T.reshape(-1)]


def rear_tube_point(g, world, muzzle, tube_node, forward):
    names = g.names
    points = g.mesh_points(world, lambda i: tube_node is None or names[i] == tube_node)
    if not points:
        raise ValueError(f'no rear tube mesh {tube_node}')
    vertices = np.concatenate(list(points.values()))
    axis = vertices @ forward
    length = float(axis.max() - axis.min())
    if length < 0.1:
        raise ValueError('tube has no measurable length')
    rim = vertices[axis <= axis.min() + 0.01 * length]
    side = np.cross(forward, UP)
    rear = axis.min() * forward + (rim @ UP).mean() * UP + (rim @ side).mean() * side
    bore = muzzle - rear
    if bore.dot(forward) / np.linalg.norm(bore) < 0.99:
        raise ValueError('rear tube rim and muzzle do not agree on bore direction')
    return rear


def patched(source_path, tube_node, audit, gun_data):
    # gltf_pose reads the same node transforms and mesh buffers as the converter.
    from gltf_pose import Gltf
    raw = source_path.read_bytes()
    g = Gltf(source_path)
    names = g.names
    for name in ('sight_aim', 'sight_rear', 'sight_front', 'socket_muzzle'):
        if names.count(name) != 1:
            raise ValueError(f'{source_path}: expected one {name}, found {names.count(name)}')
    if 'mineassaultIronAuditSha256' not in g.g.get('extras', {}):
        raise ValueError(f'{source_path}: sight pair has no geometry audit marker')
    world = g.world()
    rear = world[names.index('sight_rear')]
    front = world[names.index('sight_front')]
    sight = front[:3, 3] - rear[:3, 3]
    sight /= np.linalg.norm(sight)
    forward = np.array([0.0, 0.0, -1.0] if 'tz_tacz' in source_path.parts else [1.0, 0.0, 0.0])
    if sight.dot(forward) < 0.98:
        raise ValueError(f'{source_path}: audited sight is off the source forward axis')
    for name in ('rear', 'front'):
        expected = np.asarray(audit[name]['point'], float)
        actual = world[names.index('sight_' + name)][:3, 3]
        if np.linalg.norm(actual - expected) > 1e-3:
            raise ValueError(f'{source_path}: sight_{name} moved since its geometry audit')
    muzzle = world[names.index('socket_muzzle')][:3, 3]
    breech = rear_tube_point(g, world, muzzle, tube_node, forward)
    bore = muzzle - breech
    bore /= np.linalg.norm(bore)
    if sight.dot(bore) < 0.98:
        raise ValueError(f'{source_path}: sight and bore directions disagree')
    rewritten = {names.index('sight_aim'), names.index('socket_muzzle')}
    if any(channel['target'].get('node') in rewritten for animation in g.g.get('animations', [])
           for channel in animation['channels']):
        raise ValueError(f'{source_path}: animated aim or muzzle node needs authored local TRS')
    write_frame(g, names.index('sight_aim'), world, rear)
    write_frame(g, names.index('socket_muzzle'), world, frame(muzzle, bore))
    if 'socket_breech' in names:
        raise ValueError(f'{source_path}: authored socket_breech already exists')
    i = len(g.g['nodes'])
    g.g['nodes'].append({'name': 'socket_breech', 'matrix': [float(f'{v:.9g}')
                                                        for v in frame(breech, bore).T.reshape(-1)]})
    g.g['scenes'][g.g.get('scene', 0)]['nodes'].append(i)
    g.g.setdefault('extras', {})['mineassaultRpgAnchorOverlay'] = {
        'version': 3, 'sourceSha256': hashlib.sha256(raw).hexdigest()}
    if len(g.g['nodes']) + sum(len(s['joints']) for s in g.g.get('skins', [])) > 256:
        raise ValueError(f'{source_path}: RPG overlay exceeds GemRender palette')
    from verify_baked_assets import axis, frames
    rest = frames(g.g['nodes'])
    index = {n.get('name'): i for i, n in enumerate(g.g['nodes'])}
    if np.linalg.norm(rest[index['sight_aim']] - rest[index['sight_rear']]) > 1e-4:
        raise ValueError(f'{source_path}: legacy aim differs from baked rear sight')
    if not axis(rest, index, 'socket_muzzle', 'socket_breech', 'socket_muzzle'):
        raise ValueError(f'{source_path}: muzzle axis differs from tube bore')
    import sight_geo as geo
    vm = geo.viewmodel(gun_data['viewmodel'])
    old = geo.align(vm, world[names.index('sight_aim')])
    aligned = geo.align(vm, rest[index['sight_aim']])
    def front_error(transform):
        p = transform @ np.r_[front[:3, 3], 1.0]
        return float(np.linalg.norm(p[:2] / -p[2]) * geo.focal(70, 1080))
    old_error, new_error = front_error(old), front_error(aligned)
    if new_error > 0.5 or new_error >= old_error:
        raise ValueError(f'{source_path}: RPG aim does not improve front sight projection '
                         f'({old_error:.2f} -> {new_error:.2f} px)')
    return (json.dumps(g.g, separators=(',', ':')).encode(),
            {'breech': breech.round(6).tolist(), 'muzzle': muzzle.round(6).tolist(),
             'sightRear': rear[:3, 3].round(6).tolist(), 'sightFront': front[:3, 3].round(6).tolist(),
             'oldFrontPx': round(old_error, 2), 'newFrontPx': round(new_error, 2)})


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source', type=pathlib.Path, default=ROOT.parent / 'modular-archive-gltf' / 'mineassault')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    sys.path.insert(0, str(args.source.parent))
    audit = {r['gun']: r for r in json.loads((ROOT / 'tools/anchor_iron_audit.json').read_text())['guns']}
    paths = model_paths(args.source)
    changes = {}
    for rid, (pack_id, rel, source_path, gun_data) in paths.items():
        changes[rid] = (pack_id, rel, source_path.read_bytes(),
                        *patched(source_path, RPGS[rid], audit[rid], gun_data))
    for side in ('client', 'server'):
        for rid, (pack_id, rel, source_raw, expected, info) in changes.items():
            target = ROOT / 'run' / side / 'mineassault/packs' / pack_id / rel
            actual = target.read_bytes()
            if args.verify_only:
                if actual != expected:
                    raise ValueError(f'{side}: {rid} overlay differs from verified source geometry')
            else:
                if actual not in (source_raw, expected):
                    raise ValueError(f'{side}: {rid} has unrelated local edits; refusing to overwrite')
                if actual != expected:
                    target.write_bytes(expected)
            print(f'{side}: {rid}: front sight at 70 deg {info["oldFrontPx"]} -> '
                  f'{info["newFrontPx"]} px; bore {info["breech"]} -> {info["muzzle"]}')


if __name__ == '__main__':
    main()
