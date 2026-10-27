"""TACZ pack/jar -> reviewable MAPack candidate, reviewed preview corrections, motion target frames."""
import hashlib
import json
import math

import numpy as np
from pathlib import Path
import sys

from mapack_conversion import UPSTREAM, run_candidate
from glb_format import read_doc, replace_doc
from malib import rails
from malib.vudu import overlay as apply_vudu_overlay

ROOT = Path(__file__).resolve().parents[2]
TACZ_RECOIL_BOOST = 2.5
# User 2026-10-05: belt-chain FN MG (no magazine). Loose M13 belt segment: 50 rounds, ~3.6 g/link; up to 4 linked.
BELT_GUN = 'fn_evolys'
BELT_ID = 'tz_tacz:mag/7.62x51_belt'
BELT = {'calibre': 'wflib:7.62x51', 'capacity': 50, 'feed': 'belt', 'maxLinks': 4, 'massKg': 0.18}
MOTION_SPECS = Path(__file__).resolve().parent / 'specs'
# User 2026-10-20: MG quick-change barrels. Rapid 200 rpm x 2 min ~ 350 degC (change due); sustained 85 rpm steady
# < 300 degC. Minigun: 6 barrels share the heat, fixed.
BARRELS = {
    'm249': {'type': 'tz_tacz:m249', 'perShot': 1.2, 'tau': 150, 'swap': {'self': 6, 'coop': 2.5}},
    'fn_evolys': {'type': 'tz_tacz:fn_evolys', 'perShot': 1.5, 'tau': 150, 'swap': {'self': 6, 'coop': 2.5}},
    'minigun': {'perShot': 0.4, 'tau': 120},
}


def scale_recoil_curves(definition: dict, factor: float) -> int:
    """Scale only imported per-shot TACZ pitch/yaw values; return the number of scalar keys changed."""
    recoil = definition.get('recoil')
    if not isinstance(recoil, dict):
        return 0
    changed = 0
    for axis in ('pitch', 'yaw'):
        for key in recoil.get(axis, []):
            if not isinstance(key.get('value'), list) or len(key['value']) != 2:
                raise ValueError(f'recoil.{axis}: expected a two-value curve key')
            key['value'] = [value * factor for value in key['value']]
            changed += 2
    return changed


def reversed_animation(animation: dict | list[dict]) -> dict | list[dict]:
    """Reverse segment order and playback direction while retaining clip bounds and per-segment settings."""
    segments = animation if isinstance(animation, list) else [animation]
    if not segments or not all(isinstance(segment, dict) for segment in segments):
        raise ValueError('animation must be a segment object or non-empty segment list')
    reversed_segments = []
    for segment in reversed(segments):
        playback = dict(segment)
        playback['reverse'] = not bool(segment.get('reverse', False))
        reversed_segments.append(playback)
    return reversed_segments if isinstance(animation, list) else reversed_segments[0]


def apply_tacz_reverse_unequip(definition: dict) -> bool:
    """Use equip clips backward for TACZ takedown actions; empty draw has its own reversed fallback when present."""
    animations = definition.get('animations')
    if not isinstance(animations, dict) or 'draw' not in animations:
        return False
    animations['takedown'] = reversed_animation(animations['draw'])
    if 'drawEmpty' in animations:
        animations['takedownEmpty'] = reversed_animation(animations['drawEmpty'])
    else:
        animations.pop('takedownEmpty', None)
    return True


def set_reviewed_viewmodel_z(definition: dict, expected: float, target: float) -> float:
    """Change only the reviewed base Z value, and refuse to apply after the source transform drifts."""
    base_translation = definition.get('viewmodel', {}).get('base', {}).get('translate')
    if not isinstance(base_translation, list) or len(base_translation) != 3:
        raise ValueError('viewmodel.base.translate must contain three coordinates')
    source_z = float(base_translation[2])
    if abs(source_z - expected) > 0.01:
        raise ValueError(f'viewmodel.base.translate[2] changed from reviewed {expected} ({source_z})')
    base_translation[2] = target
    return source_z


def set_reviewed_hip_z_offset(definition: dict, target: float) -> list[float]:
    """Apply the reviewed per-gun hip-only view offset while preserving x/y and schema bounds."""
    pose = definition.setdefault('pose', {})
    hip = pose.setdefault('hip', {})
    current = hip.get('offset', [0.0, 0.0, 0.0])
    if not isinstance(current, list) or len(current) != 3:
        raise ValueError('pose.hip.offset must contain three coordinates')
    source = [float(value) for value in current]
    if abs(source[2]) > 0.001:
        raise ValueError(f'pose.hip.offset[2] changed from reviewed 0.0 ({source[2]})')
    if abs(target) > 0.1:
        raise ValueError('pose.hip.offset[2] must stay within the 0.1 m schema limit')
    hip['offset'] = [source[0], source[1], target]
    return source


def reviewed_base_rotation(definition: dict, expected: list[float]) -> list[float]:
    """Keep the TACZ-authored base orientation; reject unexpected global roll changes."""
    base_rotation = definition.get('viewmodel', {}).get('base', {}).get('rotate')
    if not isinstance(base_rotation, list) or len(base_rotation) != 3:
        raise ValueError('viewmodel.base.rotate must contain three coordinates')
    source_rotation = [float(angle) for angle in base_rotation]
    if any(abs(actual - reviewed) > 0.01 for actual, reviewed in zip(source_rotation, expected)):
        raise ValueError(f'viewmodel.base.rotate changed from reviewed {expected} ({source_rotation})')
    return source_rotation


def upright_spas_ads_markers(model: dict) -> dict[str, float]:
    """Remove the reviewed roll from both meshless SPAS ADS frames; preserve their positions and sight direction."""
    expected_rolls = {'sight_aim': -37.5, 'socket_iron_view': -37.5}
    source_rolls = {}
    nodes = model.get('nodes', [])
    for name, expected_roll in expected_rolls.items():
        matches = [node for node in nodes if node.get('name') == name]
        if len(matches) != 1:
            raise ValueError(f'expected one {name} node, found {len(matches)}')
        node = matches[0]
        if 'mesh' in node:
            raise ValueError(f'{name} must remain meshless; refusing to alter model geometry')
        rotation = node.get('rotation', [0.0, 0.0, 0.0, 1.0])
        if not isinstance(rotation, list) or len(rotation) != 4:
            raise ValueError(f'{name}.rotation must be a quaternion')
        x, y, z, w = (float(value) for value in rotation)
        if abs(x) > 1e-3 or abs(y) > 1e-3 or abs(w) < 1e-4:
            raise ValueError(f'{name} has unexpected non-roll rotation {rotation}')
        source_roll = 2.0 * math.degrees(math.atan2(z, w))
        if abs(source_roll - expected_roll) > 0.05:
            raise ValueError(f'{name} roll changed from reviewed {expected_roll} degrees ({source_roll})')
        node['rotation'] = [0.0, 0.0, 0.0, 1.0]
        source_rolls[name] = source_roll
    return source_rolls


def record_glb_rewrite(mapack: Path, relative_model: str) -> str:
    """Update candidate conversion provenance after a deliberate GLB JSON-only overlay."""
    report_path = mapack.parent / 'reports/glb-conversion.json'
    model_path = mapack / relative_model
    report = json.loads(report_path.read_text())
    row = report['models'][relative_model]
    packed_model = model_path.read_bytes()
    report['glbBytes'] += len(packed_model) - row['bytes']
    row['sha256'] = hashlib.sha256(packed_model).hexdigest()
    row['bytes'] = len(packed_model)
    report_path.write_text(json.dumps(report, indent=2) + '\n')
    return row['sha256']


def apply_tacz_preview_corrections(mapack: Path) -> list[dict]:
    """Apply approved review overlays inside this incoming candidate only."""
    pack = mapack / 'tacz' / 'tacz_default_gun'
    changes = []
    recoil_scalars = 0
    reversed_unequip = 0
    gun_dir = pack / 'mineassault/tz_tacz/guns/gun'
    for gun_path in sorted(gun_dir.glob('*.json')):
        definition = json.loads(gun_path.read_text())
        recoil_scalars += scale_recoil_curves(definition, TACZ_RECOIL_BOOST)
        if apply_tacz_reverse_unequip(definition):
            reversed_unequip += 1
        gun_path.write_text(json.dumps(definition, separators=(',', ':')) + '\n')
    if recoil_scalars:
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definitions': 'guns/gun/*.json',
                        'field': 'recoil.pitch/yaw[].value', 'multiplier': TACZ_RECOIL_BOOST,
                        'scalarValues': recoil_scalars,
                        'reason': 'user-approved TACZ-only recoil boost; calibrate in-game'})
    if reversed_unequip:
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definitions': 'guns/gun/*.json',
                        'field': 'animations.takedown/takedownEmpty', 'fromAction': 'draw/drawEmpty',
                        'direction': 'reverse', 'gunCount': reversed_unequip,
                        'reason': 'user-requested TACZ unequip playback reverses the corresponding equip clip'})

    spas_path = pack / 'mineassault/tz_tacz/guns/gun/spas_12.json'
    if spas_path.is_file():
        definition = json.loads(spas_path.read_text())
        reviewed_base_rotation(definition, [0.0, -90.0, 0.0])
        rotate = definition.get('viewmodel', {}).get('aim', {}).get('rotate')
        if not isinstance(rotate, list) or len(rotate) != 3:
            raise ValueError(f'{spas_path}: expected a three-axis ADS rotation before applying the upright correction')
        source_roll = float(rotate[2])
        if abs(source_roll - 37.5) > 0.01:
            raise ValueError(f'{spas_path}: ADS roll changed from the reviewed 37.5-degree source frame ({source_roll})')
        rotate[2] = 0.0
        spas_path.write_text(json.dumps(definition, separators=(',', ':')) + '\n')
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'guns/gun/spas_12.json',
                        'field': 'viewmodel.aim.rotate[2]', 'from': source_roll, 'to': 0.0,
                        'reason': 'ADS-only upright correction; preserve upright source base for hip; sight and impacts require in-client retest'})
        spas_model_rel = 'tacz/tacz_default_gun/assets/tz_tacz/models/gun/spas_12.glb'
        spas_model_path = mapack / spas_model_rel
        if not spas_model_path.is_file():
            raise ValueError(f'{spas_model_path}: converted SPAS model is missing')
        spas_model = read_doc(spas_model_path)
        marker_rolls = upright_spas_ads_markers(spas_model)
        spas_model_path.write_bytes(replace_doc(spas_model_path, spas_model))
        model_sha = record_glb_rewrite(mapack, spas_model_rel)
        for marker_name, marker_roll in marker_rolls.items():
            changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'assets/tz_tacz/models/gun/spas_12.glb',
                            'field': f'nodes[{marker_name}].rotation', 'fromRollDegrees': marker_roll,
                            'to': [0.0, 0.0, 0.0, 1.0], 'sha256': model_sha,
                            'reason': 'remove roll from meshless ADS marker; preserve its point and sight direction'})

    taurus_path = pack / 'mineassault/tz_tacz/guns/gun/taurus500.json'
    if taurus_path.is_file():
        definition = json.loads(taurus_path.read_text())
        source_z = set_reviewed_viewmodel_z(definition, 2.14, 2.0625)
        pose = definition.setdefault('pose', {})
        hip = pose.setdefault('hip', {})
        previous_grip_node = hip.get('gripNode')
        hip['gripNode'] = 'socket_righthand_pos'
        source_hip_offset = set_reviewed_hip_z_offset(definition, 0.1)
        taurus_path.write_text(json.dumps(definition, separators=(',', ':')) + '\n')
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'guns/gun/taurus500.json',
                        'field': 'viewmodel.base.translate[2]', 'from': source_z, 'to': 2.0625,
                        'reason': 'user-approved Golden Deagle grip-depth match; muzzle remains farther forward'})
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'guns/gun/taurus500.json',
                        'field': 'pose.hip.gripNode', 'from': previous_grip_node,
                        'to': 'socket_righthand_pos',
                        'reason': 'Taurus-only explicit hand-contact override after generic distance check rejected its marker'})
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'guns/gun/taurus500.json',
                        'field': 'pose.hip.offset', 'from': source_hip_offset,
                        'to': [source_hip_offset[0], source_hip_offset[1], 0.1],
                        'reason': 'trace-based hip-only depth test to approach Golden Deagle presentation; shifts gun and arms toward camera'})

    for spec_path in sorted(MOTION_SPECS.glob('*.json')):
        spec = json.loads(spec_path.read_text())
        if Path(spec['target']['pack']).name == rails.PACK:
            changes.extend(motion_targets(pack, spec, False))

    vudu_path = pack / 'mineassault/tz_tacz/attachments/attachment/scope_vudu.json'
    if vudu_path.is_file():
        apply_vudu_overlay(mapack / 'tacz', False, 'tacz_default_gun')
        rel = 'tacz/tacz_default_gun/assets/tz_tacz/models/attachment/scope_vudu.glb'
        report_path = mapack.parent / 'reports/glb-conversion.json'
        model_path = mapack / rel
        if report_path.is_file() and model_path.is_file():
            report = json.loads(report_path.read_text())
            row = report['models'][rel]
            packed_model = model_path.read_bytes()
            report['glbBytes'] += len(packed_model) - row['bytes']
            row['sha256'] = hashlib.sha256(packed_model).hexdigest()
            row['bytes'] = len(packed_model)
            report_path.write_text(json.dumps(report, indent=2) + '\n')
        changes.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': 'attachments/attachment/scope_vudu.json',
                        'field': 'sight.channels + semantic GLB interfaces',
                        'glbSha256': hashlib.sha256(model_path.read_bytes()).hexdigest(),
                        'reason': 'preserve the reviewed Vudu channels and bottom-center attachment mount frame'})
    changes.extend(belt_fed(pack))
    changes.extend(barrels(pack))
    changes.extend(rails.overlay(pack, False))
    rails.record_models(mapack.parent / 'reports/glb-conversion.json', pack.relative_to(mapack), pack, False)
    return changes


def belt_fed(pack: Path) -> list[dict]:
    """BELT_GUN: loose belt items instead of box magazines; box mesh `mag` hidden, `bullet_chain` kept."""
    gun_path = pack / f'mineassault/tz_tacz/guns/gun/{BELT_GUN}.json'
    if not gun_path.is_file():
        return []
    path = BELT_ID.split(':')[1]
    (pack / f'mineassault/tz_tacz/magazines/{path}.json').write_text(json.dumps(BELT, indent=1) + '\n')
    icon = pack / 'assets/tz_tacz/models/item/mag/7.62x51_100_belt.json'
    (pack / f'assets/tz_tacz/models/item/{path}.json').write_text(icon.read_text())
    lang_path = pack / 'assets/tz_tacz/lang/en_us.json'
    lang = json.loads(lang_path.read_text())
    lang[f'item.tz_tacz.{path.replace("/", ".")}'] = '7.62x51 belt (50-round links)'
    lang_path.write_text(json.dumps(lang, indent=1, ensure_ascii=False) + '\n')
    definition = json.loads(gun_path.read_text())
    source_feed = definition['feed']
    definition['feed'] = {'belt': {'accepts': [BELT_ID]}}
    hide = definition.setdefault('hide', [])
    if 'mag' not in hide:
        hide.append('mag')
    gun_path.write_text(json.dumps(definition, separators=(',', ':')) + '\n')
    return [{'pack': 'tz_tacz.tacz_default_gun', 'definition': f'guns/gun/{BELT_GUN}.json', 'field': 'feed + hide',
             'from': source_feed, 'to': definition['feed'], 'hide': 'mag',
             'reason': 'user-requested belt-chain FN MG; box mesh hidden, belt chain kept (runtime pack data)'},
            {'pack': 'tz_tacz.tacz_default_gun', 'definition': f'magazines/{path}.json', 'added': BELT,
             'reason': 'loose belt segment item; icon = 7.62x51_100_belt'}]


def barrels(pack: Path) -> list[dict]:
    """BARRELS -> gun `barrel` (WFLib BarrelSpec)."""
    out = []
    for gun, barrel in BARRELS.items():
        gun_path = pack / f'mineassault/tz_tacz/guns/gun/{gun}.json'
        if not gun_path.is_file():
            continue
        definition = json.loads(gun_path.read_text())
        definition['barrel'] = barrel
        gun_path.write_text(json.dumps(definition, separators=(',', ':')) + '\n')
        out.append({'pack': 'tz_tacz.tacz_default_gun', 'definition': f'guns/gun/{gun}.json', 'field': 'barrel',
                    'to': barrel, 'reason': 'user-requested barrel heat; quick-change MGs'})
    return out


def default_tacz_jar() -> Path | None:
    matches = sorted((ROOT.parent / 'mc-harness' / 'instances' / 'tacz-addon' / 'mods').glob('tacz-*.jar'))
    return matches[0] if len(matches) == 1 else None


def convert(args) -> None:
    converter = UPSTREAM / 'convert_tacz.py'
    if not converter.is_file():
        raise ValueError(f'TACZ converter missing: {converter}')
    jar = args.tacz_jar.resolve() if args.tacz_jar else default_tacz_jar()
    inputs = [str(path.resolve()) for path in args.inputs]
    if jar is not None:
        inputs.append(str(jar.resolve()))

    def command(output: Path) -> list[str]:
        result = [sys.executable, str(converter), *[str(p.resolve()) for p in args.inputs],
                  '--out', str(output / 'tacz'), '--synth-out', str(output / 'synth' / 'ma_synth')]
        if jar is not None:
            result.extend(('--tacz-jar', str(jar.resolve())))
        if args.workers is not None:
            result.extend(('-j', str(args.workers)))
        return result

    run_candidate('tacz', args.tier, inputs, command, args.name, apply_tacz_preview_corrections)



def motion_targets(pack: Path, spec: dict, verify: bool) -> list[dict]:
    """Motion target frames for one TACZ gun: hand goals under the weapon frame, contacts on the gun body at idle."""
    from malib.gltf import Gltf, decompose, translation
    from malib.motion import HANDS
    from malib.rig import Pose, metres_per_unit, segment

    target = spec['target']
    if (target['forward'], target['up']) != ('-Z', '+Y'):
        raise ValueError('motion targets need canonical model axes')
    model_path = pack / target['model']
    def_path = pack / target['def']
    gltf = Gltf(model_path)
    doc = gltf.doc
    definition = json.loads(def_path.read_text())
    idle = segment(definition, 'idle')
    pose = Pose(gltf, np.eye(4), idle['clip'], idle['start'])
    metres = metres_per_unit(definition)
    nodes = doc['nodes']
    weapon = gltf.slot(target['weapon'])
    nodes[weapon].setdefault('extras', {})['mineassaultMotionTarget'] = 'weapon'

    def tagged(key, value):
        found = [i for i, n in enumerate(nodes) if (n.get('extras') or {}).get(key) == value]
        if len(found) > 1:
            raise ValueError(f'{model_path}: duplicate {key} {value}')
        return found[0] if found else None

    def reparent(slot, parent):
        for scene in doc.get('scenes', []):
            if slot in scene.get('nodes', []):
                scene['nodes'].remove(slot)
        for node in nodes:
            if slot in node.get('children', []):
                node['children'].remove(slot)
        nodes[parent].setdefault('children', []).append(slot)

    def place(slot, local):
        for key in ('matrix', 'translation', 'rotation', 'scale'):
            nodes[slot].pop(key, None)
        t, r, s = decompose(local)
        if np.linalg.norm(t) > 1e-9:
            nodes[slot]['translation'] = [float(v) for v in t]
        if abs(r[3]) < 1 - 1e-9:
            nodes[slot]['rotation'] = [float(v) for v in r]
        if np.abs(s - 1).max() > 1e-9:
            nodes[slot]['scale'] = [float(v) for v in s]

    def slot_for(key, value, name):
        slot = tagged(key, value)
        if slot is None:
            slot = len(nodes)
            nodes.append({'name': name, 'extras': {key: value}})
        return slot

    for channel in HANDS:
        slot = slot_for('mineassaultMotionTarget', channel, f'mineassault_{channel}_target')
        reparent(slot, weapon)
        place(slot, np.eye(4))
    body = gltf.slot(target['contactParent'])
    body_inverse = np.linalg.inv(pose.world[body])
    contacts = {}
    for role, contact in target['contacts'].items():
        frame = pose.hand(contact['arm']) if 'arm' in contact else translation(*pose.feature(contact, metres))
        slot = slot_for('mineassaultMotionContact', role, f'mineassault_contact_{role}')
        reparent(slot, body)
        place(slot, body_inverse @ frame)
        contacts[role] = [round(float(v), 6) for v in frame[:3, 3]]
    definition['animationFamily'] = spec['motion']['family']
    meta_path = pack / 'pack.mcmeta'
    meta = json.loads(meta_path.read_text())
    requires = meta['mineassault'].setdefault('requires', [])
    family_pack = spec['motion']['family'].split(':', 1)[0]
    if family_pack not in requires:
        if verify:
            raise ValueError(f'{pack.name}: pack.mcmeta lacks requires {family_pack}')
        requires.append(family_pack)
        meta_path.write_text(json.dumps(meta, indent=2) + '\n')
    animations, sounds = definition['animations'], definition['sounds']
    for action, segments in [*spec['actions'].items(), *((a, None) for a in spec.get('reversed', {}))]:
        if spec['bind'] == 'family':
            animations.pop(action, None)
            for key in [k for k in sounds if k == action or k.startswith(action + '.')]:
                del sounds[key]
        else:
            animations[action] = segments
    for key, source_key in spec.get('sounds', {}).items():
        if key not in sounds:
            sounds[key] = sounds[source_key]
    for action in spec.get('drop', ()):
        animations.pop(action, None)
        for key in [k for k in sounds if k == action or k.startswith(action + '.')]:
            del sounds[key]
    model_bytes = replace_doc(model_path, doc)
    def_bytes = (json.dumps(definition, separators=(',', ':')) + '\n').encode()
    if verify:
        if model_bytes != model_path.read_bytes() or def_bytes != def_path.read_bytes():
            raise ValueError(f'{pack.name}: motion targets missing or modified')
    else:
        model_path.write_bytes(model_bytes)
        def_path.write_bytes(def_bytes)
        record_glb_rewrite(pack.parents[1], f'{pack.parent.name}/{pack.name}/{target["model"]}')
    return [{'pack': pack.name, 'definition': target['def'], 'model': target['model'],
             'field': f'motion targets + contacts + animationFamily + animations ({spec["bind"]}: '
                      f'{", ".join(spec["actions"])})', 'contacts': contacts,
             'reason': 'contact-relative family motion: hand goals under the weapon frame; grip contacts = TACZ arm '
                       'hand frames at idle; magazine top-front'}]
