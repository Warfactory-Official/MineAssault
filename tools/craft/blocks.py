#!/usr/bin/env python3
"""blocks.py: crafting station block models and textures (python3 + Pillow). Models open in Blockbench."""
import json
import random
from pathlib import Path

from PIL import Image

from gear_elements import elements as gear

ASSETS = Path(__file__).resolve().parents[2] / 'src/main/resources/assets/mineassault'
LEVKA = Path(__file__).resolve().parents[2] / 'content/packs/ma_levka_gear/assets/ma_levka'
GEAR = {'vest': 'armor/6b45', 'helmet': 'armor/6b47', 'backpack': 'backpack/bercut'}
FACES = ('north', 'south', 'west', 'east', 'up', 'down')


def ramp(*hexes):
    return [tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) for h in hexes]


WOOD = ramp('4a3320', '5b4029', '6a4b31', '7a583a', '8a6644')
STEEL = ramp('4b5157', '5d646b', '707880', '868f97', 'a2abb2')
DARK = ramp('22262a', '2c3136', '383e44', '464d54', '59616a')
BRASS = ramp('7a5418', '9c6f22', 'bf8d31', 'dcae4b', 'f2d27c')
MAT = ramp('1f3a33', '26463d', '2d5248', '386357', '4a7a6c')
LEATHER = ramp('4a2512', '5f3219', '753f21', '8c4f2c', 'a4643c')
RED = ramp('5c1512', '7a1c17', '99251d', 'b83328', 'd4574a')


def sheet(tones, seed, grain=None):
    """16 x 16 of mid tones; grain 'x': streaks along x, else specks."""
    rnd = random.Random(seed)
    img = Image.new('RGB', (16, 16))
    for y in range(16):
        x = 0
        while x < 16:
            run = rnd.randint(3, 7) if grain == 'x' else rnd.randint(1, 3)
            tone = rnd.choices((1, 2, 3), (2, 5, 2))[0]
            for i in range(x, min(16, x + run)):
                img.putpixel((i, y), tones[tone])
            x += run
    return img


def bevel(img, tones, box=(0, 0, 16, 16)):
    x0, y0, x1, y1 = box
    for x in range(x0, x1):
        img.putpixel((x, y0), tones[4])
        img.putpixel((x, y1 - 1), tones[0])
    for y in range(y0, y1):
        img.putpixel((x0, y), tones[3] if y0 < y < y1 - 1 else img.getpixel((x0, y)))
        img.putpixel((x1 - 1, y), tones[1] if y0 < y < y1 - 1 else img.getpixel((x1 - 1, y)))
    return img


def planks(seed):
    img = sheet(WOOD, seed, 'x')
    rnd = random.Random(seed + 1)
    for y in (3, 7, 11, 15):
        for x in range(16):
            img.putpixel((x, y), WOOD[0])
        for x in range(16):
            if rnd.random() < .8:
                img.putpixel((x, y - 3), WOOD[4 if rnd.random() < .5 else 3])
        joint = rnd.randrange(2, 14)
        for dy in (1, 2, 3):
            img.putpixel((joint, y - dy), WOOD[0])
    return img


def mat():
    img = bevel(sheet(MAT, 5), MAT)
    for i in range(3, 14, 3):
        for j in range(1, 15):
            for xy in ((i, j), (j, i)):
                if (j + i) % 2:
                    img.putpixel(xy, MAT[4])
    return img


def drawers():
    img = sheet(WOOD, 11, 'x')
    for y in (0, 8):
        bevel(img, WOOD, (0, y, 16, y + 8))
        for x in range(6, 10):
            img.putpixel((x, y + 3), BRASS[3])
            img.putpixel((x, y + 4), BRASS[1])
    return img


TEXTURES = {
    'planks': lambda: planks(3),
    'drawers': drawers,
    'mat': mat,
    'steel': lambda: bevel(sheet(STEEL, 7), STEEL),
    'dark_steel': lambda: bevel(sheet(DARK, 8), DARK),
    'brass': lambda: bevel(sheet(BRASS, 9), BRASS),
    'leather': lambda: bevel(sheet(LEATHER, 13), LEATHER),
    'red': lambda: bevel(sheet(RED, 10), RED),
}


def box(frm, to, tex, rot=None, **per_face):
    """UV: one texel per model unit, anchored so that neighbouring parts do not repeat."""
    w, h, d = (b - a for a, b in zip(frm, to))
    size = {'north': (w, h), 'south': (w, h), 'west': (d, h), 'east': (d, h), 'up': (w, d), 'down': (w, d)}
    start = {'north': (16 - to[0], 16 - to[1]), 'south': (frm[0], 16 - to[1]), 'west': (frm[2], 16 - to[1]),
             'east': (16 - to[2], 16 - to[1]), 'up': (frm[0], frm[2]), 'down': (frm[0], 16 - to[2])}
    faces = {}
    for f in FACES:
        u, v = (min(max(0, s), 16 - n) for s, n in zip(start[f], size[f]))
        if per_face.get(f) == 'drawers':
            u, v = 8 - w / 2, 0
        faces[f] = {'uv': [u, v, u + size[f][0], v + size[f][1]], 'texture': '#' + per_face.get(f, tex)}
    out = {'from': list(frm), 'to': list(to), 'faces': faces}
    if rot:
        axis, angle, origin = rot
        out['rotation'] = {'origin': list(origin), 'axis': axis, 'angle': angle}
    return out


def gunsmith_table():
    """Front = north. Bench, drawers under the right half, vice on the front left, barrel blank + tools on the mat."""
    e = [box((0, 10, 0), (16, 13, 16), 'planks')]
    e += [box((x, 0, z), (x + 2, 10, z + 2), 'planks') for x, z in ((13, 1), (13, 13))]
    e += [box((1, 0, 1), (7, 10, 15), 'planks', north='drawers'),
          box((7, 2, 2), (14, 3, 14), 'planks'),
          box((8, 3, 4), (13, 6, 8), 'dark_steel'),
          box((9, 3, 9), (12, 5, 13), 'red')]
    e += [box((1, 13, 4), (11, 13.25, 15), 'mat')]
    # Vice
    e += [box((12, 13, 1), (15, 14, 6), 'dark_steel'),
          box((11.5, 14, 3.5), (15.5, 16.5, 5.5), 'steel'),
          box((11.5, 14, 1), (15.5, 16.5, 2.5), 'steel'),
          box((13, 14.5, -1), (14, 15.5, 3.5), 'dark_steel'),
          box((12, 14.75, -1.25), (15, 15.25, -.75), 'steel')]
    # Barrel and receiver blank, bolt, rounds
    e += [box((1.5, 13.25, 11), (10.5, 14.25, 12), 'steel', ('y', 22.5, (6, 13, 11))),
          box((2, 13.25, 6), (6, 14.75, 7.5), 'dark_steel', ('y', -22.5, (4, 13, 7))),
          box((8, 13.25, 5), (8.75, 14.5, 5.75), 'brass'),
          box((9.25, 13.25, 6), (10, 14.5, 6.75), 'brass')]
    # Tool rail along the back
    e += [box((12, 13, 9), (15, 15, 15), 'red', up='dark_steel'),
          box((12.5, 15, 10), (13.25, 16.5, 10.75), 'steel'),
          box((13.75, 15, 12), (14.5, 17, 12.75), 'brass')]
    return e


def ammo_press():
    """Front = north. Plinth, C-frame press with ram, die, powder hopper, lever on the right, case tray."""
    e = [box((1, 0, 1), (15, 2, 15), 'dark_steel'),
         box((2, 2, 2), (14, 5, 14), 'planks', north='drawers'),
         box((1, 5, 1), (15, 6, 15), 'steel')]
    # Frame
    e += [box((5, 6, 10), (11, 15, 13), 'red'),
          box((5, 13, 4), (11, 16, 10), 'red'),
          box((4.5, 6, 4), (11.5, 7.5, 13.5), 'red')]
    # Ram, shell holder, case, die
    e += [box((7, 7.5, 5.5), (9, 9.5, 7.5), 'steel'),
          box((6.5, 9.5, 5), (9.5, 10, 8), 'dark_steel'),
          box((7.5, 10, 6), (8.5, 12, 7), 'brass'),
          box((7, 12, 5.5), (9, 13, 7.5), 'steel')]
    # Powder hopper
    e += [box((7, 16, 6), (9, 17, 8), 'steel'),
          box((6, 17, 5), (10, 20, 9), 'brass'),
          box((5.5, 20, 4.5), (10.5, 20.75, 9.5), 'dark_steel')]
    # Lever: model right = low x seen from the front
    e += [box((3.5, 7.5, 6), (5, 9, 7.5), 'dark_steel'),
          box((3.75, 8, 6.25), (4.75, 16, 7.25), 'steel', ('x', -22.5, (4.25, 8.25, 6.75))),
          box((3.25, 15.5, 5.75), (5.25, 17.5, 7.75), 'dark_steel', ('x', -22.5, (4.25, 8.25, 6.75)))]
    # Case tray, bullets
    e += [box((11.5, 6, 2), (14.5, 6.5, 8), 'dark_steel')]
    e += [box((x, 6.5, z), (x + .75, 8, z + .75), 'brass') for x in (12, 13.25) for z in (2.5, 4, 5.5)]
    e += [box((2, 6, 2), (4.5, 7, 4.5), 'planks', up='brass')]
    return e


def armor_smithing_table():
    """Front = north. Bench on four legs, backpack on the shelf; vest on a form, helmet, small anvil, hammer on the hide."""
    e = [box((0, 10, 0), (16, 13, 16), 'planks')]
    e += [box((x, 0, z), (x + 2, 10, z + 2), 'planks') for x in (1, 13) for z in (1, 13)]
    e += [box((2, 2, 2), (14, 3, 14), 'planks'),
          box((9.5, 3, 5), (13, 7, 11), 'dark_steel'),
          box((1, 13, 1), (9.5, 13.25, 7.5), 'leather'),
          box((10, 13, 10.5), (13, 14, 12.5), 'planks'),
          box((9, 14, 10.4), (14, 22.5, 12.6), 'leather')]
    e += gear(LEVKA / 'models/armor/6b45.glb', 'body', 'vest', 11, (11.5, 13.5, 11.5))
    e += gear(LEVKA / 'models/armor/6b47.glb', 'head', 'helmet', 10, (4, 12.4, 11.5))
    e += gear(LEVKA / 'models/backpack/bercut.glb', 'body', 'backpack', 8.5, (5.75, 3.05, 8), 180)
    e += [box((11, 13, 2.5), (14, 14, 5.5), 'dark_steel'),
          box((11.75, 14, 3), (13.25, 15, 5), 'dark_steel'),
          box((10, 15, 2.5), (15, 16.5, 5.5), 'steel')]
    hit = ('y', 22.5, (5, 13, 4))
    e += [box((2.5, 13.5, 3.75), (7, 14.25, 4.5), 'planks', hit),
          box((7, 13.25, 2.75), (8.5, 14.75, 5.5), 'steel', hit)]
    return e


def used(elements):
    return sorted({f['texture'][1:] for e in elements for f in e['faces'].values()})


def write(path, body):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(body, indent=2) + '\n')


def main():
    out = ASSETS / 'textures/block/craft'
    out.mkdir(parents=True, exist_ok=True)
    for name, make in TEXTURES.items():
        make().save(out / f'{name}.png')
    for name, path in GEAR.items():
        Image.open(LEVKA / f"textures/armor/{path.split('/')[1]}.png").convert('RGBA').save(out / f'{name}.png')
    for name, make, particle in (
            ('gunsmith_table', gunsmith_table, 'planks'), ('ammo_press', ammo_press, 'steel'),
            ('armor_smithing_table', armor_smithing_table, 'planks')):
        elements = make()
        tex = {t: f'mineassault:block/craft/{t}' for t in used(elements)}
        write(ASSETS / f'models/block/{name}.json', {
            'parent': 'minecraft:block/block', 'render_type': 'minecraft:cutout', 'textures': tex | {'particle': f'mineassault:block/craft/{particle}'},
            'elements': elements})
        write(ASSETS / f'models/item/{name}.json', {'parent': f'mineassault:block/{name}'})
        write(ASSETS / f'blockstates/{name}.json', {'variants': {
            f'facing={d}': {'model': f'mineassault:block/{name}'} | ({'y': y} if y else {})
            for d, y in (('north', 0), ('east', 90), ('south', 180), ('west', 270))}})


if __name__ == '__main__':
    main()
