#!/usr/bin/env python3
"""Audit model-space sight-anchor candidates against a rendered ADS capture.

The capture is the JSONL made by mc-harness/scenarios/ma_sights.mjs. This tool deliberately
refuses an uncertain feature: the converter must not replace a missing sight with a guessed
pack offset. The audit is read-only and records the geometry evidence for every iron view.

usage: anchor_audit.py <converted-packs> <dump.jsonl> --converter <modular-archive-gltf> --out <report.json>
"""
import argparse
import collections
import hashlib
import json
import pathlib
import sys

import numpy as np


def tooling(root):
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / 'tools'))
    import sight_check as check  # noqa: PLC0415
    import sight_geo as geo  # noqa: PLC0415
    import gun_fx as fx  # noqa: PLC0415
    return check, geo, fx


def pixel_surface(fr, ids, xy, ss, gun_only=True):
    """Nearest drawn triangle to a feature pixel; its depth gives a point on the feature ray."""
    cx, cy = xy
    h, w = ids.shape
    choices = []
    for radius in range(4):
        for y in range(max(0, int(cy) - radius), min(h, int(cy) + radius + 2)):
            for x in range(max(0, int(cx) - radius), min(w, int(cx) + radius + 2)):
                t = int(ids[y, x])
                if t >= 0 and (not gun_only or fr.part[t] < 0):
                    choices.append(((x - cx) ** 2 + (y - cy) ** 2, x, y, t))
        if choices:
            return min(choices)
    return None


def feature_point(fr, geo, ids, xy, f, win, ss):
    hit = pixel_surface(fr, ids, xy, ss)
    if hit is None:
        return None
    _, x, y, t = hit
    sample = np.array([(x + 0.5) / ss - win, (y + 0.5) / ss - win])
    z = -geo.ray_hit(fr.tv[t], sample, f)[2]
    target = np.array([(xy[0] / ss - win) / f * z, -(xy[1] / ss - win) / f * z, -z, 1.0])
    point = (np.linalg.inv(fr.m) @ target)[:3]
    node = int(fr.node[t])
    local = (np.linalg.inv(fr.pal[node]) @ np.r_[point, 1.0])[:3]
    return {'point': point.round(6).tolist(), 'owner': fr.gun.names[int(fr.node[t])],
            'node': node, 'local': local.round(6).tolist(),
            'parentPose': fr.pal[node].round(8).tolist(), 'triangle': int(t),
            'pixelDistance': round(float(hit[0] ** 0.5) / ss, 3)}


def rear_point(fr, geo, ids, feat, f, win, ss):
    at = feat.get('rearAt')
    if not at:
        return None
    surfaces = [pixel_surface(fr, ids, xy, ss) for xy in at]
    surfaces = [s for s in surfaces if s is not None]
    if not surfaces:
        return None
    depths = []
    owners = collections.Counter()
    for _, x, y, t in surfaces:
        sample = np.array([(x + 0.5) / ss - win, (y + 0.5) / ss - win])
        depths.append(-geo.ray_hit(fr.tv[t], sample, f)[2])
        owners[int(fr.node[t])] += 1
    z = float(np.median(depths))
    xy = feat['rear']
    view = np.array([(xy[0] / ss - win) / f * z, -(xy[1] / ss - win) / f * z, -z, 1.0])
    point = (np.linalg.inv(fr.m) @ view)[:3]
    node = owners.most_common(1)[0][0]
    local = (np.linalg.inv(fr.pal[node]) @ np.r_[point, 1.0])[:3]
    return {'point': point.round(6).tolist(), 'owner': fr.gun.names[node],
            'node': node, 'local': local.round(6).tolist(),
            'parentPose': fr.pal[node].round(8).tolist(),
            'samples': len(depths), 'depthSpread': round(float(np.ptp(depths)), 5)}


def audit_irons(packs_root, dump, converter_root):
    check, geo, fx = tooling(converter_root)
    packs = check.Packs(packs_root)
    rows = []
    seen = set()
    for line in dump.open():
        rec = json.loads(line)
        if rec['cfg'] != 'iron' or rec['gun'] in seen:
            continue
        seen.add(rec['gun'])
        try:
            fr = check.Frame(rec, packs)
            win, ss = check.IRON_WIN, check.IRON_SS
            f = geo.focal(check.GATE_FOV, (rec.get('screen') or (1920, 1080))[1])
            d, ids = geo.raster(fr.tv, f, win, ss, check.near(rec))
            feat = geo.iron(d, ss)
            front = feature_point(fr, geo, ids, feat['front'], f, win, ss) if 'front' in feat else None
            rear = rear_point(fr, geo, ids, feat, f, win, ss)
            gun = packs.json('guns', rec['gun'])
            drawn = fx.posed(fr.gun, fr.pal, fx.drawn_fn(fr.gun, set(gun.get('hide', [])),
                                                        fx.flash_nodes(fr.gun.g, ())))
            body = fx.drawn_body(drawn, fr.gun.names)
            points = np.concatenate([v[0] for v in body.values()])
            # The capture can predate a converter-appended sight_aim node. Use the
            # source model's bore convention, independent of legacy ADS offsets.
            forward = np.array(fx.FWD_TACZ if rec['src'] == 'tacz' else fx.FWD_MW, dtype=float)
            forward /= np.linalg.norm(forward)
            length = float(np.ptp(points @ forward))
            reasons = []
            if front is None:
                reasons.append('no front feature')
            if rear is None:
                reasons.append('no rear feature')
            if front is not None and rear is not None:
                direction = np.array(front['point']) - np.array(rear['point'])
                along = float(direction @ forward)
                if along < 0.05 * length:
                    reasons.append('front/rear separation below 5% of body length')
                if along > 1.2 * length:
                    reasons.append('front/rear separation beyond body length')
                if np.linalg.norm(direction) > 1e-8:
                    angle = float(np.degrees(np.arccos(np.clip(along / np.linalg.norm(direction), -1, 1))))
                    if angle > 5:
                        reasons.append('sight line more than 5 degrees off bore')
                else:
                    angle = None
                if rear['depthSpread'] > 0.05 * length:
                    reasons.append('rear rim spans multiple depths')
            rows.append({'gun': rec['gun'], 'key': rec['key'], 'kind': feat['kind'],
                         'modelSha256': hashlib.sha256(fr.gun.path.read_bytes()).hexdigest(),
                         'front': front, 'rear': rear, 'bodyLength': round(length, 5),
                         'angle': round(angle, 3) if front and rear and angle is not None else None,
                         'reasons': reasons, 'shot': rec.get('shot')})
        except Exception as exc:  # per-model report; nothing silently substituted
            rows.append({'gun': rec['gun'], 'key': rec['key'], 'error': repr(exc)})
    return rows


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('packs', type=pathlib.Path)
    ap.add_argument('capture', type=pathlib.Path)
    ap.add_argument('--converter', required=True, type=pathlib.Path)
    ap.add_argument('--out', required=True, type=pathlib.Path)
    ap.add_argument('--gate', action='store_true', help='exit nonzero if any model lacks verified front/rear anchors')
    args = ap.parse_args()
    rows = audit_irons(args.packs, args.capture, args.converter)
    summary = collections.Counter((r.get('kind', 'error'), not r.get('reasons') and 'error' not in r)
                                  for r in rows)
    args.out.write_text(json.dumps({'summary': {str(k): n for k, n in summary.items()}, 'guns': rows}, indent=2))
    print(len(rows), 'iron gun views:', dict(summary))
    if args.gate and any(r.get('reasons') or 'error' in r for r in rows):
        raise SystemExit(1)


if __name__ == '__main__':
    main()
