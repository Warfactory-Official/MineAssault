#!/usr/bin/env python3
"""Create compact, loadable ZIP releases of the editable GLB pack directories."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile


ROOT = Path(__file__).resolve().parents[1]
PACKS = ROOT / 'run/client/mineassault/packs'
OUT = ROOT / 'generated/glb_pack_archives'
REPORT = ROOT / 'reports/GLB_pack_archives.json'


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    packs = sorted(p for p in PACKS.iterdir() if p.is_dir() and (p / 'pack.mcmeta').is_file())
    if len(packs) != 49:
        raise ValueError(f'expected 49 active packs, found {len(packs)}')
    OUT.mkdir(parents=True, exist_ok=True)
    rows = {}
    for pack in packs:
        files = sorted(p for p in pack.rglob('*') if p.is_file())
        if any(p.suffix in ('.gltf', '.bin') for p in files):
            raise ValueError(f'{pack}: old geometry files remain')
        archive = OUT / (pack.name + '.zip')
        if not args.verify_only:
            temp = archive.with_suffix('.zip.tmp')
            with zipfile.ZipFile(temp, 'w') as out:
                for file in files:
                    arc = file.relative_to(pack).as_posix()
                    mode = zipfile.ZIP_STORED if file.suffix in ('.png', '.ogg') else zipfile.ZIP_DEFLATED
                    out.write(file, arc, compress_type=mode, compresslevel=6 if mode == zipfile.ZIP_DEFLATED else None)
            temp.replace(archive)
        with zipfile.ZipFile(archive) as z:
            names = set(z.namelist())
            expected = {p.relative_to(pack).as_posix() for p in files}
            if names != expected or z.testzip() is not None:
                raise ValueError(f'{archive}: ZIP contents or CRC mismatch')
            if z.read('pack.mcmeta') != (pack / 'pack.mcmeta').read_bytes():
                raise ValueError(f'{archive}: pack title differs')
            for file in files:
                if z.read(file.relative_to(pack).as_posix()) != file.read_bytes():
                    raise ValueError(f'{archive}: {file.relative_to(pack)} differs from active pack')
        rows[pack.name] = {'files': len(files), 'rawBytes': sum(p.stat().st_size for p in files),
                           'zipBytes': archive.stat().st_size, 'sha256': sha(archive)}
        print(f'{pack.name}: {rows[pack.name]["rawBytes"]} -> {rows[pack.name]["zipBytes"]} bytes')
    summary = {'packs': len(rows), 'rawBytes': sum(x['rawBytes'] for x in rows.values()),
               'zipBytes': sum(x['zipBytes'] for x in rows.values()), 'archives': rows}
    if args.verify_only:
        if not REPORT.is_file() or json.loads(REPORT.read_text()) != summary:
            raise ValueError('GLB ZIP report differs from active packs')
    else:
        REPORT.parent.mkdir(parents=True, exist_ok=True)
        REPORT.write_text(json.dumps(summary, indent=2) + '\n')
    print(f"{summary['packs']} packs: {summary['rawBytes']} -> {summary['zipBytes']} bytes total")


if __name__ == '__main__':
    main()
