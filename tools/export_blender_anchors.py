#!/usr/bin/env python3
"""Export selected Empty frames from a saved workbench and safely merge them.

  python3 tools/export_blender_anchors.py mwnakara:nakara_1.7/nakara.tokarev \
    --names sight_rear,sight_front --write-run
"""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('--names', required=True, help='comma-separated exact Empty names')
    ap.add_argument('--write-run', action='store_true')
    ap.add_argument('--blender', type=Path, default=BLENDER)
    args = ap.parse_args()
    work = ROOT / 'anchor-work' / args.gun_id.replace(':', '/')
    blend = work / 'workbench.blend'
    if not blend.is_file():
        raise ValueError(f'{blend} missing; run tools/prepare_blender_gun.py first')
    if not args.blender.is_file():
        raise ValueError(f'Blender binary missing: {args.blender}')
    patch = ROOT / 'anchor-work/overlays' / (args.gun_id.replace(':', '/') + '.json')
    if patch.exists():
        backup = work / 'patch-backups' / (hashlib.sha256(patch.read_bytes()).hexdigest()[:16] + '.json')
        backup.parent.mkdir(parents=True, exist_ok=True)
        if not backup.exists():
            shutil.copy2(patch, backup)
    subprocess.run([str(args.blender), '-b', str(blend), '--python',
                    str(ROOT / 'tools/blender_export_anchor_frames.py'), '--', str(patch), args.names],
                   check=True)
    command = [sys.executable, str(ROOT / 'tools/apply_anchor_frames.py'), str(patch)]
    if args.write_run:
        command.append('--write-run')
    subprocess.run(command, check=True)
    if not args.write_run:
        print('Preview only. Add --write-run after checking the reported parent and point.')


if __name__ == '__main__':
    main()
