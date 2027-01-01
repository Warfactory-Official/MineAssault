"""Chest rigs of pack ma_suits, in the look of tools/suits.py. python3 tools/rigs.py [rig...]"""
import sys

from PIL import Image

from suits import BOOT, BRASS, NS, PACK, STITCH, Box, Material, geometry, glb, islands, pack, rgb

WEBBING = Material('5b5640', '6d6750', '47432f', '343122')
MAGAZINE = Material('3b3d3e', '4d5051', '2c2e2f', '1f2021')
MEDICAL = Material('6b3a34', '834a42', '542c27', '3c1f1b')
CROSS = rgb('d9d4c4')
DEPTH = 3.0


def strap(f):
    f.fill(WEBBING, False)
    if f.name in ('front', 'back'):
        f.dashes(0, 1, f.h - 2, STITCH * .8, True)
        f.dashes(f.w - 1, 1, f.h - 2, STITCH * .8, True)


def panel(f):
    f.fill(WEBBING)
    if f.name in ('front', 'back'):
        for y in range(2, f.h - 1, 3):
            f.rect(0, y, f.w, 1, WEBBING.dark)


def belt(f):
    f.fill(BOOT, False)
    if f.name == 'back':
        f.rect(f.w // 2 - 2, 0, 4, f.h, BRASS * .8)


def magazine(f):
    f.fill(WEBBING)
    if f.name == 'top':
        f.rect(1, 1, f.w - 2, max(f.h - 2, 1), MAGAZINE.dark)
    elif f.name == 'front':
        f.rect(1, 0, f.w - 2, 2, MAGAZINE.base)
        f.rect(f.w // 2, 2, 1, f.h - 3, WEBBING.deep)
        f.rect(0, 4, f.w, 1, WEBBING.dark)


def kit(f):
    f.fill(MEDICAL)
    if f.name == 'front':
        f.rect(0, 2, f.w, 1, MEDICAL.deep)
        x, y = f.w // 2, f.h // 2 + 1
        f.rect(x - 1, y - 2, 2, 5, CROSS)
        f.rect(x - 2, y - 1, 4, 3, CROSS)


def vial(f):
    f.fill(WEBBING)
    if f.name == 'front':
        for x in range(1, f.w - 1, 2):
            f.rect(x, 0, 1, 2, CROSS)
        f.rect(0, 3, f.w, 1, WEBBING.deep)


def harness(top):
    """Shoulder straps down to y = top, crossing plate at the back, waist belt."""
    boxes = [Box('body', (-4.75, 4.75), (-10.6, -9.4), (-DEPTH, DEPTH), belt, ('top', 'bottom')),
             Box('body', (-1.9, 1.9), (-5.2, -2.2), (2.6, DEPTH + .25), panel, ('front',))]
    for side in (1, -1):
        x = tuple(sorted((side * 2, side * 3.5)))
        boxes += [Box('body', x, (top, .35), (-DEPTH - .05, -2.5), strap, ('back', 'top')),
                  Box('body', x, (-9.6, .35), (2.5, DEPTH + .05), strap, ('front', 'top')),
                  Box('body', x, (0, .5), (-DEPTH - .05, DEPTH + .05), strap, ('bottom',))]
    return boxes


def chest_rig():
    boxes = harness(-4) + [Box('body', (-4.7, 4.7), (-9.6, -3.9), (-DEPTH - .2, -2.5), panel, ('back',))]
    for i in range(4):
        x = -4.5 + i * 2.28
        boxes.append(Box('body', (x, x + 2.1), (-9.2, -4.6), (-DEPTH - 1.35, -DEPTH - .1), magazine, ('back',)))
    return boxes


def medic_rig():
    return harness(-4) + [
        Box('body', (-4.7, 4.7), (-9.6, -3.9), (-DEPTH - .2, -2.5), panel, ('back',)),
        Box('body', (-4.5, -.9), (-9.3, -5), (-DEPTH - 1.5, -DEPTH - .1), kit, ('back',), front=(.15, .15)),
        Box('body', (-.6, 1.9), (-8.8, -5), (-DEPTH - 1, -DEPTH - .1), vial, ('back',)),
        Box('body', (2.2, 4.5), (-9.2, -4.6), (-DEPTH - 1.35, -DEPTH - .1), magazine, ('back',)),
        Box('body', (-2.6, 2.6), (-9.2, -5.8), (DEPTH, DEPTH + 1.3), kit, ('front',), front=(0, 0)),
    ]


RIGS = {'chest_rig': chest_rig, 'medic_rig': medic_rig}


def main(names):
    for name in names or RIGS:
        faces = islands(RIGS[name]())
        sheet, placed, used = pack(faces)
        meshes = geometry(faces, placed)
        Image.fromarray(sheet).save(PACK / f'assets/{NS}/textures/armor/{name}.png', optimize=True)
        (PACK / f'assets/{NS}/models/armor/{name}.glb').write_bytes(glb(name, meshes))
        print(name, sum(len(m[3]) for m in meshes.values()) // 3, 'triangles, sheet used to row', used)


if __name__ == '__main__':
    main(sys.argv[1:])
