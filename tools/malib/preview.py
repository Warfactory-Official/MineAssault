"""Motion preview: a family motion bound onto a pack gun by the game's own code (MotionTraceTest `view`) -> per frame
gun node globals (model units), model -> view matrix, player arm joint globals (view space, m)."""
from __future__ import annotations

import json
import os
from pathlib import Path
import subprocess

import numpy as np

from malib import assetcheck, reference
from malib.gltf import Gltf

ARMS = 'WF-Ballistics/src/main/resources/assets/wflib/models/arms/player_arms.glb'
# WeaponPose.STOCKED_M
STOCKED_M = 0.4


def gun_def(model, stamp=None) -> tuple[str, dict]:
    """(id, definition) of the gun using {@code model}; `stamp`: `assetcheck.users`."""
    found = [(ident, data) for kind, ident, _, data, field in assetcheck.users(model, stamp) if kind == 'guns'
             and field == 'model']
    if not found:
        raise ValueError(f'no gun definition uses {model}')
    return found[0]


def motions(model, definition: dict) -> dict:
    """action -> (motion pack, def file, def) of the gun's `animationFamily`: requires closure, then siblings."""
    pack, _ = assetcheck.pack_of(model)
    ns, family = definition['animationFamily'].split(':')
    out = {}
    for candidate in assetcheck.closure(pack) + assetcheck.sibling_packs(pack):
        for f in sorted((Path(candidate) / 'mineassault' / ns / 'motions' / family).glob('*.json')):
            d = json.loads(f.read_text())
            out.setdefault(d['action'], (Path(candidate), f, d))
    return out


def roles(gltf: dict) -> set:
    return {(n.get('extras') or {}).get(assetcheck.ROLE) for n in gltf.get('nodes', [])}


def model_length(model, mpu: float) -> float:
    """Body length along z, m (mesh bounds corners through rest globals; WeaponPose.pistol input)."""
    gltf = Gltf(model)
    world = gltf.world()
    z = [(world[slot] @ np.r_[x, y, w, 1])[2] for slot, node in enumerate(gltf.nodes) if 'mesh' in node
         for lo, hi in [gltf.mesh_bounds(node['mesh'])] for x in (lo[0], hi[0]) for y in (lo[1], hi[1])
         for w in (lo[2], hi[2])]
    return (max(z) - min(z)) * mpu


def pistol_hold(model, definition: dict) -> bool:
    """WeaponPose.pistol: `pose.hold`, else body under STOCKED_M without a butt."""
    hold = (definition.get('pose') or {}).get('hold')
    if hold:
        return hold == 'pistol'
    gltf, _ = assetcheck.load(model)
    return bool(model_length(model, reference.metres_per_unit(definition)) < STOCKED_M) and 'butt' not in roles(gltf)


def request(repo: Path, model, action: str, ads: float, fps: float, out: Path, stamp=None) -> Path:
    """MotionTraceTest request for {@code action} of the gun using {@code model}; reversed defs sampled backward."""
    _, definition = gun_def(model, stamp)
    pack, file, motion = motions(model, definition)[action]
    glb = assetcheck.resolve(pack, motion['model'])
    mpu = reference.metres_per_unit(definition)
    pose = definition.get('pose') or {}
    pistol = pistol_hold(model, definition)
    end = motion['end']
    times = [float(t) for t in np.arange(motion['start'], end + 1e-6, motion.get('speed', 1.0) / fps)]
    if times[-1] < end - 1e-6:
        times.append(float(end))
    if motion.get('reverse'):
        times.reverse()
    out.parent.mkdir(parents=True, exist_ok=True)
    path = out.with_suffix('.request.json')
    path.write_text(json.dumps({
        'motion': {'glb': str(glb), 'id': f"{motion['family']}/{file.stem}", 'family': motion['family'],
                   'action': motion['action'],
                   'model': motion['model'], 'clip': motion['clip'], 'start': motion['start'], 'end': end,
                   'speed': motion.get('speed', 1.0), **({'belt': motion['belt']} if 'belt' in motion else {})},
        'target': {'glb': str(Path(os.path.abspath(model))), 'metresPerUnit': mpu, 'idleClip': '', 'idleTime': 0},
        'view': {'ads': ads, 'pistol': pistol, 'hipOffset': (pose.get('hip') or {}).get('offset', [0, 0, 0]),
                 'armsGlb': str(repo.parent / ARMS)},
        'clipTimes': times, 'out': str(out)}))
    return path


def run(repo: Path, model, action: str, ads: float, fps: float, out: Path) -> Path:
    """Gradle MotionTraceTest (`assetcheck.java_env`: Flatpak Blender reaches the host JDK)."""
    subprocess.run([str(repo / 'gradlew'), 'test', '--tests', '*MotionTraceTest', '--offline', '-q',
                    f'-PmotionTrace={request(repo, model, action, ads, fps, out)}'], cwd=repo, check=True,
                   env=assetcheck.java_env())
    return out
