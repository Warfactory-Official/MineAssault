#!/usr/bin/env python3
"""recipes.py: default gunsmith table / ammo press / armor smithing table costs -> content/packs/<pack>/data, src/main/resources/data.

materials.json: wood / polymer share of the model surface. rounds.json: WFLib catalogue calibres the packs feed.
Rerun after adding a gun, magazine, attachment, grenade, armour piece, backpack or calibre; files no longer produced are deleted.
"""
import json
import math
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PACKS = ROOT / 'content/packs'
MOD_DATA = ROOT / 'src/main/resources/data/mineassault/recipe'
TABLE, PRESS, ARMOR = 'gunsmith_table', 'ammo_press', 'armor_smithing_table'
MATERIALS = json.loads((HERE / 'materials.json').read_text())
ROUNDS = json.loads((HERE / 'rounds.json').read_text())
MAX_COSTS = 6
# Grips, butt pads.
MIN_SHARE = .08

IRON, NUGGET, GOLD, GOLD_NUGGET = 'iron_ingot', 'iron_nugget', 'gold_ingot', 'gold_nugget'
SLOT_LIST = {'sight': 'sights', 'barrel': 'muzzle', 'grip': 'grips', 'magnifier': 'sights', 'mount': 'mounts',
             'bipod': 'bipods', 'stock': 'stocks', 'flashlight': 'lights', 'laser': 'lights'}

PACK_LIST = {'assault': 'rifles', 'scar': 'rifles', '9x39': 'rifles', 'bolt': 'snipers', 'gpmg': 'machine_guns',
             'lmgs': 'machine_guns'}


def ingredient(name, n):
    if name.startswith('#'):
        return {'tag': 'minecraft:' + name[1:], 'count': n}
    return {'item': 'minecraft:' + name, 'count': n}


def recipe(station, group, costs, result, count=1, components=None, conditions=None):
    costs = {k: n for k, n in costs.items() if n}
    if not 0 < len(costs) <= MAX_COSTS:
        raise ValueError(f'{result}: {len(costs)} costs')
    out = {}
    if conditions:
        out['neoforge:conditions'] = [{'type': 'neoforge:item_exists', 'item': i} for i in conditions]
    out |= {'type': f'mineassault:{station}', 'group': group,
            'ingredients': [ingredient(k, n) for k, n in costs.items()], 'result': {'id': result, 'count': count}}
    if components:
        out['result']['components'] = components
    return out


def at_least(low, value):
    return max(low, round(value))


def feeds(gun, magazines):
    feed = gun['feed']
    if 'internal' in feed:
        return feed['internal']['calibres'][0]
    accepts = next(iter(feed.values()))['accepts']
    return next(magazines[a]['calibre'] for a in accepts if a in magazines)


def sight_costs(sight):
    zoom = max([1, *sight.get('zoom', [])])
    if sight.get('pip'):
        return {'glass': 2, 'amethyst_shard': at_least(1, zoom / 6)}
    return {'glass_pane': 1, 'redstone': 1}


def gun_costs(gid, gun, magazines, attachments):
    share, mass = MATERIALS[gid], gun['massKg']
    wood, polymer = share.get('wood', 0), share.get('polymer', 0)
    if polymer < MIN_SHARE:
        polymer = 0
    calibre = ROUNDS[feeds(gun, magazines)]
    bullet = float(re.match(r'wflib:(\d+(?:\.\d+)?)x', feeds(gun, magazines)).group(1)) \
        if calibre['kind'] in ('rifle', 'autocannon') else 0
    modes = gun.get('fireModes', [])
    auto = 'auto' in modes or 'burst' in modes
    costs = {IRON: min(48, at_least(4, (3 + 3.5 * mass) * (1 - wood - polymer))),
             '#planks': at_least(2, 4 * mass * wood) if wood else 0,
             GOLD: at_least(1, 2 * mass * polymer) if polymer else 0,
             'redstone': 4 if auto else 2 if gun.get('action') != 'manual' else 0}
    guided = calibre['kind'] == 'rocket' and 'missile' in calibre['rounds'].values()
    if guided:
        costs['ender_eye'] = 1
    if 'belt' in gun['feed'] or bullet >= 12 or guided:
        costs['diamond'] = 4 if gun['rpm'] >= 2000 else 2 if bullet >= 12 or mass > 20 else 1
    fitted = gun.get('slots', {}).get('sight', {}).get('default')
    if fitted and not guided:
        costs['amethyst_shard'] = sight_costs(attachments[fitted].get('sight', {})).get('amethyst_shard', 0)
    return costs


def magazine_costs(mid, mag):
    belt = mag.get('feed') == 'belt'
    polymer = MATERIALS.get(mid, {}).get('polymer', 0) > .4
    size = ROUNDS[mag['calibre']]['massKg'] * mag['capacity']
    if 'loose' in mid:
        return {NUGGET: at_least(4, mag['capacity'] / 5)}
    return {IRON: at_least(1, size * (1 if polymer else 2.5)), GOLD_NUGGET: at_least(2, size * 6) if polymer else 0,
            'copper_ingot': 2 if belt or mag['capacity'] > 40 else 1}


def attachment_costs(aid, att):
    slot, mass = att['slot'], att['massKg']
    if att.get('weapon'):
        return {IRON: at_least(6, 5 * mass), GOLD_NUGGET: 4, 'redstone': 1}
    if slot == 'sight':
        costs = {IRON: at_least(1, 3 * mass)} | sight_costs(att['sight'])
        sensors = json.dumps(att)
        if '"nvg"' in sensors:
            costs['golden_carrot'] = 1
        if '"thermal"' in sensors:
            costs['blaze_powder'] = 2
        if 'rangefinder' in att or aid.endswith('javelin_clu'):
            costs['redstone'] = 2
        return costs
    if slot == 'barrel':
        return {IRON: at_least(2, 5 * mass), '#wool': 2} if att.get('suppressor') else {IRON: 1, NUGGET: at_least(1, 9 * mass)}
    return {
        'magnifier': {IRON: 1, 'glass': 2, 'amethyst_shard': 1},
        'mount': {IRON: 2},
        'bipod': {IRON: 3, NUGGET: 2},
        'stock': {GOLD: 1, IRON: 1, 'brown_dye': 1 if aid.endswith('_tan') else 0},
        'grip': {GOLD_NUGGET: 5},
        'flashlight': {IRON: 1, 'glass_pane': 1, 'glowstone_dust': 2, 'redstone': 1},
        'laser': {IRON: 1, 'glass_pane': 1, 'quartz': 1, 'redstone': 2},
    }[slot]


def grenade_costs(name):
    smoke = re.fullmatch(r'm18_(\w+)', name)
    if smoke:
        return {IRON: 1, 'gunpowder': 1, smoke.group(1) + '_dye': 2}
    return {'m67': {IRON: 2, 'gunpowder': 4}, 'rgd5': {IRON: 2, 'gunpowder': 4},
            'm84': {IRON: 1, 'gunpowder': 1, 'glowstone_dust': 3},
            'an_m14': {IRON: 2, 'blaze_powder': 3}}[name]


# Plate material by def id suffix; diamonds from rifle ceramics up.
PLATES = {
    'aramid': lambda w: {'#wool': at_least(2, 6 * w), GOLD: 1},
    'pe': lambda w: {GOLD: at_least(2, 3 * w)},
    'steel': lambda w: {IRON: at_least(3, 3 * w)},
    'steel_heavy': lambda w: {IRON: at_least(3, 3 * w)},
    'hybrid': lambda w: {IRON: at_least(1, w), GOLD: at_least(1, w), 'quartz': 2},
    'alumina': lambda w: {'quartz': 8, GOLD: 2, 'diamond': 1},
    'sic': lambda w: {'quartz': 8, GOLD: 2, 'diamond': 2},
    'b4c': lambda w: {'quartz': 8, GOLD: 2, 'diamond': 3},
    'ti': lambda w: {IRON: at_least(3, 2 * w), 'diamond': 1},
    'br4': lambda w: {'quartz': 6, IRON: 4, 'diamond': 1},
    'br5': lambda w: {'quartz': 8, IRON: 6, 'diamond': 2},
}
EXO = {'exoskeleton_prototype': {'nether_star': 1, IRON: 32, GOLD: 8, 'piston': 4, 'redstone': 16},
       'exoskeleton': {'nether_star': 3, 'netherite_ingot': 2, IRON: 48, GOLD: 12, 'piston': 8, 'redstone': 32}}


# Crafted charged: vanilla has no FE source.
CELLS = {'exo_cell': (400_000, {IRON: 2, 'copper_ingot': 4, 'redstone_block': 2}),
         'exo_cell_large': (2_000_000, {IRON: 4, GOLD: 2, 'copper_ingot': 12, 'redstone_block': 8, 'diamond': 1})}


# ma_suits. Combat: cloth + plates by weight. Environmental: sealed layers.
SUITS = {'gunfight_light': {'#wool': 8, 'leather': 6, IRON: 4},
         'gunfight_medium': {'#wool': 10, 'leather': 8, IRON: 16, GOLD: 2},
         'gunfight_heavy': {'#wool': 12, 'leather': 10, IRON: 36, GOLD: 6, 'diamond': 2},
         'primitive_heavy': {IRON: 40, 'leather': 8, 'string': 8},
         'field_basic': {'#wool': 8, 'leather': 6, IRON: 4, 'slime_ball': 4, 'glass_pane': 2},
         'field_advanced': {'#wool': 10, 'leather': 8, IRON: 10, GOLD: 4, 'slime_ball': 8, 'glass_pane': 2},
         'chemical_basic': {'slime_ball': 8, 'dried_kelp': 16, '#wool': 4, 'glass_pane': 2},
         'fire_basic': {'#wool': 12, 'leather': 6, GOLD: 4, 'clay_ball': 8, 'glass_pane': 2},
         'gas_mask': {'dried_kelp': 6, 'slime_ball': 2, IRON: 1, 'glass_pane': 2}}


def armor_costs(aid, piece):
    """(group, costs)."""
    name, slot, w = aid.split(':')[1], piece['slot'], piece.get('weight', 0)
    if 'exo' in piece:
        return 'armor/exosuits', EXO[name]
    if name in SUITS:
        return 'armor/suits', SUITS[name]
    if slot == 'insert':
        return 'armor/plates', PLATES[max((k for k in PLATES if name.endswith('_' + k)), key=len)](w)
    metal = piece.get('wornFloor', 0) >= .4
    if slot == 'head':
        if not metal:
            return 'armor/helmets', {'#wool': 3, GOLD: at_least(1, 2 * w), IRON: 1, 'leather': 1}
        visor = w >= 2
        return 'armor/helmets', {IRON: at_least(3, 4 * w), 'leather': 1, 'glass_pane': 2 if visor else 0,
                                 'diamond': 1 if visor else 0}
    if slot == 'carrier':
        costs = {'leather': at_least(3, 1.5 * w), 'string': 4, NUGGET: 4}
        if 'protection' in piece:
            return 'armor/vests', costs | {'#wool': at_least(3, 2 * w), GOLD: at_least(2, w)}
        return 'backpacks/rigs', costs
    if slot == 'feet':
        return 'clothing/boots', {'leather': at_least(3, 2.5 * w), 'string': 2}
    return 'clothing/' + {'chest': 'jackets', 'legs': 'trousers'}[slot], {'#wool': at_least(2, 5 * w), 'string': 2}


def backpack_costs(pack):
    return {'leather': at_least(3, pack['slots'] / 2), 'string': 4, IRON: at_least(1, pack['slots'] / 8)}


SMALL = {'pistol': 30, 'rifle': 20, 'shotshell': 8, 'autocannon': 4, 'grenade': 4, 'rocket': 1}
SPECIAL = {'beanbag': {'white_wool': 1}, 'cheremukha7': {'spider_eye': 2}, 'volna_r': {'slime_ball': 1}}


def round_costs(calibre, name, kind):
    """(batch, costs)."""
    family, mass = calibre['kind'], calibre['massKg']
    batch = 5 if family == 'rifle' and mass >= .09 else SMALL[family]
    total = batch * mass
    if family == 'rocket':
        costs = {IRON: at_least(3, mass), 'gunpowder': at_least(4, mass), 'tnt': 2 if kind in ('tandem', 'missile') else 1}
        costs |= {'copper_ingot': 6 if kind == 'tandem' else 3} if kind in ('heat', 'tandem') else {}
        costs |= {'redstone': 4, 'ender_eye': 1} if kind == 'missile' else {}
        return batch, costs
    if family == 'grenade':
        shell = {IRON: 2, 'copper_ingot': 1}
        if kind == 'smoke':
            return batch, shell | {'gunpowder': 1, name.partition('_')[2] + '_dye' if '_' in name else 'white_dye': 4}
        return batch, shell | {'he': {'gunpowder': 4}, 'shot': {'gunpowder': 2, NUGGET: 12},
                               'thermobaric': {'gunpowder': 4, 'blaze_powder': 4},
                               'gas': {'gunpowder': 1, 'spider_eye': 4},
                               'flare': {'gunpowder': 1, 'glowstone_dust': 4}}[kind]
    if family == 'shotshell':
        costs = {'paper': 2, 'copper_ingot': 1, 'gunpowder': 2}
        extra = SPECIAL.get(name) or {IRON: 1}
    else:
        brass = 'STEEL' not in calibre['case']
        costs = {'copper_ingot': math.ceil(6 * total)} if brass else {IRON: math.ceil(4 * total)}
        costs['gunpowder'] = at_least(1, 8 * total * (.5 if family == 'pistol' or kind == 'subsonic' else 1))
        extra = {NUGGET: 4} if brass else {}
    extra = extra | {'ap': {'obsidian': 3}, 'hp': {GOLD_NUGGET: 4}, 'tracer': {'glowstone_dust': 2}, 'incendiary': {'blaze_powder': 2},
                     'he': {'tnt': 1} if name not in SPECIAL else {}}.get(kind, {})
    return batch, costs | extra


def round_list(calibre):
    if calibre['kind'] == 'rifle' and calibre['massKg'] >= .09:
        return 'heavy'
    return {'pistol': 'pistol', 'rifle': 'rifle', 'shotshell': 'shotgun', 'autocannon': 'heavy', 'grenade': 'launcher',
            'rocket': 'launcher'}[calibre['kind']]


def pack_list(pack):
    name = pack.name.removeprefix('ma_defaults_')
    return PACK_LIST.get(name, name)


def defs(kind):
    """Def id -> (pack dir, json)."""
    out = {}
    for f in sorted(PACKS.glob(f'*/mineassault/*/{kind}/**/*.json')):
        ns, path = f.relative_to(PACKS).parts[2], f.relative_to(PACKS / '/'.join(f.relative_to(PACKS).parts[:4]))
        out[f'{ns}:{path.with_suffix("")}'] = (PACKS / f.relative_to(PACKS).parts[0], json.loads(f.read_text()))
    return out


def build():
    files = {}

    def put(pack, station, did, body):
        ns, path = did.split(':')
        files[pack / 'data' / ns / 'recipe' / station / f'{path}.json'] = body

    guns, mags, atts = defs('guns'), defs('magazines'), defs('attachments')
    mag_defs, att_defs = {k: v for k, (_, v) in mags.items()}, {k: v for k, (_, v) in atts.items()}
    for did, (pack, d) in guns.items():
        group = 'guns/' + pack_list(pack)
        put(pack, TABLE, did, recipe(TABLE, group, gun_costs(did, d, mag_defs, att_defs), did))
    for did, (pack, d) in mags.items():
        group = 'magazines/' + pack_list(pack)
        put(pack, TABLE, did, recipe(TABLE, group, magazine_costs(did, d), did))
    for did, (pack, d) in atts.items():
        group = 'attachments/' + ('launchers' if d.get('weapon') else SLOT_LIST[d['slot']])
        put(pack, TABLE, did, recipe(TABLE, group, attachment_costs(did, d), did))
    for did, (pack, d) in defs('grenades').items():
        name = did.split(':')[1]
        group = 'grenades/' + ('smoke' if name.startswith('m18_') else 'hand')
        put(pack, PRESS, did, recipe(PRESS, group, grenade_costs(name), did))
    for did, (pack, d) in defs('armor').items():
        put(pack, ARMOR, did, recipe(ARMOR, *armor_costs(did, d), did))
    for did, (pack, d) in defs('backpacks').items():
        put(pack, ARMOR, did, recipe(ARMOR, 'backpacks/backpacks', backpack_costs(d), did))
    for cell, (charge, costs) in CELLS.items():
        files[MOD_DATA / ARMOR / f'{cell}.json'] = recipe(
            ARMOR, 'armor/exosuits', costs, f'wflib:{cell}', components={'wflib:energy': charge},
            conditions=[f'mineassault:{ARMOR}', f'wflib:{cell}'])
    for cid, calibre in ROUNDS.items():
        for name, kind in calibre['rounds'].items():
            batch, costs = round_costs(calibre, name, kind)
            path = f'{cid.split(":")[1]}/{name}'
            files[MOD_DATA / PRESS / f'{path}.json'] = recipe(
                PRESS, 'rounds/' + round_list(calibre), costs, calibre['item'], batch,
                {'wflib:ammo_variant': f'wflib:{path}'}, ['mineassault:ammo_press', calibre['item']])
    return files


def main():
    files = build()
    for old in [*PACKS.glob('*/data/*/recipe/*/**/*.json'), *MOD_DATA.glob('*/**/*.json')]:
        if old not in files:
            old.unlink()
            print('deleted', old.relative_to(ROOT))
    for path, body in files.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(body, indent=2) + '\n')
    print(len(files), 'recipes')


if __name__ == '__main__':
    main()
