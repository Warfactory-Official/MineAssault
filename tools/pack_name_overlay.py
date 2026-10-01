#!/usr/bin/env python3
"""Apply human pack titles to the staged client and server pack metadata.

Pack ids remain stable handshake keys. The visible pack description is always
"[MA] <Name> <Version if applicable>" for creative tabs, tooltips and the
resource-pack list. Converter output remains the immutable source.
"""
import argparse
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
NAMES = {
    'ma_rails': 'Rails',
    'ma_synth': 'Shared Audio',
    'mwarchive.armed_forces_of_the_russian_federation': 'Armed Forces of the Russian Federation',
    'mwarchive.bespokesuits': 'Bespoke Suits',
    'mwarchive.blockade-weapon-pack-1.1__blockade-pack-1.1': 'Blockade Weapon Pack 1.1',
    'mwarchive.bundeswehr': 'Bundeswehr',
    'mwarchive.call_of_duty_content_pack': 'Call of Duty Content Pack',
    'mwarchive.callofduty_reloaded': 'Call of Duty Reloaded',
    'mwarchive.cod4_pack_by_knuspie': 'Call of Duty 4 by Knuspie',
    'mwarchive.cool-guns_v1.1': 'Cool Guns 1.1',
    'mwarchive.dimas_chechen_war': "Dima's Chechen War",
    'mwarchive.ecw_insurgency_2': 'ECW Insurgency 2',
    'mwarchive.ecwlowpoly_operation': 'ECW Low Poly Operation',
    'mwarchive.eftnear__eft': 'Escape from Tarkov',
    'mwarchive.entry_team_0.4': 'Entry Team 0.4',
    'mwarchive.espace-from_minecraft-0.1.1': 'Espace from Minecraft 0.1.1',
    'mwarchive.fairhell-1.1.0-contentpack': 'Fairhell 1.1.0',
    'mwarchive.firstlightsmp0.1': 'First Light SMP 0.1',
    'mwarchive.half-life_2_pack': 'Half-Life 2',
    'mwarchive.just_a_minigun': 'Just a Minigun',
    'mwarchive.militarypack-1.0.2__militarypack-1.0.2': 'Military Pack 1.0.2',
    'mwarchive.mk18': 'MK18',
    'mwarchive.modularwarfare_shining': 'Modular Warfare Shining',
    'mwarchive.mw19_0.2': 'MW19 0.2',
    'mwarchive.mw_gun1g-20260221t150434z-3-001__stcop_wp_2.0_guns': 'STCOP Weapon Pack 2.0',
    'mwarchive.mw_gun1g_4-20260221t150452z-3-001__boomsticks_and_sharpsticks': 'Boomsticks and Sharpsticks',
    'mwarchive.mw_gun1g_4-20260221t150452z-3-001__stcop_wp_redux': 'STCOP Weapon Pack Redux',
    'mwarchive.myguns': 'My Guns',
    'mwarchive.myguns-early': 'My Guns Early',
    'mwarchive.pcw-1.0-contentpack': 'PCW 1.0',
    'mwarchive.pro_2_type': 'Pro 2 Type',
    'mwarchive.prototype-1.0.16f-contentpack': 'Prototype 1.0.16f',
    'mwarchive.qimdemolitionpack_1.0__qimdemolitionpack_1.0': 'QIM Demolition Pack 1.0',
    'mwarchive.qimpacks_0.0.7__qimattachmentspack_0.0.7': 'QIM Attachments 0.0.7',
    'mwarchive.qimpacks_0.0.7__qimweaponspack_0.0.7': 'QIM Weapons 0.0.7',
    'mwarchive.s.t.a.l.k.e.r-pack__s.t.a.l.k.e.r._guns': 'S.T.A.L.K.E.R. Guns',
    'mwarchive.stalker_xelen_guns': 'S.T.A.L.K.E.R. Xelen Guns',
    'mwarchive.tasty-guns-v1.0': 'Tasty Guns 1.0',
    'mwarchive.the_autumn_soldiers': 'The Autumn Soldiers',
    'mwarchive.thegreatwar_v1.0__ww1': 'The Great War 1.0',
    'mwarchive.veniamin-contentpack': 'Veniamin',
    'mwarchive.vulkan-m_malyuk__vulkan-m_malyuk': 'Vulkan-M Malyuk',
    'mwlevka.levkapack_0.3.0_beta_3': 'Levka Pack 0.3.0 Beta 3',
    'mwnakara.na0.9hotfix': 'Nakara 0.9 Hotfix',
    'mwnakara.nakara_1.7': 'Nakara 1.7',
    'mwshining.official': 'Shining Official',
    'mwshining.simplepart': 'Shining Simple Parts',
    'mwwarzone.warzone0.1': 'Warzone 0.1',
    'tz_tacz.tacz_default_gun': 'TACZ Default Guns',
}


def descriptions(source):
    rows = {}
    for meta in source.glob('*/*/pack.mcmeta'):
        data = json.loads(meta.read_text())
        ident = data['mineassault']['id']
        rows[ident] = (meta, data)
    if set(rows) != set(NAMES):
        raise ValueError(f'pack name catalogue differs: missing {sorted(set(rows)-set(NAMES))}; '
                         f'extra {sorted(set(NAMES)-set(rows))}')
    return rows


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source', type=Path, default=ROOT.parent / 'modular-archive-gltf/mineassault')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()
    rows = descriptions(args.source)
    for side in ('client', 'server'):
        for ident, (meta, data) in rows.items():
            target = ROOT / 'run' / side / 'mineassault/packs' / ident / 'pack.mcmeta'
            expected = json.loads(meta.read_text())
            expected['pack']['description'] = '[MA] ' + NAMES[ident]
            if ident == 'tz_tacz.tacz_default_gun':
                expected['mineassault']['anchors'] = True
            actual = json.loads(target.read_text())
            if args.verify_only:
                if actual != expected:
                    raise ValueError(f'{side}: {ident} pack name differs')
            elif actual not in (data, expected):
                raise ValueError(f'{side}: {ident} has unrelated pack metadata edits')
            elif actual != expected:
                target.write_text(json.dumps(expected, indent=2) + '\n')
        print(f'{side}: {len(rows)} pack names {"verified" if args.verify_only else "staged"}')


if __name__ == '__main__':
    main()
