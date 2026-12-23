"""Charging handle stroke of a shipped gun: openings seen from outside (ejection port at `eject` height, handle slot
at `charging_grab` height) + the family source stroke; root frame mm (-Z forward). Proposals for review, written by
`gun-edit stroke` as `mineassaultTravel`; never below `floor` (round must clear the feed)."""
from __future__ import annotations

import json
import re
from functools import cache
from pathlib import Path

import numpy as np

from malib import assetcheck, magwell, preview, reference
from malib.gltf import Gltf

# parts that move or are stowed: their surfaces would close the openings
MOVING = ('bolt', 'charging_handle', 'slide', 'trigger', 'selector', 'safety', 'mag_release', 'hammer', 'magazine', 'mag_drop')
STEP = 1.0  # mm along z
OPEN = 3.0  # mm: ray reaching this much past the wall => opening
MIN_AREA = 150.0  # mm^2: smaller deep regions = seams, screw holes
MIN_LENGTH = 25.0  # mm along z
FLOOR = 82.0 / 57.4  # stroke / cartridge OAL: M4 port stroke over 5.56x45 (user 2026-12-03: HK417 96 mm pulls short)
# sibling WFLib checkout: `WfLib`, older clones `WF-Ballistics`
CATALOGUES = [Path(__file__).resolve().parents[3] / name / 'src/main/java/com/wf/wflib/ammo/AmmoCatalogue.java'
              for name in ('WfLib', 'WF-Ballistics')]
CATALOGUE = next((p for p in CATALOGUES if p.is_file()), CATALOGUES[0])


def subtree(model: Gltf, slot: int) -> set:
    out = {slot}
    for c in model.nodes[slot].get('children', []):
        out |= subtree(model, c)
    return out


def first_hit(tri: np.ndarray, origin: np.ndarray, direction) -> np.ndarray:
    """Per ray: distance to the first triangle (inf: none)."""
    d = np.asarray(direction, float)
    e1, e2 = tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0]
    p = np.cross(d, e2)
    det = (e1 * p).sum(-1)
    ok = np.abs(det) > 1e-9
    inv = np.where(ok, 1 / np.where(ok, det, 1), 0)
    out = np.full(len(origin), np.inf)
    for k in range(0, len(origin), 128):
        s = origin[k:k + 128, None] - tri[None, :, 0]
        u = (s * p[None]).sum(-1) * inv
        q = np.cross(s, e1[None])
        v = (q * d).sum(-1) * inv
        t = (q * e2[None]).sum(-1) * inv
        out[k:k + 128] = np.where(ok & (u >= 0) & (v >= 0) & (u + v <= 1) & (t > 0), t, np.inf).min(1)
    return out


def blobs(mask: np.ndarray) -> list[np.ndarray]:
    """4-connected components of `mask` not touching its border: index arrays (row, col)."""
    seen = np.zeros_like(mask, bool)
    out = []
    rows, cols = mask.shape
    for r0, c0 in zip(*np.nonzero(mask)):
        if seen[r0, c0]:
            continue
        stack, cells, edge = [(r0, c0)], [], False
        seen[r0, c0] = True
        while stack:
            r, c = stack.pop()
            cells.append((r, c))
            edge |= r in (0, rows - 1) or c in (0, cols - 1)
            for rr, cc in ((r + 1, c), (r - 1, c), (r, c + 1), (r, c - 1)):
                if 0 <= rr < rows and 0 <= cc < cols and mask[rr, cc] and not seen[rr, cc]:
                    seen[rr, cc] = True
                    stack.append((rr, cc))
        if not edge:
            out.append(np.array(cells))
    return out


def openings(tri: np.ndarray, centre: np.ndarray, z_range, y_range, side: float, cell: float = 1.0):
    """Bounded deep regions of the depth map seen from `side` (+1 right, -1 left), x rays from 80 mm out:
    [(z0, z1, y0, y1, area mm^2)]."""
    zs = np.arange(*z_range, cell)
    ys = np.arange(*y_range, cell)
    z, y = np.meshgrid(zs, ys)
    o = np.stack([np.full(z.size, centre[0] + side * 80), y.ravel(), z.ravel()], 1)
    band = tri[(tri[:, :, 1].max(1) > y_range[0]) & (tri[:, :, 1].min(1) < y_range[1])
               & (tri[:, :, 2].max(1) > z_range[0]) & (tri[:, :, 2].min(1) < z_range[1])]
    depth = first_hit(band, o, np.array([-side, 0.0, 0.0])).reshape(z.shape)
    finite = np.where(np.isfinite(depth), depth, np.nan)
    if np.isnan(finite).all():
        return []
    wall = np.nanmedian(finite, axis=0)  # per z column: a port fills only part of it
    wall = np.where(np.isnan(wall), np.nanmedian(finite), wall)
    out = []
    for b in blobs(np.isfinite(depth) & (depth > wall[None] + OPEN)):
        r, c = b[:, 0], b[:, 1]
        out.append((float(zs[c.min()]), float(zs[c.max()] + cell), float(ys[r.min()]), float(ys[r.max()] + cell),
                    len(b) * cell * cell))
    return out


@cache
def dims() -> dict[str, dict]:
    """WFLib calibre path -> mm {bullet, case, case_d, neck, rim, oal} (`cal(key, name, kind, bullet, caseLen, caseD,
    neck, rim, oal`)."""
    num = r'\s*([\d.]+)f\s*,'
    names = ('bullet', 'case', 'case_d', 'neck', 'rim', 'oal')
    return {m.group(1): {n: float(m.group(k + 2)) for k, n in enumerate(names)} for m in
            re.finditer(r'cal\("([^"]+)",\s*"[^"]*",\s*[^,]+,' + num * 6, CATALOGUE.read_text(encoding='utf-8'))}


def oals() -> dict[str, float]:
    """WFLib calibre path -> cartridge overall length mm."""
    return {k: v['oal'] for k, v in dims().items()}


def calibre(def_path: Path, definition: dict) -> str | None:
    """First fed calibre: magazine def `calibre`, else internal feed's first; belt / none => None."""
    feed = definition.get('feed', {})
    if 'internal' in feed:
        return (feed['internal'].get('calibres') or [None])[0]
    if 'magazine' not in feed:
        return None
    ns, path = feed['magazine']['accepts'][0].split(':', 1)
    packs = next(p for p in def_path.parents if p.name == 'packs')
    return json.loads(next(packs.glob(f'*/mineassault/{ns}/magazines/{path}.json')).read_text())['calibre']


def cartridge(packs: Path, definition: dict) -> dict | None:
    """{calibre, **dims} of the first fed calibre (internal, magazine or belt box), magazine defs looked up under the
    pack folder `packs`; None: no WFLib calibre."""
    feed = definition.get('feed', {})
    found = (feed.get('internal') or {}).get('calibres')
    c = found[0] if found else None
    box = feed.get('magazine') or feed.get('belt')
    if c is None and box and box.get('accepts'):
        ns, path = box['accepts'][0].split(':', 1)
        file = next(packs.glob(f'*/mineassault/{ns}/magazines/{path}.json'), None)
        c = None if file is None else json.loads(file.read_text()).get('calibre')
    d = dims().get(c.split(':', 1)[1]) if c and c.startswith('wflib:') else None
    return None if d is None else {'calibre': c, **d}


def floor(def_path: Path, definition: dict) -> float | None:
    """mm: FLOOR x OAL of the fed calibre (None: no WFLib calibre)."""
    c = calibre(def_path, definition)
    o = oals().get(c.split(':', 1)[1]) if c and c.startswith('wflib:') else None
    return None if o is None else FLOOR * o


def source_stroke(glb: Path, definition: dict) -> float | None:
    """mm: farthest `charging_handle` displacement from rest in the family `charge` clip (None: no such clip / channel)."""
    actions = preview.motions(glb, definition)
    if 'charge' not in actions:
        return None
    pack, _, motion = actions['charge']
    model = Gltf(assetcheck.resolve(pack, motion['model']))
    slots = [i for i, n in enumerate(model.nodes)
             if (n.get('extras') or {}).get('mineassaultMotionChannel') == 'charging_handle']
    best = None
    for animation in model.doc.get('animations', []):
        for ch in animation['channels']:
            if ch['target']['node'] in slots and ch['target']['path'] == 'translation':
                v = model.accessor(animation['samplers'][ch['sampler']]['output'])
                rest = model.nodes[ch['target']['node']].get('translation', [0.0, 0.0, 0.0])  # G36 clip starts back
                best = max(best or 0.0, float(np.linalg.norm(v - np.asarray(rest), axis=1).max()) * 1000)
    return best


def propose(def_path: Path) -> dict:
    definition = json.loads(def_path.read_text())
    pack = next(p for p in def_path.parents if p.parent.name == 'packs')
    glb = pack / 'assets' / definition['model'].replace(':', '/', 1)
    model = Gltf(glb)
    world = model.world()
    mm = reference.metres_per_unit(definition) * 1000
    root = magwell.role(model, 'root')
    inv = np.linalg.inv(world[root])

    def at(role):
        slot = magwell.role(model, role)
        return None if slot is None else (inv @ world[slot])[:3, 3] * mm

    skip = set()
    for r in MOVING:
        slot = magwell.role(model, r)
        if slot is not None:
            skip |= subtree(model, slot)
    tri = magwell.triangles(model, world[root], mm, skip=skip)
    bore = at('muzzle')
    out = {'gun': def_path.stem, 'source': source_stroke(glb, definition),
           'travel': (model.nodes[magwell.role(model, 'charging_handle')].get('extras') or {}).get('mineassaultTravel', 1.0)}
    eject, grab, socket = at('eject'), at('charging_grab'), at('mag_socket')
    anchor = eject if eject is not None else socket
    z_range = (anchor[2] - 160, anchor[2] + 200)
    y_range = (bore[1] - 25, bore[1] + 30)
    found = []
    for side_name, side in (('right', 1.0), ('left', -1.0)):
        for z0, z1, y0, y1, area in openings(tri, bore, z_range, y_range, side):
            if area >= MIN_AREA and z1 - z0 >= MIN_LENGTH:
                d = float(np.hypot(np.clip(anchor[2], z0, z1) - anchor[2], np.clip(anchor[1], y0, y1) - anchor[1]))
                found.append({'side': side_name, 'z': [round(z0, 1), round(z1, 1)], 'y': [round(y0, 1), round(y1, 1)],
                              'length': round(z1 - z0, 1), 'area': round(area), 'off': round(d, 1)})
    out['openings'] = sorted(found, key=lambda o: o['off'])
    out['eject'] = None if eject is None else [round(float(v), 1) for v in eject]
    out['grab'] = None if grab is None else [round(float(v), 1) for v in grab]
    return out
