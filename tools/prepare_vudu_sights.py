#!/usr/bin/env python3
"""Create a packed Blender workbench for the TACZ Vudu's two sight Empty frames."""
import json
from pathlib import Path
import subprocess

from glb_format import read_doc


ROOT = Path(__file__).resolve().parents[1]
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')
MODEL = ROOT / 'run/client/mineassault/packs/tz_tacz.tacz_default_gun/assets/tz_tacz/models/attachment/scope_vudu.glb'
WORK = ROOT / 'anchor-work/tz_tacz/attachment/scope_vudu'


def main():
    if not BLENDER.is_file():
        raise ValueError(f'Blender binary missing: {BLENDER}')
    doc = read_doc(MODEL)
    base = doc.get('extras', {}).get('mineassaultGlbSourceSha256')
    if not base:
        raise ValueError('Vudu GLB lacks its converter source hash')
    WORK.mkdir(parents=True, exist_ok=True)
    manifest = WORK / 'workbench.json'
    manifest.write_text(json.dumps({
        'id': 'tz_tacz:attachment/scope_vudu', 'model': str(MODEL),
        'blend': str(WORK / 'workbench.blend'), 'baseSourceSha256': base,
        'nodeNames': [n.get('name') for n in doc['nodes'] if n.get('name')],
        'missingAnchors': [],
    }, indent=2) + '\n')
    subprocess.run([str(BLENDER), '-b', '--python', str(ROOT / 'tools/blender_prepare_anchor_workbench.py'),
                    '--', str(manifest)], check=True)
    print(WORK / 'workbench.blend')


if __name__ == '__main__':
    main()
