#!/usr/bin/env python3
"""Make the gun pose sets' crouched low-ready idle (`crouch_upper`) an idle.

The TACZ-derived `crouch_upper` clip of rifle_default / pistol_default / rpg sweeps the torso through 50-160 degrees over its
1.85 s loop (a kneeling soldier at low ready turned its upper body back and forth, found by tools/anim_suite). Its calmest
moment is the same torso orientation as `crouch_aim_upper`, so: keep that moment's pose for every bone, and put back the
breathing of the same set's standing `hold_upper` (its deviation from its own mean, resampled to this loop).

  steady_crouch_idle.py [--check]      rewrite tools/malib/specs/player_animator/*.json + bake GLBs (--check: report only)
"""
import argparse
import json
import math
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from malib import pose_core as sp  # noqa: E402

DIR = sp.OUT
SETS = ("rifle_default", "pistol_default", "rpg")
STEADY_DEG = 6.0          # a loop whose biggest rotation swing is under this is already an idle


def keys(track):
    return sorted((k for k in track if k not in ("vector", "easing")), key=float)


def vec(key):
    if isinstance(key, dict):
        return key["vector"] if "vector" in key else key.get("post", key.get("pre"))
    return key


def series(track):
    ks = keys(track)
    return np.array([float(k) for k in ks]), np.array([vec(track[k]) for k in ks], float), ks


def rotmat(euler_deg):
    x, y, z = np.radians(euler_deg)
    rx = np.array([[1, 0, 0], [0, math.cos(x), -math.sin(x)], [0, math.sin(x), math.cos(x)]])
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rz = np.array([[math.cos(z), -math.sin(z), 0], [math.sin(z), math.cos(z), 0], [0, 0, 1]])
    return rz @ ry @ rx


def swing(anim):
    worst = 0.0
    for chs in anim["bones"].values():
        tr = chs.get("rotation")
        if isinstance(tr, dict) and len(keys(tr)) > 1:
            worst = max(worst, float(np.ptp(series(tr)[1], axis=0).max()))
    return worst


def steady(anims):
    cu, ca, hu = anims["crouch_upper"], anims["crouch_aim_upper"], anims["hold_upper"]
    t, rot, _ = series(cu["bones"]["torso"]["rotation"])
    ref = rotmat(np.median(series(ca["bones"]["torso"]["rotation"])[1], axis=0))
    calm = int(np.argmin([np.linalg.norm(rotmat(r) - ref) for r in rot]))
    length, hold_length = cu["animation_length"], hu["animation_length"]
    for bone, chs in cu["bones"].items():
        for channel, track in chs.items():
            ts, vs, ks = series(track)
            held = vs[int(np.argmin(abs(ts - t[calm])))]
            breath = np.zeros_like(vs)
            h = hu["bones"].get(bone, {}).get(channel)
            if isinstance(h, dict) and len(keys(h)) > 1:
                hts, hvs, _ = series(h)
                for axis in range(3):
                    sample = np.interp(ts / length * hold_length, hts, hvs[:, axis])
                    breath[:, axis] = sample - hvs[:, axis].mean()
            for i, k in enumerate(ks):
                new = [round(float(v), 4) for v in held + breath[i]]
                if isinstance(track[k], dict):
                    track[k]["vector"] = new
                else:
                    track[k] = new
    return float(t[calm])


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()
    for name in SETS:
        path = DIR / f"{name}.json"
        doc = json.loads(path.read_text())
        anims = doc["animations"]
        before = swing(anims["crouch_upper"])
        if before < STEADY_DEG:
            print(f"{name}: crouch_upper already steady ({before:.1f} deg)")
            continue
        if a.check:
            print(f"{name}: crouch_upper swings {before:.1f} deg")
            continue
        at = steady(anims)
        path.write_text(json.dumps(doc, indent=1) + "\n")
        sp.bake(path, sp.GLB_OUT / f"{name}.glb")
        print(f"{name}: crouch_upper {before:.1f} -> {swing(anims['crouch_upper']):.1f} deg (held the pose at {at:.2f} s)")


if __name__ == "__main__":
    main()
