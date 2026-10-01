#!/usr/bin/env python3
"""Move a full-gun overlay aside and rebuild the converter version safely."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('--write-run', action='store_true')
    args = ap.parse_args()
    overlay = ROOT / 'anchor-work/full-overlays' / args.gun_id.replace(':', '/')
    if not (overlay / 'metadata.json').is_file():
        raise ValueError(f'no installed full-gun overlay at {overlay}')
    digest = hashlib.sha256((overlay / 'model.glb').read_bytes()).hexdigest()[:16]
    saved = ROOT / 'anchor-work/recovery/full-overlays' / args.gun_id.replace(':', '/') / digest
    if saved.exists():
        raise ValueError(f'recovery location already exists: {saved}')
    print(f'move {overlay} -> {saved}; restage all 49 packs; rebake {args.gun_id} icon')
    if not args.write_run:
        print('Preview only. Add --write-run after closing the client.')
        return
    saved.parent.mkdir(parents=True, exist_ok=True)
    shutil.move(overlay, saved)
    subprocess.run([sys.executable, str(ROOT / 'tools/stage_all_packs.py')], check=True)
    subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'),
                    '--only', args.gun_id, '--workers', '1'], check=True)
    subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'), '--reindex'], check=True)
    print(f'baseline restored; edited full gun preserved at {saved}')
    print('Rerun python3 tools/package_glb_packs.py if you share ZIP releases.')


if __name__ == '__main__':
    main()
