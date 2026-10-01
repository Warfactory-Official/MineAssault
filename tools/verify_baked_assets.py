#!/usr/bin/env python3
"""Check full step-24 anchor coverage in a converted pack tree.

This is a strict inventory gate. It never substitutes the old aim node or
numeric ADS offsets for a missing model frame. A visual capture is still needed
to prove that a structurally valid frame lands on the rendered feature.

The default report remains the historical full-anchor inventory. --semantic
checks only models with explicit mineassaultRole metadata, using conditional
requirements. Java content linking additionally checks EJECT against registered
ammunition casing metadata.

usage: verify_baked_assets.py <converted-packs> --out <report.json> [--gate] [--semantic]
"""
import argparse
import collections
import json
import pathlib

import numpy as np
from glb_format import read_doc


GUN = ('socket_muzzle', 'socket_breech', 'sight_rear', 'sight_front', 'socket_butt',
       'socket_cheek', 'grip_r', 'grip_l', 'socket_eject')
SIGHT = ('mount_base', 'sight_eye', 'sight_lens')
ROLE_KEYS = frozenset('root muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front '
                      'mag_socket load_socket pump pump_grab charging_handle charging_grab bolt slide trigger '
                      'selector mount grab sight_eye sight_lens belt_feed belt_box_socket'.split())
FRAME_ROLES = frozenset('muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front mag_socket '
                        'load_socket pump_grab charging_grab mount grab sight_eye belt_feed belt_box_socket'.split())


def frames(nodes):
    parent = {}
    for i, n in enumerate(nodes):
        for child in n.get('children', []):
            if child in parent or child < 0 or child >= len(nodes):
                raise ValueError('invalid node parent')
            parent[child] = i
    world = {}
    active = set()

    def visit(i):
        if i in world:
            return world[i]
        if i in active:
            raise ValueError('node cycle')
        active.add(i)
        n = nodes[i]
        if 'matrix' in n:
            local = np.asarray(n['matrix'], float).reshape(4, 4).T
        else:
            t = np.asarray(n.get('translation', [0, 0, 0]), float)
            x, y, z, w = n.get('rotation', [0, 0, 0, 1])
            s = np.asarray(n.get('scale', [1, 1, 1]), float)
            local = np.eye(4)
            local[:3, :3] = np.array([
                [1 - 2 * (y*y + z*z), 2 * (x*y - z*w), 2 * (x*z + y*w)],
                [2 * (x*y + z*w), 1 - 2 * (x*x + z*z), 2 * (y*z - x*w)],
                [2 * (x*z - y*w), 2 * (y*z + x*w), 1 - 2 * (x*x + y*y)]]) * s
            local[:3, 3] = t
        m = visit(parent[i]) @ local if i in parent else local
        if not np.isfinite(m).all():
            raise ValueError('non-finite node frame')
        world[i] = m
        active.remove(i)
        return m

    for i in range(len(nodes)):
        visit(i)
    return world


def axis(world, index, anchor, first, second):
    a, b = world[index[first]], world[index[second]]
    delta = b[:3, 3] - a[:3, 3]
    fwd = -world[index[anchor]][:3, 2]
    if np.linalg.norm(delta) < 1e-4 or np.linalg.norm(fwd) < 1e-8:
        return False
    return float(delta @ fwd / (np.linalg.norm(delta) * np.linalg.norm(fwd))) >= 0.98


def assets(root, semantic=False):
    for meta in [*root.glob('*/*/pack.mcmeta'), *root.glob('*/pack.mcmeta')]:
        pack = meta.parent
        defs = pack / 'mineassault'
        for kind in (('guns', 'magazines', 'attachments') if semantic else ('guns', 'attachments')):
            for path in defs.glob(f'*/{kind}/**/*.json'):
                ns = path.relative_to(defs).parts[0]
                ident = f'{ns}:{path.relative_to(defs / ns / kind).with_suffix("").as_posix()}'
                data = json.loads(path.read_text())
                if not semantic and kind == 'attachments' and 'sight' not in data:
                    continue
                yield kind, ident, pack, data


def inspect(kind, ident, pack, data):
    errors = []
    model = data.get('model')
    if not model:
        return ['model missing']
    try:
        ns, rel = model.split(':', 1)
        path = pack / 'assets' / ns / rel
        gltf = read_doc(path)
        nodes = gltf['nodes']
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as exc:
        return [f'model unreadable: {exc}']
    names = collections.Counter(n.get('name') for n in nodes)
    index = {n.get('name'): i for i, n in enumerate(nodes)}
    required = GUN if kind == 'guns' else SIGHT
    if kind == 'guns' and 'internal' not in data.get('feed', {}):
        required += ('socket_mag',)
    if kind == 'guns' and 'wflib:rpg7' in data.get('feed', {}).get('internal', {}).get('calibres', []):
        required = tuple(name for name in required if name != 'socket_eject')
    for name in required:
        if names[name] != 1:
            errors.append(f'{name}: expected one node, found {names[name]}')
        elif 'mesh' in next(n for n in nodes if n.get('name') == name):
            errors.append(f'{name}: anchor carries a mesh')
    slots = len(nodes) + sum(len(s['joints']) for s in gltf.get('skins', []))
    if slots > 256:
        errors.append(f'palette: {slots} > 256')
    try:
        world = frames(nodes)
        for name in required:
            if names[name] == 1 and abs(np.linalg.det(world[index[name]][:3, :3])) < 1e-8:
                errors.append(f'{name}: degenerate frame')
        pairs = (('socket_muzzle', 'socket_breech', 'socket_muzzle', 'bore'),
                 ('sight_rear', 'sight_rear', 'sight_front', 'iron')) if kind == 'guns' else \
                (('sight_eye', 'sight_eye', 'sight_lens', 'optic'),)
        for anchor, first, second, label in pairs:
            if names[anchor] == names[first] == names[second] == 1 and not axis(world, index, anchor, first, second):
                errors.append(f'{label}: axis disagrees with points')
    except (ValueError, KeyError, IndexError, TypeError, np.linalg.LinAlgError) as exc:
        errors.append(f'node hierarchy: {exc}')
    if kind == 'guns':
        ads = data.get('ads', {})
        for key in ('aimNode', 'heightOverBore'):
            if key in ads:
                errors.append(f'ads.{key}: manual value')
        if 'aim' in data.get('viewmodel', {}):
            errors.append('viewmodel.aim: manual value')
        if 'eyeRelief' in data.get('pose', {}).get('ads', {}):
            errors.append('pose.ads.eyeRelief: manual value')
        for rail, info in data.get('rails', {}).items():
            if 'height' in info:
                errors.append(f'rails.{rail}.height: manual value')
    else:
        for key in ('aimNode', 'height', 'eyeRelief'):
            if key in data['sight']:
                errors.append(f'sight.{key}: manual value')
    return errors


def inspect_semantic(kind, ident, pack, data):
    """None = still-legacy model; otherwise independent semantic-role audit."""
    model = data.get('model')
    if not model:
        return None
    try:
        ns, rel = model.split(':', 1)
        gltf = read_doc(pack / 'assets' / ns / rel)
        nodes = gltf['nodes']
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as exc:
        return [f'model unreadable: {exc}']
    if not any(isinstance(n.get('extras'), dict) and 'mineassaultRole' in n['extras'] for n in nodes):
        return None
    errors = []
    if not json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {}).get('anchors', False):
        errors.append('mineassault.anchors: required to hash semantic model frames')
    roles = {}
    names = collections.Counter(n.get('name') for n in nodes if n.get('name'))
    for i, node in enumerate(nodes):
        if not isinstance(node.get('extras'), dict) or 'mineassaultRole' not in node['extras']:
            continue
        role = node['extras']['mineassaultRole']
        if not isinstance(role, str) or role not in ROLE_KEYS:
            errors.append(f'mineassaultRole: unknown role {role!r}')
            continue
        name = node.get('name')
        if not isinstance(name, str) or not name.strip() or names[name] != 1:
            errors.append(f'{role}: role needs one uniquely named node')
        if role in roles:
            errors.append(f'{role}: duplicate role on nodes {roles[role]} and {i}')
        else:
            roles[role] = i
        if role in FRAME_ROLES and 'mesh' in node:
            errors.append(f'{role}: frame carries a mesh')

    def require(role, why):
        if role not in roles:
            errors.append(f'{role}: required because {why}')

    require('root', f'canonical {kind[:-1]} needs a root')
    if kind == 'guns':
        for role, why in (('muzzle', 'projectile origin'), ('breech', 'physical bore'),
                          ('grip_right', 'primary hand contact')):
            require(role, why)
        feed = data.get('feed', {})
        if 'magazine' in feed:
            require('mag_socket', 'feed.type = detachable magazine')
        elif 'belt' in feed:
            require('belt_feed', 'feed.type = belt')
            require('belt_box_socket', 'feed.type = belt with a detachable container')
        if data.get('ads', {}).get('aimNode') is not None or {'sight_rear', 'sight_front'} & roles.keys():
            require('sight_rear', 'integral iron sights')
            require('sight_front', 'integral iron sights')
        if data.get('pose', {}).get('hold') == 'shoulder':
            require('butt', 'pose.hold = shoulder')
    elif kind == 'magazines':
        require('mount', 'a detachable magazine needs a seating frame')
    elif kind == 'attachments':
        require('mount', 'an attachment needs a mounting frame')
        if 'sight' in data:
            require('sight_eye', 'an optic needs an exit pupil')
            require('sight_lens', 'an optic needs lens geometry')

    slots = len(nodes) + sum(len(s['joints']) for s in gltf.get('skins', []))
    if slots > 256:
        errors.append(f'palette: {slots} > 256')
    try:
        world = frames(nodes)
        for role, index in roles.items():
            det = np.linalg.det(world[index][:3, :3])
            if not np.isfinite(det) or abs(det) < 1e-8:
                errors.append(f'{role}: degenerate frame')
        for rear, front, label in (('breech', 'muzzle', 'bore'),
                                   ('sight_rear', 'sight_front', 'iron sight')):
            if rear in roles and front in roles:
                if not axis(world, {rear: roles[rear], front: roles[front]}, rear, rear, front):
                    errors.append(f'{label}: {rear} -Z disagrees with {front}')
    except (ValueError, KeyError, IndexError, TypeError, np.linalg.LinAlgError) as exc:
        errors.append(f'node hierarchy: {exc}')
    return errors


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('packs', type=pathlib.Path)
    ap.add_argument('--out', required=True, type=pathlib.Path)
    ap.add_argument('--gate', action='store_true')
    ap.add_argument('--semantic', action='store_true', help='audit only explicitly role-annotated models')
    ap.add_argument('--only', help='check one gun or sight definition id')
    ap.add_argument('--pack-prefix', help='check packs whose directory name starts with this prefix')
    args = ap.parse_args()
    rows = {}
    for kind, ident, pack, data in assets(args.packs, args.semantic):
        if (args.only is not None and ident != args.only) or (args.pack_prefix is not None
                and not pack.name.startswith(args.pack_prefix)):
            continue
        problems = inspect_semantic(kind, ident, pack, data) if args.semantic else inspect(kind, ident, pack, data)
        if problems is not None:
            rows[ident] = problems
    if args.only is not None and not rows:
        raise SystemExit(f'no {"semantic" if args.semantic else "gun or sight"} definition {args.only}')
    summary = collections.Counter()
    for problems in rows.values():
        summary['pass' if not problems else 'fail'] += 1
        for problem in problems:
            summary[problem.split(':')[0]] += 1
    args.out.write_text(json.dumps({'summary': dict(summary), 'assets': rows}, indent=2))
    print(f'{len(rows)} assets:', dict(summary))
    if args.gate and summary['fail']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
