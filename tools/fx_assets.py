#!/usr/bin/env python3
"""Built-in FX assets -> src/main/resources/assets/mineassault: particle textures, casing glTFs, default crack sounds,
lock tones, generic reticles.

python3 tools/fx_assets.py [ma_synth pack dir = content/T2/ma_synth]
python3 tools/fx_assets.py tones          lock tones only (ffmpeg libvorbis)
python3 tools/fx_assets.py reticles       reticles only
Crack oggs copied from the converters' `sound_fx.py` output (`ma_synth:crack.<class>`)."""
import json
import math
import shutil
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / 'src/main/resources/assets/mineassault'
RNG = np.random.default_rng(20260928)


def save(a, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(np.clip(a * 255 + 0.5, 0, 255).astype(np.uint8), 'RGBA').save(path, optimize=True)


def grid(w, h):
    y, x = np.mgrid[0:h, 0:w]
    return (x + 0.5) / w * 2 - 1, (y + 0.5) / h * 2 - 1


def smooth_noise(n, cells, octaves=3):
    out = np.zeros((n, n))
    amp = 1.0
    for o in range(octaves):
        c = cells * 2 ** o
        g = RNG.random((c + 1, c + 1))
        t = np.linspace(0, c, n, endpoint=False)
        i = t.astype(int)
        f = t - i
        f = f * f * (3 - 2 * f)
        a = g[i][:, i] * (1 - f)[None, :] + g[i][:, i + 1] * f[None, :]
        b = g[i + 1][:, i] * (1 - f)[None, :] + g[i + 1][:, i + 1] * f[None, :]
        out += amp * (a * (1 - f)[:, None] + b * f[:, None])
        amp *= 0.5
    return out / out.max()


def rgba(value, alpha):
    return np.dstack([value, value, value, alpha])


def textures():
    d = ASSETS / 'textures/particle'
    x, y = grid(128, 128)
    r = np.hypot(x, y)
    ang = np.arctan2(y, x)
    # flash: hot core + 5 uneven petals; additive => alpha = brightness
    petals = np.clip(np.cos(ang * 5 + 0.3 * np.sin(ang * 3)), 0, 1) ** 1.5
    core = np.exp(-(r / 0.36) ** 2)
    flash = np.clip(core + 0.8 * petals * np.clip(1 - r, 0, 1) ** 1.5, 0, 1)
    save(rgba(np.ones_like(r), flash), d / 'flash.png')
    # smoke / dust: soft puffs, noise-eroded edge
    for name, cells, hard in (('smoke', 3, 1.6), ('dust', 4, 2.2)):
        n = smooth_noise(128, cells)
        a = np.clip(1 - r ** hard, 0, 1) * (0.55 + 0.45 * n)
        a = np.clip((a - 0.12) / 0.88, 0, 1)
        save(rgba(0.85 + 0.15 * n, a), d / f'{name}.png')
    # spark: streak, head at v = 0 (top row)
    sx, sy = grid(16, 64)
    v = (sy + 1) / 2
    spark = np.exp(-(sx / 0.35) ** 2) * (1 - v) ** 1.3
    save(rgba(np.ones_like(sx), np.clip(spark * 1.4, 0, 1)), d / 'spark.png')
    # chip: irregular polygon; cutout => hard alpha
    cx, cy = grid(32, 32)
    ca = np.arctan2(cy, cx)
    edge = 0.62 + 0.18 * np.cos(ca * 3 + 1.1) + 0.1 * np.cos(ca * 5 + 0.4)
    chip = (np.hypot(cx, cy) < edge).astype(float)
    shade = 0.8 + 0.2 * cx - 0.1 * cy
    save(rgba(np.clip(shade, 0, 1), chip), d / 'chip.png')
    # splinter: thin tapered shard, diagonal
    u = (cx + cy) / math.sqrt(2)
    w = (cx - cy) / math.sqrt(2)
    splinter = ((np.abs(w) < 0.12 * (1 - np.abs(u))) & (np.abs(u) < 0.95)).astype(float)
    save(rgba(0.9 + 0.1 * u, splinter), d / 'splinter.png')
    # droplet: bright round drop, soft rim
    dr = np.hypot(cx, cy)
    save(rgba(np.clip(1.05 - 0.3 * dr, 0, 1), np.clip((1 - dr) * 2.5, 0, 1) * 0.9), d / 'droplet.png')
    # hole: black core, dark soft ring (decal, alpha-blended)
    hx, hy = grid(32, 32)
    hr = np.hypot(hx, hy) * (1 + 0.04 * np.cos(np.arctan2(hy, hx) * 7))
    hole = np.where(hr < 0.36, 1.0, np.clip(0.8 * (1 - (hr - 0.36) / 0.6), 0, 1) ** 1.3)
    save(rgba(np.zeros_like(hr), hole), d / 'hole.png')


# Casings: (radius m, y m from base) profile, bottom -> top; texture bands (v from base, rgb).
BRASS = (0.86, 0.66, 0.30)
CASINGS = {
    'pistol': ([(0.00495, 0.0), (0.00495, 0.0012), (0.0044, 0.0016), (0.0048, 0.0022), (0.0048, 0.0192)],
               [(0.0, BRASS)]),
    'rifle': ([(0.00478, 0.0), (0.00478, 0.0012), (0.0042, 0.0016), (0.00478, 0.0024), (0.0045, 0.0366),
               (0.00315, 0.0396), (0.00315, 0.0447)], [(0.0, BRASS)]),
    'large': ([(0.0102, 0.0), (0.0102, 0.0030), (0.0090, 0.0040), (0.0102, 0.0055), (0.0094, 0.0775),
               (0.0070, 0.0830), (0.0070, 0.0990)], [(0.0, (0.80, 0.58, 0.25))]),
    'shotshell': ([(0.0111, 0.0), (0.0111, 0.0015), (0.0103, 0.0020), (0.0103, 0.0120), (0.0101, 0.0125),
                   (0.0101, 0.0699)], [(0.0, BRASS), (0.18, (0.62, 0.08, 0.06))]),
}
SEGMENTS = 12


def lathe(profile):
    length = profile[-1][1]
    pos, nrm, uv, idx = [], [], [], []

    def ring(radius, y, ny, v):
        base = len(pos)
        for s in range(SEGMENTS + 1):
            a = 2 * math.pi * s / SEGMENTS
            c, sn = math.cos(a), math.sin(a)
            pos.append((radius * c, y - length / 2, radius * sn))
            k = math.hypot(1, ny)
            nrm.append((c / k, ny / k, sn / k))
            uv.append((s / SEGMENTS, 1 - v))
        return base

    for (r0, y0), (r1, y1) in zip(profile, profile[1:]):
        ny = (r0 - r1) / (y1 - y0) if y1 > y0 else 0.0
        a = ring(r0, y0, ny, y0 / length)
        b = ring(r1, y1, ny, y1 / length)
        for s in range(SEGMENTS):
            idx += [a + s, b + s, a + s + 1, a + s + 1, b + s, b + s + 1]
    for (radius, y), up, v in ((profile[0], -1.0, 0.0), (profile[-1], 1.0, 1.0)):
        centre = len(pos)
        pos.append((0.0, y - length / 2, 0.0))
        nrm.append((0.0, up, 0.0))
        uv.append((0.5, 1 - v))
        rim = len(pos)
        for s in range(SEGMENTS + 1):
            a = 2 * math.pi * s / SEGMENTS
            pos.append((radius * math.cos(a), y - length / 2, radius * math.sin(a)))
            nrm.append((0.0, up, 0.0))
            uv.append((s / SEGMENTS, 1 - v))
        for s in range(SEGMENTS):
            tri = [centre, rim + s + 1, rim + s] if up > 0 else [centre, rim + s, rim + s + 1]
            idx += tri
    return pos, nrm, uv, idx


def casing(name, profile, bands):
    d = ASSETS / 'models/casing'
    d.mkdir(parents=True, exist_ok=True)
    pos, nrm, uv, idx = lathe(profile)
    blob = b''.join(struct.pack('<3f', *p) for p in pos)
    n_off = len(blob)
    blob += b''.join(struct.pack('<3f', *n) for n in nrm)
    t_off = len(blob)
    blob += b''.join(struct.pack('<2f', *t) for t in uv)
    i_off = len(blob)
    blob += b''.join(struct.pack('<H', i) for i in idx)
    blob += b'\0' * (-len(blob) % 4)
    (d / f'{name}.bin').write_bytes(blob)
    tex = np.zeros((32, 4, 4))
    for row in range(32):
        v = 1 - (row + 0.5) / 32
        rgb = [c for start, c in bands if v >= start][-1]
        shade = 0.85 + 0.15 * math.sin(v * 9)
        tex[row, :, :3] = np.array(rgb) * shade
        tex[row, :, 3] = 1
    save(tex, d / f'{name}.png')
    lo = [min(p[i] for p in pos) for i in range(3)]
    hi = [max(p[i] for p in pos) for i in range(3)]
    gltf = {
        'asset': {'version': '2.0', 'generator': 'MineAssault tools/fx_assets.py'},
        'scene': 0, 'scenes': [{'nodes': [0]}],
        'nodes': [{'name': name, 'mesh': 0}],
        'meshes': [{'primitives': [{'attributes': {'POSITION': 0, 'NORMAL': 1, 'TEXCOORD_0': 2}, 'indices': 3,
                                    'material': 0}]}],
        'materials': [{'name': name, 'pbrMetallicRoughness': {'baseColorTexture': {'index': 0}, 'metallicFactor': 0.0},
                       'alphaMode': 'OPAQUE'}],
        'textures': [{'source': 0}],
        'images': [{'mimeType': 'image/png', 'uri': f'{name}.png',
                    'extras': {'resourceLocation': f'mineassault:models/casing/{name}.png'}}],
        'buffers': [{'byteLength': len(blob), 'uri': f'{name}.bin',
                     'extras': {'resourceLocation': f'mineassault:models/casing/{name}.bin'}}],
        'bufferViews': [{'buffer': 0, 'byteOffset': 0, 'byteLength': n_off, 'target': 34962},
                        {'buffer': 0, 'byteOffset': n_off, 'byteLength': t_off - n_off, 'target': 34962},
                        {'buffer': 0, 'byteOffset': t_off, 'byteLength': i_off - t_off, 'target': 34962},
                        {'buffer': 0, 'byteOffset': i_off, 'byteLength': 2 * len(idx), 'target': 34963}],
        'accessors': [{'bufferView': 0, 'componentType': 5126, 'count': len(pos), 'type': 'VEC3', 'min': lo, 'max': hi},
                      {'bufferView': 1, 'componentType': 5126, 'count': len(nrm), 'type': 'VEC3'},
                      {'bufferView': 2, 'componentType': 5126, 'count': len(uv), 'type': 'VEC2'},
                      {'bufferView': 3, 'componentType': 5123, 'count': len(idx), 'type': 'SCALAR'}],
    }
    (d / f'{name}.gltf').write_text(json.dumps(gltf, indent=1) + '\n')


def cracks(synth):
    events = {}
    for cls in ('small', 'medium', 'large'):
        src = sorted((synth / 'assets/ma_synth/sounds/crack' / cls).glob('*.ogg'), key=lambda p: int(p.stem))
        if not src:
            sys.exit(f'no crack/{cls} oggs under {synth}')
        dst = ASSETS / 'sounds/crack' / cls
        shutil.rmtree(dst, ignore_errors=True)
        dst.mkdir(parents=True)
        for f in src:
            shutil.copyfile(f, dst / f.name)
        events[f'crack.{cls}'] = {'sounds': [{'name': f'mineassault:crack/{cls}/{f.stem}'} for f in src]}
    write_events(events)


def write_events(events):
    path = ASSETS / 'sounds.json'
    merged = json.loads(path.read_text()) if path.exists() else {}
    merged.update(events)
    path.write_text(json.dumps(merged, indent=1) + '\n')


SR = 44100
# name: (seconds, Hz, vibrato Hz): seeking = low growl beat, locked = high steady tone (Arma-like).
TONES = {'seeking': (0.09, 620.0, 30.0), 'locked': (0.16, 1350.0, 0.0)}


def tones():
    events = {}
    for name, (dur, hz, vib) in TONES.items():
        t = np.arange(int(SR * dur)) / SR
        phase = 2 * np.pi * hz * t + (0.4 * np.sin(2 * np.pi * vib * t) if vib else 0)
        wave_ = np.sin(phase) + 0.25 * np.sin(3 * phase)
        env = np.minimum(1, np.minimum(t, dur - t) / 0.008)
        pcm = (wave_ / 1.25 * env * 0.8 * 32767).astype('<i2')
        out = ASSETS / 'sounds/lock' / f'{name}.ogg'
        out.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory() as d:
            wav = Path(d) / 'x.wav'
            with wave.open(str(wav), 'wb') as w:
                w.setnchannels(1)
                w.setsampwidth(2)
                w.setframerate(SR)
                w.writeframes(pcm.tobytes())
            subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', str(wav), '-c:a', 'libvorbis', '-q:a', '4',
                            '-map_metadata', '-1', '-fflags', '+bitexact', str(out)], check=True)
        events[f'lock.{name}'] = {'sounds': [{'name': f'mineassault:lock/{name}'}]}
    write_events(events)


# name -> (texture px, image width MOA = sight.reticleSize); converters map MW / TACZ sights onto these
RETICLES = {'red_dot': (64, 8.0), 'green_dot': (64, 8.0), 'dot': (64, 8.0), 'holo': (256, 80.0),
            'acog': (1024, 400.0)}
RED, GREEN = (1.0, 0.1, 0.06), (0.25, 1.0, 0.3)
SS = 4  # supersampling per axis


def reticle_grid(px, moa):
    """Supersampled image coordinates, MOA from the centre (+y up)."""
    n = px * SS
    y, x = np.mgrid[0:n, 0:n]
    k = moa / n
    return (x + 0.5) * k - moa / 2, moa / 2 - (y + 0.5) * k, k


def down(a, px):
    return a.reshape(px, SS, px, SS, *a.shape[2:]).mean(axis=(1, 3))


def seg(x, y, x0, y0, x1, y1):
    """Distance to segment (x0, y0)-(x1, y1), MOA."""
    dx, dy = x1 - x0, y1 - y0
    t = np.clip(((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy), 0, 1)
    return np.hypot(x - x0 - t * dx, y - y0 - t * dy)


def ink(d, half, k):
    """Coverage of a stroke `half` MOA from its centre line, 1 sample-wide edge."""
    return np.clip((half - d) / k + 0.5, 0, 1)


def emissive(cov, glow, rgb, px):
    """Illuminated mark: core `cov`, halo `glow`; core centre whitened. Straight alpha after the box filter."""
    a = np.clip(cov + glow * (1 - cov), 0, 1)
    col = np.array(rgb)[None, None, :] * (0.75 + 0.25 * cov[..., None])
    prem = np.dstack([col * a[..., None], a])
    return prem


def black(cov):
    return np.dstack([np.zeros(cov.shape + (3,)), cov])


def over(top, bottom):
    """Premultiplied over."""
    return top + bottom * (1 - top[..., 3:4])


def save_premul(prem, px, path):
    prem = down(prem, px)
    a = prem[..., 3:4]
    rgb = np.where(a > 0, prem[..., :3] / np.maximum(a, 1e-6), 0)
    out = np.dstack([rgb, a])
    out[[0, -1], :] = 0  # transparent border: clamp-to-edge stays clear
    out[:, [0, -1]] = 0
    save(out, path)


def dot(rgb, name):
    px, moa = RETICLES[name]
    x, y, k = reticle_grid(px, moa)
    r = np.hypot(x, y)
    core = ink(r, 1.0, k)  # 2 MOA dot
    glow = 0.45 * np.exp(-np.clip(r - 1.0, 0, None) / 0.45) * (r < moa / 2 - 0.5)
    save_premul(emissive(core, glow, rgb, px), px, ASSETS / f'textures/reticle/{name}.png')


def holo():
    px, moa = RETICLES['holo']
    x, y, k = reticle_grid(px, moa)
    r = np.hypot(x, y)
    ring = ink(np.abs(r - 32.5), 1.25, k)  # 65 MOA ring, 2.5 MOA stroke
    ticks = np.zeros_like(r)
    for ux, uy in ((1, 0), (-1, 0), (0, 1), (0, -1)):  # inward ticks at the ring, 5 MOA
        ticks = np.maximum(ticks, ink(seg(x, y, ux * 26.5, uy * 26.5, ux * 31.5, uy * 31.5), 1.0, k))
    cov = np.maximum(np.maximum(ring, ticks), ink(r, 2.0, k))  # 4 MOA centre dot (1 MOA: sub-pixel at 1x)
    glow = 0.25 * np.exp(-np.clip(np.minimum(np.abs(r - 32.5) - 1.25, r - 2.0), 0, None) / 0.6)
    save_premul(emissive(cov, glow, RED, px), px, ASSETS / 'textures/reticle/holo.png')


def acog():
    """TA31-style: red chevron, apex = aim point; black crosshair with a centre gap, heavy outer posts; BDC stadia on the
    lower post (widths shrink with range). Features >= ~1.4 MOA: 3x on 1080 p = 1.3 MOA / px."""
    px, moa = RETICLES['acog']
    x, y, k = reticle_grid(px, moa)
    arms = np.minimum(seg(x, y, 0, 0, -5.5, -7.5), seg(x, y, 0, 0, 5.5, -7.5))
    chevron = ink(arms, 1.1, k)
    glow = 0.3 * np.exp(-np.clip(arms - 1.1, 0, None) / 0.8)
    lines = np.maximum(ink(seg(x, y, -195, 0, -20, 0), 0.8, k), ink(seg(x, y, 20, 0, 195, 0), 0.8, k))
    lines = np.maximum(lines, ink(seg(x, y, 0, -14, 0, -195), 0.7, k))
    for drop, width in ((16, 8.6), (24, 6.8), (33, 5.8), (43, 5.0), (54, 4.4)):
        lines = np.maximum(lines, ink(seg(x, y, -width / 2, -drop, width / 2, -drop), 0.7, k))
    thick = np.maximum(ink(seg(x, y, -195, 0, -80, 0), 2.0, k), ink(seg(x, y, 80, 0, 195, 0), 2.0, k))
    lines = np.maximum(lines, np.maximum(thick, ink(seg(x, y, 0, -80, 0, -195), 2.0, k)))
    red = emissive(chevron, glow * (1 - chevron), RED, px)
    save_premul(over(red, black(lines)), px, ASSETS / 'textures/reticle/acog.png')


# Scope reticles (PiP, sight.reticleSize = image width => first focal plane): name -> (texture px, image width mrad).
# Our own drawings of public military patterns.
MOA_PER_MIL = 10800 / (1000 * math.pi)
THOUSANDTH = 2 * math.pi / 6000 * 1000  # Soviet thousandth, mrad
# 1024 px: no mipmaps => >2x minified marks sparkle (2048 at 6.5x / 1080 p).
SCOPE_RETICLES = {'mildot': (1024, 120), 'mil_hash': (1024, 120), 'mil_tree': (1024, 120), 'german4': (1024, 120),
                  'fine_cross': (1024, 120), 'pso1': (512, 50 * THOUSANDTH)}


class Canvas:
    """Coverage in mrad (+y up), supersampled 2x; strokes painted inside their bounding box only."""
    SS = 2

    def __init__(self, px, mils):
        self.px, self.mils = px, mils
        self.n = px * self.SS
        self.k = mils / self.n
        self.cov = np.zeros((self.n, self.n), np.float32)

    def _box(self, x0, y0, x1, y1, pad):
        h = self.mils / 2
        c0 = max(int((min(x0, x1) - pad + h) / self.k), 0)
        c1 = min(int((max(x0, x1) + pad + h) / self.k) + 2, self.n)
        r0 = max(int((h - max(y0, y1) - pad) / self.k), 0)
        r1 = min(int((h - min(y0, y1) + pad) / self.k) + 2, self.n)
        if c0 >= c1 or r0 >= r1:
            return None
        y, x = np.mgrid[r0:r1, c0:c1].astype(np.float32)
        return (slice(r0, r1), slice(c0, c1)), (x + 0.5) * self.k - h, h - (y + 0.5) * self.k

    def line(self, x0, y0, x1, y1, half):
        b = self._box(x0, y0, x1, y1, half + 2 * self.k)
        if b:
            sl, x, y = b
            self.cov[sl] = np.maximum(self.cov[sl], ink(seg(x, y, x0, y0, x1, y1), half, self.k))

    def dot(self, x0, y0, r):
        b = self._box(x0, y0, x0, y0, r + 2 * self.k)
        if b:
            sl, x, y = b
            self.cov[sl] = np.maximum(self.cov[sl], ink(np.hypot(x - x0, y - y0), r, self.k))

    def save(self, name):
        cov = self.cov.reshape(self.px, self.SS, self.px, self.SS).mean(axis=(1, 3))
        out = np.zeros((self.px, self.px, 4), np.float32)
        out[..., 3] = cov
        out[[0, -1], :] = 0
        out[:, [0, -1]] = 0
        save(out, ASSETS / f'textures/reticle/{name}.png')


FINE, POST = 0.1, 0.35  # mrad half-widths; >= ~1 px at 6.5x / 1080 p (real fine wire ~0.04)
EDGE = 60


def posts(c, start, top=True):
    for ux, uy in ((1, 0), (-1, 0), (0, -1)) + (((0, 1),) if top else ()):
        c.line(ux * start, uy * start, ux * EDGE, uy * EDGE, POST)


def mildot():
    """US mil-dot: dots every mrad to 4 each way (0.36 mrad, real 0.22), fine cross to 5, heavy posts beyond."""
    c = Canvas(*SCOPE_RETICLES['mildot'])
    c.line(-5, 0, 5, 0, FINE)
    c.line(0, -5, 0, 5, FINE)
    for i in range(1, 5):
        for ux, uy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            c.dot(ux * i, uy * i, 0.18)
    posts(c, 5)
    c.save('mildot')


def hash_arm(c, ux, uy, n, every=0.5):
    for j in range(1, int(n / every) + 1):
        d = j * every
        t = 0.45 if d % 5 == 0 else 0.3 if d % 1 == 0 else 0.15
        c.line(ux * d - uy * t, uy * d - ux * t, ux * d + uy * t, uy * d + ux * t, FINE * 0.9)


def mil_hash():
    """MRAD hash: ticks 0.5 / 1 / 5 mrad to 10 each way, heavy posts beyond."""
    c = Canvas(*SCOPE_RETICLES['mil_hash'])
    c.line(-10, 0, 10, 0, FINE)
    c.line(0, -10, 0, 10, FINE)
    for ux, uy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        hash_arm(c, ux, uy, 10)
    posts(c, 10)
    c.save('mil_hash')


def mil_tree():
    """MRAD holdover tree: hash cross to 10 (1 mrad ticks), rows every mrad below, dots every mrad across, rows
    widening 1 + i/2 mrad each side."""
    c = Canvas(*SCOPE_RETICLES['mil_tree'])
    c.line(-10, 0, 10, 0, FINE)
    c.line(0, -12, 0, 6, FINE)
    for ux, uy in ((1, 0), (-1, 0), (0, 1)):
        hash_arm(c, ux, uy, 10 if uy == 0 else 6, every=1)
    for i in range(1, 13):
        w = 1 + i // 2
        c.line(-w, -i, w, -i, FINE * 0.6)
        for j in range(-w, w + 1):
            if j:
                c.dot(j, -i, 0.12)
        c.line(-0.25, -i, 0.25, -i, FINE)
    for ux, uy in ((1, 0), (-1, 0), (0, 1)):
        c.line(ux * 12, uy * 12 if uy else 0, ux * EDGE, uy * EDGE, POST)
    c.line(0, -14, 0, -EDGE, POST)
    c.save('mil_tree')


def german4():
    """German #4: heavy left / right / bottom posts to 2 mrad of the centre, fine cross over the gap and above."""
    c = Canvas(*SCOPE_RETICLES['german4'])
    c.line(-2, 0, 2, 0, FINE)
    c.line(0, -2, 0, EDGE, FINE)
    posts(c, 2, top=False)
    c.save('german4')


def fine_cross():
    c = Canvas(*SCOPE_RETICLES['fine_cross'])
    c.line(-EDGE, 0, EDGE, 0, FINE)
    c.line(0, -EDGE, 0, EDGE, FINE)
    c.save('fine_cross')


def pso1():
    """PSO-1 style, Soviet thousandths (T = 1/6000 turn): aim chevron apex at the centre, holdover chevrons 2 / 4 / 6 T
    below, vertical stadia under them; windage scale left / right, ticks every T to 10 (long at 5, 10); lower-left
    rangefinding scale: 1.7 m target between baseline and curve, 200..1000 m across."""
    c = Canvas(*SCOPE_RETICLES['pso1'])
    t = THOUSANDTH
    w = 0.09 * t

    def chevron(y, half, height):
        c.line(-half, y - height, 0, y, w)
        c.line(half, y - height, 0, y, w)

    chevron(0, 0.5 * t, 1.0 * t)
    for d in (2, 4, 6):
        chevron(-d * t, 0.35 * t, 0.7 * t)
    c.line(0, -6.9 * t, 0, -9 * t, w)
    c.line(-10 * t, 0, -1 * t, 0, w)
    c.line(1 * t, 0, 10 * t, 0, w)
    for i in range(1, 11):
        h = 0.5 * t if i % 5 == 0 else 0.3 * t
        for ux in (1, -1):
            c.line(ux * i * t, 0, ux * i * t, h, w)
    base = -12 * t
    x0, x1 = -15 * t, -5 * t
    c.line(x0, base, x1, base, w)
    prev = None
    for r in range(200, 1001, 50):
        x = x0 + (r - 200) / 800 * (x1 - x0)
        y = base + 1700 / r * t
        if prev:
            c.line(prev[0], prev[1], x, y, w * 0.8)
        prev = (x, y)
        if r % 100 == 0:
            c.line(x, base, x, base - (0.6 if r % 200 == 0 else 0.35) * t, w * 0.8)
    c.save('pso1')


def reticles():
    mildot()
    mil_hash()
    mil_tree()
    german4()
    fine_cross()
    pso1()
    dot(RED, 'red_dot')
    dot(GREEN, 'green_dot')
    dot((1.0, 1.0, 1.0), 'dot')
    holo()
    acog()


def main():
    if sys.argv[1:] == ['tones']:
        tones()
        return
    if sys.argv[1:] == ['reticles']:
        reticles()
        return
    synth = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / 'content/T2/ma_synth'
    textures()
    for name, (profile, bands) in CASINGS.items():
        casing(name, profile, bands)
    cracks(synth)
    tones()
    reticles()


if __name__ == '__main__':
    main()
