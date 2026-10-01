#!/usr/bin/env python3
"""Export a saved full workbench to scratch GLB and run MineAssault preflight.

Default preview only; --write-run stages a passing candidate in both runs.
"""
import argparse
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('--accept-texture-changes', action='store_true')
    ap.add_argument('--definition', type=Path, help='edited complete gun JSON to audit and install')
    ap.add_argument('--write-run', action='store_true')
    ap.add_argument('--blender', type=Path, default=BLENDER)
    args = ap.parse_args()
    work = ROOT / 'anchor-work' / args.gun_id.replace(':', '/')
    blend = work / 'full-workbench.blend'
    scratch = work / 'scratch-full.glb'
    if not blend.is_file():
        raise ValueError(f'{blend} missing; run tools/prepare_blender_gun.py {args.gun_id} --full')
    subprocess.run([str(args.blender), '-b', str(blend), '--python',
                    str(ROOT / 'tools/blender_export_full_gun.py'), '--', str(scratch)], check=True)
    command = [sys.executable, str(ROOT / 'tools/install_full_gun_export.py'), args.gun_id, str(scratch)]
    if args.accept_texture_changes:
        command.append('--accept-texture-changes')
    if args.definition:
        command.extend(['--definition', str(args.definition)])
    if args.write_run:
        command.append('--write-run')
    subprocess.run(command, check=True)


if __name__ == '__main__':
    main()
