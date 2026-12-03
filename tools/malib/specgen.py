"""Facts record (wfap `db/ma/guns/<id>.json`) + prepared Sketchfab model -> sketchfab spec entries (gun, magazine,
calibre, family) for `ma.py sketchfab-add`. Everything geometry-dependent is probed from the mesh."""
from __future__ import annotations

import contextlib
import io
import json
import re
import tempfile
from collections import deque
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

from malib import sketchfab
from malib.sketchfab import SKETCH, SPECS, Body, report_row

CELL = 0.002
# trigger-guard void: m below the bore, fraction of length from the muzzle, mm2 (nominal ceiling, fallback ceiling)
GUARD_BELOW = 0.025
GUARD_REAR = (0.45, 0.9)
GUARD_AREA = (250, 1500, 7000)
BOLT_BONE = re.compile(r'^(bolt|cocking)')
CHARGE_BONE = re.compile(r'^ch ')
REAR_SIGHT_BONE, FRONT_SIGHT_BONE = re.compile(r'^rear ?sight'), re.compile(r'^front ?sight')
SIGHT_PAD = 0.003  # of the length, around a sight bone's z span
# integral optic attachment (shipped sniper scope entries)
SCOPE = {'kind': 'sight', 'slot': 'sight', 'lens': {'disc': True}, 'eyeMm': 90, 'span': True}
SCOPE_DEF = {'modifiers': {'adsTime': {'multiplier': 1.25}}, 'pip': True,
             'reticle': 'mineassault:textures/reticle/mil_hash.png', 'reticleSize': 412.5}
OBSTRUCTED = 'line of sight hits'


class Blocker(ValueError):
    """The model cannot support the gun; the message is the report line."""


def spec_files() -> list[Path]:
    return sorted(p for p in SPECS.glob('*.json') if p.stem not in ('stalker_sprint', 'gun_sounds', 'mounts', 'barrels'))


def family_template(key: str, own: dict) -> dict:
    """Family `key` of the target spec, else of the first spec file defining it."""
    if key in own.get('families', {}):
        return own['families'][key]
    for path in spec_files():
        families = json.loads(path.read_text()).get('families')
        if isinstance(families, dict) and key in families:
            return families[key]
    raise Blocker(f'family {key!r} defined in no spec')


def load_body(facts: dict) -> Body:
    src = facts['source']
    prepared = SKETCH / f'prepared_{src["creator"]}' / src['model']
    return Body(prepared / f'{src["model"]}.glb', facts['lengthM'] / report_row(prepared)['length'])


def bones(body: Body) -> dict[str, list[str]]:
    """Bone name -> mesh node names skinned to it (baked meshes are named `<mesh>.<bone>`)."""
    out: dict[str, list[str]] = {}
    for i, name in enumerate(body.names):
        if '.' in name and 'mesh' in body.doc['nodes'][i]:
            out.setdefault(name.rsplit('.', 1)[1], []).append(name)
    return out


def bone_regex(names) -> str:
    return r'\.(' + '|'.join(re.escape(n) for n in sorted(names)) + ')$'


def label(free: np.ndarray) -> list[np.ndarray]:
    """4-connected components of a boolean mask -> pixel index arrays."""
    seen = np.zeros(free.shape, bool)
    parts = []
    height, width = free.shape
    for sy, sx in zip(*np.nonzero(free)):
        if seen[sy, sx]:
            continue
        queue, pixels = deque([(sy, sx)]), []
        seen[sy, sx] = True
        while queue:
            y, x = queue.popleft()
            pixels.append((y, x))
            for yy, xx in ((y + 1, x), (y - 1, x), (y, x + 1), (y, x - 1)):
                if 0 <= yy < height and 0 <= xx < width and free[yy, xx] and not seen[yy, xx]:
                    seen[yy, xx] = True
                    queue.append((yy, xx))
        parts.append(np.array(pixels))
    return parts


def guard_voids(body: Body, length_m: float) -> list[tuple]:
    """Enclosed voids of the side silhouette below the bore, in the rear of the gun: (area mm2, x mm, y mm, z mm)
    root frame, x = bore."""
    tris = body.triangles().tris * body.metres
    muzzle = np.asarray(body.roles()['muzzle']['translation']) * body.metres
    z0, y0 = tris[..., 2].min(), tris[..., 1].min()
    width, height = int((tris[..., 2].max() - z0) / CELL) + 3, int((tris[..., 1].max() - y0) / CELL) + 3
    image = Image.new('L', (width, height), 0)
    draw = ImageDraw.Draw(image)
    for tri in tris:
        draw.polygon([((p[2] - z0) / CELL + 1, (p[1] - y0) / CELL + 1) for p in tri], fill=1)
    ImageDraw.floodfill(image, (0, 0), 2)
    out = []
    for pixels in label(np.asarray(image) == 0):
        y, z = y0 + (pixels[:, 0].mean() - 1) * CELL, z0 + (pixels[:, 1].mean() - 1) * CELL
        rear = (z - muzzle[2]) / length_m
        if muzzle[1] - y > GUARD_BELOW and GUARD_REAR[0] <= rear <= GUARD_REAR[1]:
            out.append((len(pixels) * CELL * CELL * 1e6, muzzle[0] * 1000, y * 1000, z * 1000))
    return out


def trigger_at(body: Body, length_m: float) -> list[float]:
    voids = guard_voids(body, length_m)
    for ceiling in GUARD_AREA[1:]:
        found = [v for v in voids if GUARD_AREA[0] <= v[0] <= ceiling]
        if found:
            _, x, y, z = max(found)
            return [round(x, 1), round(y, 1), round(z, 1)]
    raise Blocker('no trigger guard void in the side silhouette')


def parts_for(template: dict, body: Body, facts: dict) -> dict:
    """Gun keys: `parts` / `boltGroup` / `triggerAt` from bones; Blocker when a family part has no geometry."""
    found, out, parts = bones(body), {}, {}
    ops = template['operations']
    bolt = [b for b in found if BOLT_BONE.match(b)]
    if 'trigger' in found:
        parts['trigger'] = r'\.trigger$'
    elif 'trigger' in template['parts']:
        out['triggerAt'] = trigger_at(body, facts['lengthM'])
        parts['trigger'] = r'^trigger$'
    if 'bolt_manipulation' in ops:
        if not bolt:
            raise Blocker('bolt_manipulation: no bolt bone')
        out['boltGroup'] = bone_regex(bolt)
    if 'charging_handle' in ops:
        handle = [b for b in found if CHARGE_BONE.match(b)] or bolt
        if not handle:
            raise Blocker('charging_handle: no handle or bolt bone')
        parts['charging_handle'] = bone_regex(handle)
    if parts:
        out['parts'] = parts
    return out


def prepared_dir(facts: dict) -> Path:
    return SKETCH / f'prepared_{facts["source"]["creator"]}' / facts['source']['model']


def attached_parts(facts: dict, category: str) -> list[str]:
    return [p['name'] for p in report_row(prepared_dir(facts))['parts']
            if p['category'] == category and p['placement'] == 'attached']


def magazine_part(facts: dict) -> bool:
    return bool(attached_parts(facts, 'magazine'))


def own_irons(body: Body, found: dict) -> dict | None:
    """Rear + front sight bones => `irons` windows on them (rear notch floor on the bore column, front post tip)."""
    rear = [b for b in found if REAR_SIGHT_BONE.match(b)]
    front = [b for b in found if FRONT_SIGHT_BONE.match(b)]
    if not rear or not front:
        return None
    muzzle = np.asarray(body.roles()['muzzle']['translation'])
    every = body.points([body.root])
    length = np.ptp(every[:, 2])

    def window(names):
        z = (body.points(body.find(bone_regex(names)))[:, 2] - muzzle[2]) / length
        return [round(float(z.min()) - SIGHT_PAD, 4), round(float(z.max()) + SIGHT_PAD, 4)]
    return {'window': window(rear), 'front': window(front), 'notch': True}


def sight_socket(body: Body) -> list[float]:
    """Prepare's optic-bottom `mount_socket` `sight` guess, mm root frame (the builder drops guesses)."""
    found = [n for n in body.doc['nodes'] if body.role(n) == 'mount_socket'
             and n['extras'].get('mineassaultInterface') == 'sight']
    if len(found) != 1:
        raise Blocker(f'integral optic: {len(found)} prepared sight mount sockets')
    return [round(v * body.metres * 1000, 1) for v in found[0]['translation']]


def own_hides(body: Body) -> str:
    return bone_regex([b for b in bones(body) if REAR_SIGHT_BONE.match(b) or FRONT_SIGHT_BONE.match(b)])


def integral_optic(facts: dict, gun: dict, template: dict, body: Body) -> tuple | None:
    """Attached optic part (prepare `optic` category) => scope attachment entry (facts `optic`: spec, name, zoom,
    massKg) fitted by default; the family sight list + it. -> (optics spec path, key, entry) | None."""
    parts = attached_parts(facts, 'optic')
    if not parts:
        return None
    o = facts.get('optic')
    if not o or not all(k in o for k in ('spec', 'name', 'zoom', 'massKg')):
        raise Blocker('integral optic part: facts `optic` {spec, name, zoom, massKg} missing')
    if len(parts) > 1:
        raise Blocker(f'integral optic: {len(parts)} optic parts (prepare `merge`)')
    path = SPECS / f'{o["spec"]}.json'
    optics = json.loads(path.read_text())
    key = f'{facts["id"]}_scope'
    entry = {'source': f'prepared_{facts["source"]["creator"]}/{facts["source"]["model"]}', 'part': parts[0],
             'scale': facts['lengthM'] / report_row(prepared_dir(facts))['length'], **SCOPE, 'name': o['name'],
             'def': {'massKg': o['massKg'], 'modifiers': SCOPE_DEF['modifiers'],
                     'sight': {'zoom': o['zoom'], **{k: SCOPE_DEF[k] for k in ('pip', 'reticle', 'reticleSize')},
                               'channels': [{'id': 'main', 'zoom': o['zoom']}]}}}
    sight_slot(gun, template, sight_socket(body), key)
    gun['defaults'] = {'sight': f'{optics["namespace"]}:{key}'}
    return path, key, entry


def sight_slot(gun: dict, template: dict, socket: list[float], extra: str | None = None):
    """Family slots on a `mount_socket` `sight` frame (no rail); `extra` scope appended to the sight list."""
    slots = dict(template.get('slots', {}))
    sight = slots.get('sight', [])
    slots['sight'] = sight if sight == '*' or extra is None or extra in sight else [*sight, extra]
    gun['slots'] = slots
    gun.setdefault('railSlots', [])
    gun.setdefault('frames', {})['mount_socket:sight'] = socket


def entries(facts: dict, spec: dict) -> dict:
    """{family, gun, magazine, calibre} spec entries for one facts record; Blocker => skipped with the reason."""
    template = family_template(facts['family'], spec)
    body = load_body(facts)
    gun = {'wfap': facts['id'], 'family': facts['family'], 'creator': facts['source']['creator'], 'model': facts['source']['model'],
           'name': facts['name'], 'lengthM': facts['lengthM'], 'barrelMm': facts['barrelMm'],
           'massKg': facts['massKg'], 'calibre': facts['calibre']['id'], 'rpm': facts['rpm'],
           'fireModes': facts['fireModes']}
    gun.update(parts_for(template, body, facts))
    own = own_irons(body, bones(body)) if 'irons' not in facts else None
    gun.update(facts.get('spec', {}))  # model-specific gun keys the bone guess gets wrong (Lahti crank axle, bolt group)
    # facts `irons` + `frames`: model's own irons (Lahti: left of the bore) => no BUIS graft, no sweep
    # rear + front sight bones (OSV-96, VKS) => their own irons (BUIS graft over them blocks the line)
    gun['irons'] = facts.get('irons') or own or {'buis': {'set': 'mbus3', **facts.get('buis', {'rear': 0, 'front': 0})},
                                                 'align': False}
    if 'frames' in facts:
        gun['frames'] = facts['frames']
    if own and 'optic_hides' in template:  # optic fitted => own irons hidden too
        gun['optic_hides'] = f'{template["optic_hides"]}|{own_hides(body)}'
    if bore_mm(facts) >= AM_BORE_MM:
        gun['cheekFromButt'] = AM_CHEEK_FROM_BUTT
    magazine = None
    feed = facts['feed']
    ns = spec['namespace']
    if feed['kind'] == 'magazine':
        if not magazine_part(facts):
            raise Blocker('magazine feed: no separable magazine part in the prepared model')
        key = f'{facts["calibre"]["id"]}_{feed["capacity"]}_{facts["id"]}'
        magazine = (key, {'model': facts['id'], 'capacity': feed['capacity'], 'name': feed['name'],
                          'massKg': feed['massKg']})
        gun['feed'] = {'magazine': {'accepts': [f'{ns}:mag/{key}']}}
    else:
        gun['feed'] = {'internal': {'capacity': feed['capacity'], 'calibres': [f'wflib:{facts["calibre"]["id"]}'],
                                    'perRound': True}}
        if 'loadSocket' in template and not magazine_part(facts):
            gun['round'] = {'donor': facts['roundDonor'], 'part': 'round_1', 'lengthMm': facts['calibre']['oalMm']}
    if facts.get('rail'):
        gun['rail'] = facts['rail']
    optic = integral_optic(facts, gun, template, body)
    if optic is None and 'sightMount' in facts:  # rail top, mm root frame: any family optic fits
        sight_slot(gun, template, facts['sightMount'])
    elif optic is None and 'slots' in template and not facts.get('rail'):
        gun['slots'] = {}
        gun['railSlots'] = []
    return {'family': (facts['family'], template), 'gun': (facts['id'], gun), 'magazine': magazine,
            'calibre': facts['calibre']['id'], 'optic': optic}


# rear BUIS root z window about the breech (mm): receiver top, never over the stock
REAR_SPAN = (-360, 150)
# cheek -> rear sight target (shipped median 0.164 m); off-target cost per STEP = one iron warning
REAR_EYE = 0.16
SIGHT_RADIUS = (200, 700)
STEP = 30
IRON_WARNING = 5
AM_BORE_MM = 12.7
AM_CHEEK_FROM_BUTT = 0.23


def bore_mm(facts: dict) -> float:
    return float(re.match(r'\d+(\.\d+)?', facts['calibre']['id']).group())
MRAD = re.compile(r'(-?\d+\.\d+) (?:right|left|up|down)')


def trial(spec: dict, gun_id: str):
    """Gun built alone into a scratch pack -> (built path, assetcheck report); build errors propagate."""
    from malib import assetcheck, sketchfab_add
    with tempfile.TemporaryDirectory(prefix='ma-trial-') as temp, contextlib.redirect_stdout(io.StringIO()):
        built = sketchfab.build(sketchfab_add.subset(json.loads(json.dumps(spec)), [gun_id]), Path(temp))
        reports = assetcheck.check([built])
    return next(r for p, r in reports.items() if Path(p).stem == gun_id)


def irons_score(report) -> float:
    iron = [w for w in report.warnings if 'iron sight' in w]
    return 1e4 * len(report.errors) + IRON_WARNING * len(iron) + sum(abs(float(v)) for w in iron for v in MRAD.findall(w))


def tune_irons(spec: dict, gun_id: str, facts: dict):
    """BUIS `rear` / `front` root z (mm): coordinate sweeps over REAR_SPAN / the sight radius, best `irons_score`
    (sum |mrad| of the iron warnings, errors dominate) + distance of the rear from REAR_EYE ahead of the cheek."""
    gun = spec['guns'][gun_id]
    buis = gun['irons']['buis']
    breech = -facts['lengthM'] * 500 + facts['barrelMm']
    cheek = facts['lengthM'] * 500 - gun.get('cheekFromButt', sketchfab.CHEEK_FROM_BUTT) * 1000
    target = float(np.clip(cheek - REAR_EYE * 1000, breech + REAR_SPAN[0], breech + REAR_SPAN[1]))

    def score(rear, front):
        buis.update(rear=round(rear), front=round(front))
        try:
            return irons_score(trial(spec, gun_id)) + IRON_WARNING * abs(rear - target) / STEP
        except (ValueError, KeyError, IndexError):
            return float('inf')
    best, radius = (float('inf'), None, None), sum(SIGHT_RADIUS) / 2
    for _ in range(2):
        for rear in np.arange(breech + REAR_SPAN[0], breech + REAR_SPAN[1] + 1, STEP):
            best = min(best, (score(rear, rear - radius), rear, rear - radius), key=lambda b: b[0])
        if best[1] is None:
            raise Blocker('no BUIS placement builds')
        for radius in np.arange(SIGHT_RADIUS[0], SIGHT_RADIUS[1] + 1, STEP):
            best = min(best, (score(best[1], best[1] - radius), best[1], best[1] - radius), key=lambda b: b[0])
        radius = best[1] - best[2]
    buis.update(rear=round(best[1]), front=round(best[2]))
    return best[0]


def add_optic(path: Path, key: str, entry: dict):
    """Scope entry -> optics spec + its pack (the gun trial's fitted pool reads the pack). -> undo."""
    from malib import sketchfab_attachments
    from malib.rig import ROOT
    raw = path.read_text()
    optics = json.loads(raw)
    pack = ROOT / 'content/packs' / optics['pack']
    before = {f: f.read_bytes() for f in pack.rglob('*') if f.is_file()}
    optics['attachments'][key] = entry
    path.write_text(json.dumps(optics, indent=1) + '\n')
    sketchfab_attachments.add(path, [key])

    def undo():
        path.write_text(raw)
        for f in pack.rglob('*'):
            if f.is_file() and f not in before:
                f.unlink()
        for f, data in before.items():
            if f.read_bytes() != data:
                f.write_bytes(data)
    return undo


def add_command(spec_path: Path, facts_paths: list[Path]) -> dict:
    """Entries appended to the spec in place (existing keys of other guns untouched); -> {gun id: 'added' | Blocker}."""
    raw = spec_path.read_text()
    spec = json.loads(raw)
    result = {}
    for path in facts_paths:
        facts = json.loads(path.read_text())
        try:
            e = entries(facts, spec)
        except Blocker as b:
            result[facts['id']] = f'blocked: {b}'
            continue
        if e['gun'][0] in spec['guns'] and 'wfap' not in spec['guns'][e['gun'][0]]:
            result[facts['id']] = 'blocked: id belongs to a shipped gun'
            continue
        key, template = e['family']
        trial_spec = json.loads(json.dumps(spec))
        trial_spec['families'].setdefault(key, template)
        trial_spec['calibres'].setdefault(e['calibre'], {'round': None})
        trial_spec['guns'][e['gun'][0]] = e['gun'][1]
        if e['magazine']:
            trial_spec.setdefault('magazines', {})[e['magazine'][0]] = e['magazine'][1]
        undo = add_optic(*e['optic']) if e['optic'] else None
        try:
            if 'buis' in e['gun'][1]['irons']:
                tune_irons(trial_spec, e['gun'][0], facts)
            report = trial(trial_spec, e['gun'][0])
            if report.errors:
                raise Blocker('; '.join(report.errors))
            obstructed = [w for w in report.warnings if OBSTRUCTED in w]
            if obstructed:  # integral optic left in the body / BUIS over the model's own sights
                raise Blocker('irons obstructed: ' + '; '.join(obstructed))
        except Exception as x:  # Blocker, or loader / builder rejects the model: the reason is the report line
            result[facts['id']] = f'blocked: {x}' if isinstance(x, Blocker) else f'blocked: build: {type(x).__name__}: {x}'
            if undo:
                undo()
            continue
        spec = trial_spec
        result[facts['id']] = 'added'
    spec_path.write_text(json.dumps(spec, indent=1) + ('\n' if raw.endswith('\n') else ''))
    return result
