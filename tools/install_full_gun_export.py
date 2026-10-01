#!/usr/bin/env python3
"""Audit then stage one full Blender gun GLB, with backups and restage overlay.

Preview is the default. --write-run is explicit and updates both run copies,
the GLB/icon manifests and the one gun icon. Close the client before writing.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys

from audit_full_gun_export import normalise, gun
from glb_format import read_doc


ROOT = Path(__file__).resolve().parents[1]
CLIENT = ROOT / 'run/client/mineassault/packs'
SERVER = ROOT / 'run/server/mineassault/packs'
OVERLAYS = ROOT / 'anchor-work/full-overlays'


def put(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    if data is None:
        path.unlink(missing_ok=True)
    else:
        path.write_bytes(data)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('gun_id')
    ap.add_argument('scratch', type=Path)
    ap.add_argument('--accept-texture-changes', action='store_true')
    ap.add_argument('--definition', type=Path, help='edited complete gun JSON to install with the exported model')
    ap.add_argument('--write-run', action='store_true')
    args = ap.parse_args()
    out = ROOT / 'anchor-work/full-candidates' / args.gun_id.replace(':', '/') / 'normalized.glb'
    audit = normalise(args.gun_id, args.scratch.resolve(), out, args.accept_texture_changes,
                      args.definition)
    print(json.dumps(audit, indent=2))
    if audit['errors']:
        raise SystemExit('candidate failed preflight; active run is unchanged')
    if not args.write_run:
        print(f'Preview only: {out}. Review the report, then add --write-run.')
        return
    pack, model, definition = gun(args.gun_id)
    ns, path = args.gun_id.split(':', 1)
    definition_path = pack / 'mineassault' / ns / 'guns' / (path + '.json')
    server_model = SERVER / model.relative_to(CLIENT)
    server_def = SERVER / definition_path.relative_to(CLIENT)
    if model.read_bytes() != server_model.read_bytes() or definition_path.read_bytes() != server_def.read_bytes():
        raise ValueError('client/server model or definition differs before install')
    existing = read_doc(model)
    base = existing.get('extras', {}).get('mineassaultFullOverlayBaseSha256') or \
        existing.get('extras', {}).get('mineassaultGlbSourceSha256')
    candidate = read_doc(out)
    if candidate.get('extras', {}).get('mineassaultGlbSourceSha256') != base:
        raise ValueError('candidate was based on a different staged gun')
    model_rel = model.relative_to(CLIENT).as_posix()
    icon_info = next(x for x in json.loads((ROOT / 'reports/Gun_icon_bake.json').read_text())['guns']
                     if x['id'] == args.gun_id)
    icon_artifact = ROOT / 'generated/gun_icons' / icon_info['pack'] / icon_info['icon']
    icon_target = CLIENT / icon_info['pack'] / icon_info['icon']
    glb_report = ROOT / 'reports/GLB_conversion.json'
    icon_report = ROOT / 'reports/Gun_icon_bake.json'
    touch = [model, server_model, definition_path, server_def, icon_artifact, icon_target,
             glb_report, icon_report]
    authored = []
    for texture in audit['authoredTextures']:
        rel = Path(texture['targetRel'])
        authored.extend([pack / rel, SERVER / pack.name / rel])
    touch.extend(authored)
    old = {p: p.read_bytes() if p.is_file() else None for p in touch}
    backup = ROOT / 'anchor-work/backups/full' / args.gun_id.replace(':', '/')
    backup.mkdir(parents=True, exist_ok=True)
    original_sha = hashlib.sha256(old[model]).hexdigest()
    archived = backup / (original_sha + '.glb')
    if not archived.exists():
        archived.write_bytes(old[model])
    overlay = OVERLAYS / args.gun_id.replace(':', '/')
    temp = overlay.with_name(overlay.name + '.staging')
    if temp.exists():
        raise ValueError(f'{temp} exists; keep it for recovery before retrying')
    try:
        put(model, out.read_bytes())
        put(server_model, out.read_bytes())
        candidate_def = out.parent / 'candidate_gun.json'
        if candidate_def.is_file():
            put(definition_path, candidate_def.read_bytes())
            put(server_def, candidate_def.read_bytes())
        for texture in audit['authoredTextures']:
            rel = Path(texture['targetRel'])
            raw = Path(texture['artifact']).read_bytes()
            put(pack / rel, raw)
            put(SERVER / pack.name / rel, raw)
        state = json.loads(glb_report.read_text())
        state['glbBytes'] += out.stat().st_size - state['models'][model_rel]['bytes']
        state['models'][model_rel]['sha256'] = hashlib.sha256(out.read_bytes()).hexdigest()
        state['models'][model_rel]['bytes'] = out.stat().st_size
        put(glb_report, (json.dumps(state, indent=2) + '\n').encode())
        subprocess.run([sys.executable, str(ROOT / 'tools/validate_glb_pack_schema.py'),
                        str(CLIENT)], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'),
                        '--only', args.gun_id, '--workers', '1'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'), '--reindex'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/convert_packs_glb.py'),
                        str(CLIENT), str(SERVER), '--verify-only'], check=True)
    except Exception:
        for file, data in old.items():
            put(file, data)
        raise
    prior = None
    try:
        temp.mkdir(parents=True)
        shutil.copy2(out, temp / 'model.glb')
        if candidate_def.is_file():
            shutil.copy2(candidate_def, temp / 'definition.json')
        texture_rows = []
        for texture in audit['authoredTextures']:
            name = f"image_{texture['index']}.png"
            shutil.copy2(texture['artifact'], temp / name)
            texture_rows.append({'file': name, 'targetRel': texture['targetRel']})
        metadata = {'version': 1, 'gunId': args.gun_id, 'pack': pack.name,
                    'modelRel': model_rel, 'definitionRel': definition_path.relative_to(CLIENT).as_posix(),
                    'baseSourceSha256': base, 'textures': texture_rows,
                    'hasDefinition': candidate_def.is_file()}
        (temp / 'metadata.json').write_text(json.dumps(metadata, indent=2) + '\n')
        if overlay.exists():
            prior = backup / ('overlay-' + hashlib.sha256((overlay / 'model.glb').read_bytes()).hexdigest()[:16])
            if not prior.exists():
                shutil.copytree(overlay, prior)
            shutil.rmtree(overlay)
        temp.rename(overlay)
    except Exception:
        for file, data in old.items():
            put(file, data)
        if temp.exists():
            shutil.rmtree(temp)
        if prior is not None and not overlay.exists():
            shutil.copytree(prior, overlay)
        raise
    print(f'installed to client/server; previous GLB saved at {archived}; replay overlay {overlay}')
    print('If sharing ZIP packs, rerun python3 tools/package_glb_packs.py.')


if __name__ == '__main__':
    main()
