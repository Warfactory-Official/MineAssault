"""Model check the way the game loads it: GemRender materials + resources, semantic rig, and every definition that
uses the model (nodes, clips, skins). Imported by `ma.py check`, the Blender add-on and its tests.

`game_check` runs the real Java loader (`PackCheckTest`) over a pack and its `requires` closure.
"""
from __future__ import annotations

import base64
import functools
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

from glb_format import chunks, read_doc
from malib import gltf as gltf_model, irons, reference, rig
from verify_baked_assets import (FRAME_ROLES, REPEATABLE_ROLES, ROLE_KEYS, inspect, inspect_motion_metadata,
                                 pack_id, requires)

ROLE = 'mineassaultRole'
INTERFACE = 'mineassaultInterface'
RESOURCE = 'resourceLocation'
# GltfMaterial.CUTOUTS: other cutoffs snap to the nearest.
CUTOUTS = (0.0, 0.1, 0.5)
MAPS = ('normalTexture', 'occlusionTexture', 'emissiveTexture')
PNG = b'\x89PNG\r\n\x1a\n'
SUFFIX = re.compile(r'^(.*)\.\d{3}$')
DEF_KINDS = ('guns', 'attachments', 'magazines', 'motions', 'rounds', 'grenades')
# PoseSets.REQUIRED.
POSE_REQUIRED = ('hold_upper', 'hold_lower')
# m: player arm at MAX_REACH (0.26 + 0.33) x 0.995; past it + REACH_SLIDE => warned
ARM_REACH, REACH_SLIDE = 0.587, 0.10
# deg: |rig.grip_roll| allowed
GRIP_ROLL = 1.0
# Role -> (where it goes, hint). Frame roles: meshless empty, -Z forward, +Y up.
ROLE_HINTS = {
    'root': 'gun / attachment / magazine root frame',
    'muzzle': 'bore exit; -Z = shot direction',
    'breech': 'rear of the bore; -Z toward the muzzle',
    'eject': 'case spawn; +X = ejection direction',
    'butt': 'shoulder contact: rear end of the stock, plate centre; 1P pocket + 3P seat; none => pistol pocket + set',
    'cheek': 'cheek weld; ADS eye = cheek (or picked cheek_end notch) projected on the sight line',
    'grip_right': 'right fist end; +Y forearm -> fist',
    'grip_left': 'left fist end; absent => viewmodel rest',
    'sight_rear': 'rear iron; -Z toward sight_front',
    'sight_front': 'front iron',
    'sight_leaf': 'tangent leaf moving node; origin = hinge, X = hinge axis; sight_rear (notch) its child; needs ads.ladder',
    'mag_socket': 'where the magazine mount seats',
    'mag_drop': 'outgoing magazine of a magazine_drop motion; rest = mag_socket frame',
    'mag_release': 'magazine release button / lever moving node; extras.mineassaultPress = pressed pose',
    'mag_release_grab': 'hand on the magazine release',
    'forward_assist': 'forward assist plunger moving node',
    'forward_assist_grab': 'hand on the forward assist',
    'chamber': 'break-open barrel / swing-out chamber moving node; origin at its hinge, rest = closed',
    'held_round': 'round carried by the loading hand of a round motion; rest = load_socket frame; hidden unless a playing clip keys round',
    'load_socket': 'single-round load point (feed.internal perRound); tube: seated round just inside the mouth, on the tube axis',
    'load_gate': 'tube port shell carrier / lifter moving node; origin = rear hinge, X = hinge axis; extras mineassaultLift (rad) + mineassaultMouth (front edge, local units)',
    'pump': 'moving pump part (operation pump)',
    'pump_grab': 'hand on the pump (operation pump)',
    'charging_handle': 'moving charging handle (operation charging_handle)',
    'charging_grab': 'hand on the charging handle',
    'bolt': 'moving bolt (operation bolt)',
    'bolt_grab': 'hand on the bolt (operation bolt_manipulation)',
    'cover_grab': 'hand on the feed cover',
    'stock_grab': 'hand on the folding stock, under its extras.mineassaultStow node',
    'barrel': 'quick-change barrel assembly moving node, rest = seated; muzzle + barrel sockets under it; driven by motion channel barrel',
    'barrel_grab': 'hand on the quick-change barrel, under barrel',
    'chamber_grab': 'hand hold on the chamber part (MGL front frame): rides its swing',
    'slide': 'moving slide (operation slide)',
    'trigger': 'trigger (operation trigger)',
    'selector': 'fire selector (operation selector)',
    'safety': 'safety apart from the selector moving node, rest = fire; extras.mineassaultPress = on safe',
    'mount': 'attachment / magazine seating frame; -Z forward',
    'mount_end': 'rail attachment: front of its footprint',
    'mount_socket': 'gun / attachment slot; interface = slot key',
    'grab': 'hand contact on a magazine / attachment',
    'sight_eye': 'optic exit pupil; -Z through the sight, +Y reticle up; interface = channel id',
    'sight_lens': 'lens surface MESH of that channel; same interface',
    'belt_feed': 'belt entry (belt feed)',
    'belt_box_socket': 'belt box seat (belt feed)',
    'rail_start': 'rail rear; interface = rail name; -Z toward rail_end',
    'rail_end': 'rail front; same interface',
    'stock': 'moving stock part',
    'bipod': 'bipod part (bipod: true)',
    'bipod_left_contact': 'left bipod foot',
    'bipod_right_contact': 'right bipod foot',
    'bipod_leg_left': 'bipod attachment left leg moving node (rest = stowed); origin at its top',
    'bipod_leg_right': 'bipod attachment right leg moving node (rest = stowed)',
    'laser': 'laser emitter, beam -Z; interface per beam',
    'flashlight': 'weapon light, beam -Z, cookie up +Y; interface per light',
    'magnifier': 'flip magnifier moving node (rest = folded)',
    'magnifier_up': 'raised pose of magnifier, same parent',
    'pin': 'grenade safety pin (ring); off hand grips here, hidden once pulled',
    'spoon': 'grenade spoon (lever) moving node at its hinge',
    'spoon_released': 'released pose of spoon, same parent',
    'cheek_end': 'front of the ADS eye range from cheek (same parent); player picks the notch',
    'feed_cover': 'belt top cover; origin = hinge; driven by motion channel cover',
    'belt_spawn': 'ignored',
    'belt_mouth': 'belt box lid opening: origin over it at the rim the belt clears, -Y into the box; absent => mouth derived',
    'belt_guide': 'drawn belt path point after belt_feed; interface belt_guide_<n> = path order',
    'cylinder': 'revolver cylinder; origin = axis; driven by motion channel cylinder',
    'hammer': 'hammer; origin = pin; driven by motion channel hammer',
    'chamber_seat': 'chambered cartridge: origin = rim centre on the bore (muzzle -> breech) line, axes = root (-Z toward the muzzle); static, never under bolt / slide',
    'extractor': 'revolver ejector rod + star moving node, child of cylinder (slides rearward, +Z)',
    'rotor': 'barrel cluster, origin on its axis (local Z); extras mineassaultBarrels',
    'sight_fold': 'underbarrel folding sight; origin = hinge, rest = raised; driven by motion channel sight',
    'sight_stowed': 'folded pose of sight_fold, same parent (underbarrel unarmed, unkeyed)',
    'elbow_right': 'right elbow points here (hold pose, not clip-animated); hand axis may lean ~30 deg off it',
    'elbow_left': 'left elbow points here (hold pose, not clip-animated); hand axis may lean ~30 deg off it',
}
assert set(ROLE_HINTS) == ROLE_KEYS


class Report:
    def __init__(self):
        self.errors, self.warnings, self.notes = [], [], []

    def extend(self, other, prefix=''):
        self.errors += [prefix + m for m in other.errors]
        self.warnings += [prefix + m for m in other.warnings]
        self.notes += [prefix + m for m in other.notes]


def pack_of(path):
    """(pack root, namespace) for <pack>/assets/<ns>/...; (None, None) outside a pack."""
    path = Path(os.path.abspath(path))
    for parent in path.parents:
        if parent.parent.name == 'assets' and (parent.parent.parent / 'pack.mcmeta').is_file():
            return parent.parent.parent, parent.name
    return None, None


def location_of(path):
    """`ns:<path under assets/ns/>`; None outside a pack."""
    root, ns = pack_of(path)
    if root is None:
        return None
    return f'{ns}:{Path(os.path.abspath(path)).relative_to(root / "assets" / ns).as_posix()}'


def sibling_packs(pack):
    return sorted(p.parent for p in pack.parent.glob('*/pack.mcmeta'))


def closure(pack):
    """pack + its `requires` closure among its sibling packs."""
    by_id = {pack_id(p): p for p in sibling_packs(pack)}
    out, todo = [pack], list(requires(pack))
    while todo:
        ident = todo.pop()
        if ident in by_id and by_id[ident] not in out:
            out.append(by_id[ident])
            todo += requires(by_id[ident])
    return out


def resolve(pack, location):
    """Java Validator.ownerOfAsset order: own pack, then requires closure, then any sibling. None = missing."""
    if not isinstance(location, str) or ':' not in location:
        return None
    ns, rel = location.split(':', 1)
    for candidate in closure(pack) + sibling_packs(pack):
        path = candidate / 'assets' / ns / rel
        if path.is_file():
            return path
    return None


def png_size(path):
    with open(path, 'rb') as f:
        head = f.read(24)
    if len(head) < 24 or head[:8] != PNG:
        return None
    return int.from_bytes(head[16:20], 'big'), int.from_bytes(head[20:24], 'big')


@functools.lru_cache(maxsize=8)
def definitions(packs_dir, stamp):
    """[(kind, id, pack, data, field, model location)] of every pack in packs_dir; stamp = cache key."""
    out = []
    for pack in sorted(p.parent for p in packs_dir.glob('*/pack.mcmeta')):
        root = pack / 'mineassault'
        for kind in DEF_KINDS:
            for path in sorted(root.glob(f'*/{kind}/**/*.json')):
                try:
                    data = json.loads(path.read_text())
                except (OSError, json.JSONDecodeError):
                    continue
                ns = path.relative_to(root).parts[0]
                ident = f'{ns}:{path.relative_to(root / ns / kind).with_suffix("").as_posix()}'
                for field, value in (('model', data.get('model')), ('heldModel', data.get('heldModel')),
                                     ('look.model', (data.get('look') or {}).get('model'))):
                    if isinstance(value, str):
                        out.append((kind, ident, pack, data, field, value))
    return out


def users(model, stamp=None):
    """[(kind, id, pack, data, field)] for every definition in the sibling packs naming this model. Same stamp =>
    definitions read once."""
    location = location_of(model)
    pack, _ = pack_of(model)
    if location is None:
        return []
    return [(kind, ident, other, data, field)
            for kind, ident, other, data, field, value in definitions(pack.parent, stamp or object())
            if value == location and resolve(other, value) == Path(os.path.abspath(model))]


def durations(gltf, binary):
    """clip name -> last key time (accessor max, else read)."""
    out = {}
    for clip in gltf.get('animations', []):
        last = 0.0
        for sampler in clip.get('samplers', []):
            accessor = gltf['accessors'][sampler['input']]
            if accessor.get('max'):
                last = max(last, float(accessor['max'][0]))
        out[clip.get('name')] = last
    return out


def segments(value):
    return value if isinstance(value, list) else [value]


def clip_refs(data):
    """(where, segment) for gun animations + persistent layers."""
    for action, value in (data.get('animations') or {}).items():
        for i, segment in enumerate(segments(value)):
            yield f'animations.{action}[{i}]', segment
    for name, layer in (data.get('layers') or {}).items():
        for part in ('enter', 'loop', 'exit'):
            if isinstance(layer, dict) and part in layer:
                yield f'layers.{name}.{part}', layer[part]


def node_refs(kind, data):
    """(where, node name) the definition expects in its model."""
    out = []
    if kind == 'guns':
        out += [('hide', n) for n in data.get('hide', [])]
        out += [('roundNodes', n) for n in data.get('roundNodes', {})]
        out += [('shellNodes', n) for n in data.get('shellNodes', {})]
        for magazine, render in (data.get('magazineRender') or {}).items():
            for key in ('hide', 'show'):
                out += [(f'magazineRender.{magazine}.{key}', n) for n in render.get(key, [])]
        if isinstance(data.get('camera'), dict) and 'node' in data['camera']:
            out.append(('camera.node', data['camera']['node']))
        sprint = (data.get('animations') or {}).get('sprint')
        if isinstance(sprint, dict):
            out += [('animations.sprint.nodes', n) for n in sprint.get('nodes', [])]
    if kind in ('guns', 'attachments'):
        for slot, spec in (data.get('slots') or {}).items():
            for attachment, placement in (spec.get('placement') or {}).items():
                for key in ('hide', 'show'):
                    out += [(f'slots.{slot}.placement.{attachment}.{key}', n) for n in placement.get(key, [])]
    if kind == 'magazines':
        out += [('roundNodes', n) for n in data.get('roundNodes', {})]
    return out


def is_arms(path):
    return Path(path).as_posix().endswith('models/arms/player_arms.glb')


def load(path):
    path = Path(path)
    if path.suffix == '.glb':
        parts = chunks(path)
        return json.loads(parts[0][1].decode('utf-8')), parts[1][1] if len(parts) > 1 else b''
    return read_doc(path), None


def buffer_bytes(path):
    """(glTF, buffer 0 bytes): GLB chunk, extras.resourceLocation, data URI or relative URI; b'' without buffers."""
    gltf, binary = load(path)
    if binary is not None or not gltf.get('buffers'):
        return gltf, binary or b''
    buffer = gltf['buffers'][0]
    location = (buffer.get('extras') or {}).get(RESOURCE)
    if location is not None:
        return gltf, Path(resolve(pack_of(path)[0], location)).read_bytes()
    uri = buffer['uri']
    if uri.startswith('data:'):
        return gltf, base64.b64decode(uri.split(',', 1)[1])
    return gltf, (Path(path).parent / uri).read_bytes()


def check_file(path, gltf, binary, report):
    """GemRender: buffers, images, materials, meshes, clips, palette."""
    pack, _ = pack_of(path)
    if gltf.get('asset', {}).get('version') != '2.0':
        report.errors.append('not glTF 2.0')
    for ext in gltf.get('extensionsRequired', []):
        report.warnings.append(f'requires extension {ext}: GemRender may not support it')
    for i, buffer in enumerate(gltf.get('buffers', [])):
        if binary is not None and i == 0 and 'uri' not in buffer:
            if len(binary) < buffer.get('byteLength', 0):
                report.errors.append('GLB binary chunk shorter than buffer 0')
            continue
        location = (buffer.get('extras') or {}).get(RESOURCE)
        if location is None and buffer.get('uri', '').startswith('data:'):
            continue
        if location is None:
            report.errors.append(f'buffer {i} has no extras.{RESOURCE}: the game cannot read it')
        elif pack is not None and resolve(pack, location) is None:
            report.errors.append(f'buffer {i}: file {location} missing')
    images = gltf.get('images', [])
    sizes = {}
    for i, image in enumerate(images):
        name = image.get('name') or f'image {i}'
        location = (image.get('extras') or {}).get(RESOURCE)
        if location is None:
            report.errors.append(f'{name} has no extras.{RESOURCE}: drawn untextured (export with the add-on, or '
                                 'set it to <ns>:textures/...png)')
            continue
        if pack is None:
            continue
        file = resolve(pack, location)
        if file is None:
            report.errors.append(f'{name}: file {location} missing')
            continue
        size = png_size(file)
        if size is None:
            report.errors.append(f'{name}: {location} is not a PNG')
            continue
        sizes[i] = size
        report.notes.append(f'texture {location} {size[0]}x{size[1]}')
    textures = gltf.get('textures', [])
    used = set()
    for i, material in enumerate(gltf.get('materials', [])):
        name = material.get('name') or f'material {i}'
        if 'textureSlot' in (material.get('extras') or {}) and not is_arms(path):
            report.errors.append(f'material {name}: extras.textureSlot is for the player arms only')
        pbr = material.get('pbrMetallicRoughness', {})
        refs = [('baseColorTexture', pbr.get('baseColorTexture')),
                ('metallicRoughnessTexture', pbr.get('metallicRoughnessTexture'))] + \
               [(key, material.get(key)) for key in MAPS]
        for key, ref in refs:
            if ref is None:
                continue
            if ref.get('texCoord', 0):
                report.errors.append(f'material {name}: {key} uses UV map {ref["texCoord"]}; GemRender reads the '
                                     'first UV map only')
            if 'KHR_texture_transform' in ref.get('extensions', {}):
                report.warnings.append(f'material {name}: {key} has a texture transform; the game ignores it')
            texture = textures[ref['index']] if 0 <= ref.get('index', -1) < len(textures) else None
            if texture is None or texture.get('source') is None:
                report.errors.append(f'material {name}: {key} points at no image')
            else:
                used.add(texture['source'])
        if pbr.get('baseColorTexture') is None:
            report.warnings.append(f'material {name} has no base colour texture: drawn in its flat colour')
        cutoff = material.get('alphaCutoff', 0.5)
        if material.get('alphaMode') == 'MASK' and min(abs(cutoff - c) for c in CUTOUTS) > 0.05:
            report.warnings.append(f'material {name}: alpha cutoff {cutoff:.2f} snaps to '
                                   f'{min(CUTOUTS, key=lambda c: abs(cutoff - c)):.1f} in game')
    for i in range(len(images)):
        if i not in used:
            report.warnings.append(f'image {images[i].get("name") or i} is used by no material')
    for mesh in gltf.get('meshes', []):
        for primitive in mesh.get('primitives', []):
            material = primitive.get('material')
            if material is not None and 'TEXCOORD_0' not in primitive.get('attributes', {}) and \
                    (gltf['materials'][material].get('pbrMetallicRoughness') or {}).get('baseColorTexture'):
                report.errors.append(f'mesh {mesh.get("name")}: textured but has no UV map')
    names = [a.get('name') for a in gltf.get('animations', [])]
    for name in names:
        if not name:
            report.errors.append('a clip has no name: no definition can play it')
        elif names.count(name) > 1:
            report.errors.append(f'clip {name} appears {names.count(name)} times')
        elif SUFFIX.match(name):
            report.warnings.append(f'clip {name}: Blender duplicate suffix; definitions name {SUFFIX.match(name)[1]}')
    count = len(gltf.get('nodes', []))
    for clip in gltf.get('animations', []):
        for channel in clip.get('channels', []):
            node = channel.get('target', {}).get('node')
            if node is not None and not 0 <= node < count:
                report.errors.append(f'clip {clip.get("name")}: targets missing node {node}')
    slots = count + sum(len(s.get('joints', [])) for s in gltf.get('skins', []))
    if slots > 256:
        report.errors.append(f'GemRender palette {slots} > 256 (nodes + joints)')
    named = [n.get('name') for n in gltf.get('nodes', []) if n.get('name')]
    for name in sorted({n for n in named if named.count(n) > 1}):
        report.warnings.append(f'node name {name} used {named.count(name)} times: definitions reach the first only')
    return sizes


def check_roles(gltf, report):
    """Role vocabulary without a definition (model no definition uses); duplicate node names (loader: unreadable)."""
    names = [n.get('name') for n in gltf.get('nodes', []) if n.get('name')]
    for name in sorted({n for n in names if names.count(n) > 1}):
        report.errors.append(f'{name}: duplicate glTF node name (game loader rejects the model)')
    for node in gltf.get('nodes', []):
        extras = node.get('extras') if isinstance(node.get('extras'), dict) else {}
        role, interface = extras.get(ROLE), extras.get(INTERFACE)
        where = node.get('name') or '(unnamed node)'
        if role is None:
            if interface is not None:
                report.errors.append(f'{where}: {INTERFACE} without {ROLE}')
            continue
        if role not in ROLE_KEYS:
            report.errors.append(f'{where}: unknown role {role!r}')
        elif role in REPEATABLE_ROLES and not interface:
            report.errors.append(f'{where}: role {role} needs an interface id')
        elif role not in REPEATABLE_ROLES and interface:
            report.errors.append(f'{where}: role {role} takes no interface')
        if role in FRAME_ROLES and 'mesh' in node:
            report.errors.append(f'{where}: frame role {role} on a mesh (use an empty)')
        if role == 'sight_lens' and 'mesh' not in node:
            report.errors.append(f'{where}: sight_lens must be the lens mesh')


def check_model(path, stamp=None):
    path = Path(os.path.abspath(path))
    report = Report()
    try:
        gltf, binary = load(path)
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        report.errors.append(f'unreadable: {exc}')
        return report
    pack, _ = pack_of(path)
    if pack is None:
        report.warnings.append('not inside <pack>/assets/<ns>/: textures and definitions not checked')
    sizes = check_file(path, gltf, binary, report)
    durations_by_clip = durations(gltf, binary)
    nodes = {n.get('name') for n in gltf.get('nodes', []) if n.get('name')}
    fixed = {n.get('name') for n in gltf.get('nodes', []) if n.get('name') and 'matrix' in n}
    base = next(((m.get('pbrMetallicRoughness') or {}).get('baseColorTexture') for m in gltf.get('materials', [])
                 if (m.get('pbrMetallicRoughness') or {}).get('baseColorTexture')), None)
    glow = next((m.get('emissiveTexture') for m in gltf.get('materials', [])
                 if (m.get('pbrMetallicRoughness') or {}).get('baseColorTexture')), None)

    def image_size(ref):
        if ref is None:
            return None
        return sizes.get(gltf['textures'][ref['index']].get('source'))

    found = users(path, stamp) if pack is not None else []
    if not found:
        check_roles(gltf, report)
        gun = path.with_name(path.name[:-len('_barrel.glb')] + '.glb') if path.name.endswith('_barrel.glb') else None
        owners = [ident for kind, ident, *_ in users(gun, stamp) if kind == 'guns'] if gun and gun.is_file() else []
        if owners:
            report.notes.append(f'barrel item model of {", ".join(owners)} (part / spare barrel items)')
        elif pack is not None:
            report.notes.append('no definition in these packs uses this model')
    for kind, ident, owner, data, field in found:
        where = f'{kind[:-1]} {ident}: '
        report.notes.append(f'used by {kind[:-1]} {ident} ({field})')
        if field != 'model':
            continue
        if kind == 'motions':
            report.errors += [where + m for m in inspect_motion_metadata(kind, ident, owner, data)]
            continue
        if kind != 'rounds':
            report.errors += [where + m for m in inspect(kind, ident, owner, data)]
            report.errors += [where + m for m in inspect_motion_metadata(kind, ident, owner, data)]
        for at, node in node_refs(kind, data):
            if node not in nodes:
                report.errors.append(f"{where}{at}: node '{node}' not in model")
            elif node in fixed and at.split('.')[-1] in ('hide', 'show'):
                report.errors.append(f"{where}{at}: node '{node}' has a matrix (not posable; hide ignored) => TRS")
        for at, segment in clip_refs(data) if kind == 'guns' else ():
            clip = segment.get('clip')
            if clip == '*' or clip.startswith('@motion/'):  # another motion's clip: game loader checks the window
                continue
            if clip not in durations_by_clip:
                report.errors.append(f"{where}{at}: clip '{clip}' not in model {sorted(durations_by_clip)}")
            elif segment.get('end', 0) > durations_by_clip[clip] + 1e-3:
                report.warnings.append(f"{where}{at}: ends {segment['end'] - durations_by_clip[clip]:.4f} s after "
                                       f"clip {clip}: last frame held")
        if kind == 'guns':
            errors, warnings = iron_sight(path, data)
            # Shipped (content/client) guns gate on it; converted test content only reports.
            (report.errors if shipped(owner) else report.warnings).extend(where + 'iron sight: ' + m for m in errors)
            report.warnings += [where + 'iron sight: ' + m for m in warnings]
            (report.errors if shipped(owner) else report.warnings).extend(where + m for m in grip_rolls(path, data))
            report.warnings += [where + m for m in grip_reach(path, data)]
            report.warnings += [where + m for m in butt_problems(path, data)]
            rig_errors, rig_warnings = gun_rig(path, data)
            (report.errors if shipped(owner) else report.warnings).extend(where + m for m in rig_errors)
            report.warnings += [where + m for m in rig_warnings]
            report.notes.append(f'{where}third person set {pose_set(data, "butt" in roles_of(gltf))}')
            barrel = path.with_name(path.stem + '_barrel.glb')
            report.notes.append(f'{where}barrel item model ' + (barrel.name if barrel.is_file() else
                                                                'none of its own (part item: first family member with one, else flat; tools/barrel_models.py)'))
        for skin in data.get('skins', []):
            for key, ref in (('texture', base), ('glow', glow or base)):
                if key not in skin:
                    continue
                file = resolve(owner, skin[key])
                if file is None:
                    report.errors.append(f'{where}skins {skin.get("name")}: {key} {skin[key]} missing')
                    continue
                expected = image_size(ref)
                if expected is not None and png_size(file) != expected:
                    report.errors.append(f'{where}skins {skin.get("name")}: {key} size {png_size(file)} != glTF '
                                         f'image {expected}')
    return report


def shipped(pack):
    """Pack under content/packs or linked from content/client."""
    content = Path(__file__).resolve().parents[2] / 'content'
    pack = Path(pack).resolve()
    client = content / 'client'
    return pack.parent == (content / 'packs').resolve() or (
        client.is_dir() and pack in {p.resolve() for p in client.iterdir()})


# gun_rig, mm / mrad: fist end (grip_right) to the trigger (mesh bounds, else node); iron line yaw vs the bore
TRIGGER_WARN, TRIGGER_ERROR = 50.0, 100.0
PULL_SIDE = 10.0  # mm: grab beyond this off the bore plane = that side (MotionBinding WORK_SIDE)
YAW_ERROR = 3.0
OFFSET_SIGHTS = 5.0  # mm eye beside the bore
MOVING_PARTS = ('bolt', 'charging_handle', 'selector', 'safety', 'mag_release', 'slide', 'hammer', 'extractor')
# chamber_seat, mm: off the bore line; (muzzle -> seat) - def barrelLength; eject behind the seat; share of the case ever
# seen (`case_view`) below which nothing shows
SEAT_OFF = 1.5
SEAT_BARREL = (-40.0, 100.0)
SEAT_EJECT = (-15.0, 150.0)
SEAT_HIDDEN, SEAT_PARTIAL = 0.12, 0.35
# parents a static seat never rides
SEAT_NEVER_UNDER = ('bolt', 'slide', 'charging_handle', 'pump', 'chamber', 'cylinder', 'hammer', 'trigger', 'selector', 'safety',
                    'mag_release', 'mag_drop', 'held_round', 'extractor', 'feed_cover')
# carried back with the extracting case
CASE_CARRIERS = ('bolt', 'slide', 'charging_handle')


def gun_rig(path, data):
    """(errors, warnings): right fist off the trigger; fire modes > 1 without selector data (role + op + detents);
    moving part role / `jiggle` node without mesh; `extractor` off the cylinder; `chamber_seat` placement; pull-hand override on the far side's grab; iron line yawed off the bore (frame on a hood ear: picture centred, line not)."""
    import numpy as np
    errors, warnings = [], []
    if 'animationFamily' not in data:
        return errors, warnings
    gltf = gltf_model.Gltf(path, *buffer_bytes(path))
    world = gltf.world()
    mm = reference.metres_per_unit(data) * 1000
    roles = {}
    for slot in range(len(gltf.nodes)):
        extras = gltf.extras(slot) or {}
        if extras.get(ROLE) and 'mineassaultInterface' not in extras:
            roles.setdefault(extras[ROLE], slot)
    to_root = np.linalg.inv(world[roles['root']]) if 'root' in roles else np.eye(4)
    for key in ('roundNodes', 'shellNodes'):
        fixed = [n['name'] for n in gltf.nodes if n.get('name') in (data.get(key) or {}) and 'matrix' in n]
        if fixed:
            errors.append(f'{key} {fixed}: matrix nodes never hide (gun-edit trs)')
    names = [n.get('name') for n in gltf.nodes]
    for name in data.get('jiggle') or {}:
        meshed = lambda i: 'mesh' in gltf.nodes[i] or any(map(meshed, gltf.nodes[i].get('children', ())))
        if name in names and not meshed(names.index(name)):
            errors.append(f'jiggle {name}: no mesh under it (client throws on the first draw)')
    if 'trigger' in roles and 'grip_right' in roles:
        fist = (to_root @ world[roles['grip_right']])[:3, 3] * mm
        points = gltf.subtree_points(roles['trigger'], world, frame=world[roles['root']], used=True) * mm \
            if 'root' in roles else np.zeros((0, 3))
        meshed = len(points) and np.ptp(points[:, 2]) < 150
        if meshed:
            gap = float(np.linalg.norm(fist - np.clip(fist, points.min(0), points.max(0))))
        else:
            gap = float(np.linalg.norm(fist - (to_root @ world[roles['trigger']])[:3, 3] * mm))
        what = 'trigger' if meshed else 'meshless trigger node (node or fist misplaced)'
        if gap > TRIGGER_ERROR:
            errors.append(f'right fist {gap:.0f} mm off the {what} (gun-edit grip-trigger / frame trigger)')
        elif gap > TRIGGER_WARN:
            warnings.append(f'right fist {gap:.0f} mm off the {what}')
    modes = data.get('fireModes', [])
    lever = (gltf.extras(roles['selector']) or {}) if 'selector' in roles else {}
    if len(modes) > 1 and not ('selector' in data.get('operations', []) and 'mineassaultDetents' in lever):
        warnings.append(f'fire modes {modes}: selector not rigged (role selector + op + mineassaultDetents; '
                        f'gun-edit selector / selector-data)')
    elif 'mineassaultDetents' in lever and not lever.get('mineassaultPaddles'):
        warnings.append('selector: no paddle (fused or atypical lever): lever turns, no hand on it')
    for role, grab in (('charging_handle', 'charging_grab'), ('bolt', 'bolt_grab')):
        if role not in roles or grab not in roles:
            continue
        x = float((to_root @ world[roles[grab]])[0, 3] * mm)
        extras = gltf.extras(roles[role]) or {}
        if extras.get('mineassaultTriggerPull') and x < -PULL_SIDE:
            warnings.append(f'{role} mineassaultTriggerPull, {grab} {x:+.0f} mm left: trigger hand reaches across '
                            f'(drop it: support hand pulls)')
        if extras.get('mineassaultSupportPull') and x > PULL_SIDE:
            warnings.append(f'{role} mineassaultSupportPull, {grab} {x:+.0f} mm right: support hand reaches across')
    for role in MOVING_PARTS:
        if role in roles and not len(gltf.subtree_points(roles[role], world, used=True)):
            warnings.append(f'{role}: no mesh under the role node (moves nothing visible)')
    if 'extractor' in roles and ('cylinder' not in roles or roles['cylinder'] not in gltf.ancestors(roles['extractor'])):
        errors.append('extractor: not under the cylinder (gun-edit reparent)')
    if 'chamber_seat' in roles:
        seat_errors, seat_warnings = chamber_seat(gltf, data, roles, world, mm, pack_of(path)[0])
        errors += seat_errors
        warnings += seat_warnings
    found = irons.check_model(gltf, data, mm / 1000)
    if found and abs(found[0].get('yaw_mrad') or 0.0) > YAW_ERROR:
        report = found[0]
        message = f"iron line yaw {report['yaw_mrad']:+.1f} mrad off the bore"
        if abs(report.get('side_mm') or 0.0) > OFFSET_SIGHTS:  # sights beside the bore (EM-2): toe-in by design
            warnings.append(f"{message}, eye {report['side_mm']:+.1f} mm beside it (offset sights)")
        else:
            errors.append(message + ' (frame on a hood ear? gun-edit irons)')
    return errors, warnings


def chamber_seat(gltf, data, roles, world, mm, pack):
    """(errors, warnings) of a gun's `chamber_seat`. Errors: off the bore line, axes not root's, under a moving part or
    a hidden node. Warnings (placement heuristics, review): vs barrelLength, vs `eject`, chambered case never seen."""
    import numpy as np
    errors, warnings = [], []
    if any(r not in roles for r in ('root', 'muzzle', 'breech')):
        return ['chamber_seat: needs root, muzzle and breech'], warnings
    to_root = np.linalg.inv(world[roles['root']])
    at = lambda r: (to_root @ world[roles[r]])[:3, 3] * mm
    seat, muzzle, breech = at('chamber_seat'), at('muzzle'), at('breech')
    back = (breech - muzzle) / np.linalg.norm(breech - muzzle)
    along = float((seat - muzzle) @ back)
    off = float(np.linalg.norm(seat - muzzle - along * back))
    if 'mesh' in gltf.nodes[roles['chamber_seat']]:
        errors.append('chamber_seat: frame carries a mesh (use an empty)')
    if along <= 0:
        errors.append('chamber_seat ahead of the muzzle (-Z must point at it)')
    if off > SEAT_OFF:
        errors.append(f'chamber_seat {off:.1f} mm off the bore line (gun-edit chamber-seat)')
    axes = (to_root @ world[roles['chamber_seat']])[:3, :3]
    if not np.allclose(axes / np.linalg.norm(axes, axis=0), np.eye(3), atol=0.02):
        errors.append('chamber_seat: axes are not the root axes')
    ancestors = list(gltf.ancestors(roles['chamber_seat']))[1:]
    under = [r for r in SEAT_NEVER_UNDER if roles.get(r) in ancestors]
    if under:
        errors.append(f'chamber_seat under moving part {under} (static frame under the root)')
    hidden = set(data.get('hide', [])) | set(data.get('roundNodes', {})) | set(data.get('shellNodes', {}))
    if any(gltf.nodes[a].get('name') in hidden for a in ancestors):
        errors.append('chamber_seat under a hideable node')
    barrel = (data.get('ballistics') or {}).get('barrelLength')
    if barrel and not SEAT_BARREL[0] <= along - barrel <= SEAT_BARREL[1]:
        warnings.append(f'chamber_seat {along:.0f} mm from the muzzle, barrelLength {barrel} mm ({along - barrel:+.0f}, '
                        f'expected {SEAT_BARREL[0]:+.0f} .. {SEAT_BARREL[1]:+.0f})')
    if 'eject' in roles:
        behind = float((at('eject') - seat) @ back)
        if not SEAT_EJECT[0] <= behind <= SEAT_EJECT[1]:
            warnings.append(f'eject {behind:+.0f} mm behind chamber_seat (expected {SEAT_EJECT[0]:+.0f} .. '
                            f'{SEAT_EJECT[1]:+.0f})')
    if data.get('roundNodes') and 'cylinder' in roles:
        warnings.append('chamber_seat on a cylinder gun: roundNodes own its rounds')
    # open bolt: nothing chambered at rest => not judged
    if data.get('action') != 'open' and pack is not None and not errors:
        from malib import stroke
        dims = stroke.cartridge(pack.parent, data) if stroke.CATALOGUE.is_file() else None  # no WFLib checkout
        if dims is not None:
            seen = case_view(gltf, data, roles, world, mm, seat, dims, enough=SEAT_HIDDEN)['best']
            if seen < SEAT_HIDDEN:
                warnings.append(f'chambered case never seen ({seen:.0%} at best): cut a port / bolt (gun-edit port, '
                                'bolt-body)')
    return errors, warnings


def case_view(gltf, data, roles, world, mm, rim, dims, steps=6, enough=None):
    """Share of the case surface facing the viewer with a clear line of sight while it rides rearward from `rim` (root
    mm), `bolt` / `slide` / `charging_handle` carried with it: best over views from the ejection side, side + up + back
    and above -> {best, at (ride mm), side (best straight from the side)}. `enough`: stop once `best` reaches it."""
    import numpy as np
    from malib import magwell, stroke
    to_root = np.linalg.inv(world[roles['root']])
    point = lambda r: (to_root @ world[roles[r]])[:3, 3] * mm
    back = point('breech') - point('muzzle')
    back /= np.linalg.norm(back)
    drawn = set(data.get('hide', [])) | set(data.get('roundNodes', {})) | set(data.get('shellNodes', {}))
    gone = {i for i, n in enumerate(gltf.nodes) if n.get('name') in drawn}
    gone |= {roles[r] for r in ('held_round', 'mag_drop') if r in roles}
    gone = {d for s in gone for d in gltf.descendants(s)}
    carried = {d for r in CASE_CARRIERS if r in roles for d in gltf.descendants(roles[r])} - gone
    mesh = set(gltf.descendants(roles['root']))
    every = set(range(len(gltf.nodes)))
    static = magwell.triangles(gltf, world[roles['root']], mm, skip=every - mesh | gone | carried)
    moving = magwell.triangles(gltf, world[roles['root']], mm, skip=every - carried)
    out = np.array([1.0, 0, 0])
    if 'eject' in roles:
        out = (to_root @ world[roles['eject']])[:3, 0]
    out = out - (out @ back) * back
    out /= np.linalg.norm(out)
    up = np.array([0.0, 1, 0])
    views = [out, out + 0.55 * up + 0.55 * back, out + 0.8 * up] + ([up + 0.3 * out] if out[1] > -0.5 else [])
    case, radius = dims['case'], dims['case_d'] / 2 + 0.2
    behind = float((point('eject') - rim) @ back) if 'eject' in roles else case
    best, where, side = 0.0, 0.0, 0.0
    for ride in np.linspace(0, np.clip(behind, case, 1.6 * case), steps):
        tris = np.concatenate([static, moving + back * ride])
        for k, view in enumerate(views):
            view = view / np.linalg.norm(view)
            face = view - (view @ back) * back
            face /= np.linalg.norm(face)
            tangent = np.cross(back, face)
            points = np.array([rim + back * ride - back * s + radius * (np.cos(a) * face + np.sin(a) * tangent)
                               for s in np.linspace(0.05, 0.95, 10) * case for a in np.radians((-60, -30, 0, 30, 60))])
            u = np.cross(view, back)
            u /= np.linalg.norm(u)
            v = np.cross(view, u)
            near = np.ones(len(tris), bool)
            for axis in (u, v):
                a, p = tris @ axis, points @ axis
                near &= (a.max(1) >= p.min()) & (a.min(1) <= p.max())
            near &= (tris @ view).max(1) >= (points @ view).min()
            seen = float((~np.isfinite(stroke.first_hit(tris[near], points + 0.05 * view, view))).mean()) \
                if near.any() else 1.0
            if seen > best:
                best, where = seen, float(ride)
            if k == 0:
                side = max(side, seen)
        if enough is not None and best >= enough:
            break
    return {'best': best, 'at': where, 'side': side}


def iron_sight(path, data):
    """irons.problems of the gun's iron line at its reference pose; none without sight_rear + sight_front."""
    found = irons.check_model(gltf_model.Gltf(path, *buffer_bytes(path)), data, reference.metres_per_unit(data))
    return ([], []) if found is None else irons.problems(found[0])


def roles_of(gltf):
    return {(n.get('extras') or {}).get(ROLE) for n in gltf.get('nodes', []) if isinstance(n.get('extras'), dict)}


def pose_set(data, butt):
    """PoseSets.of: `thirdPerson.animation`, else `pose.hold`, else no butt => pistol."""
    named = (data.get('thirdPerson') or {}).get('animation')
    if named:
        return named
    hold = (data.get('pose') or {}).get('hold')
    return 'pistol_default' if (hold == 'pistol' if hold else not butt) else 'rifle_default'


def butt_problems(path, data):
    from malib import butt
    return butt.problems(butt.load(path), data)


def grip_reach(path, data):
    """Grips at rest vs arm length, hip + ADS: past REACH_SLIDE beyond reach => shoulder dragged toward the gun.
    Asset issue: grip / model scale, never the stance."""
    import numpy as np
    from malib import armsolve, preview
    if 'animationFamily' not in data:
        return []
    gltf = gltf_model.Gltf(path, *buffer_bytes(path))
    world = gltf.world()
    at = {(gltf.extras(i) or {}).get(ROLE): world[i][:3, 3] for i in range(len(gltf.nodes))}
    if 'cheek' not in at or 'grip_right' not in at:
        return []
    pistol = preview.pistol_hold(path, data)
    mpu = reference.metres_per_unit(data)
    pocket = armsolve.pocket(pistol, ((data.get('pose') or {}).get('hip') or {}).get('offset', [0, 0, 0]))
    out = []
    for name, ads in (('hip', 0.0), ('ADS', 1.0)):
        view = armsolve.view(at['cheek'], at.get('butt', at['grip_right']), mpu, pocket, ads, at['grip_right'] if pistol else None)
        for side, left in (('right', False), ('left', True)):
            if f'grip_{side}' not in at:
                continue
            reach = np.linalg.norm(view[:3, :3] @ at[f'grip_{side}'] + view[:3, 3] - armsolve.rest_shoulder(left, ads, pistol))
            past = reach - ARM_REACH
            if past > REACH_SLIDE:
                out.append(f'grip_{side} {name} {past:.2f} m past arm reach: shoulder dragged toward the gun')
    return out


def grip_rolls(path, data):
    """Grip frames vs the contacts of every `animationFamily` motion bound: `rig.grip_roll` past GRIP_ROLL."""
    from malib import preview
    if 'animationFamily' not in data:
        return []
    grips = rig.grip_frames(gltf_model.Gltf(path, *buffer_bytes(path)), ROLE)
    bound = preview.motions(path, data)
    off = {}
    for pack, _, motion in bound.values():
        contacts = rig.grip_frames(gltf_model.Gltf(resolve(pack, motion['model'])), 'mineassaultMotionContact')
        for role in sorted(grips.keys() & contacts.keys()):
            roll = rig.grip_roll(contacts[role], grips[role])
            if abs(roll) > GRIP_ROLL:
                off.setdefault((role, round(roll)), []).append(motion['action'])
    return [f'{role} rolled {roll:+d} deg about +Y off the motion contact ({len(actions)} of {len(bound)} actions) '
            f'=> `ma.py grip-roll`' for (role, roll), actions in off.items()]


def check_pose_set(path):
    """Java PoseSets.problems top level; clip contents (nodes, interpolation, extras): `--game`."""
    report = Report()
    try:
        gltf, _ = load(path)
    except (OSError, ValueError, KeyError) as exc:
        report.errors.append(f'unreadable: {exc}')
        return report
    clips = [a.get('name', '') for a in gltf.get('animations') or []]
    if not clips:
        report.errors.append("no 'animations'")
        return report
    if len({name.lower() for name in clips}) != len(clips):
        report.errors.append('clip names collide ignoring case')
    for name in POSE_REQUIRED:
        if name not in clips:
            report.errors.append(f"missing clip '{name}'")
    report.notes.append(f'pose set clips: {", ".join(sorted(clips))}')
    return report


def pack_models(pack):
    """Every model a definition of this pack names, plus every model file in the pack."""
    out = set()
    for kind in DEF_KINDS:
        for path in (pack / 'mineassault').glob(f'*/{kind}/**/*.json'):
            try:
                data = json.loads(path.read_text())
            except (OSError, json.JSONDecodeError):
                continue
            for value in (data.get('model'), data.get('heldModel'), (data.get('look') or {}).get('model')):
                file = resolve(pack, value)
                if file is not None:
                    out.add(file)
    out.update(p for p in (pack / 'assets').glob('*/models/**/*') if p.suffix in ('.glb', '.gltf'))
    return sorted(out)


def check(paths):
    """{path: Report} for model files and pack folders."""
    out, stamp = {}, object()
    for raw in paths:
        path = Path(os.path.abspath(raw))
        if path.is_dir() and (path / 'pack.mcmeta').is_file():
            for model in pack_models(path):
                out[model] = check_model(model, stamp)
            for pose in sorted(path.glob('assets/*/animations/**/*.glb')):
                out[pose] = check_pose_set(pose)
        elif path.suffix == '.glb' and 'animations' in path.parts:
            out[path] = check_pose_set(path)
        else:
            out[path] = check_model(path, stamp)
    return out


def java_env():
    """Environment with a JDK for gradle. Flatpak Blender: no `java` in the sandbox => the host's through /run/host
    (21 first), else ~/.jdks."""
    env = dict(os.environ)
    if env.get('JAVA_HOME') or shutil.which('java'):
        return env
    roots = sorted(Path('/run/host/usr/lib/jvm').glob('java-*'), key=lambda p: ('-21-' not in p.name, p.name)) + \
        sorted((Path.home() / '.jdks').glob('*'))
    home = next((p for p in roots if (p / 'bin/java').is_file()), None)
    if home is not None:
        env['JAVA_HOME'] = str(home)
    return env


def game_check(pack, repo):
    """Real loader over pack + requires closure: problems ([] = clean). Gradle in the MineAssault repo."""
    pack = Path(os.path.abspath(pack))
    with tempfile.TemporaryDirectory(prefix='ma-check-') as temp:
        packs, out = Path(temp) / 'packs', Path(temp) / 'problems.txt'
        packs.mkdir()
        for member in closure(pack):
            os.symlink(member, packs / member.name)
        result = subprocess.run([str(repo / 'gradlew'), '-q', 'test', '--tests', '*PackCheckTest',
                                 f'-PcheckPacks={packs}', f'-PcheckPacksOut={out}', '--offline'],
                                cwd=repo, capture_output=True, text=True, env=java_env())
        problems = out.read_text().splitlines() if out.is_file() else []
        if result.returncode and not problems:
            raise RuntimeError('gradle failed:\n' + result.stdout[-4000:] + result.stderr[-4000:])
        return problems
