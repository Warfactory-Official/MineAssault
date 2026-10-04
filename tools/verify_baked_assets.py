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
from motion_axes import AXIS_VECTORS, source_to_canonical_basis


GUN = ('socket_muzzle', 'socket_breech', 'sight_rear', 'sight_front', 'socket_butt',
       'socket_cheek', 'grip_r', 'grip_l', 'socket_eject')
SIGHT = ('mount_base', 'sight_eye', 'sight_lens')
ROLE_KEYS = frozenset('root muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front '
                      'mag_socket load_socket pump pump_grab charging_handle charging_grab bolt slide trigger '
                      'selector mount grab sight_eye sight_lens belt_feed belt_box_socket rail_start rail_end '
                      'mount_socket mount_end bolt_grab stock bipod bipod_left_contact bipod_right_contact'.split())
FRAME_ROLES = frozenset('muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front mag_socket '
                        'load_socket pump_grab charging_grab mount grab sight_eye belt_feed belt_box_socket '
                        'rail_start rail_end mount_socket mount_end bolt_grab bipod_left_contact '
                        'bipod_right_contact'.split())
REPEATABLE_ROLES = frozenset(('sight_eye', 'sight_lens', 'rail_start', 'rail_end', 'mount_socket'))
GUN_OPERATIONS = {
    'pump': {'pump', 'pump_grab'},
    'charging_handle': {'charging_handle', 'charging_grab'},
    'bolt': {'bolt'},
    'bolt_manipulation': {'bolt', 'bolt_grab'},
    'single_round_load': {'load_socket'},
    'slide': {'slide'},
    'trigger': {'trigger'},
    'selector': {'selector'},
}
MOTION_CHANNELS = frozenset(('weapon', 'hand_left', 'hand_right'))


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
        for kind in (('guns', 'magazines', 'attachments', 'motions') if semantic
                      else ('guns', 'attachments')):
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
    has_roles = any(isinstance(n.get('extras'), dict) and 'mineassaultRole' in n['extras'] for n in nodes)
    if not has_roles:
        errors = []
        if any(isinstance(n.get('extras'), dict) and 'mineassaultInterface' in n['extras'] for n in nodes):
            errors.append('mineassaultInterface must be paired with mineassaultRole')
        if kind == 'guns' and data.get('operations'):
            errors.append('operations require a role-annotated model')
        return errors or None
    errors = []
    if any(isinstance(n.get('extras'), dict) and 'mineassaultSight' in n['extras'] for n in nodes):
        errors.append('extras.mineassaultSight is retired beside semantic roles; use sight.channels')
    if not json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {}).get('anchors', False):
        errors.append('mineassault.anchors: required to hash semantic model frames')
    roles = {}
    interfaces = {}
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
        interface = node['extras'].get('mineassaultInterface')
        if role in REPEATABLE_ROLES and interface is None:
            errors.append(f'{role}: requires mineassaultInterface')
        if interface is not None:
            if not isinstance(interface, str) or not interface.strip():
                errors.append(f'{role}: mineassaultInterface must be a non-empty string')
                interface = None
            elif role not in REPEATABLE_ROLES:
                errors.append(f'{role}: role cannot belong to a repeatable interface')
                interface = None
        if interface is None and role in roles:
            errors.append(f'{role}: duplicate role on nodes {roles[role]} and {i}')
        elif interface is None:
            roles[role] = i
        else:
            members = interfaces.setdefault(interface, {})
            if role in members:
                errors.append(f'{interface}.{role}: ambiguous repeated interface member')
            else:
                members[role] = i
        if role in FRAME_ROLES and 'mesh' in node:
            errors.append(f'{role}: frame carries a mesh')
        if role == 'sight_lens' and 'mesh' not in node:
            errors.append('sight_lens: role must identify the lens surface mesh')

    for ident, members in interfaces.items():
        optic = {'sight_eye', 'sight_lens'} <= members.keys()
        rail = {'rail_start', 'rail_end'} <= members.keys()
        socket = set(members) == {'mount_socket'}
        if sum((optic, rail, socket)) != 1 or optic and set(members) != {'sight_eye', 'sight_lens'} \
                or rail and set(members) != {'rail_start', 'rail_end'}:
            errors.append(f'{ident}: interface must be one optic pair, one rail pair, or one mount_socket')

    def require(role, why):
        if role not in roles:
            errors.append(f'{role}: required because {why}')

    require('root', f'canonical {kind[:-1]} needs a root')
    if kind == 'guns':
        operations = data.get('operations', [])
        if not isinstance(operations, list):
            errors.append('operations: expected an array of unique operation names')
            operations = []
        seen_operations = set()
        for operation in operations:
            if not isinstance(operation, str) or operation not in GUN_OPERATIONS:
                errors.append(f'operations: unknown mechanical operation {operation!r}')
                continue
            if operation in seen_operations:
                errors.append('operations: duplicate operation')
            seen_operations.add(operation)
            for role in GUN_OPERATIONS[operation] - roles.keys():
                errors.append(f'{role}: required because operations includes {operation!r}')
        for operation, required in GUN_OPERATIONS.items():
            if (required & roles.keys() and operation not in seen_operations
                    and not (operation == 'bolt' and 'bolt_manipulation' in seen_operations)):
                errors.append(f'{sorted(required)[0]}: semantic roles require operations entry {operation!r}')
            if len(required) > 1 and required & roles.keys() and not required <= roles.keys():
                errors.append(f"operation '{operation}' requires the complete role set {sorted(required)}")
        if 'bolt' in roles and not ({'bolt', 'bolt_manipulation'} & seen_operations):
            errors.append("bolt: semantic role requires operations entry 'bolt' or 'bolt_manipulation'")
        feed = data.get('feed', {})
        internal = feed.get('internal') if isinstance(feed, dict) else None
        if isinstance(internal, dict) and internal.get('perRound', True):
            if 'load_socket' not in roles:
                errors.append('load_socket: required because feed.internal.perRound = true')
            if 'single_round_load' not in seen_operations:
                errors.append("operations: feed.internal.perRound = true requires 'single_round_load'")
        for slot, spec in data.get('slots', {}).items():
            if spec.get('node') is not None:
                errors.append(f'slots.{slot}.node: canonical placement uses semantic mount interfaces')
            if spec.get('height') is not None:
                errors.append(f'slots.{slot}.height: canonical height is derived from semantic frames')
            if spec.get('transform') not in (None, {}, {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [1, 1, 1]}):
                errors.append(f'slots.{slot}.transform: canonical placement uses semantic mount frames')
            rail_id = spec.get('rail')
            ident = rail_id if rail_id is not None else slot
            members = interfaces.get(ident, {})
            expected = {'rail_start', 'rail_end'} if rail_id is not None else {'mount_socket'}
            if not expected <= members.keys():
                errors.append(f'slots.{slot}: needs semantic interface {ident!r} with {sorted(expected)}')
            for attachment_id, placement in spec.get('placement', {}).items():
                if any(placement.get(key) is not None for key in ('node', 'aimNode', 'aimOffset', 'aimRotate')) \
                        or placement.get('transform') not in (
                            None, {}, {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [1, 1, 1]}):
                    errors.append(f'slots.{slot}.placement.{attachment_id}: canonical placement uses semantic frames')
        for rail_id, rail in data.get('rails', {}).items():
            if any(key in rail for key in ('start', 'end', 'length', 'height')):
                errors.append(f'rails.{rail_id}: start/end/length/height are legacy fields; use semantic rail frames')
        if {'breech', 'muzzle', 'sight_rear', 'sight_front'} <= roles.keys():
            ads = data.get('ads', {})
            for field in ('aimNode', 'heightOverBore'):
                if field in ads:
                    errors.append(f'ads.{field}: derive sight geometry from semantic frames')
            if 'aim' in data.get('viewmodel', {}):
                errors.append('viewmodel.aim: derive sight alignment from semantic frames')
            if {'butt', 'cheek'} <= roles.keys() and 'eyeRelief' in data.get('pose', {}).get('ads', {}):
                errors.append('pose.ads.eyeRelief: derive eye relief from semantic contact frames')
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
        if data.get('bipod', False):
            require('bipod', 'bipod = true')
            require('bipod_left_contact', 'bipod = true needs the left support contact')
            require('bipod_right_contact', 'bipod = true needs the right support contact')
    elif kind == 'magazines':
        require('mount', 'a detachable magazine needs a seating frame')
    elif kind == 'attachments':
        require('mount', 'an attachment needs a mounting frame')
        if data.get('suppressor', False):
            require('muzzle', 'a suppressor needs an exit frame for shot origins and effects')
        for slot in data.get('slots', {}):
            if 'mount_socket' not in interfaces.get(slot, {}):
                errors.append(f'slots.{slot}: needs semantic mount_socket interface {slot!r}')
            slot_spec = data['slots'][slot]
            if slot_spec.get('node') is not None or slot_spec.get('transform') not in (
                    None, {}, {'translate': [0, 0, 0], 'rotate': [0, 0, 0], 'scale': [1, 1, 1]}):
                errors.append(f'slots.{slot}: canonical placement uses semantic mount frames')
        if 'sight' in data:
            channels = data['sight'].get('channels', [])
            if not channels:
                errors.append('sight.channels: required on a semantic optic')
            for channel in channels:
                ident = channel.get('id') if isinstance(channel, dict) else None
                if not isinstance(ident, str) or not ident:
                    errors.append('sight.channels: channel needs an id')
                elif ident not in interfaces or not {'sight_eye', 'sight_lens'} <= interfaces[ident].keys():
                    errors.append(f'{ident}: sight channel has no matching optic interface')
            for ident, members in interfaces.items():
                if 'sight_eye' in members and ident not in {c.get('id') for c in channels if isinstance(c, dict)}:
                    errors.append(f'{ident}: optic interface has no sight.channels entry')
            for field in ('aimNode', 'lensNode', 'height'):
                if field in data['sight']:
                    errors.append(f'sight.{field}: physical geometry comes from semantic optic interfaces')

    slots = len(nodes) + sum(len(s['joints']) for s in gltf.get('skins', []))
    if slots > 256:
        errors.append(f'palette: {slots} > 256')
    try:
        world = frames(nodes)
        for role, index in [*roles.items(), *((role, i) for ident, members in interfaces.items()
                                                 for role, i in members.items())]:
            linear = world[index][:3, :3]
            det = np.linalg.det(linear)
            if not np.isfinite(det) or abs(det) < 1e-8:
                errors.append(f'{role}: degenerate frame')
            lengths = np.linalg.norm(linear, axis=0)
            if np.min(lengths) <= 1e-6:
                errors.append(f'{role}: frame needs nonzero scale')
            elif role != 'sight_lens' and np.max(lengths) - np.min(lengths) > 1e-4 * np.max(lengths):
                errors.append(f'{role}: frame needs nonzero uniform scale')
            elif role != 'sight_lens':
                gram = linear.T @ linear
                if max(abs(gram[0, 1]), abs(gram[0, 2]), abs(gram[1, 2])) > 1e-4 * max(gram[0, 0], gram[1, 1], gram[2, 2]):
                    errors.append(f'{role}: frame axes are not orthogonal')
        for ident, members in interfaces.items():
            if {'sight_eye', 'sight_lens'} <= members.keys():
                if not axis(world, members, 'sight_eye', 'sight_eye', 'sight_lens'):
                    errors.append(f'{ident}: optic sight_eye -Z disagrees with sight_lens')
            if {'rail_start', 'rail_end'} <= members.keys():
                if not axis(world, members, 'rail_start', 'rail_start', 'rail_end'):
                    errors.append(f'{ident}: rail_start -Z disagrees with rail_end')
        for rear, front, label in (('breech', 'muzzle', 'bore'),
                                   ('sight_rear', 'sight_front', 'iron sight'),
                                   ('mount', 'mount_end', 'attachment footprint'),
                                   ('mount', 'muzzle', 'suppressor exit')):
            if rear in roles and front in roles:
                if not axis(world, {rear: roles[rear], front: roles[front]}, rear, rear, front):
                    errors.append(f'{label}: {rear} -Z disagrees with {front}')
    except (ValueError, KeyError, IndexError, TypeError, np.linalg.LinAlgError) as exc:
        errors.append(f'node hierarchy: {exc}')
    return errors


def inspect_motion_metadata(kind, ident, pack, data):
    """Audit semantic source/target channels for reusable authored motion assets."""
    model = data.get('model')
    if not model:
        return []
    try:
        ns, rel = model.split(':', 1)
        gltf = read_doc(pack / 'assets' / ns / rel)
        nodes = gltf['nodes']
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as exc:
        return [f'motion model unreadable: {exc}'] if kind == 'motions' else []
    key = 'mineassaultMotionChannel' if kind == 'motions' else 'mineassaultMotionTarget'
    errors = []
    assignments = {}
    names = set()
    for slot, node in enumerate(nodes):
        extras = node.get('extras')
        if not isinstance(extras, dict) or key not in extras:
            continue
        channel = extras[key]
        if channel not in MOTION_CHANNELS:
            errors.append(f'{key}: unknown channel {channel!r}')
            continue
        if channel in assignments:
            errors.append(f'{key}: duplicate channel {channel!r}')
        assignments[channel] = slot
        name = node.get('name')
        if not isinstance(name, str) or not name.strip() or name in names:
            errors.append(f'{key} {channel}: needs one uniquely named node')
        names.add(name)
        if 'mesh' in node:
            errors.append(f'{key} {channel}: channel frame must be meshless')
    if kind == 'motions':
        extras = gltf.get('extras')
        normalization = extras.get('mineassaultMotionNormalization') if isinstance(extras, dict) else None
        if not isinstance(normalization, dict):
            errors.append('motion model must record mineassaultMotionNormalization')
        else:
            if normalization.get('canonicalFrame') != 'mineassault-v1':
                errors.append('motion normalization canonicalFrame must be mineassault-v1')
            forward = normalization.get('sourceForwardAxis')
            up = normalization.get('sourceUpAxis')
            try:
                if forward not in AXIS_VECTORS or up not in AXIS_VECTORS:
                    raise ValueError('source forward/up must be declared cardinal axes')
                expected = source_to_canonical_basis(forward, up)
                actual = np.asarray(normalization.get('sourceToCanonicalMatrix'), dtype=float).reshape(3, 3)
                if not np.isfinite(actual).all() or not np.allclose(actual, expected, atol=1e-5):
                    errors.append('motion normalization matrix does not match its declared source axes')
            except (TypeError, ValueError):
                errors.append('motion normalization needs valid source axes and a 3x3 sourceToCanonicalMatrix')
        if not MOTION_CHANNELS <= assignments.keys():
            errors.append('motion model needs weapon, hand_left, and hand_right channels')
        clips = {animation.get('name'): animation for animation in gltf.get('animations', [])}
        if data.get('clip') not in clips:
            errors.append(f"clip {data.get('clip')!r} is not in the motion model")
        else:
            duration = 0.0
            for sampler in clips[data['clip']].get('samplers', []):
                input_slot = sampler.get('input')
                accessors = gltf.get('accessors', [])
                if isinstance(input_slot, int) and 0 <= input_slot < len(accessors):
                    maximum = accessors[input_slot].get('max', [0])
                    if maximum:
                        duration = max(duration, float(maximum[0]))
            if isinstance(data.get('end'), (int, float)) and data['end'] > duration + 1e-4:
                errors.append(f"motion end {data['end']} exceeds clip duration {duration}")
    elif kind == 'guns' and data.get('animationFamily') and 'inspect' not in data.get('animations', {}):
        if not MOTION_CHANNELS <= assignments.keys():
            errors.append('animationFamily inspection needs weapon, hand_left, and hand_right targets')
    if assignments:
        try:
            world = frames(nodes)
            for channel, slot in assignments.items():
                linear = world[slot][:3, :3]
                determinant = np.linalg.det(linear)
                if not np.isfinite(determinant) or abs(determinant) < 1e-8:
                    errors.append(f'{key} {channel}: degenerate frame')
                lengths = np.linalg.norm(linear, axis=0)
                if np.min(lengths) <= 1e-6 or np.max(lengths) - np.min(lengths) > 1e-4 * np.max(lengths):
                    errors.append(f'{key} {channel}: frame needs nonzero uniform scale')
        except (ValueError, IndexError, KeyError) as exc:
            errors.append(f'{key}: invalid node transforms: {exc}')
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
        motion_problems = inspect_motion_metadata(kind, ident, pack, data)
        if motion_problems:
            problems = list(problems or ()) + motion_problems
        if problems is not None:
            metadata = json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {})
            rows[f'{metadata.get("id", pack.name)}:{ident}'] = problems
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
