#!/usr/bin/env python3
"""Restore the last complete pre-install backup without rerunning a converter."""
import argparse
import json
from pathlib import Path
import shutil

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('gun_id')
    parser.add_argument('--backup-sha256', help='select a backup when the gun has multiple installs')
    parser.add_argument('--write-run', action='store_true', help='restore the canonical content backup')
    args = parser.parse_args()
    gun_root = ROOT / 'anchor-work/backups/full' / args.gun_id.replace(':', '/')
    manifests = sorted(gun_root.glob('*.files/manifest.json')) if gun_root.is_dir() else []
    if args.backup_sha256:
        manifests = [p for p in manifests if p.parent.name == args.backup_sha256 + '.files']
    if len(manifests) != 1:
        raise ValueError(f'expected one file backup for {args.gun_id}, found {len(manifests)}; '
                         'specify --backup-sha256')
    manifest_path = manifests[0]
    manifest = json.loads(manifest_path.read_text())
    backup_root = manifest_path.parent
    overlay = ROOT / 'anchor-work/full-overlays' / args.gun_id.replace(':', '/')
    print(f'restore {len(manifest["files"])} files from {backup_root}; preserve current overlay at recovery')
    if not args.write_run:
        print('Preview only. Add --write-run to restore the canonical content files.')
        return
    for relative, entry in manifest['files'].items():
        target = (ROOT / relative).resolve()
        if not target.is_relative_to(ROOT.resolve()):
            raise ValueError(f'backup path escapes repository: {relative}')
        if entry['existed']:
            source = backup_root / entry['backup']
            if not source.is_file():
                raise ValueError(f'backup file missing: {source}')
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
        else:
            target.unlink(missing_ok=True)
    if overlay.exists():
        saved = ROOT / 'anchor-work/recovery/full-overlays' / args.gun_id.replace(':', '/') / manifest['baseSha256'][:16]
        if saved.exists():
            raise ValueError(f'recovery location already exists: {saved}')
        saved.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(overlay, saved)
    print('Canonical content restored from backup. No conversion or restaging was run.')


if __name__ == '__main__':
    main()
