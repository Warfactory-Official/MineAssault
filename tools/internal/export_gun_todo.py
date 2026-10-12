#!/usr/bin/env python3
"""Build a filterable Excel inventory of the active MineAssault gun packs.

Sight captures are historical evidence, never a current-build pass. The staged
content/client link view supplies the selected definitions and models, including an active preview override.
"""
import argparse
import collections
import json
import pathlib

from openpyxl import Workbook
from openpyxl.cell.cell import ILLEGAL_CHARACTERS_RE
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.utils import get_column_letter

from verify_baked_assets import GUN, axis, frames, inspect


ROOT = pathlib.Path(__file__).resolve().parents[1]
DEFAULT_PACKS = ROOT / 'content/client'
DEFAULT_ROWS = ROOT.parent / 'mc-harness/instances/fs55-c/sights/rows.jsonl'
DEFAULT_OUT = ROOT / 'reports/MineAssault_Gun_TODO.xlsx'
NAVY = '1F3855'
GREEN = 'DDF1DD'
AMBER = 'FFF0CB'
RED = 'F7DADA'


def definition_id(pack, kind, path):
    base = pack / 'mineassault'
    ns = path.relative_to(base).parts[0]
    return f'{ns}:{path.relative_to(base / ns / kind).with_suffix("").as_posix()}'


def index_packs(root):
    packs, guns, attachments, magazines, names = {}, {}, {}, {}, {}
    for meta in sorted(root.glob('*/pack.mcmeta')):
        pack = meta.parent
        ident = json.loads(meta.read_text())['mineassault']['id']
        packs[ident] = pack
        for lang in pack.glob('assets/*/lang/en_us.json'):
            names.update(json.loads(lang.read_text()))
        for kind, dest in (('guns', guns), ('attachments', attachments), ('magazines', magazines)):
            for path in (pack / 'mineassault').glob(f'*/{kind}/**/*.json'):
                dest[definition_id(pack, kind, path)] = (pack, path, json.loads(path.read_text()))
    return packs, guns, attachments, magazines, names


def display_name(rid, names):
    ns, path = rid.split(':', 1)
    return names.get(f'item.{ns}.{path.replace("/", ".")}', rid.rsplit('/', 1)[-1])


def capture_rows(path):
    rows = collections.defaultdict(list)
    if path.is_file():
        for line in path.open():
            row = json.loads(line)
            rows[row['gun']].append(row)
    return rows


def segments(raw):
    return raw if isinstance(raw, list) else [raw]


def animation_kind(pack_id, model, rid, actions):
    if not actions:
        return 'No declared animation actions'
    if rid == 'mwshining:official/tcp.ak74':
        return 'Custom Shining AK-74 test set'
    if 'guns_mwbasic/' in (model or ''):
        return 'Generated MW basic clips (stock template)'
    if pack_id.startswith('tz_tacz.'):
        return 'Converted TACZ source clips'
    if pack_id.startswith('mwshining.'):
        return 'Converted Shining source clips'
    return 'Converted source-pack clips'


def model_data(pack, data, cache):
    rl = data.get('model')
    if not rl:
        return None, None
    ns, rel = rl.split(':', 1)
    path = pack / 'assets' / ns / rel
    if path not in cache:
        try:
            from glb_format import read_doc
            g = read_doc(path)
            nodes = g['nodes']
            counts = collections.Counter(n.get('name') for n in nodes)
            idx = {n.get('name'): i for i, n in enumerate(nodes)}
            world = frames(nodes)
            cache[path] = (g, counts, idx, world, None)
        except (OSError, ValueError, KeyError, TypeError) as exc:
            cache[path] = (None, collections.Counter(), {}, {}, str(exc))
    return path, cache[path]


def present(counts, name):
    return counts[name] == 1


def evidence(g, counts, idx, world):
    if g is None:
        return 'Unreadable', 'Unreadable'
    try:
        iron = 'Pass' if all(present(counts, n) for n in ('sight_rear', 'sight_front')) and \
            axis(world, idx, 'sight_rear', 'sight_rear', 'sight_front') else 'Missing or invalid'
        bore = 'Pass' if all(present(counts, n) for n in ('socket_breech', 'socket_muzzle')) and \
            axis(world, idx, 'socket_muzzle', 'socket_breech', 'socket_muzzle') else 'Missing or invalid'
        return iron, bore
    except (ValueError, KeyError, IndexError, TypeError):
        return 'Invalid hierarchy', 'Invalid hierarchy'


def historical(captures):
    iron = next((r for r in captures if r.get('cfg') in ('iron', 'default')), None)
    if iron is None:
        status = 'No historical iron capture'
    elif 'error' in iron:
        status = 'Historical error'
    elif not iron.get('declared') or iron.get('closed'):
        status = 'Historical ungated'
    elif iron.get('gateErr') is not None and iron['gateErr'] <= 2:
        status = 'Historical <=2 px (stale)'
    else:
        status = 'Historical >2 px / no picture (stale)'
    mounted = [r for r in captures if r.get('cfg') not in ('iron', 'default')]
    eligible = [r for r in mounted if r.get('declared') and not r.get('closed') and 'error' not in r]
    passes = sum(r.get('gateErr') is not None and r['gateErr'] <= 2 for r in eligible)
    return status, len(mounted), len(eligible), passes


def sheet(workbook, title, headers, rows, widths=None):
    ws = workbook.create_sheet(title)
    ws.append(headers)
    for row in rows:
        ws.append(tuple(clean_cell(value) for value in row))
    ws.freeze_panes = 'E2' if title == 'Guns' else 'A2'
    ws.auto_filter.ref = ws.dimensions
    ws.sheet_view.showGridLines = False
    for cell in ws[1]:
        cell.fill = PatternFill('solid', fgColor=NAVY)
        cell.font = Font(color='FFFFFF', bold=True)
        cell.alignment = Alignment(wrap_text=True, vertical='center')
    ws.row_dimensions[1].height = 34
    for n, heading in enumerate(headers, 1):
        width = (widths or {}).get(heading, min(40, max(14, len(heading) + 3)))
        ws.column_dimensions[get_column_letter(n)].width = width
    for row in ws.iter_rows(min_row=2):
        for cell in row:
            cell.alignment = Alignment(vertical='top')
    return ws


def clean_cell(value):
    if not isinstance(value, str):
        return value
    value = ILLEGAL_CHARACTERS_RE.sub('', value)[:32767]
    return "'" + value if value.startswith('=') else value


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--packs', type=pathlib.Path, default=DEFAULT_PACKS)
    ap.add_argument('--capture', type=pathlib.Path, default=DEFAULT_ROWS)
    ap.add_argument('--out', type=pathlib.Path, default=DEFAULT_OUT)
    args = ap.parse_args()
    packs, guns, attachments, magazines, names = index_packs(args.packs)
    capture = capture_rows(args.capture)
    cache = {}
    gun_rows, node_rows, task_rows, attachment_rows, magazine_rows, animation_rows, sight_rows = \
        [], [], [], [], [], [], []
    summary = collections.Counter()
    pack_summary = collections.defaultdict(collections.Counter)
    for rid, (pack, path, gun) in sorted(guns.items()):
        pack_id = json.loads((pack / 'pack.mcmeta').read_text())['mineassault']['id']
        title = display_name(rid, names)
        model_path, mi = model_data(pack, gun, cache)
        g, counts, idx, world, model_error = mi if mi else (None, collections.Counter(), {}, {}, 'no model')
        required = list(GUN)
        feed = gun.get('feed', {})
        feed_kind = next(iter(feed), 'unknown')
        feed_data = feed.get(feed_kind, {})
        if feed_kind in ('magazine', 'belt'):
            required.append('socket_mag')
        if 'wflib:rpg7' in feed.get('internal', {}).get('calibres', []):
            required.remove('socket_eject')
        missing = [n for n in required if not present(counts, n)]
        iron_axis, bore_axis = evidence(g, counts, idx, world)
        has_arm_chains = all(present(counts, f'Arm:{side}:{part}') for side in ('Right', 'Left')
                             for part in ('Upper', 'Lower', 'Hand'))
        grip_pair = present(counts, 'grip_r') and present(counts, 'grip_l')
        grip_status = 'Active prototype' if rid == 'mwshining:official/tcp.ak74' and grip_pair else \
            'Nodes present' if grip_pair else 'Needs grip nodes' if has_arm_chains else 'Needs compatible 1P arm rig'
        overlay = 'RPG sight + bore' if g and g.get('extras', {}).get('mineassaultRpgAnchorOverlay') else \
            'AK-74 grip prototype' if g and g.get('extras', {}).get('mineassaultGripAnchorOverlay') else \
            'Nakara bore' if g and g.get('extras', {}).get('mineassaultNakaraBoreOverlay') else ''
        raw_errors = inspect('guns', rid, pack, gun)
        contract = 'Pass' if not raw_errors else 'Fail'
        sight_status, hist_configs, hist_gated, hist_pass = historical(capture[rid])
        slots = gun.get('slots', {})
        compatible = collections.defaultdict(list)
        missing_att = []
        unanchored_sights = []
        for slot, spec in slots.items():
            for aid in spec.get('accepts', []):
                compatible[slot].append(aid)
                entry = attachments.get(aid)
                if entry is None:
                    missing_att.append(aid)
                    label, sight, anchor_state = aid, False, 'Missing definition'
                else:
                    apack, _, ad = entry
                    label = display_name(aid, names)
                    sight = 'sight' in ad
                    apath, am = model_data(apack, ad, cache)
                    acounts = am[1] if am else collections.Counter()
                    anchor_state = 'Complete' if sight and all(present(acounts, n) for n in
                                    ('mount_base', 'sight_eye', 'sight_lens')) else 'Missing sight frames' if sight else 'N/A'
                    if sight and anchor_state != 'Complete':
                        unanchored_sights.append(aid)
                attachment_rows.append((rid, title, pack_id, slot, aid, label, 'Yes' if sight else 'No',
                                        anchor_state, 'Declared compatible; physical fit not rechecked',
                                        str(path.relative_to(ROOT))))
        mag_ids = feed_data.get('accepts', []) if feed_kind in ('magazine', 'belt') else []
        if isinstance(mag_ids, str):
            mag_ids = [mag_ids]
        missing_mags = []
        capacities = []
        for mid in mag_ids:
            entry = magazines.get(mid)
            if entry is None:
                missing_mags.append(mid)
                cap, modelled, label = None, 'Unknown', mid
            else:
                _, _, md = entry
                cap = md.get('capacity')
                modelled = 'Yes' if md.get('model') else 'No'
                label = display_name(mid, names)
                capacities.append(str(cap))
            magazine_rows.append((rid, title, pack_id, feed_kind, mid, label, cap, modelled,
                                  'Declared compatible', str(path.relative_to(ROOT))))
        actions = gun.get('animations', {})
        clips = set()
        for action, raw in sorted(actions.items()):
            for seg in segments(raw):
                clip = seg.get('clip', '')
                clips.add(clip)
                animation_rows.append((rid, title, pack_id, action, clip, seg.get('start'), seg.get('end'),
                                       seg.get('speed'), animation_kind(pack_id, gun.get('model'), rid, actions)))
        anim_origin = animation_kind(pack_id, gun.get('model'), rid, actions)
        anim_type = 'Stock/generated' if 'stock template' in anim_origin else \
            'Custom authored' if 'Custom Shining' in anim_origin else 'Pack-source converted'
        third_person = gun.get('thirdPerson', {}).get('animation', 'Default (not declared)')
        todo = []
        def add(priority, category, detail):
            todo.append((priority, category, detail))
        if model_error:
            add('P0', 'Model', f'Model missing or unreadable: {model_error}')
        if missing_mags:
            add('P0', 'Magazine', f'Resolve missing accepted magazines: {", ".join(missing_mags)}')
        if missing_att:
            add('P0', 'Attachment', f'Resolve missing accepted attachments: {", ".join(missing_att)}')
        if overlay.startswith('RPG'):
            add('P0', 'Sight capture', 'Verify the offset RPG iron sight at full ADS in the current client')
        else:
            add('P1', 'Sight capture', 'Capture current full ADS; historical fs55-c result is stale')
        if rid == 'mwnakara:na0.9hotfix/na.cybershot':
            add('P1', 'Eject geometry', 'Place the ejection port visually; repaired zero-scale frame still uses its old muzzle-collapsed point')
        if missing:
            add('P1', 'Anchor nodes', 'Author ' + ', '.join(missing))
        if iron_axis != 'Pass' and not any(n in missing for n in ('sight_rear', 'sight_front')):
            add('P1', 'Iron geometry', 'Repair sight_rear/front line or orientation')
        if bore_axis != 'Pass' and not any(n in missing for n in ('socket_breech', 'socket_muzzle')):
            add('P1', 'Bore geometry', 'Repair breech/muzzle line or muzzle orientation')
        if unanchored_sights:
            add('P1', 'Sight attachments', f'Author mount_base/eye/lens on {len(set(unanchored_sights))} accepted sights')
        if has_arm_chains and not grip_pair:
            add('P1', 'Hand contacts', 'Author grip_r and grip_l and verify their hold poses')
        elif not has_arm_chains:
            add('P2', 'Hand rig', 'Provide a compatible first-person arm chain for node-driven IK')
        if not {'idle', 'fire'} <= actions.keys():
            add('P1', 'Animation', 'Review missing core actions: ' + ', '.join(sorted({'idle', 'fire'} - actions.keys())))
        if feed_kind in ('magazine', 'belt') and not any(a in actions for a in ('reloadTactical', 'reloadEmpty', 'loadStart')):
            add('P2', 'Animation', 'Review magazine reload animation coverage')
        if raw_errors:
            add('P2', 'Full contract', 'Resolve model and manual-field gate errors before full anchor placement')
        priority = 'P0' if any(t[0] == 'P0' for t in todo) else 'P1' if any(t[0] == 'P1' for t in todo) else 'P2'
        for p, category, detail in todo:
            task_rows.append((rid, title, pack_id, p, category, detail, 'Open',
                              'Current staged assets' if category != 'Sight capture' else 'Needs new in-client capture'))
        gun_rows.append((rid, title, pack_id, priority, 'No', 'Needs current capture', sight_status,
                         hist_configs, hist_gated, hist_pass, overlay or 'None',
                         feed_kind, feed_data.get('capacity') if feed_kind == 'internal' else None,
                         len(mag_ids), ', '.join(mag_ids), ', '.join(capacities),
                         len(slots), sum(map(len, compatible.values())),
                         len(compatible.get('sight', [])), ', '.join(compatible.get('sight', [])),
                         ', '.join(f'{k}:{len(v)}' for k, v in compatible.items()),
                         anim_origin, anim_type, third_person, len(actions), ', '.join(sorted(actions)),
                         ', '.join(sorted(clips)),
                         grip_status, f'{len(required)-len(missing)}/{len(required)}', contract,
                         len(todo), ' | '.join(f'{t[0]} {t[1]}: {t[2]}' for t in todo),
                         str(path.relative_to(ROOT)), str(model_path.relative_to(ROOT)) if model_path else ''))
        node_rows.append((rid, title, pack_id, overlay or 'None',
                          *(('Yes' if present(counts, n) else 'No') for n in GUN + ('socket_mag',)),
                          iron_axis, bore_axis, 'Yes' if has_arm_chains else 'No', grip_status,
                          'Yes' if 'aimNode' in gun.get('ads', {}) else 'No',
                          'Yes' if 'aim' in gun.get('viewmodel', {}) else 'No',
                          contract, '; '.join(raw_errors), str(model_path.relative_to(ROOT)) if model_path else ''))
        summary[priority] += 1
        summary['guns'] += 1
        summary['grip_active'] += grip_status == 'Active prototype'
        summary['full_contract_pass'] += contract == 'Pass'
        summary['historical_iron_pass'] += sight_status.startswith('Historical <=2')
        summary['bore_pass'] += bore_axis == 'Pass'
        pack_summary[pack_id]['guns'] += 1
        pack_summary[pack_id]['bore_pass'] += bore_axis == 'Pass'
        pack_summary[pack_id]['grip_active'] += grip_status == 'Active prototype'
    for gun_id, captures in sorted(capture.items()):
        for row in captures:
            sight_rows.append((gun_id, row.get('cfg'), row.get('sight'), row.get('kind'),
                               'Yes' if row.get('declared') else 'No', 'Yes' if row.get('closed') else 'No',
                               row.get('gateErr'), row.get('err'), row.get('key'),
                               'Historical fs55-c; not proof for current staged model', row.get('shot')))
    summary['current_sight_proven'] = 0
    summary['tasks'] = len(task_rows)
    summary['attachment_fits'] = len(attachment_rows)
    summary['magazine_fits'] = len(magazine_rows)
    summary['historical_sight_rows'] = len(sight_rows)
    wb = Workbook()
    summary_ws = wb.active
    summary_ws.title = 'Summary'
    summary_ws.append(('Metric', 'Count', 'Meaning'))
    for key, meaning in (
        ('guns', 'Current staged gun definitions'), ('P0', 'Guns with a blocker or RPG visual gate'),
        ('P1', 'Guns with missing anchors or current sight proof'), ('P2', 'Lower-priority follow-up'),
        ('grip_active', 'Playable node-driven hand prototype'),
        ('current_sight_proven', 'Current-build in-client full-ADS proofs'),
        ('full_contract_pass', 'Ready for full anchor placement'),
        ('historical_iron_pass', 'Passed old fs55-c gate; not current proof'),
        ('bore_pass', 'Current staged breech/muzzle frames agree'),
        ('tasks', 'Open task rows'), ('attachment_fits', 'Declared gun-to-attachment fits'),
        ('magazine_fits', 'Declared gun-to-magazine fits'),
        ('historical_sight_rows', 'Historical configuration captures')):
        summary_ws.append((key, summary[key], meaning))
    summary_ws.append(('', '', ''))
    summary_ws.append(('Pack id', 'Guns', 'Bore pass', 'Active grip prototype'))
    for pid, counts in sorted(pack_summary.items()):
        summary_ws.append((pid, counts['guns'], counts['bore_pass'], counts['grip_active']))
    summary_ws.freeze_panes = 'A2'
    summary_ws.column_dimensions['A'].width = 65
    summary_ws.column_dimensions['B'].width = 15
    summary_ws.column_dimensions['C'].width = 66
    summary_ws.column_dimensions['D'].width = 25
    for cell in summary_ws[1]:
        cell.fill = PatternFill('solid', fgColor=NAVY)
        cell.font = Font(color='FFFFFF', bold=True)
    readme = sheet(wb, 'Read Me', ('Topic', 'Interpretation'), [
        ('Scope', f'{len(packs)} active client packs; {len(guns)} guns; generated from content/client'),
        ('Current sight proof', 'No gun is marked proven on the current build: a new full-ADS capture is required.'),
        ('Historical sight evidence', 'fs55-c rows may predate model and renderer edits. <=2 px is historical only.'),
        ('Model-space evidence', 'Axis checks use staged glTF node frames. The three RPG overlays additionally project the front sight onto centre.'),
        ('Attachment compatibility', 'Declared top-level slot accepts only. It does not prove visual fit or nested mounts.'),
        ('Magazine compatibility', 'Declared feed accepts only; internal feeds have no magazine item.'),
        ('Animation provenance', 'Inferred from converter route/model path. It does not certify animation quality.'),
        ('Node compliance', 'Full contract includes geometry and rejection of old manual ADS fields. A node count alone is insufficient.'),
        ('Grip prototype', 'Shining AK-74 has grip_r/l. Its skinned arms target them in held poses and use clip hands during reload/inspect.'),
        ('P0/P1/P2', 'P0 blocks play or is the requested RPG gate; P1 is needed for the anchor contract; P2 is follow-up.'),
        ('Capture source', str(args.capture)),
        ('Rebuild', 'python3 tools/internal/export_gun_todo.py'),
    ], {'Topic': 28, 'Interpretation': 100})
    for row in readme.iter_rows(min_row=2):
        row[1].alignment = Alignment(wrap_text=True, vertical='top')
        readme.row_dimensions[row[0].row].height = 29
    guns_ws = sheet(wb, 'Guns',
        ('Gun id', 'Name', 'Pack id', 'Priority', 'Sights proven now?', 'Current sight status',
         'Historical iron', 'Historical configs', 'Historical gated', 'Historical passes', 'Staged overlay',
         'Feed', 'Internal capacity', 'Compatible magazines', 'Magazine ids', 'Magazine capacities',
         'Attachment slots', 'Compatible attachments', 'Sight attachments', 'Sight ids', 'Attachments by slot',
         '1P animation provenance', 'Stock or custom?', '3P pose set', 'Action count', 'Actions',
         'Declared glTF clips', 'Hand grip status',
         'Required nodes present', 'Full node contract', 'TODO count', 'TODO summary', 'Definition file', 'Model file'),
        gun_rows, {'Gun id': 52, 'Name': 26, 'Pack id': 47, 'Historical iron': 30, 'Staged overlay': 22,
                   'Magazine ids': 70, 'Sight ids': 70, 'Attachments by slot': 45,
                   '1P animation provenance': 35, 'Stock or custom?': 24, '3P pose set': 30,
                   'Actions': 65, 'Declared glTF clips': 35,
                   'TODO summary': 110, 'Definition file': 85, 'Model file': 85})
    for row in guns_ws.iter_rows(min_row=2):
        row[3].fill = PatternFill('solid', fgColor=RED if row[3].value == 'P0' else AMBER)
        row[4].fill = PatternFill('solid', fgColor=RED)
        row[6].fill = PatternFill('solid', fgColor=GREEN if str(row[6].value).startswith('Historical <=2') else AMBER)
        row[29].fill = PatternFill('solid', fgColor=GREEN if row[29].value == 'Pass' else RED)
        if row[10].value != 'None':
            row[10].fill = PatternFill('solid', fgColor=AMBER)
        for cell in (row[-2], row[-1]):
            if cell.value:
                cell.hyperlink = (ROOT / cell.value).as_uri()
                cell.font = Font(color='0563C1', underline='single')
    sheet(wb, 'Nodes',
          ('Gun id', 'Name', 'Pack id', 'Overlay', *GUN, 'socket_mag', 'Iron axis', 'Bore axis',
           'Skinned arm chains', 'Grip status', 'Manual ads.aimNode', 'Manual viewmodel.aim',
           'Full contract', 'Contract issues', 'Model file'), node_rows,
          {'Gun id': 52, 'Name': 26, 'Pack id': 47, 'Contract issues': 105, 'Model file': 85})
    tasks_ws = sheet(wb, 'Tasks', ('Gun id', 'Name', 'Pack id', 'Priority', 'Category', 'Action', 'State', 'Evidence'),
          task_rows, {'Gun id': 52, 'Name': 26, 'Pack id': 47, 'Action': 110, 'Evidence': 40})
    for row in tasks_ws.iter_rows(min_row=2):
        row[3].fill = PatternFill('solid', fgColor=RED if row[3].value == 'P0' else AMBER if row[3].value == 'P1' else GREEN)
    sight_ws = sheet(wb, 'Sight Checks', ('Gun id', 'Config', 'Sight id', 'Detected picture', 'Declared aim', 'Closed optic',
                             'Historical gate px', 'Historical error px', 'Capture key', 'Evidence limit', 'Screenshot'),
          sight_rows, {'Gun id': 52, 'Sight id': 52, 'Capture key': 85, 'Evidence limit': 68, 'Screenshot': 100})
    for row in sight_ws.iter_rows(min_row=2):
        cell = row[-1]
        if cell.value:
            cell.hyperlink = pathlib.Path(cell.value).as_uri()
            cell.font = Font(color='0563C1', underline='single')
    sheet(wb, 'Attachments', ('Gun id', 'Gun name', 'Pack id', 'Slot', 'Attachment id', 'Attachment name',
                              'Sight?', 'Sight frames', 'Compatibility evidence', 'Gun definition'),
          attachment_rows, {'Gun id': 52, 'Pack id': 47, 'Attachment id': 58,
                            'Compatibility evidence': 50, 'Gun definition': 85})
    sheet(wb, 'Magazines', ('Gun id', 'Gun name', 'Pack id', 'Feed', 'Magazine id', 'Magazine name',
                            'Capacity', 'Modelled?', 'Compatibility evidence', 'Gun definition'),
          magazine_rows, {'Gun id': 52, 'Pack id': 47, 'Magazine id': 58,
                          'Compatibility evidence': 35, 'Gun definition': 85})
    sheet(wb, 'Animations', ('Gun id', 'Gun name', 'Pack id', 'Action', 'Clip', 'Start s', 'End s',
                             'Speed', 'Provenance'), animation_rows,
          {'Gun id': 52, 'Pack id': 47, 'Action': 24, 'Clip': 38, 'Provenance': 40})
    args.out.parent.mkdir(parents=True, exist_ok=True)
    wb.save(args.out)
    print(f'{args.out}: {len(gun_rows)} guns, {len(task_rows)} tasks, {len(attachment_rows)} '
          f'attachment fits, {len(magazine_rows)} magazine fits, {len(animation_rows)} animation segments, '
          f'{len(sight_rows)} historical sight rows')


if __name__ == '__main__':
    main()
