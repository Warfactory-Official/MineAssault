"""`ma.py grip-roll`: pack guns' grip_right / grip_left frames onto the grip standard in place (`rig.standard_grip`
of their `animationFamily` contacts; +Y and origin kept). Previous file -> `content/client/.mineassault_backups`."""
from __future__ import annotations

from datetime import datetime, timezone
import os
from pathlib import Path
import shutil

import numpy as np

from glb_format import read_doc, replace_doc
from malib import assetcheck, preview, rig
from malib.gltf import Gltf, quaternion_from_rotation

BACKUPS = Path(__file__).resolve().parents[2] / 'content' / 'client' / '.mineassault_backups'


def contacts(model: Path, definition: dict) -> dict:
    """Family contact rotations; actions disagreeing => ValueError (no single standard)."""
    found = None
    for action, (pack, _, motion) in sorted(preview.motions(model, definition).items()):
        frames = rig.grip_frames(Gltf(assetcheck.resolve(pack, motion['model'])), 'mineassaultMotionContact')
        if found is None:
            found = frames
        elif any(not np.allclose(found[r], frames[r], atol=1e-4) for r in found.keys() & frames.keys()):
            raise ValueError(f'{model}: {action} motion contacts differ from the family\'s')
    return found or {}


def apply(model: Path, stamp: str, scan) -> dict:
    """role -> roll removed, deg; file rewritten only when one is past `assetcheck.GRIP_ROLL`. `scan`:
    `assetcheck.users` stamp."""
    _, definition = preview.gun_def(model, scan)
    if 'animationFamily' not in definition:
        return {}
    source = contacts(model, definition)
    gltf = Gltf(model)
    world = gltf.world()
    parents = {child: slot for slot, node in enumerate(gltf.nodes) for child in node.get('children', [])}
    doc = read_doc(model)
    done = {}
    for slot, node in enumerate(doc['nodes']):
        role = (node.get('extras') or {}).get(assetcheck.ROLE)
        if role not in source:
            continue
        current = world[slot][:3, :3] / np.linalg.norm(world[slot][:3, :3], axis=0)
        roll = rig.grip_roll(source[role], current)
        if abs(roll) <= assetcheck.GRIP_ROLL:
            continue
        if 'matrix' in node:
            raise ValueError(f'{model}: {role} matrix node (TRS expected)')
        parent = world[parents[slot]][:3, :3] if slot in parents else np.eye(3)
        local = (parent / np.linalg.norm(parent, axis=0)).T @ rig.standard_grip(source[role], current)
        node['rotation'] = [float(v) for v in quaternion_from_rotation(local)]
        done[role] = roll
    if done:
        pack, _ = assetcheck.pack_of(model)
        backup = BACKUPS / pack.name / model.relative_to(pack).with_name(f'{model.name}.{stamp}')
        backup.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(model, backup)
        part = model.with_name(model.name + '.part')
        part.write_bytes(replace_doc(model, doc))
        os.replace(part, model)
    return done


def command(paths: list[Path]) -> dict:
    """{model: {role: roll removed}} over model files / pack folders (every model a gun definition names)."""
    stamp, scan = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'), object()
    models = sorted({m for p in paths for m in (assetcheck.pack_models(p.resolve()) if p.is_dir() else [p.resolve()])
                     if any(kind == 'guns' and field == 'model' for kind, _, _, _, field in assetcheck.users(m, scan))})
    return {str(m): r for m in models if (r := apply(m, stamp, scan))}
