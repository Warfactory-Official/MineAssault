#!/usr/bin/env python3
"""Create a packed Blender workbench for one staged gun without editing its run model."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

from glb_format import read_doc
from verify_baked_assets import GUN, assets


ROOT = Path(__file__).resolve().parents[1]
PACKS = ROOT / 'run/client/mineassault/packs'
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')


def record(gun_id):
    for kind, ident, pack, data in assets(PACKS):
        if kind != 'guns' or ident != gun_id:
            continue
        ns, rel = data['model'].split(':', 1)
        model = pack / 'assets' / ns / rel
        doc = read_doc(model)
        names = [n.get('name') for n in doc['nodes'] if n.get('name')]
        base = doc.get('extras', {}).get('mineassaultAnchorBaseSha256') or \
            doc.get('extras', {}).get('mineassaultGlbSourceSha256')
        if base is None:
            base = hashlib.sha256(model.read_bytes()).hexdigest()
        required = list(GUN)
        if 'internal' not in data.get('feed', {}):
            required.append('socket_mag')
        if 'wflib:rpg7' in data.get('feed', {}).get('internal', {}).get('calibres', []):
            required.remove('socket_eject')
        out = ROOT / 'anchor-work' / ident.replace(':', '/')
        return {'id': ident, 'model': str(model.resolve()), 'blend': str(out / 'workbench.blend'),
                'baseSourceSha256': base, 'nodeNames': names,
                'missingAnchors': [name for name in required if name not in names],
                'defaultParent': 'gunModel' if 'gunModel' in names else next((n for n in names if 'gun' in n.lower()), names[0])}
    raise ValueError(f'active gun not found: {gun_id}')


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('--full', action='store_true', help='make an editable mesh/animation workbench')
    ap.add_argument('--blender', type=Path, default=BLENDER)
    args = ap.parse_args()
    info = record(args.gun_id)
    if args.full:
        info['fullEdit'] = True
        info['missingAnchors'] = []
        info['blend'] = str(Path(info['blend']).with_name('full-workbench.blend'))
    blend = Path(info['blend'])
    if blend.exists():
        raise ValueError(f'{blend} already exists; keeping your Blender edits')
    if not args.blender.is_file():
        raise ValueError(f'Blender binary missing: {args.blender}')
    manifest = blend.parent / ('full-workbench.json' if args.full else 'workbench.json')
    manifest.parent.mkdir(parents=True, exist_ok=True)
    manifest.write_text(json.dumps(info, indent=2) + '\n')
    command = [str(args.blender), '-b', '--python',
               str(ROOT / 'tools/blender_prepare_anchor_workbench.py'), '--', str(manifest)]
    subprocess.run(command, check=True)
    print(f'Open {blend} in Blender; project data and source textures are packed in the .blend')


if __name__ == '__main__':
    main()
