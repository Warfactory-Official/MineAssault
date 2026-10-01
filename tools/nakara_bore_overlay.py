#!/usr/bin/env python3
"""Stage Nakara bore frames and one geometry-backed optic in dev runs.

An existing port or named chamber/barrel mesh locates the breech station along
the source aim axis. The bore stays through the authored muzzle point. The
CyberShot's zero-scale laser branch is repaired without moving that point.
This does not enable the anchors pack switch.
"""
import argparse
import hashlib
import json
import pathlib
import sys

import numpy as np

from verify_baked_assets import axis, frames


ROOT = pathlib.Path(__file__).resolve().parents[1]
PACKS = ('mwnakara.na0.9hotfix', 'mwnakara.nakara_1.7')
OPTIC = pathlib.Path('assets/mwnakara/models/nakara_1.7/attachments/nakara.20mmscope.gltf')
# Models without an eject socket: the named moving part or barrel gives a
# measurable chamber station. "max" is the front face of a bolt/cylinder;
# "min" is the rear face of a separate barrel mesh.
GEOMETRY_BREECH = {
    'cybershot': ('cube.005', 'min'),
    'rhino': ('cylinder', 'max'),
    'csg45': ('slideModel', 'max'),
    'nakara.minigun': ('revolverBarrelModel', 'min'),
    'nakara.g22': ('boltModel', 'max'),
    'nakara.csg45': ('revolverBarrelModel', 'min'),
    'nakara.spistol': ('boltModel', 'max'),
    'nakara.sven': ('boltModel', 'max'),
    'nakara.rhino': ('revolverBarrelModel', 'min'),
}


def model_paths(source):
    result = {}
    for pack in source.glob('*/*'):
        meta = pack / 'pack.mcmeta'
        if not meta.is_file():
            continue
        pack_id = json.loads(meta.read_text())['mineassault']['id']
        if pack_id not in PACKS:
            continue
        for definition in (pack / 'mineassault').glob('*/guns/**/*.json'):
            data = json.loads(definition.read_text())
            ns, rel = data['model'].split(':', 1)
            model_rel = pathlib.Path('assets') / ns / rel
            result[(pack_id, model_rel)] = pack / model_rel
    if len(result) != 171:
        raise ValueError(f'expected 171 distinct Nakara gun models, found {len(result)}')
    return result


def optic_path(source):
    for pack in source.glob('*/*'):
        meta = pack / 'pack.mcmeta'
        if meta.is_file() and json.loads(meta.read_text())['mineassault']['id'] == 'mwnakara.nakara_1.7':
            return pack / OPTIC
    raise ValueError('Nakara 1.7 optic pack missing')


def frame(point, forward):
    z = -np.asarray(forward, float)
    y = np.array([0.0, 1.0, 0.0])
    if abs(float(y @ z)) > 0.99:
        y = np.array([0.0, 0.0, 1.0])
    y -= (y @ z) * z
    y /= np.linalg.norm(y)
    x = np.cross(y, z)
    m = np.eye(4)
    m[:3, :3] = np.stack((x, y, z), axis=1)
    m[:3, 3] = point
    return m


def matrix_node(name, local):
    return {'name': name, 'matrix': [float(f'{v:.9g}') for v in local.T.reshape(-1)]}


def geometry_station(path, forward):
    from gltf_pose import Gltf
    owner, edge = GEOMETRY_BREECH[path.stem]
    g = Gltf(path)
    matches = [i for i, name in enumerate(g.names) if name == owner]
    if len(matches) != 1 or 'mesh' not in g.g['nodes'][matches[0]]:
        raise ValueError(f'{owner}: expected one chamber/barrel mesh')
    points = g.mesh_points(g.world(), lambda i: i == matches[0])[matches[0]]
    axial = points @ forward
    return float(axial.max() if edge == 'max' else axial.min()), f'{owner} {edge} axial face'


def patched_optic(path):
    from gltf_pose import Gltf
    raw = path.read_bytes()
    g = Gltf(path)
    if g.names != ['attachmentModel', 'scopeModel', 'sight_aim']:
        raise ValueError('20mm scope hierarchy changed')
    w = g.world()
    eye = w[2][:3, 3]
    points = g.mesh_points(w, lambda i: i == 1)[1]
    lens = points.mean(axis=0)
    if np.ptp(points[:, 0]) > 0.0005 or eye[0] - lens[0] < 0.03 or \
            np.linalg.norm((eye - lens)[1:]) > 0.003:
        raise ValueError('20mm scope window is not a front plane on the aim axis')
    for name, target in (('mount_base', np.eye(4)),
                         ('sight_eye', frame(eye, np.array([-1.0, 0.0, 0.0]))),
                         ('sight_lens', frame(lens, np.array([-1.0, 0.0, 0.0])))):
        i = len(g.g['nodes'])
        g.g['nodes'].append(matrix_node(name, target))
        g.g['nodes'][0].setdefault('children', []).append(i)
    rest = frames(g.g['nodes'])
    index = {n.get('name'): i for i, n in enumerate(g.g['nodes'])}
    if not axis(rest, index, 'sight_eye', 'sight_eye', 'sight_lens'):
        raise ValueError('20mm scope eye and lens frames disagree')
    g.g.setdefault('extras', {})['mineassaultNakaraOpticOverlay'] = {
        'version': 1, 'sourceSha256': hashlib.sha256(raw).hexdigest(),
        'evidence': 'sight_aim centre and scopeModel planar window'}
    return json.dumps(g.g, separators=(',', ':')).encode(), {
        'eye': eye.round(6).tolist(), 'lens': lens.round(6).tolist(),
        'evidence': 'sight_aim centre and scopeModel planar window'}


def patched(path):
    raw = path.read_bytes()
    g = json.loads(raw)
    nodes = g['nodes']
    names = [n.get('name') for n in nodes]
    if names.count('socket_muzzle') != 1:
        raise ValueError('expected one muzzle')
    if 'socket_breech' in names:
        raise ValueError('breech already authored in source')
    if names.count('socket_eject') != 1 and path.stem not in GEOMETRY_BREECH:
        raise ValueError('ejection port absent and no audited chamber mesh')
    parent = {c: i for i, n in enumerate(nodes) for c in n.get('children', [])}
    world = frames(nodes)
    muzzle_i = names.index('socket_muzzle')
    muzzle = world[muzzle_i][:3, 3]
    degenerate_muzzle = abs(np.linalg.det(world[muzzle_i][:3, :3])) < 1e-8
    if degenerate_muzzle and path.stem != 'cybershot':
        raise ValueError('muzzle has a degenerate parent frame')
    # The source aim frame already records each gun's axis, including rotated
    # classic models such as Morgan and UNMP. It agrees with every audited
    # Nakara iron line and with the muzzle-to-port direction within 13 deg.
    aim = world[names.index('sight_aim')]
    forward = -aim[:3, 2]
    forward /= np.linalg.norm(forward)
    eject = None
    if path.stem in GEOMETRY_BREECH:
        station, evidence = geometry_station(path, forward)
        if names.count('socket_eject') == 1:
            eject = world[names.index('socket_eject')][:3, 3]
    elif names.count('socket_eject') == 1:
        eject = world[names.index('socket_eject')][:3, 3]
        port_forward = muzzle - eject
        port_forward /= np.linalg.norm(port_forward)
        if forward @ port_forward < 0.95:
            raise ValueError('source aim axis disagrees with muzzle and ejection port')
        station = float(eject @ forward)
        evidence = 'existing socket_eject projected onto muzzle axis'
    else:
        raise ValueError('no port or selected chamber mesh')
    distance = float(muzzle @ forward - station)
    if distance < 0.03:
        raise ValueError(f'ejection port does not lie behind muzzle ({distance:.4f})')
    breech = muzzle - distance * forward
    if 'sight_rear' in names and 'sight_front' in names:
        sight = world[names.index('sight_front')][:3, 3] - world[names.index('sight_rear')][:3, 3]
        if sight @ forward / np.linalg.norm(sight) < 0.98:
            raise ValueError('audited iron line disagrees with bore direction')
    rewritten = {muzzle_i}
    if any(ch['target'].get('node') in rewritten for a in g.get('animations', [])
           for ch in a['channels']):
        raise ValueError('muzzle is animated; static frame rewrite is unsafe')
    owner = parent.get(muzzle_i)
    if degenerate_muzzle:
        # CyberShot's laser branch is zero-scaled. The authored muzzle point
        # survives in world space, but its axes collapse. Attach it and the
        # existing eject node to the non-degenerate gun node at their original
        # world positions. The barrel mesh supplies the breech station.
        owner = names.index('gun')
        old_owner = parent[muzzle_i]
        nodes[old_owner]['children'].remove(muzzle_i)
        nodes[owner].setdefault('children', []).append(muzzle_i)
        eject_i = names.index('socket_eject')
        old_eject_owner = parent[eject_i]
        nodes[old_eject_owner]['children'].remove(eject_i)
        nodes[owner]['children'].append(eject_i)
    owner_world = world[owner] if owner is not None else np.eye(4)
    if abs(np.linalg.det(owner_world[:3, :3])) < 1e-8:
        raise ValueError('muzzle parent is degenerate')
    target = frame(muzzle, forward)
    local_muzzle = np.linalg.inv(owner_world) @ target
    node = nodes[muzzle_i]
    for key in ('translation', 'rotation', 'scale', 'matrix'):
        node.pop(key, None)
    node.update(matrix_node('socket_muzzle', local_muzzle))
    if degenerate_muzzle:
        enode = nodes[eject_i]
        for key in ('translation', 'rotation', 'scale', 'matrix'):
            enode.pop(key, None)
        enode.update(matrix_node('socket_eject', np.linalg.inv(owner_world) @ frame(eject, forward)))
    breech_i = len(nodes)
    nodes.append(matrix_node('socket_breech', np.linalg.inv(owner_world) @ frame(breech, forward)))
    if owner is None:
        g['scenes'][g.get('scene', 0)]['nodes'].append(breech_i)
    else:
        nodes[owner].setdefault('children', []).append(breech_i)
    slots = len(nodes) + sum(len(s['joints']) for s in g.get('skins', []))
    if slots > 256:
        raise ValueError(f'palette overflow ({slots} > 256)')
    check = frames(nodes)
    index = {n.get('name'): i for i, n in enumerate(nodes)}
    if np.linalg.norm(check[muzzle_i][:3, 3] - muzzle) > 1e-5 or \
            not axis(check, index, 'socket_muzzle', 'socket_breech', 'socket_muzzle'):
        raise ValueError('staged bore changed muzzle origin or direction')
    g.setdefault('extras', {})['mineassaultNakaraBoreOverlay'] = {
        'version': 1, 'sourceSha256': hashlib.sha256(raw).hexdigest(),
        'breechEvidence': evidence}
    return json.dumps(g, separators=(',', ':')).encode(), {
        'breech': breech.round(6).tolist(), 'muzzle': muzzle.round(6).tolist(),
        'eject': eject.round(6).tolist() if eject is not None else None,
        'distance': round(distance, 6), 'evidence': evidence}


def changes(source):
    sys.path.insert(0, str(source.parent))
    accepted, unresolved = {}, {}
    for key, path in model_paths(source).items():
        try:
            expected, info = patched(path)
            accepted[key] = (path.read_bytes(), expected, info)
        except (ValueError, KeyError, IndexError, np.linalg.LinAlgError) as exc:
            unresolved[f'{key[0]}/{key[1]}'] = str(exc)
    path = optic_path(source)
    try:
        expected, info = patched_optic(path)
        accepted[('mwnakara.nakara_1.7', OPTIC)] = (path.read_bytes(), expected, info)
    except (ValueError, KeyError, IndexError, np.linalg.LinAlgError) as exc:
        unresolved[f'mwnakara.nakara_1.7/{OPTIC}'] = str(exc)
    return accepted, unresolved


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source', type=pathlib.Path,
                    default=ROOT.parent / 'modular-archive-gltf' / 'mineassault')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    accepted, unresolved = changes(args.source)
    if unresolved:
        raise ValueError(f'Nakara source requires authoring before staging: {unresolved}')
    for side in ('client', 'server'):
        for (pack_id, rel), (source_raw, expected, _) in accepted.items():
            target = ROOT / 'run' / side / 'mineassault/packs' / pack_id / rel
            actual = target.read_bytes()
            if args.verify_only:
                if actual != expected:
                    raise ValueError(f'{side}: {pack_id}/{rel} bore overlay differs')
            elif actual not in (source_raw, expected):
                raise ValueError(f'{side}: {pack_id}/{rel} has unrelated local edits')
            elif actual != expected:
                target.write_bytes(expected)
        print(f'{side}: 171 Nakara bores and one 20mm optic '
              f'{"verified" if args.verify_only else "staged"}')
    report = ROOT / 'reports/nakara_bore_overlay.json'
    report.parent.mkdir(parents=True, exist_ok=True)
    content = {'staged': {f'{p}/{r}': info for (p, r), (_, _, info) in accepted.items()},
               'unresolved': unresolved}
    expected = json.dumps(content, indent=2) + '\n'
    if args.verify_only:
        if not report.is_file() or report.read_text() != expected:
            raise ValueError('Nakara overlay report differs from source evidence')
    else:
        report.write_text(expected)


if __name__ == '__main__':
    main()
