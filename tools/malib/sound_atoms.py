"""Monolithic handling sounds of the motion family packs -> atoms cut at dead silence; gun defs -> `<action>.<i>.<k>`
keys (atom k of segment i, delay from the segment start). In place, idempotent; rerun after `sketchfab-pack` /
`motion-extract` foley writes (they restore monoliths + whole-action keys).

Dead silence = 10 ms frames under FLOOR_DB for >= GAP s (TACZ foley: designer splices are digital zero; room tails sit
at -50..-65 dB and never split). Atoms shorter than MIN_ATOM (tail ticks) merge into the previous one. DIP events
(whole sequences, no silence): contiguous atoms cut at the trough before each onset (rise >= RISE dB within LOOK s, onset
> peak - HEAD, trough < peak - HEAD), atoms >= MIN_DIP s. Shot sounds
(SHOT) never split: one report + echo. Pack `atoms.json` {event: [[start, end] s]} keeps the offsets once the monolith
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


def atoms(path: Path) -> list[list[float]]:
    """[start, end] s of the sounding runs between dead-silence gaps."""
    db, length = levels(path)
    if not len(db):
        return []
    loud = np.flatnonzero(db > FLOOR_DB)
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
    return [[round(a, 3), round(b, 3)] for a, b in merged]


def cut(source: Path, spans: list[list[float]]) -> None:
    """Sample-exact `<stem>.a<k>.ogg` (ffmpeg `-ss` on ogg lands 2-7 ms off => seams smear)."""
    probe = json.loads(subprocess.run(['ffprobe', '-v', 'error', '-select_streams', 'a:0', '-show_entries',
                                       'stream=sample_rate,channels', '-of', 'json', str(source)],
                                      capture_output=True, check=True).stdout)['streams'][0]
    rate, channels = int(probe['sample_rate']), int(probe['channels'])
    x = np.frombuffer(subprocess.run(['ffmpeg', '-v', 'error', '-i', str(source), '-f', 'f32le', '-'],
                                     capture_output=True, check=True).stdout, np.float32).reshape(-1, channels)
    for k, (a, b) in enumerate(spans):
        subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 'f32le', '-ar', str(rate), '-ac', str(channels), '-i', '-',
                        '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', '-c:a', 'libvorbis',
                        '-q:a', '6', str(source.with_name(f'{source.stem}.a{k}.ogg'))],
                       input=x[round(a * rate):round(b * rate)].tobytes(), check=True)


def split_pack(pack: Path) -> dict[str, list[list[float]]]:
    """Pack sounds -> atom files + events; -> pack atoms.json content (event RL -> spans)."""
    ns = next((pack / 'assets').iterdir()).name
    sounds_path = pack / 'assets' / ns / 'sounds.json'
    events = json.loads(sounds_path.read_text())
    manifest_path = pack / 'atoms.json'
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}
    for key, entry in list(events.items()):
        if f'{ns}:{key}' in manifest or SHOT.search(key) or len(entry['sounds']) != 1 or re.search(r'\.a\d+$', key):
            continue
        sound = entry['sounds'][0]
        rel = (sound['name'] if isinstance(sound, dict) else sound).split(':', 1)[1]
        source = pack / 'assets' / ns / 'sounds' / f'{rel}.ogg'
        spans = dips(source) if f'{ns}:{key}' in DIP else atoms(source)
        if len(spans) < 2:
            continue
        cut(source, spans)
        for k in range(len(spans)):
            events[f'{key}.a{k}'] = {**{f: v for f, v in entry.items() if f != 'sounds'},
                                     'sounds': [{**(sound if isinstance(sound, dict) else {}),
                                                 'name': f'{ns}:{rel}.a{k}'}]}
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


def segment_starts(gun: dict, action: str, motions: dict) -> list[float] | None:
    """Action-time starts of its segments: gun `animations` first, else the family motion; reversed / none => None."""
    own = (gun.get('animations') or {}).get(action)
    if own is not None:
        segs = own if isinstance(own, list) else [own]
        starts, t = [], 0.0
        for s in segs:
            starts.append(t)
            t += (abs(s['end'] - s['start']) or 1.0) / s.get('speed', 1.0)
        return starts
    motion = motions.get((gun.get('animationFamily'), action))
    if motion is None or motion.get('reverse'):
        return None
    return [0.0] + [(c - motion['start']) / motion.get('speed', 1.0) for c in motion.get('cuts', [])]


def rewrite_gun(gun: dict, spans: dict, motions: dict) -> bool:
    sounds = gun.get('sounds') or {}
    changed = False
    for key, sound in list(sounds.items()):
        m = ACTIONS.match(key)
        if not m or sound['event'] not in spans:
            continue
        starts = segment_starts(gun, m.group(1), motions)
        if starts is None or m.group(2) and int(m.group(2)) >= len(starts):
            continue
        base = (starts[int(m.group(2))] if m.group(2) else 0.0) + sound.get('delay', 0.0)
        for k, (a, _) in enumerate(spans[sound['event']]):
            t = base + a
            i = max(j for j, s in enumerate(starts) if s <= t + 1e-6)
            n = 0
            while f'{m.group(1)}.{i}.{n}' in sounds:
                n += 1
            sounds[f'{m.group(1)}.{i}.{n}'] = {**sound, 'event': f"{sound['event']}.a{k}", 'delay': round(t - starts[i], 4)}
        del sounds[key]
        changed = True
    return changed


def referenced(event: str, roots: list[Path]) -> bool:
    return subprocess.run(['rg', '-q', '--fixed-strings', f'"{event}"', *map(str, roots), '-g', '*.json',
                           '-g', '!sounds.json', '-g', '!atoms.json', '-g', '!**/incoming/**'], capture_output=True).returncode == 0


def run() -> list[str]:
    spans = {}
    packs = sorted((ROOT / 'content/packs').glob('ma_motions_*'))
    for pack in packs:
        spans.update(split_pack(pack))
    motions = motion_defs()
    report = []
    for kind in ('guns', 'attachments'):  # attachment `weapon` = underbarrel gun
        for path in sorted((ROOT / 'content').glob(f'*/*/mineassault/*/{kind}/*.json')):
            d = json.loads(path.read_text())
            gun = d.get('weapon') if kind == 'attachments' else d
            if gun and rewrite_gun(gun, spans, motions):
                path.write_text(json.dumps(d, indent=2) + '\n')
                report.append(f'{kind} {path.relative_to(ROOT)}')
    roots = [ROOT / 'content', CA]  # specs: regen output is re-atomized from atoms.json
    for pack in packs:
        ns = next((pack / 'assets').iterdir()).name
        sounds_path = pack / 'assets' / ns / 'sounds.json'
        events = json.loads(sounds_path.read_text())
        for event in [e for e in spans if e.startswith(f'{ns}:') and e.split(':', 1)[1] in events]:
            if referenced(event, roots):
                report.append(f'kept {event}: still referenced')
                continue
            entry = events.pop(event.split(':', 1)[1])
            sound = entry['sounds'][0]
            rel = (sound['name'] if isinstance(sound, dict) else sound).split(':', 1)[1]
            (pack / 'assets' / ns / 'sounds' / f'{rel}.ogg').unlink(missing_ok=True)
            report.append(f'atomized {event} -> {len(spans[event])}')
        sounds_path.write_text(json.dumps(events, indent=1) + '\n')
    return report
