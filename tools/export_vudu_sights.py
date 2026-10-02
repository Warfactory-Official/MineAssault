#!/usr/bin/env python3
"""Export only the Vudu's two Blender sight frames; optionally update the linked candidate pack."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys

from apply_anchor_frames import merge


ROOT = Path(__file__).resolve().parents[1]
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')
BLEND = ROOT / 'anchor-work/tz_tacz/attachment/scope_vudu/workbench.blend'
PATCH = ROOT / 'anchor-work/vudu_sight_frames.json'
PREVIEW = BLEND.parent / 'preview-sight-frames.json'
MODEL = ROOT / 'content/client/tz_tacz.tacz_default_gun/assets/tz_tacz/models/attachment/scope_vudu.glb'
NAMES = 'socket_scope_view_2,socket_scope_view'


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--write-run', action='store_true')
    args = ap.parse_args()
    if not BLEND.is_file():
        raise ValueError(f'{BLEND} missing; run tools/prepare_vudu_sights.py first')
    prior = PATCH.read_bytes() if PATCH.is_file() else None
    if args.write_run and prior is not None:
        backup = BLEND.parent / 'patch-backups' / (hashlib.sha256(PATCH.read_bytes()).hexdigest()[:16] + '.json')
        backup.parent.mkdir(parents=True, exist_ok=True)
        if not backup.exists():
            shutil.copy2(PATCH, backup)
    subprocess.run([str(BLENDER), '-b', str(BLEND), '--python',
                    str(ROOT / 'tools/blender_export_anchor_frames.py'), '--', str(PREVIEW), NAMES], check=True)
    patch = json.loads(PREVIEW.read_text())
    if PATCH.is_file():
        prior_patch = json.loads(PATCH.read_text())
        mount = prior_patch.get('anchors', {}).get('socket_mount')
        if mount is not None:
            patch.setdefault('anchors', {})['socket_mount'] = mount
    _, _, report = merge(MODEL, patch)
    print(json.dumps(report, indent=2))
    if args.write_run:
        PATCH.write_bytes(PREVIEW.read_bytes())
        try:
            subprocess.run([sys.executable, str(ROOT / 'tools/vudu_sight_overlay.py')], check=True)
        except Exception:
            if prior is None:
                PATCH.unlink(missing_ok=True)
            else:
                PATCH.write_bytes(prior)
            raise
    else:
        print('Preview only. Use --write-run after checking both sight frames; only the linked content source is changed.')


if __name__ == '__main__':
    main()
