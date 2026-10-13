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
             'malib/reference.py', 'malib/arms.py', 'malib/rig.py', 'malib/gltf.py')


def blender_addon():
    import zipfile
    tools = Path(__file__).resolve().parent
    out = ROOT / 'build/mineassault_tools.zip'
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.write(tools / 'blender/mineassault_tools.py', 'mineassault_tools/__init__.py')
        for name in ADDON_LIB:
            archive.write(tools / name, 'mineassault_tools/lib/' + name)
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
        packs = {assetcheck.pack_of(p)[0] if not (p / 'pack.mcmeta').is_file() else p.resolve() for p in args.paths}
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

    check = commands.add_parser('motion-check', help='layered source / extraction / target / end-to-end report')
    check.add_argument('spec', type=spec_arg)
    check.add_argument('--trace', type=Path, help='existing Java trace JSONL (default: run gradle)')
    check.add_argument('--out', type=Path, default=ROOT / 'build/motion-check')

    commands.add_parser('player-arms', help='first-person player arm GLB (skinned, player skin slots)')
    commands.add_parser('pda-placeholder', help='placeholder WFLib PDA GLB (screen texture slot, grip nodes)')
    commands.add_parser('nvg-placeholder', help='placeholder WFLib helmet/harness (socket_nvg) + goggle GLBs (pivot)')
    commands.add_parser('blender-addon', help='Blender add-on zip -> build/mineassault_tools.zip (Install from Disk)')
    commands.add_parser('player-reference', help='player + fist size boxes -> tools/reference/ (glb, obj, json)')
    commands.add_parser('tp-pose', help='built-in third-person pose sets with elbows + knees (from the TACZ sets)')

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
    elif args.command == 'tp-pose':
        from malib import tp_pose
        print(json.dumps(tp_pose.write()))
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
    elif args.command == 'motion-check':
        from malib import check as checks
        sys.exit(0 if checks.run(args.spec, args.trace, args.out.resolve()) else 1)


if __name__ == '__main__':
    main()
