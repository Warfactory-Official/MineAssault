#!/usr/bin/env python3
"""Deliberately convert TACZ packs into reviewable MAPack candidates.

Example:
  python3 tools/tacz_to_mapack.py ../TACZ-wf-addon/run/tacz/tacz_default_gun
"""
import argparse
import hashlib
import json
import math
from pathlib import Path
import sys

from mapack_conversion import UPSTREAM, run_candidate
from glb_format import read_doc, replace_doc
from vudu_sight_overlay import run as apply_vudu_overlay

ROOT = Path(__file__).resolve().parents[1]
TACZ_RECOIL_BOOST = 2.5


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
    return changes


def default_tacz_jar() -> Path | None:
    matches = sorted((ROOT.parent / 'mc-harness' / 'instances' / 'tacz-addon' / 'mods').glob('tacz-*.jar'))
    return matches[0] if len(matches) == 1 else None


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inputs', nargs='+', type=Path, help='TACZ jar, pack directory, or pack zip')
    parser.add_argument('--tacz-jar', type=Path, help='TACZ jar for the default rifle/pistol animation clips')
    parser.add_argument('--tier', choices=('T1', 'T2'), default='T2', help='proposed review tier (default: T2)')
    parser.add_argument('--name', help='label for this conversion candidate')
    parser.add_argument('-j', '--workers', type=int, default=None)
    args = parser.parse_args()
    converter = UPSTREAM / 'convert_tacz.py'
    if not converter.is_file():
        parser.error(f'TACZ converter missing: {converter}')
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


if __name__ == '__main__':
    main()
