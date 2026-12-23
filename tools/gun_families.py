"""Gun part families: table -> content/packs/ma_families (namespace ma_parts); --count = part item census.

Families group guns by mechanism + shared internals (bolt group, trigger group, spring, gas system). A gun in no
family is its own family. Barrel part = (barrel group, calibre, length class), across families (PACK_FORMAT maintenance).
"""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKS = ROOT / 'content' / 'packs'
PACK = PACKS / 'ma_families'
NS = 'ma_parts'

# id: (name, class or None, members[, maintenance extras]); `fragility` = manufacturing tolerance (< 1 tolerant). Rifles: GUN-PARTS groups (mag sharing + mechanism). Other classes: action category +
# calibre scale (pistols, SMGs, bolt actions, shotguns, launchers). Rationale per family: docs GUN-PARTS.md "Families".
def _ids(ns, names):
    return [f'{ns}:{n}' for n in names.split()]


TABLE = {
    'ak': ('AK', None, _ids('ma_rifles', 'akm ak_74m aks_74 aks_74u rpk') + _ids('ma_lmgs', 'rpk74m')
           + _ids('ma_assault', 'ak_101 ak_102 ak_104 ak_105 ak_107 ak_108 ak_109 ak_12 ak_12_2012 ak_200 ak_201 '
                                'ak_202 ak_203 ak_205 aek_971 aek_972 an_94 m70 rk_62 type_81')),
    'ar15': ('AR-15', None, _ids('ma_rifles', 'm4a1 m16a4 mk18 mk12 c8_iur ak_19')
             + _ids('ma_assault', 'hk416 hk433 acr arx160 grot beryl bren_2 g95 type_89')),
    'ar10': ('AR-10', None, _ids('ma_rifles', 'ar10a4') + _ids('ma_marksman', 'sr25 m110 hk417')),
    'g36': ('G36', None, _ids('ma_assault', 'g36 g36c xm8')),
    'sig55x': ('SIG 55x', None, _ids('ma_assault', 'sg_550 sg_551 sg_552 sg_553')),
    'hk33': ('HK33', 'rifle_blowback', _ids('ma_assault', 'hk33')),
    'mcx_spear': ('MCX Spear', None, _ids('ma_assault', 'mcx_spear mcx_spear_assaulter')),
    'scar_l': ('SCAR-L', None, _ids('ma_scar', 'mk16 scar16s scar_l_gb scar_l_nk scar_l_tt scar_sc')),
    'scar_h': ('SCAR-H', None, _ids('ma_scar', 'mk17 mk20_gb scar_h_gb scar_h_sf scar_h_tt')
               + _ids('ma_marksman', 'scar_h_pr')),
    'g3': ('G3', 'rifle_blowback', _ids('ma_marksman', 'g3')),
    'm14': ('M14', None, _ids('ma_marksman', 'm14 m14_du m21 mk14')),
    'svd': ('SVD', None, _ids('ma_marksman', 'svd svds svdk')),
    'sks': ('SKS', None, _ids('ma_marksman', 'sks') + _ids('ma_bullpups', 'sks')),
    '9x39': ('9x39', None, _ids('ma_9x39', '9a91 sr2 sr2m vsk_94') + _ids('ma_marksman', 'vss')),
    'bullpup_556': ('5.56 bullpup', None, _ids('ma_bullpups', 'famas l85a2 l85a3 l86a2 sar21 tavor mdr aug vhs2 '
                                                               'mkr f2000 pdr_c')),
    'bullpup_545': ('5.45 bullpup', None, _ids('ma_bullpups', 'kochevnik malyuk tkb0146')),
    'bullpup_762': ('7.62 bullpup', None, _ids('ma_bullpups', 'em2 rfb tkb408')),
    'g41': ('G41/G43', None, _ids('ma_ww2', 'g41 g43')),
    'mg42': ('MG42', 'belt_mg_recoil', _ids('ma_lmgs', 'mg42') + _ids('ma_gpmg', 'mg3')),
    'hk21': ('HK21', 'belt_mg_blowback', _ids('ma_gpmg', 'hk21e')),
    'barrett': ('Barrett', 'semi_am_recoil', _ids('ma_snipers', 'm82a1 xm109')),
    'bolt_internal': ('Bolt-action rifle', None, _ids('ma_bolt', 'kar98k mosin') + _ids('ma_snipers', 'm1903a1 r700')),
    'bolt_box_762': ('7.62x51 box-fed bolt-action', None, _ids('ma_snipers', 'm24a2 l96a1 cs5')),
    'bolt_magnum': ('.338 bolt-action', None, _ids('ma_snipers', 'awm c14 dtsrs')),
    'bolt_am_box': ('Box-fed anti-materiel bolt-action', None, _ids('ma_snipers', 'hecate2 ntw20')),
    'bolt_am_single': ('Anti-materiel single-feed bolt-action', None, _ids('ma_snipers', 'm93 trex')),
    'pump_12ga': ('12ga pump', None, _ids('ma_shotguns', 'rem870 spas12')),
    'gas_12ga': ('12ga box-fed gas shotgun', None, _ids('ma_shotguns', 'saiga12 vepr12 aa12')),
    'gl_40mm': ('40mm grenade launcher', None, _ids('ma_launch', 'm79 m320_standalone mgl')),
    'rocket': ('Rocket launcher', None, _ids('ma_launch', 'rpg7 smaw c90')),
    'pistol_tilt_9x19': ('9x19 tilting-barrel pistol', None, _ids('ma_pistols', 'g17 cz75b p226 usp')),
    'deagle': ('Desert Eagle', 'pistol_gas', _ids('ma_pistols', 'deagle')),
    'python': ('Python', None, _ids('ma_revolvers', 'colt_python colt_python_2020 python_nk')),
    'smg_9x19_closed': ('9x19 closed-bolt SMG', None, _ids('ma_smgs', 'mp5a3 mp5k')),
    'smg_9x19_open': ('9x19 open-bolt SMG', None, _ids('ma_ww2', 'mp38 mp40')),
    'smg_45_closed': ('.45 closed-bolt SMG', None, _ids('ma_smgs', 'ump45 vector')),
    'smg_45_open': ('.45 open-bolt SMG', None, _ids('ma_ww2', 'thompson m3')),
    'smg_762x25': ('7.62x25 open-bolt SMG', None, _ids('ma_ww2', 'ppsh41 pps43')),
}

# Soviet / Warsaw-bloc: loose tolerances, slower wear + fouling. SP-5/SP-6 9x39 line: tight, fragile (> 1).
TOLERANT, FRAGILE = 0.7, 1.5
FRAGILITY = {'ak': TOLERANT, 'svd': TOLERANT, 'sks': TOLERANT, 'smg_762x25': TOLERANT, '9x39': FRAGILE}
SOLO = {  # single-gun families: id -> (name, gun, fragility)
    'pkm': ('PKM', 'ma_lmgs:pkm', TOLERANT), 'rpd': ('RPD', 'ma_gpmg:rpd', TOLERANT),
    'dp27': ('DP-27', 'ma_ww2:dp27', TOLERANT), 'tt33': ('TT-33', 'ma_pistols:tt33', TOLERANT),
    'pm': ('PM', 'ma_pistols:pm', TOLERANT), 'svt_40': ('SVT-40', 'ma_ww2:svt_40', TOLERANT),
    'vz_58': ('vz. 58', 'ma_assault:vz_58', TOLERANT), 'vz61': ('vz. 61', 'ma_smgs:vz61', TOLERANT),
    'bizon': ('PP-19 Bizon', 'ma_smgs:bizon', TOLERANT), 'ks23': ('KS-23', 'ma_shotguns:ks23', TOLERANT),
    'groza': ('OTs-14 Groza', 'ma_bullpups:groza', FRAGILE),
}
for _id, (_name, _gun, _f) in SOLO.items():
    TABLE[_id] = (_name, None, [_gun])
    FRAGILITY[_id] = _f

ROLES = {'none': '', 'launcher': 'B Fc', 'revolver': 'B Bg Fc', 'pistol': 'B Bg Tg Sp',
         'pistol_gas': 'B Bg Tg Sp Gs', 'smg': 'B Bg Tg Sp', 'rifle_gas': 'B Bg Tg Sp Gs',
         'rifle_blowback': 'B Bg Tg Sp', 'bolt_action': 'B Bg Fc', 'bolt_action_am': 'B Bg Tg Sp',
         'semi_am': 'B Bg Tg Sp Gs', 'semi_am_recoil': 'B Bg Tg Sp', 'pump_shotgun': 'B Bg Fc',
         'auto_shotgun': 'B Bg Tg Sp Gs', 'belt_mg': 'B Bg Tg Sp Gs', 'belt_mg_recoil': 'B Bg Tg Sp',
         'belt_mg_blowback': 'B Bg Tg Sp', 'lmg': 'B Bg Tg Sp Gs'}
REF = {'launcher': 1000, 'revolver': 114, 'pistol': 114, 'pistol_gas': 114, 'smg': 250, 'bolt_action': 610,
       'bolt_action_am': 610, 'semi_am': 610, 'semi_am_recoil': 610, 'pump_shotgun': 500, 'auto_shotgun': 500}


def derive(d):
    """Maintenance.derive."""
    if d.get('disposable') or 'guided' in d:
        return 'none'
    feed = next(iter(d['feed']))
    action, flash, ops = d.get('action', 'closed'), d.get('flash', 'rifle'), d.get('operations', [])
    if flash == 'launcher':
        return 'launcher'
    if feed == 'internal' and action == 'open' and flash == 'pistol':
        return 'revolver'
    if 'slide' in ops:
        return 'pistol'
    if action == 'manual':
        return 'pump_shotgun' if 'pump' in ops else 'bolt_action' if feed == 'internal' else 'bolt_action_am'
    return {'shotgun': 'auto_shotgun', 'mg': 'belt_mg' if feed == 'belt' else 'lmg', 'pistol': 'smg',
            'sniper': 'semi_am'}.get(flash, 'rifle_gas')


def guns():
    mags, out = {}, {}
    for f in PACKS.glob('*/mineassault/*/magazines/**/*.json'):
        rel = f.relative_to(PACKS).parts
        mags[f'{rel[2]}:' + '/'.join(rel[4:])[:-5]] = json.loads(f.read_text())['calibre']
    for f in sorted(PACKS.glob('*/mineassault/*/guns/*.json')):
        ns = f.relative_to(PACKS).parts[2]
        d = json.loads(f.read_text())
        feed = next(iter(d['feed']))
        if feed == 'internal':
            cal = d['feed'][feed]['calibres'][0]
        else:
            acc = d['feed'][feed]['accepts']
            cal = mags[(acc if isinstance(acc, list) else [acc])[0]]
        out[f'{ns}:{f.stem}'] = (d, cal)
    return out


def families_on_disk():
    fams = {}
    for f in PACKS.glob('*/mineassault/*/families/*.json'):
        ns = f.relative_to(PACKS).parts[2]
        d = json.loads(f.read_text())
        fams[f'{ns}:{f.stem}'] = (d.get('maintenance', {}).get('class'), d['members'])
    return fams


def count():
    g = guns()
    fams = families_on_disk()
    family_of = {m: (fid, cls) for fid, (cls, ms) in fams.items() for m in ms}
    items, own = set(), 0
    for gid, (d, cal) in g.items():
        fid, cls = family_of.get(gid, (gid, None))
        own += gid not in family_of
        cls = cls or derive(d)
        length = d.get('ballistics', {}).get('barrelLength', 0) / REF.get(cls, 508)
        length = 'standard' if length == 0 else 'short' if length < 0.75 else 'long' if length > 1.15 else 'standard'
        for r in ROLES[cls].split():
            items.add((fid, r, cal, length) if r == 'B' else (fid, r))
    used = {f for f, *_ in items}
    print(f'guns {len(g)}, family files {len(fams)}, guns in own family {own}, families with parts {len(used)}, '
          f'part items {len(items)} (barrels {sum(1 for i in items if i[1] == "B")})')


def write():
    g = guns()
    for fid, (_, _, ms) in TABLE.items():
        missing = [m for m in ms if m not in g]
        if missing:
            raise SystemExit(f'{fid}: unknown guns {missing}')
    seen = {}
    for fid, (_, _, ms) in TABLE.items():
        for m in ms:
            if m in seen:
                raise SystemExit(f'{m} in {seen[m]} and {fid}')
            seen[m] = fid
    packs = sorted({next(p.name for p in PACKS.iterdir() if (p / 'mineassault' / m.split(':')[0] / 'guns'
                                                            / f'{m.split(":")[1]}.json').is_file())
                    for _, _, ms in TABLE.values() for m in ms})
    fam_dir = PACK / 'mineassault' / NS / 'families'
    for old in fam_dir.glob('*.json') if fam_dir.is_dir() else []:
        old.unlink()
    fam_dir.mkdir(parents=True, exist_ok=True)
    for fid, (name, cls, ms) in TABLE.items():
        o = {'name': name, 'members': ms}
        maint = {'class': cls} if cls else {}
        if fid in FRAGILITY:
            maint['fragility'] = FRAGILITY[fid]
        if maint:
            o['maintenance'] = maint
        (fam_dir / f'{fid}.json').write_text(json.dumps(o, indent=2) + '\n')
    meta = {'pack': {'pack_format': 34, 'description': '[MA] Gun part families'},
            'mineassault': {'id': 'ma_families', 'requires': packs}}
    (PACK / 'pack.mcmeta').write_text(json.dumps(meta, indent=2) + '\n')
    print(f'{len(TABLE)} families, {len(seen)} guns, requires {packs}')


if __name__ == '__main__':
    a = argparse.ArgumentParser(description=__doc__)
    a.add_argument('--count', action='store_true', help='census only, families as on disk')
    if a.parse_args().count:
        count()
    else:
        write()
