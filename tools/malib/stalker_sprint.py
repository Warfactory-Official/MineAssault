"""STALKER GAMMA sprint clips -> `sprint` motion of every MA animation family.

Spec `specs/stalker_sprint.json`: `families` {MA family: GAMMA weapon}, `weapons` {weapon: resolved clips}. Resolve
(GAMMA install -> spec, `resolve`), dump (Blender, `dump`), build (`build`: frames -> motion pack per family).
Weapon clips = its HUD section `anm_idle` / `anm_idle_sprint` (`hands clip, gun clip, speed`), highest modlist
priority omf holding each name. Gun body = {@link malib.stalker_hud.Hud}; hands only drive the weapon + hand channels.
"""
from __future__ import annotations

import difflib
import gzip
import json
import os
import re
import subprocess
from pathlib import Path

from malib import specfmt
from malib import motion, stalker_hud
from malib.rig import ROOT

GAMMA = Path('~/games/gamma/GAMMA').expanduser()
BASE = Path('~/games/gamma/_blender_work/unpacked_weapons_base').expanduser()
HANDS_OGF = BASE / 'meshes/anomaly_weapons/hands/wpn_hand_01.ogf'
SPEC = ROOT / 'tools/malib/specs/stalker_sprint.json'
FRAMES = ROOT / 'tools/malib/specs/stalker_sprint'
SOURCE = ROOT / 'content/T1/stalker_sprint'
DUMP = ROOT / 'tools/blender/stalker_hud_dump.py'
BLENDER = ['flatpak', 'run', f'--env=BLENDER_USER_CONFIG={Path("~/models/.blender_headless_cfg").expanduser()}',
           f'--env=BLENDER_USER_EXTENSIONS={Path("~/models/.blender_headless_ext").expanduser()}',
           '--command=blender', 'org.blender.Blender']
ATTACH, BODY = 'lead_gun', 'wpn_body'


def mods() -> list[Path]:
    """gamedata roots, highest modlist priority first, base game last."""
    lines = (GAMMA / 'profiles/G.A.M.M.A/modlist.txt').read_text(encoding='utf-8-sig', errors='replace').splitlines()
    return [GAMMA / 'mods' / l[1:] / 'gamedata' for l in lines if l.startswith('+')] + [BASE]


def sections(roots: list[Path]) -> dict:
    """ltx sections {name: [(priority, parents, {key: value})]}."""
    out: dict = {}
    for priority, root in enumerate(roots):
        for folder, _, files in os.walk(root / 'configs'):
            for f in files:
                if not f.endswith('.ltx'):
                    continue
                current = None
                for line in (Path(folder) / f).read_text(encoding='utf-8', errors='replace').splitlines():
                    line = line.split(';')[0].strip()
                    header = re.match(r'^[!@]?\[([^\]]+)\]\s*(?::\s*(.*))?$', line)
                    if header:
                        parents = [p.strip() for p in (header.group(2) or '').split(',') if p.strip()]
                        current = (priority, parents, {})
                        out.setdefault(header.group(1).strip(), []).append(current)
                    elif current is not None and (kv := re.match(r'^([^=]+?)\s*=\s*(.*)$', line)):
                        current[2].setdefault(kv.group(1).strip().lower(), kv.group(2).strip())
    return out


def merged(secs: dict, name: str, depth=0) -> dict:
    if name not in secs or depth > 12:
        return {}
    kv: dict = {}
    parents: list[str] = []
    for _, p, values in sorted(secs[name], key=lambda s: -s[0]):
        kv.update(values)
        parents = p or parents
    inherited: dict = {}
    for parent in parents:
        inherited.update(merged(secs, parent, depth + 1))
    return {**inherited, **kv}


def clip_spec(value: str) -> tuple[str, str, float]:
    """`anm_*` value `hands[, gun[, speed]]` -> (hands clip, gun clip, speed)."""
    parts = [p.strip() for p in value.split(',') if p.strip()]
    speed = float(parts[2]) if len(parts) > 2 else 1.0
    return parts[0], parts[1] if len(parts) > 1 else 'idle', speed


def find_omfs(roots: list[Path], kind: str, names: set[str], stem: str = '') -> dict[str, Path]:
    """Highest priority omf under `meshes/anomaly_weapons/<kind>` holding each clip name; file name contains `stem`."""
    found: dict[str, Path] = {}
    patterns = {n: re.compile(rb'(?<![A-Za-z0-9_])' + re.escape(n.encode()) + rb'\x00') for n in names}
    for root in roots:
        for folder, _, files in os.walk(root / 'meshes/anomaly_weapons' / kind):
            for f in sorted(files):
                if not f.endswith('.omf') or stem not in f:
                    continue
                data = (Path(folder) / f).read_bytes()
                for n, p in patterns.items():
                    if n not in found and p.search(data):
                        found[n] = Path(folder) / f
        if len(found) == len(names):
            break
    return found


def find_ogfs(roots: list[Path], weapon: str, omfs: list[str]) -> list[str]:
    """HUD meshes the gun omfs may fit: the weapon's by priority, then every mesh of the omfs' mods nearest in name
    first, the AK's last (only the `wpn_body` root and its clips matter)."""
    own = [str(r / rel) for rel in [f'meshes/anomaly_weapons/{weapon}/{weapon}_hud.ogf'] for r in roots
           if (r / rel).exists()]
    near = []
    for omf in omfs:
        gamedata = Path(omf).parents[2]
        near += sorted(gamedata.glob('meshes/anomaly_weapons/*/*_hud.ogf'),
                       key=lambda m: -difflib.SequenceMatcher(None, m.stem, Path(omf).stem).ratio())
    fallback = [str(r / 'meshes/anomaly_weapons/wpn_ak74/wpn_ak74_hud.ogf') for r in roots]
    return list(dict.fromkeys(own + [str(n) for n in near] + [f for f in fallback if Path(f).exists()]))


def resolve() -> dict:
    """GAMMA install -> spec `weapons`."""
    spec = json.loads(SPEC.read_text())
    roots = mods()
    secs = sections(roots)
    weapons = {}
    for weapon in sorted(set(spec['families'].values())):
        hud = merged(secs, f'{weapon}_hud')
        idle, sprint = clip_spec(hud['anm_idle']), clip_spec(hud['anm_idle_sprint'])
        hands = find_omfs(roots, 'hud_hands_animation', {idle[0], sprint[0]})
        guns = find_omfs(roots, 'hud_animation', {idle[1], sprint[1]}, weapon)
        if idle[1] in guns and sprint[1] not in guns:
            sprint = (sprint[0], idle[1], sprint[2])
        gun_omfs = sorted({str(p) for p in guns.values()})
        weapons[weapon] = {
            'idle': {'hands': idle[0], 'gun': idle[1]}, 'sprint': {'hands': sprint[0], 'gun': sprint[1]},
            'speed': sprint[2],
            'handMotions': sorted({str(p) for p in hands.values()}),
            'gunMotions': gun_omfs,
            'gunOgfs': find_ogfs(roots, weapon, gun_omfs),
            'missing': sorted(({idle[0], sprint[0]} - hands.keys()) | ({idle[1], sprint[1]} - guns.keys()))}
    spec['weapons'] = weapons
    specfmt.save(SPEC, spec)
    return weapons


def dump(weapon: str, out: Path) -> None:
    w = json.loads(SPEC.read_text())['weapons'][weapon]
    config = out.with_suffix('.config.json')
    config.write_text(json.dumps({
        'hands': str(HANDS_OGF), 'handMotions': w['handMotions'], 'gun': w['gunOgfs'], 'gunMotions': w['gunMotions'],
        'onlyHands': [w['idle']['hands'], w['sprint']['hands']], 'onlyGun': [w['idle']['gun'], w['sprint']['gun']],
        'out': str(out)}))
    subprocess.run([*BLENDER, '-b', '--factory-startup', '--python-exit-code', '1', '--python', str(DUMP), '--', str(config)], check=True)


def trim(weapon: str, dump_path: Path) -> Path:
    """Blender dump -> `specs/stalker_sprint/<weapon>.json.gz` (clips + attach / hand / gun-root bones)."""
    w = json.loads(SPEC.read_text())['weapons'][weapon]
    full = json.loads(dump_path.read_text())
    bones = [ATTACH, *stalker_hud.HAND_BONES]
    r6 = lambda m: [[round(v, 6) for v in row] for row in m]
    hands = {n: {'speed': full['hands']['clips'][n]['speed'],
                 'frames': [{b: r6(f[b]) for b in bones} for f in full['hands']['clips'][n]['frames']]}
             for n in {w['idle']['hands'], w['sprint']['hands']}}
    still = {'speed': 1.0, 'frames': [{BODY: r6([[float(i == j) for j in range(4)] for i in range(4)])}]}
    gun = {n: {'speed': full['gun']['clips'][n]['speed'],
               'frames': [{BODY: r6(f[BODY])} for f in full['gun']['clips'][n]['frames']]}
           if n in full['gun']['clips'] else still for n in {w['idle']['gun'], w['sprint']['gun']}}
    path = FRAMES / f'{weapon}.json.gz'
    path.parent.mkdir(parents=True, exist_ok=True)
    with gzip.GzipFile(path, 'wb', mtime=0) as fh:
        fh.write(json.dumps({'hands': hands, 'gun': gun, 'gunRest': {}, 'gunVertices': {}},
                            separators=(',', ':')).encode())
    return path


def family_contacts(family: str) -> dict[str, list]:
    """Grip contact rotations (3x3) of `family`'s other motions: the family's grip standard."""
    namespace, name = family.split(':')
    folder = ROOT / f'content/packs/{namespace}/assets/{namespace}/models/motions/{name}'
    glb = next(p for p in sorted(folder.glob('*.glb')) if p.stem != 'sprint')
    raw = glb.read_bytes()
    doc = json.loads(raw[20:20 + int.from_bytes(raw[12:16], 'little')])
    out = {}
    for node in doc['nodes']:
        role = node.get('extras', {}).get('mineassaultMotionContact')
        if role in ('grip_right', 'grip_left'):
            x, y, z, w = node.get('rotation', [0, 0, 0, 1])
            out[role] = [[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                         [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                         [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]]
    return out


def action_spec(family: str, weapon: str, w: dict) -> dict:
    """Motion spec of `family`'s sprint from `weapon`'s frames."""
    namespace = family.split(':')[0]
    stem = f'{weapon}'
    return {
        'motion': {'pack': f'content/packs/{namespace}', 'family': family},
        'stalker': {'frames': str((FRAMES / f'{weapon}.json.gz').relative_to(ROOT)), 'attach': ATTACH, 'root': BODY,
                    'rootRest': {'gun': w['idle']['gun'], 'frame': 0}, 'parts': [],
                    'reference': {'animation': 'idle', 'frame': 0}, 'contacts': {},
                    'animations': {'idle': {'hands': w['idle']['hands'], 'gun': w['idle']['gun']},
                                   'sprint': {'hands': w['sprint']['hands'], 'gun': w['sprint']['gun']}}},
        'source': {'model': f'content/T1/stalker_sprint/{stem}.glb', 'def': f'content/T1/stalker_sprint/{stem}.json',
                   'forward': '+Y', 'up': '+Z', 'weapon': stem,
                   'reference': {'clip': 'idle', 'time': 0.0},
                   'hands': {'hand_right': 'arm_right', 'hand_left': 'arm_left'},
                   'contacts': {'grip_right': {'hand': 'hand_right'}, 'grip_left': {'hand': 'hand_left'}}},
        'contactRotations': family_contacts(family),
        'actions': {'sprint': [{'clip': 'sprint', 'start': 0.0, 'end': None, 'speed': w['speed']}]}}


def build() -> list[Path]:
    """Frames -> source glTF per weapon -> `sprint` motion (glb + def) in each family's pack."""
    spec = json.loads(SPEC.read_text())
    out, built = [], set()
    SOURCE.mkdir(parents=True, exist_ok=True)
    for family, weapon in sorted(spec['families'].items()):
        s = action_spec(family, weapon, spec['weapons'][weapon])
        s['actions']['sprint'][0]['end'] = round(stalker_hud.Hud(s).frames('sprint')[-1][0], 6)
        if weapon not in built:
            built.add(weapon)
            out += stalker_hud.build(s)
        out += motion.write(s)
    return out
