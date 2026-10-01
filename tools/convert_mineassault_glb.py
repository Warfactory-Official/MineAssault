#!/usr/bin/env python3
"""Writable MineAssault converter entry point: archive input -> GLB content packs.

The upstream modular-archive-gltf checkout is read-only in this workspace.
This wrapper invokes its converter, then folds each model's geometry buffers
into one GLB and rewrites model references. Shared PNG skins remain external.

  python3 tools/convert_mineassault_glb.py ARCHIVE WORK OUT [upstream options...]
"""
import argparse
import json
from pathlib import Path
import subprocess
import sys

from pack_name_overlay import NAMES


ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT.parent / 'modular-archive-gltf/convert_mineassault.py'


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('archive', type=Path)
    ap.add_argument('work', type=Path)
    ap.add_argument('out', type=Path)
    args, extra = ap.parse_known_args()
    if not UPSTREAM.is_file():
        raise ValueError(f'upstream converter missing: {UPSTREAM}')
    subprocess.run([sys.executable, str(UPSTREAM), str(args.archive), str(args.work), str(args.out),
                    *extra], check=True)
    for meta in args.out.glob('*/*/pack.mcmeta'):
        data = json.loads(meta.read_text())
        ident = data['mineassault']['id']
        if ident not in NAMES:
            raise ValueError(f'{ident}: add a readable title to tools/pack_name_overlay.py')
        data['pack']['description'] = '[MA] ' + NAMES[ident]
        meta.write_text(json.dumps(data, indent=2) + '\n')
    subprocess.run([sys.executable, str(ROOT / 'tools/convert_packs_glb.py'), str(args.out), '--write',
                    '--report', str(args.out / 'glb-report.json')], check=True)
    subprocess.run([sys.executable, str(ROOT / 'tools/validate_glb_pack_schema.py'), str(args.out)], check=True)


if __name__ == '__main__':
    main()
