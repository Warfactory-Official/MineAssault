"""Monolithic handling sounds of the motion family packs + `ma_sounds_stalker` -> atoms cut at dead silence; gun defs -> `<action>.<i>.<k>`
keys (atom k of segment i, delay from the segment start). In place, idempotent; rerun after `sketchfab-pack` /
`motion-extract` foley writes (they restore monoliths + whole-action keys).

Dead silence = 10 ms frames under FLOOR_DB for >= GAP s (TACZ foley: designer splices are digital zero; room tails sit
at -50..-65 dB and never split). Atoms shorter than MIN_ATOM (tail ticks) merge into the previous one. DIP events
(whole sequences, no silence): contiguous atoms cut at the trough before each onset (rise >= RISE dB within LOOK s, onset
> peak - HEAD, trough < peak - HEAD), atoms >= MIN_DIP s. Shot sounds
(SHOT) never split: one report + echo.
NOISE packs (STALKER takes: hiss bed, never digital zero; pieces carry splitter residue -> 1 s lead on ak47m magout):
floor = modal 1 dB bin of the quieter half of the frames; silence = frames <= floor + MARGIN for >= GAP; atoms padded
(PAD / TAIL, never into the next) + faded (hiss step clicks). Lead dropped: first atom at the key's time; single atom
cut too when its lead >= GAP. Gaps scaled to end by the action's next key / end (STALKER takes slower than the motions).
NOISE multi-variant event: each variant cut -> `<event>.t<j>.a<k>`, manifest `{takes: [spans]}`; gun key ->
`<action>.<i>.t<j>.<k>` (delay from segment i; engine plays one whole take). Pack `atoms.json` {event: [[start, end] s]} keeps the offsets once the monolith
is gone. Monolith ogg + event dropped when nothing under content/ or CombinedAssault references it.
"""
from __future__ import annotations

import json
import re
import subprocess
from pathlib import Path

import numpy as np

from malib.rig import ROOT

RATE = 22050
FRAME = 0.01
FLOOR_DB = -90.0
GAP = 0.05
MIN_ATOM = 0.08
MARGIN, PAD, TAIL, FADE_IN, FADE_OUT, SPACING = 6.0, 0.02, 0.12, 0.005, 0.03, 0.1
NOISE = {'ma_sounds_stalker'}
LOOK, RISE, HEAD, MIN_DIP = 0.15, 18.0, 30.0, 0.2
DIP = {'ma_motions_pan:dp28/dp28_reload_tactical', 'ma_motions_pan:dp28/dp28_reload_tactical.unload',
       'ma_motions_pan:dp28/dp28_reload_tactical.load_start', 'ma_motions_auto:aa12/aa12_reload_empty',
       'ma_motions_pistol:glock_17/glock17_reload_tactical', 'ma_motions_gl:db_short/db_short_reload_tactical'}
SHOT = re.compile(r'shoot|silence|fire|_3p|dry|distant')
ACTIONS = re.compile(r'^([a-z][A-Za-z]*)(?:\.(\d+))?$')
CA = ROOT.parent / 'CombinedAssault/src/main/resources'


def pcm(path: Path) -> np.ndarray:
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', str(path), '-ac', '1', '-ar', str(RATE), '-f', 'f32le', '-'],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.float32)


def levels(path: Path) -> tuple[np.ndarray, float]:
    """FRAME dB, length s."""
    x = pcm(path)
    n = int(RATE * FRAME)
    frames = len(x) // n
    return 10 * np.log10((x[:frames * n].reshape(frames, n).astype(np.float64) ** 2).mean(1) + 1e-30), len(x) / RATE


def dips(path: Path) -> list[list[float]]:
    db, length = levels(path)
    sounding = np.flatnonzero(db > FLOOR_DB)
    start, end = sounding[0] * FRAME, min((sounding[-1] + 1) * FRAME, length)
    w, floor = int(LOOK / FRAME), db.max() - HEAD
    cuts = []
    for i in range(w, len(db)):
        j = i - w + int(np.argmin(db[i - w:i]))
        if db[i] - db[j] < RISE or db[i] <= floor or db[j] >= floor or j * FRAME - start < MIN_DIP:
            continue
        if cuts and j * FRAME - cuts[-1][0] < MIN_DIP:
            if db[j] < cuts[-1][1]:
                cuts[-1] = (j * FRAME, db[j])
            continue
        cuts.append((j * FRAME, db[j]))
    edges = [start, *(t for t, _ in cuts if end - t >= MIN_DIP), end]
    return [[round(a, 3), round(b, 3)] for a, b in zip(edges, edges[1:])]


def noise_floor(db: np.ndarray) -> float:
    live = db[db > -85]
    low = live[live <= np.median(live)]
    hist, edges = np.histogram(low, bins=np.arange(-90.0, 1.0))
    return float(edges[np.argmax(np.convolve(hist, [1, 1, 1], 'same'))] + 0.5)


def atoms(path: Path, noise: bool = False) -> list[list[float]]:
    """[start, end] s of the sounding runs between silence gaps (dead silence, or `noise`: the take's hiss floor)."""
    db, length = levels(path)
    if not len(db):
        return []
    loud = np.flatnonzero(db > (noise_floor(db) + MARGIN if noise else FLOOR_DB))
    if not len(loud):
        return []
    runs = [[loud[0], loud[0]]]
    for i in loud[1:]:
        if (i - runs[-1][1] - 1) * FRAME >= GAP:
            runs.append([i, i])
        else:
            runs[-1][1] = i
    out = [[a * FRAME, min((b + 1) * FRAME, length)] for a, b in runs]
    merged = [out[0]]
    for a, b in out[1:]:
        if b - a < MIN_ATOM or merged[-1][1] - merged[-1][0] < MIN_ATOM:
            merged[-1][1] = b
        else:
            merged.append([a, b])
    if noise:
        edges = [max(a - PAD, 0.0) for a, _ in merged] + [length]
        merged = [[edges[k], min(b + TAIL, edges[k + 1])] for k, (_, b) in enumerate(merged)]
    return [[round(a, 3), round(b, 3)] for a, b in merged]


def cut(source: Path, spans: list[list[float]], fade: bool = False) -> None:
    """Sample-exact `<stem>.a<k>.ogg` (ffmpeg `-ss` on ogg lands 2-7 ms off => seams smear)."""
    probe = json.loads(subprocess.run(['ffprobe', '-v', 'error', '-select_streams', 'a:0', '-show_entries',
                                       'stream=sample_rate,channels', '-of', 'json', str(source)],
                                      capture_output=True, check=True).stdout)['streams'][0]
    rate, channels = int(probe['sample_rate']), int(probe['channels'])
    x = np.frombuffer(subprocess.run(['ffmpeg', '-v', 'error', '-i', str(source), '-f', 'f32le', '-'],
                                     capture_output=True, check=True).stdout, np.float32).reshape(-1, channels)
    for k, (a, b) in enumerate(spans):
        fades = ['-af', f'afade=t=in:d={FADE_IN},afade=t=out:st={max(b - a - FADE_OUT, 0):.4f}:d={FADE_OUT}'] if fade else []
        subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 'f32le', '-ar', str(rate), '-ac', str(channels), '-i', '-',
                        *fades, '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', '-c:a', 'libvorbis',
                        '-q:a', '6', str(source.with_name(f'{source.stem}.a{k}.ogg'))],
                       input=x[round(a * rate):round(b * rate)].tobytes(), check=True)


def used_events(roots: list[Path]) -> set[str]:
    out = subprocess.run(['rg', '-o', '--no-filename', '-g', '*.json', '-g', '!sounds.json', '-g', '!atoms.json',
                          '-g', '!**/incoming/**', r'"event": *"([^"]+)"', '-r', '$1', *map(str, roots)],
                         capture_output=True, text=True).stdout
    return set(out.split())


def rel_of(sound) -> str:
    return (sound['name'] if isinstance(sound, dict) else sound).split(':', 1)[1]


def atom_event(entry: dict, sound, name: str) -> dict:
    return {**{f: v for f, v in entry.items() if f != 'sounds'},
            'sounds': [{**({f: v for f, v in sound.items() if f != 'weight'} if isinstance(sound, dict) else {}),
                        'name': name}]}


def split_takes(pack: Path, ns: str, key: str, entry: dict, events: dict) -> dict | None:
    takes = [atoms(pack / 'assets' / ns / 'sounds' / f'{rel_of(v)}.ogg', True) for v in entry['sounds']]
    if not all(takes):
        return None
    for j, (sound, spans) in enumerate(zip(entry['sounds'], takes)):
        cut(pack / 'assets' / ns / 'sounds' / f'{rel_of(sound)}.ogg', spans, True)
        for k in range(len(spans)):
            events[f'{key}.t{j}.a{k}'] = atom_event(entry, sound, f'{ns}:{rel_of(sound)}.a{k}')
    return {'takes': takes}


def split_pack(pack: Path, used: set[str]) -> dict:
    """Pack sounds -> atom files + events (`used` only); -> pack atoms.json content (event RL -> spans | takes)."""
    ns = next((pack / 'assets').iterdir()).name
    sounds_path = pack / 'assets' / ns / 'sounds.json'
    if not sounds_path.exists():
        return {}
    events = json.loads(sounds_path.read_text())
    manifest_path = pack / 'atoms.json'
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}
    noise = pack.name in NOISE
    for key, entry in list(events.items()):
        if f'{ns}:{key}' in manifest or f'{ns}:{key}' not in used or SHOT.search(key) or re.search(r'\.a\d+$', key):
            continue
        if len(entry['sounds']) != 1:
            takes = split_takes(pack, ns, key, entry, events) if noise else None
            if takes:
                manifest[f'{ns}:{key}'] = takes
            continue
        sound = entry['sounds'][0]
        rel = rel_of(sound)
        source = pack / 'assets' / ns / 'sounds' / f'{rel}.ogg'
        spans = dips(source) if f'{ns}:{key}' in DIP else atoms(source, noise)
        if not spans or len(spans) < 2 and not (noise and spans[0][0] >= GAP):
            continue
        cut(source, spans, noise)
        for k in range(len(spans)):
            events[f'{key}.a{k}'] = atom_event(entry, sound, f'{ns}:{rel}.a{k}')
        manifest[f'{ns}:{key}'] = spans
    sounds_path.write_text(json.dumps(events, indent=1) + '\n')
    if manifest:
        manifest_path.write_text(json.dumps(manifest, indent=1, sort_keys=True) + '\n')
    return manifest


def motion_defs() -> dict[tuple[str, str], dict]:
    out = {}
    for path in (ROOT / 'content').glob('*/*/mineassault/*/motions/*/*.json'):
        d = json.loads(path.read_text())
        out[(d['family'], d['action'])] = d
    return out


def segment_starts(gun: dict, action: str, motions: dict) -> tuple[list[float], float] | None:
    """Action-time starts of its segments + action length: gun `animations` first, else the family motion; reversed /
    none => None."""
    own = (gun.get('animations') or {}).get(action)
    if own is not None:
        segs = own if isinstance(own, list) else [own]
        starts, t = [], 0.0
        for s in segs:
            starts.append(t)
            t += (abs(s['end'] - s['start']) or 1.0) / s.get('speed', 1.0)
        return starts, t
    motion = motions.get((gun.get('animationFamily'), action))
    if motion is None or motion.get('reverse'):
        return None
    speed = motion.get('speed', 1.0)
    return ([0.0] + [(c - motion['start']) / speed for c in motion.get('cuts', [])],
            (motion['end'] - motion['start']) / speed)


def offsets(spans: list[list[float]], base: float, window: float, anchored: bool) -> list[float]:
    """Atom delays from the key's time. Anchored: lead dropped, onsets scaled so the last atom ends by `window` (donor
    take slower than the motion); onsets >= SPACING apart (transients never stack; tails may overlap). Gap-only
    scaling REJECTED: atoms alone outlast the motion => 131 overruns past action end vs 12."""
    if not anchored:
        return [a for a, _ in spans]
    off = [a - spans[0][0] for a, _ in spans]
    f = max(min((window - base - (spans[-1][1] - spans[-1][0])) / off[-1], 1.0), 0.0) if off[-1] > 0 else 1.0
    out = [0.0]
    for k in range(1, len(off)):
        out.append(max(off[k] * f, out[-1] + min(off[k] - off[k - 1], SPACING)))
    return out


def rewrite_gun(gun: dict, spans: dict, motions: dict, anchored: set[str]) -> bool:
    sounds = gun.get('sounds') or {}
    keyed = []
    for key, sound in sounds.items():
        m = ACTIONS.match(key)
        timeline = m and segment_starts(gun, m.group(1), motions)
        if not timeline or m.group(2) and int(m.group(2)) >= len(timeline[0]):
            continue
        keyed.append((key, m.group(1), (timeline[0][int(m.group(2))] if m.group(2) else 0.0) + sound.get('delay', 0.0),
                      *timeline))
    changed = False
    for key, action, base, starts, length in keyed:
        sound = sounds[key]
        if sound['event'] not in spans:
            continue
        window = min((t for _, a, t, *_ in keyed if a == action and t > base + 1e-6), default=length)
        if isinstance(spans[sound['event']], dict):
            seg = int(ACTIONS.match(key).group(2) or 0)
            for j, take in enumerate(spans[sound['event']]['takes']):
                for k, o in enumerate(offsets(take, base, window, True)):
                    sounds[f'{action}.{seg}.t{j}.{k}'] = {**sound, 'event': f"{sound['event']}.t{j}.a{k}",
                                                          'delay': round(base + o - starts[seg], 4) + 0.0}
            del sounds[key]
            changed = True
            continue
        for k, o in enumerate(offsets(spans[sound['event']], base, window, sound['event'].split(':', 1)[0] in anchored)):
            t = base + o
            i = max(j for j, s in enumerate(starts) if s <= t + 1e-6)
            n = 0
            while f'{action}.{i}.{n}' in sounds:
                n += 1
            sounds[f'{action}.{i}.{n}'] = {**sound, 'event': f"{sound['event']}.a{k}", 'delay': round(t - starts[i], 4) + 0.0}
        del sounds[key]
        changed = True
    return changed


def referenced(event: str, roots: list[Path]) -> bool:
    return subprocess.run(['rg', '-q', '--fixed-strings', f'"{event}"', *map(str, roots), '-g', '*.json',
                           '-g', '!sounds.json', '-g', '!atoms.json', '-g', '!**/incoming/**'], capture_output=True).returncode == 0


def run() -> list[str]:
    spans = {}
    roots = [ROOT / 'content', CA]  # specs: regen output is re-atomized from atoms.json
    used = used_events(roots)
    packs = sorted((ROOT / 'content/packs').glob('ma_motions_*')) + [ROOT / 'content/packs' / p for p in sorted(NOISE)]
    anchored = {next((ROOT / 'content/packs' / p / 'assets').iterdir()).name for p in NOISE}
    for pack in packs:
        spans.update(split_pack(pack, used))
    motions = motion_defs()
    report = []
    for kind in ('guns', 'attachments'):  # attachment `weapon` = underbarrel gun
        for path in sorted((ROOT / 'content').glob(f'*/*/mineassault/*/{kind}/*.json')):
            d = json.loads(path.read_text())
            gun = d.get('weapon') if kind == 'attachments' else d
            if gun and rewrite_gun(gun, spans, motions, anchored):
                path.write_text(json.dumps(d, indent=2) + '\n')
                report.append(f'{kind} {path.relative_to(ROOT)}')
    for pack in packs:
        if not (pack / 'assets' / next((pack / 'assets').iterdir()).name / 'sounds.json').exists():
            continue
        ns = next((pack / 'assets').iterdir()).name
        sounds_path = pack / 'assets' / ns / 'sounds.json'
        events = json.loads(sounds_path.read_text())
        for event in [e for e in spans if e.startswith(f'{ns}:') and e.split(':', 1)[1] in events]:
            if referenced(event, roots):
                report.append(f'kept {event}: still referenced')
                continue
            entry = events.pop(event.split(':', 1)[1])
            for sound in entry['sounds']:
                (pack / 'assets' / ns / 'sounds' / f'{rel_of(sound)}.ogg').unlink(missing_ok=True)
            n = spans[event]
            report.append(f"atomized {event} -> {[len(t) for t in n['takes']] if isinstance(n, dict) else len(n)}")
        sounds_path.write_text(json.dumps(events, indent=1) + '\n')
    return report
