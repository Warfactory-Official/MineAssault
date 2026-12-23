#!/usr/bin/env python3
"""GAMMA part atlas dump -> 32x32 item icons `textures/item/part/<role>/<family>.png`.

usage: part_icons.py [dump dir] ; dump = manifest.json + role folders (vault `assets/gamma-part-icons`).
Source label pill (top right) erased, redrawn as 3x5 pixel text in the same corner; role-colour pill text.
Rifle springs: GAMMA has none => pistol-spring art, caliber label.
"""
import json
import os
import sys

import numpy as np
from PIL import Image

DUMP = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser('~/Documents/wf2-progression/assets/gamma-part-icons')
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'src/main/resources/assets/mineassault/textures/item/part')

# transcribed source pill text
LABEL = {
    'bolt_1': 'R', 'bolt_10': '3LA', 'bolt_11': 'R', 'bolt_12': 'R', 'bolt_13': 'NATO', 'bolt_14': 'A/PP',
    'bolt_15': 'PP', 'bolt_16': 'NATO', 'bolt_17': 'PPSH', 'bolt_2': '2LP', 'bolt_3': '2LK', 'bolt_4': '2LV',
    'bolt_5': '3LV', 'bolt_6': '2LA', 'bolt_7': '4LAS', 'bolt_8': '6LA', 'bolt_9': '7LA',
    'bolt_carrier_1': 'R', 'bolt_carrier_2': 'R', 'bolt_carrier_3': 'NATO', 'bolt_carrier_4': 'BIAS',
    'bolt_carrier_5': 'HALF', 'bolt_carrier_6': 'LOCK', 'bolt_carrier_7': 'LEVER', 'bolt_carrier_8': 'OO',
    'bolt_carrier_9': 'OO', 'bolt_carrier_10': 'NATO', 'bolt_carrier_11': 'SLIDE',
    'gas_tube_1': 'K', 'gas_tube_2': 'GUARD', 'gas_tube_3': 'V', 'gas_tube_4': 'AS/PP', 'gas_tube_5': 'A/VR',
    'gas_tube_6': 'NATO', 'gas_tube_7': 'P', 'gas_tube_8': 'EJECT', 'gas_tube_9': 'OO', 'gas_tube_10': 'OO',
    'gas_tube_11': 'PP',
    'trigger_components_1': '1 MOD', 'trigger_components_2': '2 MOD', 'trigger_components_3': '3 MOD',
    'trigger_components_4': '1+PIN', 'trigger_components_5': '2+PIN', 'trigger_components_6': 'HAMM',
    'p_trigger_1': 'SA', 'p_trigger_2': 'DA', 'p_trigger_3': 'DA/SA', 'p_trigger_4': 'MP412',
    'p_spring_1': '9 SOV', 'p_spring_2': '9 RUS', 'p_spring_3': '.45', 'p_spring_4': '9 WEST',
    'p_spring_5': '7.62', 'p_spring_6': 'R1 DE',
}
ROLE_DIR = {'bolt': 'bolt', 'bolt_carrier': 'bolt_carrier', 'gas_tube': 'gas_tube',
            'trigger_components': 'trigger_components', 'p_trigger': 'p_trigger', 'p_spring': 'p_spring'}
ROLE_COLOUR = {'bolt_group': (230, 165, 45), 'gas_system': (80, 175, 205), 'trigger_group': (150, 205, 55),
               'spring': (225, 70, 70)}

# family -> {role: source id | (source id, label)}; absent role => family lacks it
SOV, NATO, BOLT = 'bolt_carrier_2', 'bolt_carrier_3', None
FAMILIES = {
    '9x39': {'bolt_group': 'bolt_carrier_1', 'gas_system': 'gas_tube_3', 'trigger_group': 'trigger_components_1',
             'spring': ('p_spring_2', '9X39')},
    'ak': {'bolt_group': 'bolt_carrier_1', 'gas_system': 'gas_tube_5', 'trigger_group': 'trigger_components_1',
           'spring': ('p_spring_5', '7.62')},
    'ar10': {'bolt_group': 'bolt_carrier_10', 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
             'spring': ('p_spring_5', '7.62')},
    'ar15': {'bolt_group': NATO, 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
             'spring': ('p_spring_4', '5.56')},
    'barrett': {'bolt_group': 'bolt_9', 'trigger_group': 'trigger_components_3', 'spring': ('p_spring_5', '12.7')},
    'bizon': {'bolt_group': 'bolt_15', 'trigger_group': 'trigger_components_4', 'spring': ('p_spring_1', '9 SOV')},
    'bolt_am_box': {'bolt_group': 'bolt_7', 'trigger_group': 'trigger_components_6', 'spring': ('p_spring_5', '12.7')},
    'bolt_am_single': {'bolt_group': 'bolt_9', 'trigger_group': 'trigger_components_6',
                       'spring': ('p_spring_5', '12.7')},
    'bolt_box_762': {'bolt_group': 'bolt_2', 'trigger_group': 'trigger_components_6'},
    'bolt_internal': {'bolt_group': 'bolt_3', 'trigger_group': 'trigger_components_6'},
    'bolt_magnum': {'bolt_group': 'bolt_6', 'trigger_group': 'trigger_components_6'},
    'bullpup_545': {'bolt_group': 'bolt_carrier_2', 'gas_system': 'gas_tube_5', 'trigger_group': 'trigger_components_1',
                    'spring': ('p_spring_5', '5.45')},
    'bullpup_556': {'bolt_group': NATO, 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
                    'spring': ('p_spring_4', '5.56')},
    'bullpup_762': {'bolt_group': 'bolt_carrier_10', 'gas_system': 'gas_tube_6',
                    'trigger_group': 'trigger_components_2', 'spring': ('p_spring_5', '7.62')},
    'deagle': {'bolt_group': 'bolt_carrier_11', 'gas_system': 'gas_tube_7', 'trigger_group': 'p_trigger_1',
               'spring': 'p_spring_6'},
    'dp27': {'bolt_group': 'bolt_carrier_6', 'gas_system': 'gas_tube_2', 'trigger_group': 'trigger_components_3',
             'spring': ('p_spring_5', '7.62')},
    'g3': {'bolt_group': 'bolt_carrier_10', 'trigger_group': 'trigger_components_2', 'spring': ('p_spring_5', '7.62')},
    'g36': {'bolt_group': NATO, 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
            'spring': ('p_spring_4', '5.56')},
    'g41': {'bolt_group': 'bolt_carrier_4', 'gas_system': 'gas_tube_8', 'trigger_group': 'trigger_components_6',
            'spring': ('p_spring_5', '7.92')},
    'gas_12ga': {'bolt_group': 'bolt_carrier_5', 'gas_system': 'gas_tube_9', 'trigger_group': 'trigger_components_3',
                 'spring': ('p_spring_4', '12GA')},
    'gl_40mm': {'trigger_group': 'trigger_components_6'},
    'groza': {'bolt_group': 'bolt_carrier_1', 'gas_system': 'gas_tube_3', 'trigger_group': 'trigger_components_1',
              'spring': ('p_spring_2', '9X39')},
    'hk21': {'bolt_group': 'bolt_carrier_6', 'trigger_group': 'trigger_components_3', 'spring': ('p_spring_5', '7.62')},
    'hk33': {'bolt_group': 'bolt_carrier_10', 'trigger_group': 'trigger_components_2',
             'spring': ('p_spring_4', '5.56')},
    'ks23': {'bolt_group': 'bolt_carrier_5', 'gas_system': 'gas_tube_9', 'trigger_group': 'trigger_components_3',
             'spring': ('p_spring_1', '23MM')},
    'm14': {'bolt_group': 'bolt_carrier_10', 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_3',
            'spring': ('p_spring_5', '7.62')},
    'mcx_spear': {'bolt_group': 'bolt_carrier_10', 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
                  'spring': ('p_spring_5', '6.8')},
    'mg42': {'bolt_group': 'bolt_carrier_6', 'trigger_group': 'trigger_components_3', 'spring': ('p_spring_5', '7.92')},
    'pistol_tilt_9x19': {'bolt_group': 'bolt_carrier_11', 'trigger_group': 'p_trigger_3', 'spring': 'p_spring_4'},
    'pkm': {'bolt_group': 'bolt_carrier_6', 'gas_system': 'gas_tube_2', 'trigger_group': 'trigger_components_3',
            'spring': ('p_spring_5', '7.62')},
    'pm': {'bolt_group': 'bolt_carrier_11', 'trigger_group': 'p_trigger_2', 'spring': 'p_spring_1'},
    'pump_12ga': {'bolt_group': 'bolt_carrier_7', 'trigger_group': 'trigger_components_6'},
    'python': {'bolt_group': 'bolt_carrier_9', 'trigger_group': 'p_trigger_4'},
    'rocket': {'trigger_group': 'trigger_components_6'},
    'rpd': {'bolt_group': 'bolt_carrier_6', 'gas_system': 'gas_tube_2', 'trigger_group': 'trigger_components_3',
            'spring': ('p_spring_5', '7.62')},
    'scar_h': {'bolt_group': 'bolt_carrier_10', 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_3',
               'spring': ('p_spring_5', '7.62')},
    'scar_l': {'bolt_group': NATO, 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_3',
               'spring': ('p_spring_4', '5.56')},
    'sig55x': {'bolt_group': NATO, 'gas_system': 'gas_tube_6', 'trigger_group': 'trigger_components_2',
               'spring': ('p_spring_4', '5.56')},
    'sks': {'bolt_group': 'bolt_carrier_2', 'gas_system': 'gas_tube_1', 'trigger_group': 'trigger_components_1',
            'spring': ('p_spring_5', '7.62')},
    'smg_45_closed': {'bolt_group': 'bolt_14', 'trigger_group': 'trigger_components_5', 'spring': 'p_spring_3'},
    'smg_45_open': {'bolt_group': 'bolt_15', 'trigger_group': 'trigger_components_4', 'spring': 'p_spring_3'},
    'smg_762x25': {'bolt_group': 'bolt_17', 'trigger_group': 'trigger_components_4', 'spring': 'p_spring_1'},
    'smg_9x19_closed': {'bolt_group': 'bolt_14', 'trigger_group': 'trigger_components_5', 'spring': 'p_spring_4'},
    'smg_9x19_open': {'bolt_group': 'bolt_15', 'trigger_group': 'trigger_components_4', 'spring': 'p_spring_4'},
    'svd': {'bolt_group': 'bolt_carrier_2', 'gas_system': 'gas_tube_1', 'trigger_group': 'trigger_components_1',
            'spring': ('p_spring_5', '7.62')},
    'svt_40': {'bolt_group': 'bolt_carrier_4', 'gas_system': 'gas_tube_1', 'trigger_group': 'trigger_components_1',
               'spring': ('p_spring_5', '7.62')},
    'tt33': {'bolt_group': 'bolt_carrier_11', 'trigger_group': 'p_trigger_1', 'spring': ('p_spring_5', '7.62')},
    'vz61': {'bolt_group': 'bolt_15', 'trigger_group': 'trigger_components_4', 'spring': ('p_spring_1', '7.65')},
    'vz_58': {'bolt_group': 'bolt_carrier_2', 'gas_system': 'gas_tube_1', 'trigger_group': 'trigger_components_1',
              'spring': ('p_spring_5', '7.62')},
}
# generic role icon (unknown pack families)
GENERIC = {'bolt_group': 'bolt_carrier_11', 'gas_system': 'gas_tube_7', 'trigger_group': 'trigger_components_6',
           'spring': 'p_spring_6'}

FONT = {  # 3x5, rows top->bottom, bit 2 = left column
    'A': '010 101 111 101 101', 'B': '110 101 110 101 110', 'C': '011 100 100 100 011', 'D': '110 101 101 101 110',
    'E': '111 100 110 100 111', 'F': '111 100 110 100 100', 'G': '011 100 101 101 011', 'H': '101 101 111 101 101',
    'I': '111 010 010 010 111', 'J': '001 001 001 101 010', 'K': '101 101 110 101 101', 'L': '100 100 100 100 111',
    'M': '101 111 111 101 101', 'N': '110 101 101 101 101', 'O': '010 101 101 101 010', 'P': '110 101 110 100 100',
    'Q': '010 101 101 110 011', 'R': '110 101 110 101 101', 'S': '011 100 010 001 110', 'T': '111 010 010 010 010',
    'U': '101 101 101 101 111', 'V': '101 101 101 101 010', 'W': '101 101 111 111 101', 'X': '101 101 010 101 101',
    'Y': '101 101 010 010 010', 'Z': '111 001 010 100 111',
    '0': '111 101 101 101 111', '1': '010 110 010 010 111', '2': '110 001 010 100 111', '3': '110 001 010 001 110',
    '4': '101 101 111 001 001', '5': '111 100 110 001 110', '6': '011 100 111 101 111', '7': '111 001 010 010 010',
    '8': '111 101 111 101 111', '9': '111 101 111 001 110', '.': '000 000 000 000 010', '/': '001 001 010 100 100',
    '+': '000 010 111 010 000', ' ': '00 00 00 00 00',
}


def glyph(ch):
    return [r for r in FONT[ch].split()]


def text_width(s):
    return sum(len(glyph(c)[0]) + 1 for c in s) - 1


def source(sid):
    role = sid.rsplit('_', 1)[0]
    return Image.open(os.path.join(DUMP, ROLE_DIR[role], 'prt_w_%s.png' % sid)).convert('RGBA')


def strip_pill(img):
    a = np.array(img)
    h, w = a.shape[:2]
    x0, y1 = max(0, w - 27), min(h, 15)
    reg = a[2:y1, x0:w]
    rgb = reg[..., :3].astype(int)
    mx, mn = rgb.max(-1), rgb.min(-1)
    sat = (mx - mn) / np.maximum(mx, 1)
    pill = (mx < 45) | ((sat > 0.5) & (mx > 90))
    reg[..., 3] = np.where(pill & (reg[..., 3] > 100), 0, reg[..., 3])
    a[2:y1, x0:w] = reg
    return Image.fromarray(a)


def icon(sid, label, role):
    im = strip_pill(source(sid))
    a = np.array(im)
    core = a[..., 3] >= 240
    ys, xs = np.nonzero(core)
    box = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
    im = im.crop(box)
    arr = np.array(im)
    arr[..., 3] = np.where(arr[..., 3] >= 240, 255, 0)
    im = Image.fromarray(arr)
    s = min(28 / im.width, 28 / im.height)
    nw, nh = max(1, round(im.width * s)), max(1, round(im.height * s))
    prem = np.array(im).astype(float)
    prem[..., :3] *= prem[..., 3:] / 255
    small = Image.fromarray(prem.astype('uint8'), 'RGBA').resize((nw, nh), Image.BOX)
    sa = np.array(small).astype(float)
    alpha = sa[..., 3]
    rgb = sa[..., :3] / np.maximum(alpha[..., None] / 255, 1e-3)
    out = np.zeros((nh, nw, 4), 'uint8')
    keep = alpha >= 110
    out[..., :3] = np.clip(rgb, 0, 255).astype('uint8') * 1
    out[..., 3] = np.where(keep, 255, 0)
    # lift near-black fill so the outline reads
    body = out[..., :3].astype(int)
    out[..., :3] = np.where(keep[..., None], np.clip(body * 1.25 + 12, 0, 255), 0).astype('uint8')
    canvas = np.zeros((32, 32, 4), 'uint8')
    ox, oy = (32 - nw) // 2, 32 - nh - 1 if nh < 27 else (32 - nh) // 2
    oy = max(oy, 6) if nh < 22 else oy
    canvas[oy:oy + nh, ox:ox + nw] = out
    drop_specks(canvas)
    # 1px dark outline
    m = canvas[..., 3] > 0
    ol = np.zeros_like(m)
    ol[1:, :] |= m[:-1, :]
    ol[:-1, :] |= m[1:, :]
    ol[:, 1:] |= m[:, :-1]
    ol[:, :-1] |= m[:, 1:]
    ol &= ~m
    canvas[ol] = (10, 10, 12, 255)
    draw_label(canvas, label, ROLE_COLOUR[role])
    return Image.fromarray(canvas, 'RGBA')


def drop_specks(c):
    m = c[..., 3] > 0
    seen = np.zeros_like(m)
    for y, x in zip(*np.nonzero(m)):
        if seen[y, x]:
            continue
        comp, stack = [], [(y, x)]
        seen[y, x] = True
        while stack:
            cy, cx = stack.pop()
            comp.append((cy, cx))
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    ny, nx = cy + dy, cx + dx
                    if 0 <= ny < 32 and 0 <= nx < 32 and m[ny, nx] and not seen[ny, nx]:
                        seen[ny, nx] = True
                        stack.append((ny, nx))
        if len(comp) < 8:
            for cy, cx in comp:
                c[cy, cx] = 0


def draw_label(c, s, colour):
    w = text_width(s)
    x0 = 32 - (w + 3)
    c[0:7, x0:32] = (0, 0, 0, 235)
    x = x0 + 1
    for ch in s:
        g = glyph(ch)
        for r, row in enumerate(g):
            for k, bit in enumerate(row):
                if bit == '1':
                    c[1 + r, x + k] = (*colour, 255)
        x += len(g[0]) + 1


def main():
    n = 0
    for fam, roles in list(FAMILIES.items()) + [('_generic', GENERIC)]:
        for role, spec in roles.items():
            sid, label = spec if isinstance(spec, tuple) else (spec, LABEL[spec])
            d = os.path.join(OUT, role)
            os.makedirs(d, exist_ok=True)
            icon(sid, label, role).save(os.path.join(d, fam + '.png'))
            n += 1
    print(n, 'icons')


if __name__ == '__main__':
    main()
