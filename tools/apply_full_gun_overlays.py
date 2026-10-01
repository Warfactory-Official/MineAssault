#!/usr/bin/env python3
"""Replay audited full Blender gun exports after the 49-pack GLB conversion."""
import argparse
import hashlib
import json
from pathlib import Path

from glb_format import read_doc


ROOT = Path(__file__).resolve().parents[1]
CLIENT = ROOT / 'run/client/mineassault/packs'
SERVER = ROOT / 'run/server/mineassault/packs'
OVERLAYS = ROOT / 'anchor-work/full-overlays'
REPORT = ROOT / 'reports/GLB_conversion.json'


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument('--write-run', action='store_true')
    mode.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    metas = sorted(OVERLAYS.rglob('metadata.json')) if OVERLAYS.exists() else []
    state = json.loads(REPORT.read_text())
    for metadata in metas:
        info = json.loads(metadata.read_text())
        if info.get('version') != 1:
            raise ValueError(f'{metadata}: unsupported overlay version')
        folder = metadata.parent
        model_raw = (folder / 'model.glb').read_bytes()
        model = read_doc(folder / 'model.glb')
        if model.get('extras', {}).get('mineassaultGlbSourceSha256') != info['baseSourceSha256']:
            raise ValueError(f'{metadata}: overlay base marker differs')
        rel = Path(info['modelRel'])
        cmodel, smodel = CLIENT / rel, SERVER / rel
        if args.write_run:
            current = read_doc(cmodel)
            if current.get('extras', {}).get('mineassaultGlbSourceSha256') != info['baseSourceSha256']:
                raise ValueError(f'{cmodel}: source converter model changed since Blender edit')
            if cmodel.read_bytes() != smodel.read_bytes():
                raise ValueError(f'{cmodel}: client/server differ before full overlay')
            old_size = state['models'][rel.as_posix()]['bytes']
            cmodel.write_bytes(model_raw)
            smodel.write_bytes(model_raw)
            state['models'][rel.as_posix()]['sha256'] = sha(model_raw)
            state['models'][rel.as_posix()]['bytes'] = len(model_raw)
            state['glbBytes'] += len(model_raw) - old_size
            if info['hasDefinition']:
                raw = (folder / 'definition.json').read_bytes()
                (CLIENT / info['definitionRel']).write_bytes(raw)
                (SERVER / info['definitionRel']).write_bytes(raw)
            for texture in info['textures']:
                raw = (folder / texture['file']).read_bytes()
                for root in (CLIENT, SERVER):
                    dest = root / info['pack'] / texture['targetRel']
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(raw)
        else:
            if cmodel.read_bytes() != model_raw or smodel.read_bytes() != model_raw:
                raise ValueError(f'{metadata}: full model overlay not staged')
            if state['models'][rel.as_posix()]['sha256'] != sha(model_raw):
                raise ValueError(f'{metadata}: GLB manifest differs')
            if info['hasDefinition']:
                raw = (folder / 'definition.json').read_bytes()
                if (CLIENT / info['definitionRel']).read_bytes() != raw or \
                        (SERVER / info['definitionRel']).read_bytes() != raw:
                    raise ValueError(f'{metadata}: definition overlay not staged')
            for texture in info['textures']:
                raw = (folder / texture['file']).read_bytes()
                if any((root / info['pack'] / texture['targetRel']).read_bytes() != raw
                       for root in (CLIENT, SERVER)):
                    raise ValueError(f'{metadata}: texture overlay not staged')
        print(f"{info['gunId']}: full GLB overlay {'staged' if args.write_run else 'verified'}")
    if args.write_run and metas:
        REPORT.write_text(json.dumps(state, indent=2) + '\n')
    print(f'{len(metas)} full gun overlays checked')


if __name__ == '__main__':
    main()
