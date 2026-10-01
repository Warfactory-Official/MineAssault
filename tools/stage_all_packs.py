#!/usr/bin/env python3
"""Stage every converted pack into the dev client and server runs.

Copies pack directories by mineassault.id, leaving worlds, saves, mods and
configs alone. Applies RPG, Nakara bore, Shining AK-74 grip, readable titles
and any verified Blender gun icons after copying. Re-run after converting or
baking models.

usage: stage_all_packs.py [--source ../modular-archive-gltf/mineassault] [--verify-only]
"""
import argparse
import json
import pathlib
import subprocess
import sys

from rpg_anchor_overlay import model_paths
from grip_anchor_overlay import PACK as GRIP_PACK, REL as GRIP_REL
from nakara_bore_overlay import changes as nakara_changes
from pack_name_overlay import descriptions as named_packs


ROOT = pathlib.Path(__file__).resolve().parents[1]


def packs(source):
    by_id = {}
    for meta in source.glob('*/*/pack.mcmeta'):
        data = json.loads(meta.read_text())['mineassault']
        ident = data['id']
        if ident in by_id:
            raise ValueError(f'duplicate pack id {ident}: {by_id[ident][0]} and {meta.parent}')
        by_id[ident] = (meta.parent, data.get('requires', []))
    if not by_id:
        raise ValueError(f'no converted packs found under {source}')
    for ident, (_, requires) in by_id.items():
        for dependency in requires:
            if dependency not in by_id:
                raise ValueError(f'{ident} requires absent pack {dependency}')
    return by_id


def sync(source, target, verify_only, overlays=()):
    command = ['rsync', '-a', '--omit-dir-times', '--delete']
    if verify_only:
        command += ['-n', '-c', '--itemize-changes']
    for overlay in overlays:
        # Preserve an existing authored run model. The overlay tool checks its
        # exact source/expected bytes and refuses an unrelated local edit.
        if verify_only or (target / overlay).exists():
            command += ['--exclude', '/' + overlay.as_posix()]
    result = subprocess.run(command + [str(source) + '/', str(target) + '/'],
                            check=True, capture_output=True, text=True)
    if verify_only and result.stdout.strip():
        raise ValueError(f'{target}: differs from source:\n{result.stdout[:2000]}')


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source', type=pathlib.Path, default=ROOT.parent / 'modular-archive-gltf' / 'mineassault')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    by_id = packs(args.source)
    named_packs(args.source)
    roots = [ROOT / 'run' / side / 'mineassault/packs' for side in ('client', 'server')]
    glb_report = ROOT / 'reports/GLB_conversion.json'
    icon_report = ROOT / 'reports/Gun_icon_bake.json'
    if glb_report.is_file():
        check = [sys.executable, str(ROOT / 'tools/convert_packs_glb.py'),
                 *(str(root) for root in roots), '--verify-only']
        subprocess.run(check, check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/apply_full_gun_overlays.py'),
                        '--verify-only'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/vudu_sight_overlay.py'),
                        '--verify-only'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/validate_glb_pack_schema.py'),
                        str(roots[0])], check=True)
        if icon_report.is_file():
            subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'), '--verify-only'], check=True)
        if args.verify_only:
            subprocess.run([sys.executable, str(ROOT / 'tools/pack_name_overlay.py'),
                            '--source', str(args.source), '--verify-only'], check=True)
            print(f'client/server: {len(by_id)} converted GLB packs verified')
            return
    overlays = {}
    for pack_id, rel, _, _ in model_paths(args.source).values():
        overlays.setdefault(pack_id, set()).add(rel)
    overlays.setdefault(GRIP_PACK, set()).add(GRIP_REL)
    nakara, unresolved = nakara_changes(args.source)
    if unresolved:
        raise ValueError(f'Nakara source requires authoring before staging: {unresolved}')
    for pack_id, rel in nakara:
        overlays.setdefault(pack_id, set()).add(rel)
    for pack_id in by_id:
        overlays.setdefault(pack_id, set()).add(pathlib.Path('pack.mcmeta'))
    if icon_report.is_file():
        for icon in json.loads(icon_report.read_text())['guns']:
            path = pathlib.Path(icon['icon'])
            overlays.setdefault(icon['pack'], set()).add(pathlib.Path('assets') / path.parts[1]
                                                       / 'textures/gun_icons')
    for side in ('client', 'server'):
        target = ROOT / 'run' / side / 'mineassault' / 'packs'
        if not args.verify_only:
            target.mkdir(parents=True, exist_ok=True)
        elif not target.is_dir():
            raise ValueError(f'{side}: missing pack directory {target}')
        existing = {p.name for p in target.iterdir() if p.is_dir()}
        extra = existing - by_id.keys()
        if extra:
            raise ValueError(f'{side}: unexpected active packs outside converted source: {sorted(extra)}')
        for ident, (source, _) in sorted(by_id.items()):
            dest = target / ident
            if not args.verify_only:
                dest.mkdir(parents=True, exist_ok=True)
            elif not dest.is_dir():
                raise ValueError(f'{side}: missing {ident}')
            sync(source, dest, args.verify_only, sorted(overlays.get(ident, ())))
        print(f'{side}: {len(by_id)} converted packs {"verified" if args.verify_only else "staged"}')
    overlay = [sys.executable, str(ROOT / 'tools/rpg_anchor_overlay.py'), '--source', str(args.source)]
    if args.verify_only:
        overlay.append('--verify-only')
    subprocess.run(overlay, check=True)
    grip = [sys.executable, str(ROOT / 'tools/grip_anchor_overlay.py'), '--source', str(args.source)]
    if args.verify_only:
        grip.append('--verify-only')
    subprocess.run(grip, check=True)
    nakara_command = [sys.executable, str(ROOT / 'tools/nakara_bore_overlay.py'),
                      '--source', str(args.source)]
    if args.verify_only:
        nakara_command.append('--verify-only')
    subprocess.run(nakara_command, check=True)
    if not args.verify_only:
        subprocess.run([sys.executable, str(ROOT / 'tools/apply_anchor_frames.py'),
                        '--all', '--write-run'], check=True)
    names_command = [sys.executable, str(ROOT / 'tools/pack_name_overlay.py'),
                     '--source', str(args.source)]
    if args.verify_only:
        names_command.append('--verify-only')
    subprocess.run(names_command, check=True)
    if glb_report.is_file():
        subprocess.run([sys.executable, str(ROOT / 'tools/convert_packs_glb.py'),
                        *(str(root) for root in roots), '--write'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/apply_full_gun_overlays.py'),
                        '--write-run'], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/vudu_sight_overlay.py')], check=True)
        subprocess.run([sys.executable, str(ROOT / 'tools/validate_glb_pack_schema.py'),
                        str(roots[0])], check=True)
    if icon_report.is_file():
        subprocess.run([sys.executable, str(ROOT / 'tools/bake_gun_icons.py'),
                        '--verify-only' if args.verify_only else
                        '--reindex' if glb_report.is_file() else '--stage-only'], check=True)


if __name__ == '__main__':
    main()
