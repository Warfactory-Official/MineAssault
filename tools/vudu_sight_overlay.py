#!/usr/bin/env python3
"""Replay TACZ Vudu's two Blender sight channels into both staged GLB packs."""
import argparse
import hashlib
import json
from pathlib import Path

from glb_format import read_doc, replace_doc
from apply_anchor_frames import merge as merge_frames


ROOT = Path(__file__).resolve().parents[1]
PACK = 'tz_tacz.tacz_default_gun'
MODEL = Path('assets/tz_tacz/models/attachment/scope_vudu.glb')
DEFINITION = Path('mineassault/tz_tacz/attachments/attachment/scope_vudu.json')
HINTS = {
    'socket_scope_view_2': {'id': 'main', 'role': 'primary', 'zoom': [6.5, 1.35],
                            'pip': True, 'lensNode': 'ocular_scope_2'},
    'socket_scope_view': {'id': 'side', 'role': 'alternate', 'zoom': [1.0],
                          'pip': True, 'lensNode': 'ocular_sight',
                          'reticle': 'tz_tacz:textures/reticle/sight_deltapoint_pistol.png'},
}
FRAME_PATCH = ROOT / 'anchor-work/vudu_sight_frames.json'


def check_or_write(path, expected, verify):
    if verify:
        if path.read_bytes() != expected:
            raise ValueError(f'{path}: Vudu sight overlay missing or modified')
    else:
        path.write_bytes(expected)


def run(root, verify):
    pack = root / PACK
    glb = pack / MODEL
    patch = None
    if FRAME_PATCH.is_file():
        patch = json.loads(FRAME_PATCH.read_text())
        if patch.get('gunId') != 'tz_tacz:attachment/scope_vudu' or \
                set(patch.get('anchors', {})) != set(HINTS):
            raise ValueError(f'{FRAME_PATCH}: expected exactly the two Vudu sight frames')
        _, merged, _ = merge_frames(glb, patch)
        if verify and merged != glb.read_bytes():
            size = int.from_bytes(merged[12:16], 'little')
            if json.loads(merged[20:20 + size]) != read_doc(glb):
                raise ValueError(f'{glb}: Blender sight frame patch is not staged')
        if not verify:
            glb.write_bytes(merged)
    doc = read_doc(glb)
    found = set()
    for node in doc['nodes']:
        name = node.get('name')
        hint = HINTS.get(name)
        if hint is not None:
            if patch is not None:
                hint = patch['anchors'][name].get('mineassaultSight', hint)
            node.setdefault('extras', {})['mineassaultSight'] = hint
            found.add(node['name'])
    if found != set(HINTS):
        raise ValueError(f'{glb}: missing sight nodes {set(HINTS) - found}')
    check_or_write(glb, replace_doc(glb, doc), verify)

    definition = pack / DEFINITION
    data = json.loads(definition.read_text())
    data['sight']['aimNode'] = 'socket_scope_view_2'
    data['sight']['lensNode'] = 'ocular_scope_2'
    check_or_write(definition, (json.dumps(data, separators=(',', ':')) + '\n').encode(), verify)

    meta = pack / 'pack.mcmeta'
    data = json.loads(meta.read_text())
    data['mineassault']['anchors'] = True
    check_or_write(meta, (json.dumps(data, indent=2) + '\n').encode(), verify)
    print(f'{root.name}: TACZ Vudu main PiP + 45-degree side sight {"verified" if verify else "staged"}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify-only', action='store_true')
    args = parser.parse_args()
    for side in ('client', 'server'):
        run(ROOT / 'run' / side / 'mineassault/packs', args.verify_only)
    report = ROOT / 'reports/GLB_conversion.json'
    data = json.loads(report.read_text())
    rel = (Path(PACK) / MODEL).as_posix()
    glb = ROOT / 'run/client/mineassault/packs' / rel
    raw = glb.read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    row = data['models'][rel]
    if args.verify_only:
        if row['sha256'] != digest or row['bytes'] != len(raw):
            raise ValueError('Vudu GLB conversion manifest differs from staged overlay')
    else:
        data['glbBytes'] += len(raw) - row['bytes']
        row['sha256'] = digest
        row['bytes'] = len(raw)
        report.write_text(json.dumps(data, indent=2) + '\n')
