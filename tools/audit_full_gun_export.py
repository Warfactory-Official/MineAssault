#!/usr/bin/env python3
"""Preflight a full Blender gun export and build a loadable candidate GLB.

This never writes into run/. It retains geometry and animation changes, repairs
unambiguous Blender .001 clip suffixes, and restores GemRender image resource
links. Changed PNG pixels require --accept-texture-changes so the new texture
and first skin can be staged deliberately.
"""
import argparse
import base64
import copy
import io
import json
import os
from pathlib import Path
import re
import sys
import tempfile

import numpy as np
from PIL import Image

from glb_format import bake, chunks, encode, read_doc
from verify_baked_assets import assets, axis, frames


ROOT = Path(__file__).resolve().parents[1]
PACKS = ROOT / 'run/client/mineassault/packs'


def gun(gun_id):
    for kind, ident, pack, data in assets(PACKS):
        if kind == 'guns' and ident == gun_id:
            ns, rel = data['model'].split(':', 1)
            return pack, pack / 'assets' / ns / rel, data
    raise ValueError(f'active gun not found: {gun_id}')


def glb_candidate(path):
    if path.suffix == '.glb':
        return path.read_bytes()
    if path.suffix == '.gltf':
        return bake(path)
    raise ValueError('Blender export must be .glb or .gltf')


def image_bytes(source, doc, binary, index):
    image = doc['images'][index]
    if 'bufferView' in image:
        view = doc['bufferViews'][image['bufferView']]
        start = view.get('byteOffset', 0)
        return binary[start:start + view['byteLength']]
    uri = image.get('uri')
    if uri is None:
        raise ValueError(f'image {index} has no URI or buffer view')
    if uri.startswith('data:'):
        return base64.b64decode(uri.split(',', 1)[1])
    return (source.parent / uri).read_bytes()


def rgba(raw):
    with Image.open(io.BytesIO(raw)) as image:
        return np.asarray(image.convert('RGBA'))


def duration(doc, binary, clip):
    last = 0.0
    for sampler in clip.get('samplers', []):
        acc = doc['accessors'][sampler['input']]
        if acc['type'] != 'SCALAR' or acc['componentType'] != 5126:
            raise ValueError(f"{clip['name']}: time accessor is not float SCALAR")
        view = doc['bufferViews'][acc['bufferView']]
        stride = view.get('byteStride', 4)
        start = view.get('byteOffset', 0) + acc.get('byteOffset', 0)
        if acc['count']:
            vals = np.ndarray((acc['count'],), dtype='<f4', buffer=binary, offset=start,
                              strides=(stride,))
            last = max(last, float(vals.max()))
    return last


def normalise(gun_id, source, out, accept_texture_changes=False, definition_override=None):
    pack, target, definition = gun(gun_id)
    edited_definition = json.loads(Path(definition_override).read_text()) if definition_override else \
        copy.deepcopy(definition)
    original = read_doc(target)
    with tempfile.TemporaryDirectory(prefix='ma-full-gun-') as temp:
        temp_glb = Path(temp) / 'candidate.glb'
        temp_glb.write_bytes(glb_candidate(source))
        candidate = read_doc(temp_glb)
        binary = chunks(temp_glb)[1][1]
    errors, warnings, renamed, textures = [], [], {}, []
    if not isinstance(edited_definition, dict) or edited_definition.get('model') != definition.get('model'):
        errors.append('edited definition must be a JSON object with the same staged model reference')
        edited_definition = copy.deepcopy(definition)
    required_names = {n.get('name') for n in original.get('nodes', []) if n.get('name')}
    names = [n.get('name') for n in candidate.get('nodes', []) if n.get('name')]
    if len(names) != len(set(names)):
        errors.append('candidate has duplicate node names')
    missing = sorted(required_names - set(names))
    if missing:
        errors.append('original named nodes missing: ' + ', '.join(missing))
    if not any('mesh' in n for n in candidate.get('nodes', [])):
        errors.append('candidate has no gun meshes')
    if len(candidate.get('skins', [])) != len(original.get('skins', [])):
        errors.append('skin count changed; verify joints and weights manually before installing')
    for view in candidate.get('bufferViews', []):
        if view.get('buffer', 0) != 0 or view.get('byteOffset', 0) + view['byteLength'] > len(binary):
            errors.append('candidate buffer view extends past embedded GLB geometry')
            break
    for clip in candidate.get('animations', []):
        for channel in clip.get('channels', []):
            target_node = channel.get('target', {}).get('node')
            if target_node is not None and not 0 <= target_node < len(candidate.get('nodes', [])):
                errors.append(f"{clip.get('name')}: animation targets invalid node {target_node}")
            if not 0 <= channel.get('sampler', -1) < len(clip.get('samplers', [])):
                errors.append(f"{clip.get('name')}: animation has invalid sampler")
    slots = len(candidate.get('nodes', [])) + sum(len(s['joints']) for s in candidate.get('skins', []))
    if slots > 256:
        errors.append(f'GemRender palette {slots} exceeds 256')
    if candidate.get('extensionsRequired') and set(candidate['extensionsRequired']) - \
            set(original.get('extensionsRequired', [])):
        errors.append('new required glTF extensions need GemRender compatibility review')
    original_clips = [a['name'] for a in original.get('animations', [])]
    clip_names = [a.get('name') for a in candidate.get('animations', [])]
    for expected in original_clips:
        if expected in clip_names:
            continue
        matches = [name for name in clip_names if name and re.fullmatch(re.escape(expected) + r'\.\d{3}', name)]
        if len(matches) != 1:
            errors.append(f"clip '{expected}' missing (candidate: {clip_names})")
        else:
            renamed[matches[0]] = expected
    for clip in candidate.get('animations', []):
        if clip.get('name') in renamed:
            clip['name'] = renamed[clip['name']]
    if len({a.get('name') for a in candidate.get('animations', [])}) != len(candidate.get('animations', [])):
        errors.append('clip normalization produced duplicate names')
    clip_by_name = {a.get('name'): a for a in candidate.get('animations', [])}
    lengths = {}
    try:
        for name, clip in clip_by_name.items():
            lengths[name] = duration(candidate, binary, clip)
        for action, raw in edited_definition.get('animations', {}).items():
            for segment in raw if isinstance(raw, list) else [raw]:
                name = segment['clip']
                if name == '*':
                    continue
                if name not in lengths:
                    errors.append(f'animations.{action}: clip {name!r} absent')
                elif segment['end'] > lengths[name] + 0.001:
                    gap = segment['end'] - lengths[name]
                    if gap > 1 / 60 + 0.001:
                        errors.append(f'animations.{action}: definition ends {gap:.4f}s after clip {name}')
                    else:
                        warnings.append(f'animations.{action}: final {gap:.4f}s holds the last frame of {name}')
    except (ValueError, KeyError, IndexError) as exc:
        errors.append(f'animation accessor: {exc}')
    if len(candidate.get('images', [])) != len(original.get('images', [])):
        errors.append('image count changed; map new images to pack resources manually')
    if len(candidate.get('materials', [])) != len(original.get('materials', [])):
        errors.append('material count changed; map new materials to pack resources manually')
    if not errors:
        for i, old in enumerate(original.get('images', [])):
            try:
                current = image_bytes(source, candidate, binary, i)
                old_bytes = image_bytes(target, original, binary, i) if 'bufferView' in old else \
                    (target.parent / old['uri']).read_bytes()
                if np.array_equal(rgba(current), rgba(old_bytes)):
                    candidate['images'][i] = copy.deepcopy(old)
                else:
                    if not accept_texture_changes:
                        errors.append(f'image {i} pixels changed; pass --accept-texture-changes')
                        continue
                    if rgba(current).shape != rgba(old_bytes).shape:
                        errors.append(f'image {i} dimensions changed; skin variants need explicit re-authoring')
                        continue
                    ns, path = gun_id.split(':', 1)
                    rel = Path('assets') / ns / 'textures/authored' / path / f'image_{i}.png'
                    resource = f'{ns}:textures/authored/{path}/image_{i}.png'
                    artifact = out.parent / 'authored_textures' / f'image_{i}.png'
                    artifact.parent.mkdir(parents=True, exist_ok=True)
                    Image.fromarray(rgba(current), 'RGBA').save(artifact)
                    candidate['images'][i] = {'uri': os.path.relpath(pack / rel, target.parent),
                                              'mimeType': 'image/png',
                                              'extras': {'resourceLocation': resource}}
                    textures.append({'index': i, 'resource': resource, 'targetRel': rel.as_posix(),
                                     'artifact': str(artifact)})
                    first = candidate['materials'][0]
                    pbr = first.get('pbrMetallicRoughness', {})
                    base = pbr.get('baseColorTexture')
                    glow = first.get('emissiveTexture')
                    if base is not None and candidate['textures'][base['index']]['source'] == i:
                        edited_definition['skins'][0]['texture'] = resource
                    if glow is not None and candidate['textures'][glow['index']]['source'] == i:
                        edited_definition['skins'][0]['glow'] = resource
            except (OSError, ValueError, KeyError) as exc:
                errors.append(f'image {i}: {exc}')
    if len(candidate.get('materials', [])) == len(original.get('materials', [])):
        for old, new in zip(original['materials'], candidate['materials']):
            old_name = old.get('name', '')
            new_name = new.get('name', '')
            if 'extras' in old and new_name != old_name and \
                    not re.fullmatch(re.escape(old_name) + r'\.\d{3}', new_name):
                errors.append(f'material {old_name}: changed order/name; textureSlot mapping needs review')
            if 'extras' in old and 'extras' not in new:
                new['extras'] = copy.deepcopy(old['extras'])
            if re.fullmatch(re.escape(old_name) + r'\.\d{3}', new_name):
                new['name'] = old_name
    candidate.setdefault('extras', {}).update(original.get('extras', {}))
    if not errors:
        try:
            world = frames(candidate['nodes'])
            indexes = {n.get('name'): i for i, n in enumerate(candidate['nodes'])}
            for anchor, first, second in (('socket_muzzle', 'socket_breech', 'socket_muzzle'),
                                          ('sight_rear', 'sight_rear', 'sight_front')):
                if all(n in indexes for n in (anchor, first, second)) and \
                        not axis(world, indexes, anchor, first, second):
                    errors.append(f'{anchor} frame disagrees with its line')
        except (ValueError, KeyError, IndexError) as exc:
            errors.append(f'node hierarchy: {exc}')
    report = {'gun': gun_id, 'source': str(source), 'target': str(target),
              'renamedClips': renamed, 'clipDurations': lengths,
              'nodeCount': len(candidate.get('nodes', [])), 'paletteSlots': slots,
              'authoredTextures': textures, 'definitionChanged': edited_definition != definition,
              'warnings': warnings, 'errors': errors}
    out.parent.mkdir(parents=True, exist_ok=True)
    (out.parent / 'audit.json').write_text(json.dumps(report, indent=2) + '\n')
    if not errors:
        out.write_bytes(encode(candidate, binary))
        if edited_definition != definition:
            (out.parent / 'candidate_gun.json').write_text(json.dumps(edited_definition, indent=2) + '\n')
    return report


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('scratch', type=Path)
    ap.add_argument('--out', type=Path)
    ap.add_argument('--accept-texture-changes', action='store_true',
                    help='stage same-size edited PNGs as authored pack textures')
    ap.add_argument('--definition', type=Path, help='edited complete gun JSON; its model reference must stay the same')
    args = ap.parse_args()
    out = args.out or ROOT / 'anchor-work/full-candidates' / args.gun_id.replace(':', '/') / 'normalized.glb'
    report = normalise(args.gun_id, args.scratch.resolve(), out, args.accept_texture_changes,
                       args.definition)
    print(json.dumps(report, indent=2))
    if report['errors']:
        raise SystemExit(1)
    print(f'candidate GLB: {out}')


if __name__ == '__main__':
    main()
