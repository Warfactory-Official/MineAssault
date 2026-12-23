"""Default-gun mount definitions (`specs/mounts.json`): rail frames + slots merged over the generated ones by
`sketchfab-pack` and applied in place by `sketchfab-mounts`."""
from __future__ import annotations

import json
from pathlib import Path
import re

SPEC = Path(__file__).resolve().parent / 'specs' / 'mounts.json'
RAIL_FRAME = re.compile(r'rail_(?:start|end):(\w+)')


def load(path: Path = SPEC) -> dict:
    return json.loads(path.read_text())


def entry(spec: dict, pack: str, gun: str) -> dict:
    return spec['guns'].get(pack, {}).get(gun, {})


def rails(frames: dict) -> dict:
    """Gun `rails` of the `rail_start:<name>` / `rail_end:<name>` frames."""
    return {name: {} for name in sorted({k.split(':')[1] for k in frames if RAIL_FRAME.fullmatch(k)})}


def slots(spec: dict, mount: dict, fitted: dict) -> dict:
    """slot -> {accepts, rail?, excludes?, default?} | None (drops the generated slot); `accepts` = class name, or list
    of class names / attachment ids (any kind); `default` = attachment id."""
    pool = {rl.split(':', 1)[1]: rl for kind in fitted.values() for rl, _ in kind}
    out = {}
    for slot, e in mount.get('slots', {}).items():
        if e is None:
            out[slot] = None
            continue
        names = [e['accepts']] if isinstance(e['accepts'], str) else e['accepts']
        ids = [i for n in names for i in spec['classes'].get(n, [n])]
        if set(ids) - set(pool):
            raise ValueError(f'slot {slot}: no attachment {sorted(set(ids) - set(pool))}')
        out[slot] = {'accepts': sorted({pool[i] for i in ids}), **{k: e[k] for k in ('rail', 'excludes') if k in e},
                     **({'default': pool[e['default']]} if 'default' in e else {})}
    return out


def merged(gun: dict, spec: dict, mount: dict, fitted: dict) -> dict:
    """Gun def with the mount's rails + slots over its own (gun placements of still-accepted ids + slot `hide` kept); `rails` /
    `slots` ahead of `barrel` (generator order). `railNodes` {rail: node}: node in gun `hide`, `show` while anything
    sits on a slot of that rail."""
    if not mount:
        return gun
    rest = {k: v for k, v in gun.items() if k not in ('rails', 'slots', 'barrel')}
    out = {**rest}
    own = gun.get('slots', {})
    mounted = {}
    for k, v in slots(spec, mount, fitted).items():
        placement = {rl: dict(p) for rl, p in ((own.get(k) or {}).get('placement') or {}).items()
                     if v and rl in v['accepts']}
        hide = (own.get(k) or {}).get('hide')
        mounted[k] = v and {**v, **({'placement': placement} if placement else {}), **({'hide': hide} if hide else {})}
    for rail, node in mount.get('railNodes', {}).items():
        out['hide'] = [*(n for n in out.get('hide') or [] if n != node), node]
        for k, v in mounted.items():
            if v and v.get('rail') == rail:
                placement = v.setdefault('placement', {})
                for rl in v['accepts']:
                    entry = placement.setdefault(rl, {})
                    entry['show'] = [*(n for n in entry.get('show', []) if n != node), node]
    for key, value in (('rails', {**gun.get('rails', {}), **rails(mount.get('frames', {}))}),
                       ('slots', {k: v for k, v in {**own, **mounted}.items() if v is not None})):
        if value:
            out[key] = value
    if 'barrel' in gun:
        out['barrel'] = gun['barrel']
    return out


def requires(spec: dict, entries: dict, fitted: dict) -> list[str]:
    """Attachment packs (RL namespaces) the entries' slots accept."""
    return sorted({rl.split(':', 1)[0] for mount in entries.values()
                   for slot in slots(spec, mount, fitted).values() if slot for rl in slot['accepts']})
