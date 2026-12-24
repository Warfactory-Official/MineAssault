#!/usr/bin/env python3
"""Semantic rig audit of a pack tree; same rules as the Java loader except link-time EJECT and rail footprints.

A visual capture is still needed to prove that a structurally valid frame lands on the rendered feature.

usage: verify_baked_assets.py <packs> --out <report.json> [--gate]
"""
import argparse
import collections
import re
import json
import pathlib

import numpy as np
from glb_format import read_doc
from malib.reference import metres_per_unit
from malib.axes import AXIS_VECTORS, source_to_canonical_basis


ROLE_KEYS = frozenset('root muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front '
                      'mag_socket mag_drop load_socket held_round load_gate pump chamber cylinder hammer pump_grab charging_handle charging_grab '
                      'bolt slide trigger '
                      'selector safety mount grab sight_eye sight_lens belt_feed belt_box_socket belt_spawn belt_mouth rail_start rail_end '
                      'mount_socket mount_end bolt_grab cover_grab chamber_grab stock stock_grab barrel barrel_grab bipod bipod_left_contact bipod_right_contact bipod_leg_left bipod_leg_right laser flashlight '
                      'magnifier magnifier_up pin spoon spoon_released cheek_end feed_cover sight_leaf belt_guide sight_fold '
                      'sight_stowed elbow_right elbow_left mag_release forward_assist mag_release_grab forward_assist_grab chamber_seat extractor rotor'.split())
FRAME_ROLES = frozenset('muzzle breech eject butt cheek grip_right grip_left sight_rear sight_front mag_socket mag_drop '
                        'load_socket pump_grab charging_grab mount grab sight_eye belt_feed belt_box_socket belt_spawn belt_mouth '
                        'rail_start rail_end mount_socket mount_end bolt_grab cover_grab chamber_grab stock_grab barrel_grab bipod_left_contact '
                        'bipod_right_contact magnifier magnifier_up spoon_released cheek_end feed_cover sight_leaf belt_guide '
                        'sight_fold sight_stowed elbow_right elbow_left mag_release_grab forward_assist_grab chamber_seat'.split())
REPEATABLE_ROLES = frozenset(('sight_eye', 'sight_lens', 'rail_start', 'rail_end', 'mount_socket', 'laser',
                              'flashlight', 'belt_guide'))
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
# Read from the posed palette; under a node scaled to 0 they collapse onto its origin (Java Validator.POSED_ROLES).
POSED_ROLES = ('grip_right', 'grip_left', 'mag_socket', 'muzzle', 'eject')
MOTION_CHANNELS = frozenset(('weapon', 'hand_left', 'hand_right'))
# Motion-asset only; elbow bend direction, bound to no node (Java MotionChannel.requiresTarget).
POLE_CHANNELS = frozenset(('pole_left', 'pole_right'))
# Motion-asset only; target = node with the same semantic role.
PART_CHANNELS = frozenset(('charging_handle', 'bolt', 'trigger', 'pump', 'chamber', 'cylinder', 'hammer', 'round', 'magazine', 'magazine_drop', 'mag_release', 'forward_assist', 'cover', 'slide', 'sight'))
# Motion contact / part channel on the armed underbarrel's model (Java MotionRig.UNDER).
UNDER = 'under:'
POSED_PART_ROLES = frozenset(('charging_handle', 'bolt', 'trigger', 'pump', 'chamber', 'cylinder', 'hammer', 'held_round', 'load_gate', 'mag_socket', 'mag_drop', 'mag_release', 'forward_assist', 'feed_cover', 'slide', 'sight_fold', 'stock', 'extractor'))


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
            q = np.asarray(n.get('rotation', [0, 0, 0, 1]), float)
            if not np.linalg.norm(q) > 0:
                raise ValueError('zero rotation quaternion')
            x, y, z, w = q / np.linalg.norm(q)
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


def pack_id(pack):
    return json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {}).get('id', pack.name)


def requires(pack):
    return json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {}).get('requires', [])


def model_path(pack, ns, rel):
    """Java Validator.owner order: defining pack, a direct requirement, the requires closure, then any pack."""
    if (pack / 'assets' / ns / rel).exists():
        return pack / 'assets' / ns / rel
    packs = sorted(p.parent for p in pack.parent.glob('*/pack.mcmeta'))
    by_id = {pack_id(p): p for p in packs}
    closure, todo = set(), list(requires(pack))
    while todo:
        ident = todo.pop()
        if ident not in closure and ident in by_id:
            closure.add(ident)
            todo += requires(by_id[ident])
    having = [p for p in packs if (p / 'assets' / ns / rel).exists()]
    for rank in (lambda p: pack_id(p) in requires(pack), lambda p: pack_id(p) in closure, lambda p: True):
        for p in having:
            if rank(p):
                return p / 'assets' / ns / rel
    return pack / 'assets' / ns / rel


def assets(root):
    for meta in [*root.glob('*/*/pack.mcmeta'), *root.glob('*/pack.mcmeta')]:
        pack = meta.parent
        defs = pack / 'mineassault'
        for kind in ('guns', 'magazines', 'attachments', 'motions', 'grenades'):
            for path in defs.glob(f'*/{kind}/**/*.json'):
                ns = path.relative_to(defs).parts[0]
                ident = f'{ns}:{path.relative_to(defs / ns / kind).with_suffix("").as_posix()}'
                yield kind, ident, pack, json.loads(path.read_text())


def inspect(kind, ident, pack, data):
    """Semantic-role audit; guns and attachments need a role-annotated model, magazines only when modelled."""
    model = data.get('model')
    if not model:
        return ['model: required (semantic rig)'] if kind in ('guns', 'attachments', 'grenades') else []
    try:
        ns, rel = model.split(':', 1)
        gltf = read_doc(model_path(pack, ns, rel))
        nodes = gltf['nodes']
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as exc:
        return [f'model unreadable: {exc}']
    errors = []
    if not any(isinstance(n.get('extras'), dict) and 'mineassaultRole' in n['extras'] for n in nodes):
        errors.append('model: no mineassaultRole frames')
    if any(isinstance(n.get('extras'), dict) and 'mineassaultInterface' in n['extras']
           and 'mineassaultRole' not in n['extras'] for n in nodes):
        errors.append('mineassaultInterface must be paired with mineassaultRole')
    if any(isinstance(m.get('extras'), dict) and 'textureSlot' in m['extras'] for m in gltf.get('materials', [])):
        errors.append('material extras.textureSlot: arms are not weapon assets')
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
        if role in POSED_PART_ROLES and 'matrix' in node:
            errors.append(f'{role}: motion part target needs TRS, not matrix (GemRender: matrix = fixed)')
        if role == 'sight_lens' and 'mesh' not in node:
            errors.append('sight_lens: role must identify the lens surface mesh')

    for ident, members in interfaces.items():
        optic = {'sight_eye', 'sight_lens'} <= members.keys()
        rail = {'rail_start', 'rail_end'} <= members.keys()
        socket = set(members) == {'mount_socket'}
        laser = set(members) == {'laser'}
        light = set(members) == {'flashlight'}
        guide = set(members) == {'belt_guide'}
        if sum((optic, rail, socket, laser, light, guide)) != 1 or optic and set(members) != {'sight_eye', 'sight_lens'} \
                or rail and set(members) != {'rail_start', 'rail_end'}:
            errors.append(f'{ident}: interface must be one optic pair, one rail pair, one mount_socket, one laser, '
                          'one flashlight or one belt_guide')
        if guide and not re.fullmatch(r'belt_guide_\d+', ident):
            errors.append(f'{ident}: belt_guide interface must be belt_guide_<n>')
    lasers = any('laser' in members for members in interfaces.values())
    if 'laser' in data and not lasers:
        errors.append('laser: needs at least one laser interface frame')
    elif lasers and 'laser' not in data:
        errors.append('laser: interface frames require a laser definition')
    lights = any('flashlight' in members for members in interfaces.values())
    if kind == 'guns' and 'flashlight' in data and not lights:
        errors.append('flashlight: needs at least one flashlight interface frame')
    elif lights and 'flashlight' not in data:
        errors.append('flashlight: interface frames require a flashlight definition')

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
            if operation == 'bolt_manipulation':
                required = required - {'bolt'}  # bolt alone = operation 'bolt' (Java RigValidator)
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
            rail_id = spec.get('rail')
            ident = rail_id if rail_id is not None else slot
            members = interfaces.get(ident, {})
            expected = {'rail_start', 'rail_end'} if rail_id is not None else {'mount_socket'}
            if not expected <= members.keys():
                errors.append(f'slots.{slot}: needs semantic interface {ident!r} with {sorted(expected)}')
        for rail_id in data.get('rails', {}):
            if not {'rail_start', 'rail_end'} <= interfaces.get(rail_id, {}).keys():
                errors.append(f'rails.{rail_id}: needs rail_start/rail_end interface {rail_id!r}')
        rails = data.get('rails', {})
        for spec in data.get('slots', {}).values():
            if spec.get('rail') in rails and rails[spec['rail']].get('eye') is None:
                require('cheek', f"rail {spec['rail']!r} without eye (ADS eye pinned at the cheek)")
        if 'cheek_end' in roles:
            require('cheek', 'cheek_end ends the ADS eye range starting there')
            if 'cheek' in roles:
                parent = {child: i for i, n in enumerate(nodes) for child in n.get('children', [])}
                if parent.get(roles['cheek']) != parent.get(roles['cheek_end']):
                    errors.append("cheek_end must share cheek's parent")
                else:
                    world = frames(nodes)
                    mm = np.linalg.norm(world[roles['cheek_end']][:3, 3] - world[roles['cheek']][:3, 3]) \
                        * metres_per_unit(data) * 1000
                    if mm < 10:
                        errors.append('cheek_end under 10.0 mm from cheek (one ADS eye notch)')
        if 'sight_leaf' in roles:
            if not (data.get('ads') or {}).get('ladder'):
                errors.append('sight_leaf requires ads.ladder (leaf angle per zero step)')
            if 'sight_rear' in roles and roles['sight_rear'] not in nodes[roles['sight_leaf']].get('children', []):
                errors.append('sight_rear must be a child of sight_leaf (notch rides the leaf)')
        if 'chamber_seat' in roles:  # Java RigValidator: meshless (FRAME_ROLES), -Z at the muzzle (axis pairs below)
            for moving in ('bolt', 'slide', 'charging_handle'):
                if moving in roles and roles['chamber_seat'] in nodes[roles[moving]].get('children', []):
                    errors.append(f'chamber_seat must not ride {moving} (static: the bolt travel is added)')
        if 'extractor' in roles:
            require('cylinder', 'extractor travels along the cylinder axis')
        for role, why in (('muzzle', 'projectile origin'), ('breech', 'physical bore'),
                          ('grip_right', 'primary hand contact'), ('sight_rear', 'the iron line of sight'),
                          ('sight_front', 'the iron line of sight')):
            require(role, why)
        hidden = set(data.get('hide', [])) | set(data.get('roundNodes', {})) \
            | set(data.get('shellNodes', {}))
        for render in data.get('magazineRender', {}).values():
            hidden |= set(render.get('hide', []))
        for spec in data.get('slots', {}).values():
            for placement in spec.get('placement', {}).values():
                hidden |= set(placement.get('hide', []))
        parent = {child: i for i, n in enumerate(nodes) for child in n.get('children', [])}
        posed = [(role, roles[role]) for role in POSED_ROLES if role in roles]
        posed += [(role, i) for members in interfaces.values() for role, i in members.items()
                  if role in ('mount_socket', 'rail_start', 'rail_end')]
        for role, i in posed:
            at = i
            while at is not None and nodes[at].get('name') not in hidden:
                at = parent.get(at)
            if at is not None:
                errors.append(f"{role}: on {nodes[i].get('name')} sits under hideable node {nodes[at].get('name')}")
        feed = data.get('feed', {})
        if 'magazine' in feed:
            require('mag_socket', 'feed.type = detachable magazine')
        elif 'belt' in feed:
            require('belt_feed', 'feed.type = belt')
            require('belt_box_socket', 'feed.type = belt with a detachable container')
        if data.get('pose', {}).get('hold') == 'shoulder':
            require('butt', 'pose.hold = shoulder')
        if data.get('bipod', False):
            require('bipod', 'bipod = true')
            require('bipod_left_contact', 'bipod = true needs the left support contact')
            require('bipod_right_contact', 'bipod = true needs the right support contact')
    elif kind == 'magazines':
        require('mount', 'a detachable magazine needs a seating frame')
    elif kind == 'grenades':
        require('root', 'a grenade needs a root')
        require('grip_right', 'the throwing hand holds the grenade here')
        require('pin', 'the off hand pulls the pin here')
        if ('spoon' in roles) != ('spoon_released' in roles):
            errors.append('spoon and spoon_released come as a pair (rest, released pose)')
        elif 'spoon' in roles:
            parent = {child: i for i, n in enumerate(nodes) for child in n.get('children', [])}
            if parent.get(roles['spoon']) != parent.get(roles['spoon_released']):
                errors.append('spoon_released must share spoon\'s parent')
    elif kind == 'attachments':
        require('mount', 'an attachment needs a mounting frame')
        if data.get('suppressor', False):
            require('muzzle', 'a suppressor needs an exit frame for shot origins and effects')
        if data.get('slot') == 'bipod':
            for name in ('bipod', 'bipod_leg_left', 'bipod_leg_right', 'bipod_left_contact', 'bipod_right_contact'):
                require(name, f'a bipod attachment needs {name}')
        for slot in data.get('slots', {}):
            if 'mount_socket' not in interfaces.get(slot, {}):
                errors.append(f'slots.{slot}: needs semantic mount_socket interface {slot!r}')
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
        integrated = (data.get('magnifier') or {}).get('channel')
        if integrated is None and {'magnifier', 'magnifier_up'} & roles.keys():
            errors.append('magnifier: roles require magnifier.channel')
        elif integrated is not None:
            require('magnifier', 'magnifier.channel flips a model part')
            require('magnifier_up', 'magnifier.channel flips a model part')
            parent = {child: i for i, n in enumerate(nodes) for child in n.get('children', [])}
            if {'magnifier', 'magnifier_up'} <= roles.keys():
                if parent.get(roles['magnifier_up']) != parent.get(roles['magnifier']):
                    errors.append('magnifier_up: must share the parent of magnifier')
                for role, i in interfaces.get(integrated, {}).items():
                    if parent.get(i) != roles['magnifier']:
                        errors.append(f'{integrated}.{role}: must be a child of magnifier')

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
            elif det < 0:
                errors.append(f'{role}: mirrored frame (negative determinant)')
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
                                   *((('chamber_seat', 'muzzle', 'chambered round'),) if kind == 'guns' else ()),
                                   ('sight_rear', 'sight_front', 'iron sight'),
                                   ('mount', 'mount_end', 'attachment footprint'),
                                   ('mount', 'muzzle', 'muzzle exit')):
            if rear in roles and front in roles:
                if not axis(world, {rear: roles[rear], front: roles[front]}, rear, rear, front):
                    errors.append(f'{label}: {rear} -Z disagrees with {front}')
    except (ValueError, KeyError, IndexError, TypeError, np.linalg.LinAlgError) as exc:
        errors.append(f'node hierarchy: {exc}')
    return errors


def inspect_motion_metadata(kind, ident, pack, data):
    """Audit reusable-motion channels, targets and contacts (canonicalFrame mineassault-v2), as the Java loader."""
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
    contacts = {}
    names = set()
    parents = {child: slot for slot, node in enumerate(nodes) for child in node.get('children', [])}
    for slot, node in enumerate(nodes):
        extras = node.get('extras')
        if not isinstance(extras, dict):
            continue
        if 'mineassaultMotionContact' in extras:
            role = extras['mineassaultMotionContact']
            if role.removeprefix(UNDER) not in ROLE_KEYS:
                errors.append(f'mineassaultMotionContact: unknown role {role!r}')
            elif role in contacts:
                errors.append(f'mineassaultMotionContact: duplicate role {role!r}')
            contacts[role] = slot
            if 'mesh' in node:
                errors.append(f'motion contact {role}: frame must be meshless')
        if key not in extras:
            continue
        channel = extras[key]
        part = kind == 'motions' and channel.startswith(UNDER) and channel.removeprefix(UNDER) in PART_CHANNELS
        if not part and channel not in MOTION_CHANNELS | (POLE_CHANNELS | PART_CHANNELS if kind == 'motions'
                                                          else frozenset()):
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
    weapon = assignments.get('weapon')
    if assignments and weapon is None:
        errors.append(f'{key}: needs a weapon frame')
    for channel, slot in assignments.items():
        if channel != 'weapon' and weapon is not None and parents.get(slot) != weapon:
            errors.append(f'{key} {channel}: must be a child of the weapon frame')
    if kind == 'motions':
        for role, slot in contacts.items():
            if weapon is not None and parents.get(slot) != weapon:
                errors.append(f'motion contact {role}: must be a weapon channel child')
        if 'grip_right' not in contacts or any(abs(v) > 1e-5 for v in nodes[contacts['grip_right']].get(
                'translation', [0, 0, 0])):
            errors.append('motion needs contact grip_right at the weapon pivot')
        if weapon is not None and (parents.get(weapon) is not None or not np.allclose(
                frames([{k: v for k, v in nodes[weapon].items() if k != 'children'}])[0], np.eye(4), rtol=0,
                atol=1e-5)):
            errors.append('motion channel weapon must be a top-level identity frame')
        extras = gltf.get('extras')
        normalization = extras.get('mineassaultMotionNormalization') if isinstance(extras, dict) else None
        if not isinstance(normalization, dict):
            errors.append('motion model must record mineassaultMotionNormalization')
        else:
            if normalization.get('canonicalFrame') != 'mineassault-v2':
                errors.append('motion normalization canonicalFrame must be mineassault-v2')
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
        clips = {animation.get('name'): animation for animation in gltf.get('animations', [])}
        keyed = {c.get('target', {}).get('node') for c in clips.get(data.get('clip'), {}).get('channels', [])}
        # unkeyed weapon => parts-only motion (fire): gun + hands left to the base
        needed = MOTION_CHANNELS if assignments.get('weapon') in keyed else frozenset(('weapon',))
        if not needed <= assignments.keys():
            errors.append('motion model needs weapon, hand_left, and hand_right channels')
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
    else:
        if contacts:
            errors.append('mineassaultMotionContact frames belong to motion assets')
        if data.get('animationFamily') and 'inspect' not in data.get('animations', {}):
            if not MOTION_CHANNELS <= assignments.keys():
                errors.append('animationFamily inspection needs weapon, hand_left, and hand_right targets')
    assignments.update({f'contact {role}': slot for role, slot in contacts.items()})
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
    ap.add_argument('--only', help='check one gun or sight definition id')
    ap.add_argument('--pack-prefix', help='check packs whose directory name starts with this prefix')
    args = ap.parse_args()
    rows = {}
    for kind, ident, pack, data in assets(args.packs):
        if (args.only is not None and ident != args.only) or (args.pack_prefix is not None
                and not pack.name.startswith(args.pack_prefix)):
            continue
        problems = (inspect(kind, ident, pack, data) if kind != 'motions' else []) \
            + inspect_motion_metadata(kind, ident, pack, data)
        metadata = json.loads((pack / 'pack.mcmeta').read_text()).get('mineassault', {})
        rows[f'{metadata.get("id", pack.name)}:{ident}'] = problems
    if args.only is not None and not rows:
        raise SystemExit(f'no definition {args.only}')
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
