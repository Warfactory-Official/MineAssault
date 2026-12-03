"""STALKER GAMMA gun sound folders -> `ma_sounds_stalker` pack + default gun `sounds` rewrite.

Spec `specs/gun_sounds.json`: gun id -> {fire: `_gunfire/mono` family, sd: `_sd/mono` bank | null, handling: folder | null,
dry: event over the handling dry fire (aek971 `dry` = double click, clipped), sounds: {key: event} last
(ak12 handling magout `.1` inaudible in game)}.
Idempotent: rewrites only the sound keys it owns, from the spec each run.
Reload clips are chopped at their longest silences into magout / magin / charge pieces; each piece replaces the
gun's existing sound of that role, so it keeps the segment key (animation time) and `delay` of the sound it replaces.
"""
from __future__ import annotations

import glob
import json
import re
import shutil
import subprocess

import numpy as np
from pathlib import Path

from malib import policy
from malib.rig import ROOT

PACK_ID = 'ma_sounds_stalker'
NS = 'ma_stalker'
SPEC = Path(__file__).parent / 'specs' / 'gun_sounds.json'

EVENT_DIR = {'fire': 'fire', 'fire3p': 'fire_3p', 'fireDistant': 'fire_distant', 'fireSuppressed': 'sd',
             'fireSuppressed3p': 'sd_3p'}
RANGE = {'fire': 64.0, 'fire3p': 64.0, 'fireDistant': 96.0, 'fireSuppressed': 16.0, 'fireSuppressed3p': 16.0}
HANDLING_RANGE = 16
WHINE_RANGE = 24.0
NO_WHINE = {'12g'}

# kind -> (stem regex, stem veto); Empty variants of reload / inspect never count as dry-fire.
KINDS = {
    'reload_empty': (r'reload.*(empty|full)|(empty|full).*reload', r'inspect|magcheck|new_|grenload|_gl|w_gl|revival'),
    'reload': (r'reload', r'empty|full|start|end|inspect|magcheck|new_|grenload|_gl|w_gl|revival|jam'),
    'draw': (r'draw|deploy|raise', r'silent|inspect'),
    'holster': (r'holster|hide', r''),
    'dry': (r'empty|misfire|dead_trigger|dry', r'reload|inspect|unjam|jam'),
}

OWNED_DRAW = r'draw(Empty)?(\.\d+)?'

RELOAD_CLIP = {'reloadTactical': 'reload', 'reloadQuick': 'reload', 'magInTactical': 'reload', 'loadEnd': 'reload',
               'reloadEmpty': 'reload_empty', 'magInEmpty': 'reload_empty', 'loadStart': 'reload_empty',
               'charge': 'reload_empty'}
PHASES = {'reload': ('magout', 'magin'), 'reload_empty': ('magout', 'magin', 'charge')}
# first match wins; `drop` (magazine hitting the ground) is kept as is, unlisted names (raise, end, rattle) are cut
ROLES = [('drop', r'drop'), ('magout', r'mag_?out|clip_?out|mag_?release|mag_?remove'),
         ('magin', r'mag_?in\b|mag_?in_|mag_?in$|clip_?in|mag_?seat|mag_?insert'),
         ('charge', r'charge|chamber|bolt_?(back|pull|close|release|forward)|cock|slide_?(release|back)')]
ISLAND_DB = -40
DRY_DB = -30  # dry fire = first island at this dB below the clip's peak: STALKER `empty` clips = whole handling take
ISLAND_MERGE = 0.12
PAD = 0.02
TAIL = 0.12
FADE = 0.03
SR = 22050


def probe_channels(path: Path) -> int:
    out = subprocess.run(['ffprobe', '-v', 'error', '-show_entries', 'stream=channels', '-of', 'csv=p=0', str(path)],
                         capture_output=True, text=True, check=True).stdout.split()
    return int(out[0])


def convert(src: Path, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    if src.suffix == '.ogg' and probe_channels(src) == 1:
        shutil.copyfile(src, dst)
        return
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', str(src), '-ac', '1', '-c:a', 'libvorbis', '-q:a', '5', str(dst)],
                   check=True)


def islands(path: Path, peak_db: float | None = None) -> tuple[list[tuple[float, float]], float]:
    """Sound islands (start, end) in s separated by >= ISLAND_MERGE below ISLAND_DB (`peak_db`: that far below the
    clip's peak instead), and the clip length."""
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', str(path), '-ac', '1', '-ar', str(SR), '-f', 'f32le', '-'],
                         capture_output=True, check=True).stdout
    x = np.frombuffer(raw, dtype=np.float32)
    w = SR // 100
    n = len(x) // w
    level = 20 * np.log10(np.maximum(np.sqrt((x[:n * w].reshape(n, w) ** 2).mean(1)), 1e-9))
    loud = level > (ISLAND_DB if peak_db is None else level.max() + peak_db)
    out: list[list[float]] = []
    i = 0
    while i < n:
        if loud[i]:
            j = i
            while j < n and loud[j]:
                j += 1
            if out and i / 100 - out[-1][1] < ISLAND_MERGE:
                out[-1][1] = j / 100
            else:
                out.append([i / 100, j / 100])
            i = j
        else:
            i += 1
    return [(a, b) for a, b in out], len(x) / SR


def phases(path: Path, count: int) -> list[tuple[float, float]] | None:
    """`count` consecutive (start, end) pieces cut at the longest silences; None if the clip has fewer islands."""
    isl, dur = islands(path)
    if len(isl) < count:
        return None
    cuts = sorted(sorted(range(len(isl) - 1), key=lambda i: isl[i][1] - isl[i + 1][0])[:count - 1])
    groups, lo = [], 0
    for c in cuts + [len(isl) - 1]:
        groups.append(isl[lo:c + 1])
        lo = c + 1
    out = []
    for k, g in enumerate(groups):
        nxt = groups[k + 1][0][0] - PAD if k + 1 < len(groups) else dur
        out.append((max(g[0][0] - PAD, 0.0), min(g[-1][1] + TAIL, nxt)))
    return out


def first_island(path: Path) -> tuple[float, float]:
    """(start, end) s of the first island at {@link #DRY_DB} under the peak, padded like {@link #phases}."""
    isl, dur = islands(path, DRY_DB)
    nxt = isl[1][0] - PAD if len(isl) > 1 else dur
    return max(isl[0][0] - PAD, 0.0), min(isl[0][1] + TAIL, nxt)


def cut(src: Path, dst: Path, a: float, b: float) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-ss', f'{a:.3f}', '-t', f'{b - a:.3f}', '-i', str(src), '-ac', '1',
                    '-af', f'afade=t=out:st={max(b - a - FADE, 0):.3f}:d={FADE}', '-c:a', 'libvorbis', '-q:a', '5',
                    str(dst)], check=True)


class Builder:
    def __init__(self, src: Path, out: Path):
        self.src = src
        self.out = out
        self.events: dict[str, list[str]] = {}

    def add(self, event: str, files: list[Path]) -> str:
        """Event `<NS>:<event>` over `files` (copied to sounds/<event>/<i>.ogg); same event again => no-op."""
        if event not in self.events:
            names = []
            for i, f in enumerate(files):
                rel = f'{event}/{i}'
                convert(f, self.out / 'assets' / NS / 'sounds' / f'{rel}.ogg')
                names.append(f'{NS}:{rel}')
            self.events[event] = names
        return f'{NS}:{event}'

    def add_pieces(self, event: str, pieces: list[tuple[Path, float, float]]) -> str:
        """Event `<NS>:<event>` over (clip, start, end) cuts, one variant each."""
        if event not in self.events:
            names = []
            for i, (f, a, b) in enumerate(pieces):
                rel = f'{event}/{i}'
                cut(f, self.out / 'assets' / NS / 'sounds' / f'{rel}.ogg', a, b)
                names.append(f'{NS}:{rel}')
            self.events[event] = names
        return f'{NS}:{event}'

    def sounds_json(self) -> dict:
        return {e: {'sounds': [{'name': n} for n in names]} for e, names in sorted(self.events.items())}


def numbered(files: list[Path], pattern: str) -> list[Path]:
    return sorted(f for f in files if re.fullmatch(pattern, f.stem))


def family(src: Path, fam: str) -> dict[str, list[Path]]:
    d = src / '_gunfire' / 'mono' / fam
    files = sorted(d.glob('*.ogg'))
    close = numbered(files, r'close_\d')
    if close:
        near = [d / 'close_distance.ogg'] if (d / 'close_distance.ogg').exists() else close
        far = [d / n for n in ('medium_distance.ogg', 'far_distance.ogg') if (d / n).exists()][:1]
        return {'fire': close, 'fire3p': near, 'fireDistant': far}
    cls = numbered(files, r'cls_\d') or numbered(files, r'med_\d')
    return {'fire': cls, 'fire3p': numbered(files, r'med_\d') or cls, 'fireDistant': numbered(files, r'far_\d')}


def bank(src: Path, name: str) -> dict[str, list[Path]]:
    d = src / '_sd' / 'mono' / name
    files = sorted(d.glob('*.ogg'))
    close = numbered(files, r'sd_close_\d')
    near = [d / 'sd_close_distance.ogg'] if (d / 'sd_close_distance.ogg').exists() else close
    return {'fireSuppressed': close, 'fireSuppressed3p': near}


def handling(src: Path, folder: str) -> dict[str, list[Path]]:
    root = src / folder
    files = [f for f in root.rglob('*.ogg') if 'stereo' not in f.relative_to(root).parts]
    found: dict[str, list[Path]] = {}
    for kind, (want, veto) in KINDS.items():
        cands = [f for f in files if re.search(want, f.stem.lower()) and not (veto and re.search(veto, f.stem.lower()))]
        if not cands:
            continue
        own = [f for f in cands if f.stem.lower().startswith(folder.lower()) or '_' not in f.stem]
        cands = own or cands
        groups: dict[str, list[Path]] = {}
        for f in cands:
            groups.setdefault(re.sub(r'\d+$', '', f.stem), []).append(f)
        best = min(groups, key=lambda g: (len(g), g))
        found[kind] = sorted(groups[best])
    return found


def spec_of(old: dict | None, key: str, event: str, default_range: float) -> dict:
    return {'event': event, **{k: v for k, v in (old or {'range': default_range}).items() if k != 'event'}}


def role_of(event: str) -> str | None:
    if event.startswith(NS + ':'):
        return event.rsplit('/', 1)[1]
    name = event.rsplit(':', 1)[-1].lower()
    return next((r for r, pat in ROLES if re.search(pat, name)), None)


def handling_pieces(h: dict[str, list[Path]]) -> dict[str, dict[str, list[tuple[Path, float, float]]]]:
    """clip kind -> role -> per-variant cuts, for the reload clips that split into their roles."""
    out: dict[str, dict[str, list[tuple[Path, float, float]]]] = {}
    for kind, roles in PHASES.items():
        for f in h.get(kind, []):
            cuts = phases(f, len(roles))
            for role, (a, b) in zip(roles, cuts or []):
                out.setdefault(kind, {}).setdefault(role, []).append((f, a, b))
    return out


def reload_roles(sounds: dict, builder: Builder, pieces: dict, folder: str) -> None:
    """Per reload action: the first key of each role the clip has a piece for takes that piece; other keys of an
    unnamed role or a replaced one are cut. Kept: `drop`, roles without a piece (AK chamber when the clip has no
    charge). An action with no role key, or no piece for any of its roles, keeps its keys."""
    for action, kind in RELOAD_CLIP.items():
        keys = [k for k in sounds if re.fullmatch(re.escape(action) + r'(\.\d+)?', k)]
        roles = {k: role_of(sounds[k]['event']) for k in keys}
        have = pieces.get(kind, {})
        taken: dict[str, str] = {}
        for k in keys:
            r = roles[k]
            if r in have and r not in taken.values():
                taken[k] = r
        if not taken:
            continue
        for k in keys:
            if k in taken:
                r = taken[k]
                sounds[k] = {**sounds[k], 'event': builder.add_pieces(f'h/{folder.lower()}/{kind}/{r}', have[r])}
            elif roles[k] != 'drop' and (roles[k] is None or roles[k] in have):
                del sounds[k]


def rewrite(gun: dict, builder: Builder, entry: dict, src: Path) -> dict:
    sounds: dict = dict(gun.get('sounds', {}))
    new: dict[str, str] = {}
    fam = family(src, entry['fire'])
    for key, files in fam.items():
        if files:
            new[key] = builder.add(f'{EVENT_DIR[key]}/{entry["fire"].lower()}', files)
    if entry['sd']:
        for key, files in bank(src, entry['sd']).items():
            if files:
                new[key] = builder.add(f'{EVENT_DIR[key]}/{entry["sd"]}', files)
    drop: list[str] = []
    if entry['handling']:
        h = handling(src, entry['handling'])
        ev = {k: builder.add(f'h/{entry["handling"].lower()}/{k}', v) for k, v in h.items()
              if k not in PHASES and k != 'dry'}
        if 'dry' in h:
            ev['dry'] = builder.add_pieces(f'h/{entry["handling"].lower()}/dry', [(f, *first_island(f)) for f in h['dry']])
        if 'magazine' in gun.get('feed', {}):
            reload_roles(sounds, builder, handling_pieces(h), entry['handling'])
        if 'draw' in ev:
            new['draw'] = new['drawEmpty'] = ev['draw']
            drop.append(OWNED_DRAW)
        if 'holster' in ev:
            new['holster'] = ev['holster']
        if 'dry' in ev:
            new['dryFire'] = ev['dry']
    if entry.get('dry'):
        new['dryFire'] = entry['dry']
    for pattern in drop:
        for k in [k for k in sounds if re.fullmatch(pattern, k)]:
            del sounds[k]
    new.update(entry.get('sounds', {}))
    for key, event in new.items():
        sounds[key] = spec_of(sounds.get(key), key, event, RANGE.get(key, HANDLING_RANGE))
    return sounds


def whine(builder: Builder, src: Path) -> list[str]:
    """Round `whine` key = `<src>/../whine` clips, on every default round that has a `crack` except `NO_WHINE` (buckshot)."""
    event = builder.add('whine', sorted((src.parent / 'whine').glob('*.ogg')))
    report = []
    for path in sorted(glob.glob(str(ROOT / 'content/packs/*/mineassault/*/rounds/*.json'))):
        rnd = json.loads(Path(path).read_text())
        if Path(path).stem in NO_WHINE or 'crack' not in rnd.get('sounds', {}):
            continue
        rnd['sounds']['whine'] = {'event': event, 'range': WHINE_RANGE}
        Path(path).write_text(json.dumps(rnd, indent=2, ensure_ascii=False) + '\n')
        report.append(f'round {Path(path).stem}: whine')
    return report


ATTACHMENTS = ROOT / 'content/packs/ma_attachments/mineassault/ma_attachments/attachments'
ATTACHMENT_SPEC = Path(__file__).parent / 'specs' / 'attachments.json'
LAUNCHERS = ('gp25', 'm203', 'm203_classic', 'm320')
# launcher -> {sound key (`a+b` = clip cut into two pieces): clip under src}
LAUNCHER_LOAD = {'gp25': {'loadStart': 'gp25/gp25_grenload_guns.ogg'}, 'm320': {'loadStart+loadEnd': 'm203/m203_reload.ogg'}}


def launchers(builder: Builder, src: Path) -> list[str]:
    """Grenade launcher attachments: fire = `<src>/../grenade_launch.ogg`, distant = m203 tail, dry = fn2000 click."""
    shared = {'fire': builder.add('launcher/fire', [src.parent / 'grenade_launch.ogg']),
              'fireDistant': builder.add('launcher/fire_distant', [src / 'm203' / 'm203_tail.ogg']),
              'dryFire': builder.add('launcher/dry', [src / 'fn2000' / 'fn2000_empty.ogg'])}
    spec = json.loads(ATTACHMENT_SPEC.read_text())
    report = []
    for l in LAUNCHERS:
        events = dict(shared)
        for key, clip in LAUNCHER_LOAD.get(l, {}).items():
            path = src / clip
            if '+' in key:
                for k, (a, b) in zip(key.split('+'), phases(path, 2)):
                    events[k] = builder.add_pieces(f'launcher/{l}/{k.lower()}', [(path, a, b)])
            else:
                events[key] = builder.add(f'launcher/{l}/{key.lower()}', [path])
        path = ATTACHMENTS / f'{l}.json'
        att = json.loads(path.read_text())
        for target in (att['weapon']['sounds'], spec['attachments'][l]['def']['weapon']['sounds']):
            for k, event in events.items():
                target[k] = spec_of(target.get(k), k, event, RANGE.get(k, HANDLING_RANGE))
        path.write_text(json.dumps(att, indent=2, ensure_ascii=False) + '\n')
        report.append(f'{l}: {sorted(events)}')
    ATTACHMENT_SPEC.write_text(json.dumps(spec, indent=1, ensure_ascii=False) + '\n')
    return report


def command(src: Path) -> list[str]:
    spec = json.loads(SPEC.read_text())
    out = ROOT / 'build' / 'gun_sounds_pack' / PACK_ID
    shutil.rmtree(out, ignore_errors=True)
    builder = Builder(src, out)
    paths = {Path(p).stem: Path(p) for p in glob.glob(str(ROOT / 'content/packs/*/mineassault/*/guns/*.json'))}
    touched_packs: set[Path] = set()
    report = []
    for gun_id, entry in sorted(spec.items()):
        path = paths[gun_id]
        gun = json.loads(path.read_text())
        gun['sounds'] = rewrite(gun, builder, entry, src)
        path.write_text(json.dumps(gun, indent=2, ensure_ascii=False) + '\n')
        touched_packs.add(path.parents[3])
        report.append(f'{gun_id}: {sorted(set(gun["sounds"]) & {"draw", "holster", "dryFire"})}')
    report += whine(builder, src)
    report += launchers(builder, src)
    sj = out / 'assets' / NS / 'sounds.json'
    sj.parent.mkdir(parents=True, exist_ok=True)
    sj.write_text(json.dumps(builder.sounds_json(), indent=1) + '\n')
    (out / 'pack.mcmeta').write_text(json.dumps({
        'pack': {'pack_format': 34, 'description': '[MA] STALKER GAMMA gun sounds'},
        'mineassault': {'id': PACK_ID}}, indent=2) + '\n')
    (out / 'CREDITS.md').write_text('Gun sounds from STALKER GAMMA weapon sound addons (`tools/ma.py gun-sounds`).\n')
    policy.register(out, 'T1', 'gun-sounds')
    for pack in sorted(touched_packs):
        meta = pack / 'pack.mcmeta'
        data = json.loads(meta.read_text())
        req = data['mineassault'].setdefault('requires', [])
        if PACK_ID not in req:
            req.append(PACK_ID)
            meta.write_text(json.dumps(data, indent=2) + '\n')
    return report
