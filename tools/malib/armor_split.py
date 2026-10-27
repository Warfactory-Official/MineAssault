"""Converted MW suits -> separate wearable pieces; exoskeletons -> wearable over other armour.

MW conversion sets armour `occupies` from the model's parts (head node => head, body/arms => chest, legs => legs), so
a full-body suit locks every slot it draws on and a boots-slot exoskeleton frame locks chest + legs.
- chest piece occupying head / legs: one piece per occupied slot (`<id>_head`, `<id>_legs`, model = that slot's
  nodes only, protection copied: WFLib armour is per region, a head hit only meets the head piece, so the full set
  protects exactly as the suit did); the chest piece keeps its id (worn stacks survive), body + arm nodes.
  Durability is shared by body coverage instead (a set lasts as long as the suit did, not 3x).
- feet piece occupying only chest / legs (exoskeleton frame): `occupies` dropped, model kept whole.
Other `occupies` (vests / trousers in the legs slot, face pieces in feet) are reported, not changed.
Default is a dry-run report; `--apply` writes. Changed defs / lang files -> `content/client/.mineassault_backups`.
"""
from __future__ import annotations

import json
from pathlib import Path
import shutil
import time

from glb_format import read_doc, replace_doc

BACKUPS = Path(__file__).resolve().parents[2] / 'content' / 'client' / '.mineassault_backups'
NODES = {'head': {'head'}, 'chest': {'body', 'left_arm', 'right_arm'}, 'legs': {'left_leg', 'right_leg'}}
SUFFIX = {'head': 'Head', 'legs': 'Legs'}
# WFLib ArmorSystem.COVERAGE: how much of a body each slot is in front of.
COVERAGE = {'head': 0.15, 'chest': 0.40, 'legs': 0.30}


def durabilities(total: int, slots) -> dict[str, int]:
    """`total` shared over `slots` by coverage (each at least 1)."""
    covered = sum(COVERAGE[s] for s in slots)
    return {s: max(1, round(total * COVERAGE[s] / covered)) for s in slots}


def model_path(pack: Path, ref: str) -> Path:
    ns, rel = ref.split(':', 1)
    return pack / 'assets' / ns / rel


def subset(doc: dict, keep: set[str]) -> dict:
    """`doc` with only the mesh nodes named in `keep` (plus their ancestors); unused meshes dropped."""
    if doc.get('skins') or doc.get('animations'):
        raise ValueError('skinned / animated armour model')
    nodes = doc['nodes']
    parent = {c: i for i, n in enumerate(nodes) for c in n.get('children', ())}
    kept = set()
    for i, n in enumerate(nodes):
        if n.get('name') in keep:
            while i is not None and i not in kept:
                kept.add(i)
                i = parent.get(i)
    order = sorted(kept)
    index = {old: new for new, old in enumerate(order)}
    meshes = sorted({nodes[i]['mesh'] for i in order if 'mesh' in nodes[i]})
    mesh_index = {old: new for new, old in enumerate(meshes)}
    out = dict(doc)
    out['nodes'] = []
    for i in order:
        n = dict(nodes[i])
        if 'children' in n:
            n['children'] = [index[c] for c in n['children'] if c in index]
            if not n['children']:
                del n['children']
        if 'mesh' in n:
            n['mesh'] = mesh_index[n['mesh']]
        out['nodes'].append(n)
    out['meshes'] = [doc['meshes'][m] for m in meshes]
    out['scenes'] = [dict(s, nodes=[index[r] for r in s.get('nodes', ()) if r in index]) for s in doc['scenes']]
    return out


def write_model(src: Path, dst: Path, doc: dict):
    """Same buffers / images as `src` (a .gltf's external files are shared, a .glb's BIN chunk copied)."""
    if src.suffix == '.glb':
        dst.write_bytes(replace_doc(src, doc))
    else:
        dst.write_text(json.dumps(doc, indent=1))


def plan(pack: Path):
    """(actions, skipped): action = (def path, def json, kind, {slot: node names})."""
    actions, skipped = [], []
    for path in sorted((pack / 'mineassault').glob('*/armor/**/*.json')):
        d = json.loads(path.read_text())
        occupies = set(d.get('occupies') or ())
        if not occupies:
            continue
        slot = d.get('slot')
        if slot == 'feet' and occupies <= {'chest', 'legs'}:
            actions.append((path, d, 'exoskeleton', {}))
        elif slot == 'chest':
            names = {n.get('name') for n in read_doc(model_path(pack, d['model']))['nodes'] if 'mesh' in n}
            parts = {s: NODES[s] & names for s in ('chest', *sorted(occupies)) if NODES[s] & names}
            actions.append((path, d, 'suit', parts))
        else:
            skipped.append((path, d))
    return actions, skipped


def backup(pack: Path, path: Path, stamp: str):
    dst = BACKUPS / pack.name / path.relative_to(pack).with_name(f'{path.name}.{stamp}')
    dst.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(path, dst)


def apply(pack: Path, actions):
    stamp = time.strftime('%Y%m%d-%H%M%S')
    names = {}  # lang file -> {key: name}
    for path, d, kind, parts in actions:
        backup(pack, path, stamp)
        d = dict(d)
        del d['occupies']
        if kind == 'suit':
            src = model_path(pack, d['model'])
            doc = read_doc(src)
            # mineassault/<ns>/armor/<path>.json => item <ns>:<path> => lang item.<ns>.<path with / as .>
            ns, _, *rest = path.relative_to(pack / 'mineassault').with_suffix('').parts
            base_key = '.'.join(['item', ns, *rest])
            durability = durabilities(d['durability'], parts) if 'durability' in d else {}
            for slot, keep in parts.items():
                model = src.with_name(f'{src.stem}_{slot}{src.suffix}')
                write_model(src, model, subset(doc, keep))
                ref = d['model'].rsplit('/', 1)[0] + '/' + model.name
                share = {'durability': durability[slot]} if durability else {}
                if slot == 'chest':
                    d.update(share, model=ref)
                    continue
                piece = dict(d, slot=slot, model=ref, **share)
                piece_path = path.with_name(f'{path.stem}_{slot}.json')
                piece_path.write_text(json.dumps(piece, indent=1) + '\n')
                names[f'{base_key}_{slot}'] = (base_key, SUFFIX[slot])
        path.write_text(json.dumps(d, indent=1) + '\n')
    for lang in sorted((pack / 'assets').glob('*/lang/*.json')) if names else ():
        entries = json.loads(lang.read_text())
        added = {k: f'{entries[base]} ({suffix})' for k, (base, suffix) in names.items() if base in entries}
        if added:
            backup(pack, lang, stamp)
            lang.write_text(json.dumps(entries | added, indent=1, ensure_ascii=False) + '\n')


def command(paths: list[Path], write: bool):
    report = {}
    for pack in paths:
        actions, skipped = plan(pack)
        if not actions and not skipped:
            continue
        if write:
            apply(pack, actions)
        report[pack.name] = {
            'exoskeletons': [p.stem for p, _, k, _ in actions if k == 'exoskeleton'],
            'suits': {p.stem: sorted(parts) for p, _, k, parts in actions if k == 'suit'},
            'skipped': {p.stem: f"{d.get('slot')} +{sorted(d['occupies'])}" for p, d in skipped},
        }
    return report
