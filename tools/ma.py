#!/usr/bin/env python3
"""MineAssault TACZ conversion and reusable-motion tooling."""
import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))

from malib import arms, motion, rails, tacz, vudu  # noqa: E402
from malib.rig import ROOT  # noqa: E402

SPECS = Path(__file__).resolve().parent / 'malib' / 'specs'


def spec_arg(value):
    path = Path(value)
    return motion.load_spec(path if path.suffix else SPECS / f'{value}.json')


ADDON_LIB = ('glb_format.py', 'verify_baked_assets.py', 'malib/__init__.py', 'malib/axes.py', 'malib/assetcheck.py',
             'malib/reference.py', 'malib/arms.py', 'malib/rig.py', 'malib/gltf.py', 'malib/irons.py',
             'malib/preview.py', 'malib/motion_audit.py', 'malib/armsolve.py')


def blender_addon():
    import base64
    import hashlib
    import io
    import tomllib
    import zipfile
    tools = Path(__file__).resolve().parent
    manifest = tools / 'blender/blender_manifest.toml'
    wheel = tomllib.loads(manifest.read_text())['wheels'][0].removeprefix('./')
    dist, version = Path(wheel).name.split('-')[:2]
    info = f'{dist}-{version}.dist-info/'
    files = {name: (tools / name).read_bytes() for name in ADDON_LIB}
    files[info + 'METADATA'] = f'Metadata-Version: 2.1\nName: {dist}\nVersion: {version}\n'.encode()
    files[info + 'WHEEL'] = b'Wheel-Version: 1.0\nGenerator: ma.py\nRoot-Is-Purelib: true\nTag: py3-none-any\n'
    record = ''.join(f'{name},sha256={base64.urlsafe_b64encode(hashlib.sha256(data).digest()).rstrip(b"=").decode()},'
                     f'{len(data)}\n' for name, data in files.items()) + info + 'RECORD,,\n'
    files[info + 'RECORD'] = record.encode()
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, 'w', zipfile.ZIP_DEFLATED) as archive:
        for name, data in files.items():
            archive.writestr(name, data)
    out = ROOT / 'build/mineassault_tools.zip'
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.write(manifest, 'blender_manifest.toml')
        archive.write(tools / 'blender/mineassault_tools.py', '__init__.py')
        archive.writestr(wheel, buffer.getvalue())
    return out


def check_command(assetcheck, args):
    clean = True
    for path, report in assetcheck.check(args.paths).items():
        clean &= not report.errors
        lines = [('error', m) for m in report.errors] + [('warning', m) for m in report.warnings]
        if not args.quiet:
            lines += [('note', m) for m in report.notes]
        if lines or not args.quiet:
            print(f'{path}: {len(report.errors)} error(s), {len(report.warnings)} warning(s)')
        for level, message in lines:
            print(f'  {level}: {message}')
    if args.game:
        # unresolved: a view's symlink keeps its siblings (requires closure) => `check --game content/client/<pack>`
        packs = {assetcheck.pack_of(p)[0] if not (p / 'pack.mcmeta').is_file() else p.absolute() for p in args.paths}
        for pack in sorted(p for p in packs if p is not None):
            problems = assetcheck.game_check(pack, ROOT)
            clean &= not problems
            print(f'{pack}: game loader {len(problems)} problem(s)')
            for problem in problems:
                print(f'  error: {problem}')
    return clean


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)

    convert = commands.add_parser('tacz-convert', help='TACZ jar/pack -> incoming MAPack candidate')
    convert.add_argument('inputs', nargs='+', type=Path, help='TACZ jar, pack directory, or pack zip')
    convert.add_argument('--tacz-jar', type=Path, help='TACZ jar for the default rifle/pistol animation clips')
    convert.add_argument('--tier', choices=('T1', 'T2'), default='T2', help='proposed review tier')
    convert.add_argument('--name', help='label for this conversion candidate')
    convert.add_argument('-j', '--workers', type=int)

    overlay = commands.add_parser('vudu-overlay', help='replay the Vudu semantic sight frames into a content view')
    overlay.add_argument('--verify-only', action='store_true')
    overlay.add_argument('--root', type=Path, default=ROOT / 'content/client')
    overlay.add_argument('--pack', default=vudu.PACK)
    rail = commands.add_parser('tacz-rails', help='stage TACZ host units + dynamic rails into a content view')
    rail.add_argument('--verify-only', action='store_true')
    rail.add_argument('--root', type=Path, default=ROOT / 'content/client')
    commands.add_parser('vudu-prepare', help='Blender workbench for the Vudu sight frames')
    export = commands.add_parser('vudu-export', help='export the Vudu sight frames from the workbench')
    export.add_argument('--write-run', action='store_true')

    targets = commands.add_parser('motion-targets', help='TACZ gun: motion hand targets + contacts from a spec')
    targets.add_argument('spec', type=spec_arg, help='spec name under malib/specs or a JSON path')
    targets.add_argument('--verify', action='store_true')

    extract = commands.add_parser('motion-extract', help='source animation window -> contact-relative motion asset')
    extract.add_argument('spec', type=spec_arg)

    hud = commands.add_parser('stalker-hud', help='STALKER HUD hands + weapon clips (spec `stalker`) -> motion source '
                              'glTF + def (then motion-extract)')
    hud.add_argument('spec', type=spec_arg)
    hud.add_argument('--dump', type=Path, help='full tools/blender/stalker_hud_dump.py output: trimmed into the spec '
                     '`stalker.frames` first')
    sprint = commands.add_parser('stalker-sprint', help='GAMMA sprint clips -> `sprint` motion of every family '
                                 '(spec stalker_sprint)')
    sprint.add_argument('step', choices=['resolve', 'dump', 'build'])
    sprint.add_argument('weapons', nargs='*', help='dump: weapons (default all)')
    ugl = commands.add_parser('ugl-rig', help='underbarrel launcher models (spec `targets`) <- the family\'s `under:` '
                              'contacts, in place')
    ugl.add_argument('spec', type=spec_arg)

    check = commands.add_parser('motion-check', help='layered source / extraction / target / end-to-end report')
    check.add_argument('spec', type=spec_arg)
    check.add_argument('--trace', type=Path, help='existing Java trace JSONL (default: run gradle)')
    check.add_argument('--out', type=Path, default=ROOT / 'build/motion-check')

    preview = commands.add_parser('motion-preview', help='pack gun model + family action -> game-bound trace JSON '
                                  '(gun nodes, view, arm joints; Blender Motion preview input)')
    preview.add_argument('model', type=Path, help='<pack>/assets/<ns>/models/<gun>.glb')
    preview.add_argument('action', help='motion def action, e.g. cycle, loadLoop')
    preview.add_argument('--ads', type=float, default=0.0)
    preview.add_argument('--fps', type=float, default=60.0)
    preview.add_argument('--out', type=Path, default=ROOT / 'build/motion-preview/trace.json')

    audit = commands.add_parser('motion-audit', help='default guns x family actions, game-bound: elbow jumps, '
                                'retarget speed, step gaps, corkscrew, whole-arm roll, ADS sweep (worst first)')
    audit.add_argument('only', nargs='*', help='gun def path fragments (default: all)')
    audit.add_argument('--top', type=int, default=20)
    audit.add_argument('--reuse', action='store_true', help='analyse the traces already in --out')
    audit.add_argument('--out', type=Path, default=ROOT / 'build/motion-audit')

    sketch = commands.add_parser('sketchfab-pack', help='prepared Sketchfab guns (spec) -> content/packs/<id> (replaced)')
    sketch.add_argument('spec', help='spec name under malib/specs or a JSON path')
    sketch.add_argument('--drop-edits', action='store_true', help='replace Blender-saved models of the current pack')
    attach = commands.add_parser('sketchfab-attachments', help='prepared Sketchfab attachments (spec) -> incoming '
                                 'MAPack candidate')
    attach.add_argument('spec', help='spec name under malib/specs or a JSON path')

    bipods = commands.add_parser('bipod-attachments', help='default-pack guns with an integrated bipod -> dedicated '
                                 '`bipod` attachment in ma_attachments, in place (gun loses legs + clip, gains a '
                                 'mount_socket)')
    bipods.add_argument('guns', nargs='*', help='gun ids (default: every gun with `bipod: true`)')
    bipods.add_argument('--write', action='store_true', help='apply (default: list only)')

    leaf = commands.add_parser('sketchfab-leaf', help='spec guns\' tangent leaf / sight drum applied in place to the '
                               'client view pack models')
    leaf.add_argument('spec', help='spec name under malib/specs or a JSON path')
    leaf.add_argument('guns', nargs='*', help='gun ids (default: every gun with a leaf)')
    leaf.add_argument('--out', type=Path, help='write the models here instead (dry run)')
    mags = commands.add_parser('sketchfab-mags', help='spec magazine pivot (mount / mag_socket / mag_drop at the feed '
                               'lips along the family insert axis), mag-held grip, family switch: in place, client view')
    mags.add_argument('spec', help='spec name under malib/specs or a JSON path')
    mags.add_argument('guns', nargs='*', help='gun ids (default: all)')
    mags.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    mounts = commands.add_parser('sketchfab-mounts', help='specs/mounts.json rail frames + slots in place, client view')
    mounts.add_argument('guns', nargs='*', help='gun ids (default: all)')
    mounts.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    hides = commands.add_parser('sketchfab-sight-hides', help='iron-sight nodes of the default guns -> hide on every optic, client view')
    hides.add_argument('guns', nargs='*', help='gun ids (default: all)')
    hides.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    rails = commands.add_parser('sketchfab-rails', help='detected Picatinny rails of the default guns -> specs/mounts.json '
                                'rail frames + slots (report; --write: then sketchfab-mounts)')
    rails.add_argument('guns', nargs='*', help='gun ids (default: all)')
    rails.add_argument('--write', action='store_true')

    gun_sounds = commands.add_parser('gun-sounds', help='STALKER gun sound folders -> ma_sounds_stalker pack + default gun sounds')
    gun_sounds.add_argument('src', type=Path, nargs='?', default=ROOT / 'sound-temp' / 'guns')
    commands.add_parser('player-arms', help='first-person player arm GLB (skinned, player skin slots) + arm test skin')
    commands.add_parser('pda-placeholder', help='placeholder WFLib PDA GLB (screen texture slot, grip nodes)')
    commands.add_parser('nvg-placeholder', help='placeholder WFLib helmet/harness (socket_nvg) + goggle GLBs (pivot)')
    commands.add_parser('blender-addon', help='Blender extension zip -> build/mineassault_tools.zip (Install from Disk)')
    commands.add_parser('player-reference', help='player + fist size boxes -> tools/reference/ (glb, obj, json)')
    commands.add_parser('tp-pose', help='built-in third-person gun pose sets (retargeted STALKER / Mixamo clips)')

    canonical = commands.add_parser('canonicalize', help='T1 legacy packs -> canonical semantic-rig incoming candidate')
    canonical.add_argument('--name', default='t1-canonical')

    barrel = commands.add_parser('barrels', help='write gun ballistics.barrelLength (spec table, else model) in pack dir(s)')
    barrel.add_argument('packs', nargs='+', type=Path)

    package = commands.add_parser('package', help='pack dir(s) -> <id>.zip each, or one addon jar (--mod-id)')
    package.add_argument('packs', nargs='+', type=Path)
    package.add_argument('--out', type=Path, default=ROOT / 'build/packages')
    package.add_argument('--mod-id', help='jar: addon mod id; absent => zip archives')
    package.add_argument('--version', default='1.0.0')
    package.add_argument('--name', help='jar display name (default: mod id)')
    package.add_argument('--license', help='jar: mods.toml license (required)')

    checks = commands.add_parser('check', help='model file(s) / pack folder(s): GemRender, rig, definitions; exit 1 '
                                 'on error')
    checks.add_argument('paths', nargs='+', type=Path)
    checks.add_argument('--game', action='store_true', help='also the real Java loader over each pack (+ requires)')
    checks.add_argument('--quiet', action='store_true', help='errors and warnings only')

    grips = commands.add_parser('grip-roll', help='model file(s) / pack folder(s): gun grip frames onto the family '
                                'motion contacts\' roll, in place (backup kept)')
    grips.add_argument('paths', nargs='+', type=Path)

    prune = commands.add_parser('prune-sockets', help='glb(s)/dir(s): drop meshless nodes MA never references by '
                                 'name (TACZ preview-pose bones etc.); default is a dry-run report')
    prune.add_argument('paths', nargs='+', type=Path)
    prune.add_argument('--apply', action='store_true', help='write changes (default: report only)')
    prune.add_argument('--only-refit-family', action='store_true',
                        help='restrict to the TACZ refit-preview family (socket_refit_*, socket_idle_view, '
                             'socket_positioning, socket_fixed, socket_ground, socket_thirdperson_hand, refit); '
                             'skips other meshless/unreferenced names')

    split = commands.add_parser('armor-split', help='pack dir(s): converted MW full-body suits -> separate pieces, '
                                'exoskeletons wearable over armour; default is a dry-run report')
    split.add_argument('packs', nargs='+', type=Path)
    split.add_argument('--apply', action='store_true', help='write changes (default: report only)')

    args = parser.parse_args()
    if args.command == 'tacz-convert':
        tacz.convert(args)
    elif args.command == 'vudu-overlay':
        vudu.overlay_command(args.root, args.verify_only, args.pack)
    elif args.command == 'tacz-rails':
        rails.overlay_command(args.root, args.verify_only)
    elif args.command == 'vudu-prepare':
        vudu.prepare()
    elif args.command == 'vudu-export':
        vudu.export(args.write_run)
    elif args.command == 'motion-targets':
        pack = ROOT / args.spec['target']['pack']
        print(json.dumps(tacz.motion_targets(pack.resolve(), args.spec, args.verify), indent=2))
    elif args.command == 'motion-extract':
        for path in motion.write(args.spec):
            print(path)
    elif args.command == 'stalker-hud':
        from malib import stalker_hud
        if args.dump:
            print(stalker_hud.trim(args.spec, args.dump))
        for path in stalker_hud.build(args.spec):
            print(path)
    elif args.command == 'stalker-sprint':
        from malib import stalker_sprint
        if args.step == 'resolve':
            print(json.dumps({w: v['missing'] for w, v in stalker_sprint.resolve().items()}))
        elif args.step == 'dump':
            for weapon in args.weapons or json.loads(stalker_sprint.SPEC.read_text())['weapons']:
                out = ROOT / 'build/stalker-sprint' / f'{weapon}.json'
                out.parent.mkdir(parents=True, exist_ok=True)
                stalker_sprint.dump(weapon, out)
                print(stalker_sprint.trim(weapon, out))
        else:
            for path in stalker_sprint.build():
                print(path)
    elif args.command == 'ugl-rig':
        from malib import ugl_rig
        for path in ugl_rig.rig(args.spec):
            print(path)
    elif args.command == 'sketchfab-pack':
        from malib import sketchfab
        path = Path(args.spec)
        print(sketchfab.command(path if path.suffix else SPECS / f'{args.spec}.json', args.drop_edits))
    elif args.command == 'sketchfab-attachments':
        from malib import sketchfab_attachments
        path = Path(args.spec)
        print(sketchfab_attachments.command(path if path.suffix else SPECS / f'{args.spec}.json'))
    elif args.command == 'bipod-attachments':
        from malib import bipods
        print('\n'.join(bipods.command(args.guns, args.write)))
    elif args.command == 'sketchfab-leaf':
        from malib import sketchfab
        path = Path(args.spec)
        for model in sketchfab.leaf_command(path if path.suffix else SPECS / f'{args.spec}.json', args.guns,
                                            args.out):
            print(model)
    elif args.command == 'sketchfab-mags':
        from malib import sketchfab
        path = Path(args.spec)
        for written in sketchfab.mags_command(path if path.suffix else SPECS / f'{args.spec}.json', args.guns, args.out):
            print(written)
    elif args.command == 'sketchfab-mounts':
        from malib import sketchfab
        for written in sketchfab.mounts_command(args.guns, args.out):
            print(written)
    elif args.command == 'sketchfab-sight-hides':
        from malib import sketchfab
        for written in sketchfab.sight_hides_command(args.guns, args.out):
            print(written)
    elif args.command == 'sketchfab-rails':
        from malib import sketchfab
        print(json.dumps(sketchfab.rails_command(args.guns, args.write), indent=1))
    elif args.command == 'tp-pose':
        from malib import stalker_pose
        print(json.dumps(stalker_pose.write()))
    elif args.command == 'blender-addon':
        print(blender_addon())
    elif args.command == 'player-reference':
        from malib import reference
        print(reference.write(Path(__file__).resolve().parent / 'reference'))
    elif args.command == 'player-arms':
        print(arms.write())
    elif args.command == 'pda-placeholder':
        from malib import pda
        print(pda.write())
    elif args.command == 'nvg-placeholder':
        from malib import nvg
        print(nvg.write())
    elif args.command == 'gun-sounds':
        from malib import gunsounds
        print('\n'.join(gunsounds.command(args.src)))
    elif args.command == 'canonicalize':
        from malib import canonical
        canonical.run(args.name)
    elif args.command == 'barrels':
        from malib import barrels
        for pack in args.packs:
            print(pack, json.dumps({k: len(v) for k, v in barrels.apply(pack).items()}))
    elif args.command == 'package':
        from malib import package as packaging
        for path in packaging.command(args):
            print(path)
    elif args.command == 'check':
        from malib import assetcheck
        sys.exit(0 if check_command(assetcheck, args) else 1)
    elif args.command == 'armor-split':
        from malib import armor_split
        print(json.dumps(armor_split.command(args.packs, args.apply), indent=1))
    elif args.command == 'grip-roll':
        from malib import grips
        print(json.dumps(grips.command(args.paths), indent=1))
    elif args.command == 'prune-sockets':
        from malib import sockets
        targets = sorted({g for p in args.paths for g in ([p] if p.suffix == '.glb' else p.rglob('*.glb'))})
        only = sockets.REFIT_PREVIEW if args.only_refit_family else None
        any_dropped = False
        for glb_path in targets:
            dropped = sockets.prune(glb_path, args.apply, only)
            any_dropped |= bool(dropped)
            if dropped:
                verb = 'dropped' if args.apply else 'would drop'
                print(f'{glb_path}: {verb} {len(dropped)}: {", ".join(dropped)}')
        if not args.apply and any_dropped:
            print('dry run: pass --apply to write changes')
    elif args.command == 'motion-preview':
        from malib import preview
        print(preview.run(ROOT, args.model, args.action, args.ads, args.fps, args.out.resolve()))
    elif args.command == 'motion-audit':
        from malib import motion_audit
        motion_audit.command(ROOT, args.out.resolve(), args.only, args.top, args.reuse)
    elif args.command == 'motion-check':
        from malib import check as checks
        sys.exit(0 if checks.run(args.spec, args.trace, args.out.resolve()) else 1)


if __name__ == '__main__':
    main()
