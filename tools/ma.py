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
             'malib/preview.py', 'malib/motion_audit.py', 'malib/armsolve.py', 'malib/butt.py', 'malib/grips.py')


def blender_addon():
    import base64
    import hashlib
    import io
    import tomllib
    import zipfile
    tools = Path(__file__).resolve().parent
    manifest = tools / 'blender/blender_manifest.toml'
    source = manifest.read_text()
    files = {name: (tools / name).read_bytes() for name in ADDON_LIB}
    digest = hashlib.sha256(b''.join(files[name] for name in sorted(files))).hexdigest()
    build = int(digest[:6], 16)
    declared = tomllib.loads(source)['wheels'][0].removeprefix('./')
    dist, version = Path(declared).name.split('-')[:2]
    wheel = declared.replace(f'-{version}-', f'-{version}.{build}-')
    version = f'{version}.{build}'
    manifest_text = source.replace(declared, wheel)
    info = f'{dist}-{version}.dist-info/'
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
        archive.writestr('blender_manifest.toml', manifest_text)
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
    a3 = commands.add_parser('a3-hud', help='Arma 3 first-person clips (spec a3_launchers, tools/a3_dump) -> motion source '
                             'glTF + motion assets of the spec families (rpg, gl)')
    a3.add_argument('spec', type=spec_arg)
    a3.add_argument('families', nargs='*', help='spec families (default: all)')
    a3.add_argument('--source-only', action='store_true', help='write the source glTF + def, skip motion extraction')
    commands.add_parser('sound-atoms', help='motion family + STALKER handling sounds -> atoms at dead silence / hiss floor; gun defs '
                        '-> `<action>.<i>.<k>` keys (in place, idempotent)')
    keyed = commands.add_parser('keyed', help='hand-keyed motion family (spec `keyed`, e.g. lahti_family) -> source glTF '
                                '+ motion assets')
    keyed.add_argument('spec', type=spec_arg)
    keyed.add_argument('--source-only', action='store_true', help='write the source glTF + def, skip motion extraction')
    sprint = commands.add_parser('stalker-sprint', help='GAMMA sprint clips -> `sprint` motion of every family '
                                 '(spec stalker_sprint)')
    sprint.add_argument('step', choices=['resolve', 'dump', 'build'])
    sprint.add_argument('weapons', nargs='*', help='dump: weapons (default all)')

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
    audit.add_argument('--shoulder', action='store_true', help='also left shoulder + mid-clip swap, vs right')
    audit.add_argument('--actions', nargs='*', help='only these actions (camelCase)')
    audit.add_argument('--per-family', action='store_true', help='first gun of each motion family')
    audit.add_argument('--pitch', action='store_true', help='also camera pitch 80 per trace + per-gun pitch sweeps')

    ca_prep = commands.add_parser('ca-prepare', help='CombinedAssault kit glbs -> skech-models/prepared_ca (sketchfab '
                                  'builder input)')
    ca_prep.add_argument('kits', nargs='*')
    sketch = commands.add_parser('sketchfab-pack', help='prepared Sketchfab guns (spec) -> content/packs/<id> (replaced)')
    sketch.add_argument('spec', help='spec name under malib/specs or a JSON path')
    sketch.add_argument('--drop-edits', action='store_true', help='replace Blender-saved models of the current pack')
    add = commands.add_parser('sketchfab-add', help='spec guns (generated by spec-add) -> built alone, merged into the '
                              'existing default pack (shipped guns untouched)')
    add.add_argument('spec', help='spec name under malib/specs or a JSON path')
    add.add_argument('guns', nargs='+')
    spec_add = commands.add_parser('spec-add', help='wfap facts record(s) + prepared model -> gun / magazine / calibre / '
                                   'family entries appended to a spec; prints {gun: added | blocked: reason}')
    spec_add.add_argument('spec', help='spec name under malib/specs or a JSON path')
    spec_add.add_argument('facts', nargs='+', type=Path)
    attach = commands.add_parser('sketchfab-attachments', help='prepared Sketchfab attachments (spec) -> incoming '
                                 'MAPack candidate')
    attach.add_argument('spec', help='spec name under malib/specs or a JSON path')
    attach.add_argument('--add', nargs='+', metavar='KEY', help='only these, merged into content/packs/<pack>')

    centre = commands.add_parser('attachment-centre', help='shipped rail attachments: mount + mount_end onto the clamp '
                                 'channel centre (rays to both jaws at mid depth); dry run without --write')
    centre.add_argument('ids', nargs='*', help='attachment ids (default: every pack attachment)')
    centre.add_argument('--write', action='store_true')

    bipods = commands.add_parser('bipod-attachments', help='default-pack guns with an integrated bipod -> dedicated '
                                 '`bipod` attachment in ma_attachments, in place (gun loses legs + clip, gains a '
                                 'mount_socket)')
    bipods.add_argument('guns', nargs='*', help='gun ids (default: every gun with `bipod: true`)')
    bipods.add_argument('--write', action='store_true', help='apply (default: list only)')
    bipods.add_argument('--static', action='store_true', help='unanimated built-in bipods of specs/static_bipods.json')

    leaf = commands.add_parser('sketchfab-leaf', help='spec guns\' tangent leaf / sight drum applied in place to the '
                               'content/packs models')
    leaf.add_argument('spec', help='spec name under malib/specs or a JSON path')
    leaf.add_argument('guns', nargs='*', help='gun ids (default: every gun with a leaf)')
    leaf.add_argument('--out', type=Path, help='write the models here instead (dry run)')
    mags = commands.add_parser('sketchfab-mags', help='spec magazine pivot (mount / mag_socket / mag_drop at the feed '
                               'lips along the family insert axis), mag-held grip, family switch: in place')
    mags.add_argument('spec', help='spec name under malib/specs or a JSON path')
    mags.add_argument('guns', nargs='*', help='gun ids (default: all)')
    mags.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    mounts = commands.add_parser('sketchfab-mounts', help='specs/mounts.json rail frames + slots in place')
    mounts.add_argument('guns', nargs='*', help='gun ids (default: all)')
    mounts.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    hides = commands.add_parser('sketchfab-sight-hides', help='iron-sight nodes of the default guns -> hide on every optic')
    hides.add_argument('guns', nargs='*', help='gun ids (default: all)')
    hides.add_argument('--out', type=Path, help='write the files here instead (dry run)')

    rails = commands.add_parser('sketchfab-rails', help='detected Picatinny rails of the default guns -> specs/mounts.json '
                                'rail frames + slots (report; --write: then sketchfab-mounts)')
    rails.add_argument('guns', nargs='*', help='gun ids (default: all)')
    rails.add_argument('--write', action='store_true')

    edit = commands.add_parser('gun-edit', help='shipped default gun glb + def <- ops (malib/gunedit.py OPS), all-or-nothing, '
                               'checked before / after, journaled in specs/gun_edits; dry run without --write')
    edit.add_argument('gun', nargs='?', help='gun id')
    edit.add_argument('ops', nargs='*', type=json.loads, help='op objects, e.g. \'{"op": "frame", "role": "grip_left", '
                      '"by": [0, 0, -20]}\'')
    edit.add_argument('--file', type=Path, help='JSON {gun: [ops]} applied gun by gun')
    edit.add_argument('--replay', metavar='PACK', help='re-apply the pack journal (after a pack rebuild)')
    edit.add_argument('--write', action='store_true')
    edit.add_argument('--force', action='store_true', help='keep the result despite new check errors')
    gun_check = commands.add_parser('gun-check', help='default guns: iron sight + rig checks (trigger hand, selector, '
                                    'moving parts, line vs bore); exit 1 on errors')
    gun_check.add_argument('guns', nargs='*', help='gun ids (default: all)')
    gun_check.add_argument('--quiet', action='store_true', help='guns with errors only')

    gun_bore = commands.add_parser('gun-bore', help='default guns: drawn bore at the muzzle vs the fed bullet, mm')
    gun_bore.add_argument('guns', nargs='*', help='gun ids (default: all, only suspects)')
    gun_bore.add_argument('--all', action='store_true', help='every gun')

    gun_sounds = commands.add_parser('gun-sounds', help='STALKER gun sound folders -> ma_sounds_stalker pack + default gun sounds')
    gun_sounds.add_argument('src', type=Path, nargs='?', default=ROOT / 'sound-temp' / 'guns')
    commands.add_parser('player-arms', help='first-person player arm GLB (skinned, player skin slots) + arm test skin')
    commands.add_parser('pda-placeholder', help='placeholder WFLib PDA GLB (screen texture slot, grip nodes)')
    commands.add_parser('nvg-placeholder', help='placeholder WFLib helmet/harness (socket_nvg) + goggle GLBs (pivot)')
    commands.add_parser('blender-addon', help='Blender extension zip -> build/mineassault_tools.zip (Install from Disk)')
    commands.add_parser('player-reference', help='player + fist size boxes -> tools/reference/ (glb, obj, json)')
    tsk = commands.add_parser('tp-skeleton', help='drawn third-person skeleton dumps (mc-harness ma_skeleton.mjs) vs '
                              'the A3 source moves (malib/tp_skeleton.py)')
    tsk.add_argument('folder', type=Path, help='harness instance dir holding skeleton-<class>.jsonl')
    tsk.add_argument('--classes', default='rifle,pistol,unarmed')
    tsk.add_argument('--out', type=Path)
    commands.add_parser('a3-camera', help='A3 camera bone of the rifle strafe moves -> view/strafe_camera.json '
                        '(malib/a3_camera.py)')
    a3p = commands.add_parser('a3-pose', help='tools/a3_dump moves -> built-in third-person pose sets + AHF '
                              'transitions / ladder (malib/a3_pose.py)')
    a3p.add_argument('sets', nargs='*', help='default: every set')
    a3p.add_argument('--out', type=Path, help='MA Bedrock JSON folder (default: tools/malib/specs/player_animator; GLBs baked to assets/mineassault/animations, or next to --out)')
    a3p.add_argument('--ahf-out', type=Path, help='AHF Bedrock JSON folder (default: tools/malib/specs/ahf_player_animator; GLBs baked to the AHF repo)')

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

    butts = commands.add_parser('butt', help='model file(s) / pack folder(s): gun butt (shoulder contact) vs the '
                                'stock end; --write adds missing ones, --move also re-places off-stock ones (backup kept)')
    butts.add_argument('paths', nargs='+', type=Path)
    butts.add_argument('--write', action='store_true')
    butts.add_argument('--move', action='store_true')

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
    elif args.command == 'a3-hud':
        from malib import a3_hud
        for path in a3_hud.build(args.spec, args.families or None, not args.source_only):
            print(path)
    elif args.command == 'sound-atoms':
        from malib import sound_atoms
        for line in sound_atoms.run():
            print(line)
    elif args.command == 'keyed':
        from malib import keyed
        for path in keyed.build(args.spec, not args.source_only):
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
    elif args.command == 'ca-prepare':
        from malib import ca_prepare
        print('\n'.join(ca_prepare.command(args.kits)))
    elif args.command == 'sketchfab-pack':
        from malib import sketchfab
        path = Path(args.spec)
        print(sketchfab.command(path if path.suffix else SPECS / f'{args.spec}.json', args.drop_edits))
    elif args.command == 'sketchfab-add':
        from malib import sketchfab_add
        path = Path(args.spec)
        print(json.dumps(sketchfab_add.command(path if path.suffix else SPECS / f'{args.spec}.json', args.guns)))
    elif args.command == 'spec-add':
        from malib import specgen
        path = Path(args.spec)
        print(json.dumps(specgen.add_command(path if path.suffix else SPECS / f'{args.spec}.json', args.facts), indent=1))
    elif args.command == 'attachment-centre':
        from malib import clamp
        for d in sorted(ROOT.glob('content/packs/*/mineassault/*/attachments/*.json')):
            if not args.ids or d.stem in args.ids:
                print(clamp.shipped(d, args.write))
    elif args.command == 'sketchfab-attachments':
        from malib import sketchfab_attachments
        path = Path(args.spec)
        spec_path = path if path.suffix else SPECS / f'{args.spec}.json'
        print(sketchfab_attachments.add(spec_path, args.add) if args.add else sketchfab_attachments.command(spec_path))
    elif args.command == 'bipod-attachments':
        from malib import bipods
        print('\n'.join((bipods.static_command if args.static else bipods.command)(args.guns, args.write)))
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
    elif args.command == 'gun-edit':
        from malib import gunedit
        if args.replay:
            lines = gunedit.replay(args.replay, [args.gun] if args.gun else [], args.write)
            print('\n'.join(lines))
        else:
            jobs = json.loads(args.file.read_text()) if args.file else {args.gun: args.ops}
            lines = []
            for gun, ops in jobs.items():  # printed per gun: a later gun's failure keeps earlier reports
                done = gunedit.apply(gun, ops, args.write, args.force)
                print('\n'.join(done), flush=True)
                lines += done
        sys.exit(1 if any('REVERTED' in line for line in lines) else 0)
    elif args.command == 'gun-check':
        from malib import gunedit
        sys.exit(0 if gunedit.check_command(args.guns, args.quiet) else 1)
    elif args.command == 'gun-bore':
        from malib import bore
        bore.command(args.guns, args.all)
    elif args.command == 'sketchfab-rails':
        from malib import sketchfab
        print(json.dumps(sketchfab.rails_command(args.guns, args.write), indent=1))
    elif args.command == 'tp-skeleton':
        from malib import tp_skeleton
        sys.exit(tp_skeleton.command(args.folder, args.classes.split(','), args.out))
    elif args.command == 'a3-camera':
        from malib import a3_camera
        print(a3_camera.write())
    elif args.command == 'a3-pose':
        from malib import a3_pose
        kw = {'sets': tuple(args.sets)} if args.sets else {}
        print(json.dumps(a3_pose.write(**({'out': args.out} if args.out else {}), ahf=args.ahf_out, **kw)))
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
    elif args.command == 'butt':
        from malib import butt
        print(json.dumps(butt.command(args.paths, args.write or args.move, args.move), indent=1))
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
        motion_audit.command(ROOT, args.out.resolve(), args.only, args.top, args.reuse, args.shoulder,
                             args.actions, args.per_family, args.pitch)
    elif args.command == 'motion-check':
        from malib import check as checks
        sys.exit(0 if checks.run(args.spec, args.trace, args.out.resolve()) else 1)


if __name__ == '__main__':
    main()
