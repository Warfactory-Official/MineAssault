#!/usr/bin/env python3
"""Replay the deliberate TACZ Vudu semantic sight frames and channels into one content view."""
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
INTERFACES = {
    'socket_scope_view_2': ('sight_eye', 'main'),
    'socket_scope_view': ('sight_eye', 'side'),
    'ocular_scope_2': ('sight_lens', 'main'),
    'ocular_sight': ('sight_lens', 'side'),
}
SINGLETON_ROLES = {'bb_main': 'root', 'socket_mount': 'mount'}
FRAME_PATCH = ROOT / 'anchor-work/vudu_sight_frames.json'


def check_or_write(path, expected, verify):
    if verify:
        if path.read_bytes() != expected:
            raise ValueError(f'{path}: Vudu sight overlay missing or modified')
    else:
        path.write_bytes(expected)


def run(root, verify, pack_name=PACK):
    pack = root / pack_name
    glb = pack / MODEL
    patch = None
    if FRAME_PATCH.is_file():
        patch = json.loads(FRAME_PATCH.read_text())
        if patch.get('gunId') != 'tz_tacz:attachment/scope_vudu' or \
                set(patch.get('anchors', {})) != {'socket_scope_view_2', 'socket_scope_view', 'socket_mount'}:
            raise ValueError(f'{FRAME_PATCH}: expected two Vudu sight frames and one mount frame')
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
        role = SINGLETON_ROLES.get(name)
        if role is not None:
            node.setdefault('extras', {})['mineassaultRole'] = role
        interface = INTERFACES.get(name)
        if interface is not None:
            role, interface_id = interface
            extras = node.setdefault('extras', {})
            extras['mineassaultRole'] = role
            extras['mineassaultInterface'] = interface_id
            found.add(name)
    if found != set(INTERFACES):
        raise ValueError(f'{glb}: missing sight nodes {set(INTERFACES) - found}')
    check_or_write(glb, replace_doc(glb, doc), verify)

    definition = pack / DEFINITION
    data = json.loads(definition.read_text())
    data['sight'].pop('aimNode', None)
    data['sight'].pop('lensNode', None)
    data['sight']['channels'] = [
        {'id': 'main', 'zoom': [6.5, 1.35], 'pip': True},
        {'id': 'side', 'zoom': [1.0], 'pip': True,
         'reticle': 'tz_tacz:textures/reticle/sight_deltapoint_pistol.png'},
    ]
    check_or_write(definition, (json.dumps(data, separators=(',', ':')) + '\n').encode(), verify)

    meta = pack / 'pack.mcmeta'
    data = json.loads(meta.read_text())
    data['mineassault']['anchors'] = True
    check_or_write(meta, (json.dumps(data, indent=2) + '\n').encode(), verify)
    print(f'{root.name}: TACZ Vudu main PiP + 45-degree side sight {"verified" if verify else "staged"}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify-only', action='store_true')
    parser.add_argument('--root', type=Path, default=ROOT / 'content/client',
                        help='view root containing the pack directory')
    parser.add_argument('--pack', default=PACK, help='pack directory name under --root')
    args = parser.parse_args()
    run(args.root, args.verify_only, args.pack)
    report = ROOT / 'reports/GLB_conversion.json'
    if args.root.resolve() == (ROOT / 'content/client').resolve() and report.is_file():
        data = json.loads(report.read_text())
        rel = (Path(args.pack) / MODEL).as_posix()
        glb = args.root / rel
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
