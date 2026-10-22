"""Donor-rig elbow data -> a target glTF: injects {@code pole_*} direction nodes (motion.py `source.elbows`)
retargeted from a donor FPS rig's own IK pole targets, as new children of the target's hand-channel nodes.

Direction only (MotionBinding.PoleTrack): magnitude/donor unit scale irrelevant, no metres calibration needed.
`clips`: target clip -> donor clip; donor's own key times linearly retimed onto the target clip's duration.
Target clips absent from `clips` get the node's rest translation instead (donor `reference` pose), rigidly
following whatever the target hand-channel node does there.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np

from malib.gltf import Gltf, Writer
from malib.rig import ROOT, Pose


def canonical(forward: str, up: str) -> np.ndarray:
    from malib.axes import source_to_canonical_basis
    m = np.eye(4)
    m[:3, :3] = source_to_canonical_basis(forward, up)
    return m


def clip_duration(gltf: Gltf, clip) -> float:
    return float(gltf.key_times(clip, 0.0, 1e9)[-1])


def donor_direction(gltf: Gltf, basis: np.ndarray, clip, time: float, hand_node: str, pole_node: str) -> np.ndarray:
    pose = Pose(gltf, basis, clip, time)
    d = pose.point(pole_node) - pose.point(hand_node)
    return d / np.linalg.norm(d)


def local_offset(pose: Pose, parent_node: str, world_point: np.ndarray) -> np.ndarray:
    """Local translation under {@code parent_node} whose world point (same Pose) is {@code world_point}."""
    local = np.linalg.inv(pose.node(parent_node)) @ np.r_[world_point, 1.0]
    return local[:3]


def merge(config: dict) -> bytes:
    target, donor = config['target'], config['donor']
    tgt = Gltf(ROOT / target['model'])
    src = Gltf(ROOT / donor['model'])
    tgt_basis = canonical(target['forward'], target['up'])
    src_basis = canonical(donor['forward'], donor['up'])

    doc = tgt.doc
    writer = Writer(doc)
    writer.binary = bytearray(tgt.binary)

    channels = list(target['hands'])
    rest_pose = Pose(tgt, tgt_basis, None, 0.0)
    slots = {}
    for channel in channels:
        arm = target['hands'][channel]
        direction = donor_direction(src, src_basis, donor['reference']['clip'], donor['reference']['time'],
                                     donor['hands'][channel], donor['elbows'][channel])
        fist = rest_pose.hand(arm)[:3, 3]
        rest_local = local_offset(rest_pose, arm, fist + direction)
        parent_slot = tgt.slot(arm)
        slot = len(doc['nodes'])
        node = {'name': config['nodes'][channel], 'translation': [float(v) for v in rest_local]}
        doc['nodes'].append(node)
        doc['nodes'][parent_slot].setdefault('children', []).append(slot)
        tgt.parents.append(parent_slot)
        tgt.rest.append(tgt._rest_trs(node))
        tgt.by_name.setdefault(node['name'], []).append(slot)
        slots[channel] = slot

    for target_clip, donor_clip in config['clips'].items():
        anim = next(a for a in doc['animations'] if a['name'] == target_clip)
        target_duration = clip_duration(tgt, target_clip)
        donor_duration = clip_duration(src, donor_clip)
        donor_times = src.key_times(donor_clip, 0.0, donor_duration)
        times = donor_times / donor_duration * target_duration
        for channel in channels:
            arm = target['hands'][channel]
            values = []
            for t, dt in zip(times, donor_times):
                pose = Pose(tgt, tgt_basis, target_clip, float(t))
                direction = donor_direction(src, src_basis, donor_clip, float(dt),
                                             donor['hands'][channel], donor['elbows'][channel])
                fist = pose.hand(arm)[:3, 3]
                values.append(local_offset(pose, arm, fist + direction))
            time_acc = writer.accessor(times[:, None], 'SCALAR', [float(times[0])], [float(times[-1])])
            out_acc = writer.accessor(values, 'VEC3')
            sampler = len(anim['samplers'])
            anim['samplers'].append({'input': time_acc, 'output': out_acc, 'interpolation': 'LINEAR'})
            anim['channels'].append({'sampler': sampler, 'target': {'node': slots[channel], 'path': 'translation'}})

    return writer.encode()


def load(path) -> dict:
    return json.loads(Path(path).read_text())


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('config', type=Path)
    args = ap.parse_args()
    config = load(args.config)
    out = ROOT / config['out']
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(merge(config))
    print(f'wrote {out}')


if __name__ == '__main__':
    main()
