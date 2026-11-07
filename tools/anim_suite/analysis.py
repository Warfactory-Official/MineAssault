"""Pose-trace analysis for the animation suite: pure numpy, no game types.

A trace (PoseTrace's pose-*.jsonl) holds, per drawn frame and per player, ten joint frames of the jointed body (the +y
and +z axes of each, entity-local). Absolute axes are awkward to judge (a flexed knee turns its own z axis backwards, the
renderer's handedness flips), so everything here is measured at the joints: the rotation of a child frame in its
parent's frame, split into a swing (flexion about the parent's x, abduction about its z) and a twist about the
child's own long axis. Those angles are what a body can or cannot do, whatever way the entity faces.

  wobble     how much a joint angle moves while the pose should be still (or jitters, residual to a smoothed track)
  contortion a joint angle beyond what a body does (hyper-extended knee/elbow, a twisted shin, a head on backwards)
"""
from __future__ import annotations

import json
import math
from dataclasses import dataclass, field

import numpy as np

# name: (parent, child) in the trace's joint names
JOINTS = {
    "hip_l": ("torso", "leftLeg"), "hip_r": ("torso", "rightLeg"),
    "knee_l": ("leftLeg", "leftShin"), "knee_r": ("rightLeg", "rightShin"),
    "shoulder_l": ("torso", "leftArm"), "shoulder_r": ("torso", "rightArm"),
    "elbow_l": ("leftArm", "leftForearm"), "elbow_r": ("rightArm", "rightForearm"),
    "neck": ("torso", "head"),
}
AXES = ("flex", "abduct", "twist")

# Anatomical limits per joint and axis: (low, high) degrees. A joint outside them for a moment is a contortion.
# flex: + is the natural direction (knee bends back, elbow bends forward, hip and shoulder swing forward).
# Calibrated on the first baseline: hip abduction/twist (low stand's wide stance, the rifle stance's turned legs) and the
# rifle hold's flared elbow are designed poses that look right on screen, so they sit inside the limits.
LIMITS = {
    "hip": {"flex": (-45, 130), "abduct": (-55, 55), "twist": (-65, 65)},
    "knee": {"flex": (-8, 160), "abduct": (-12, 12), "twist": (-25, 25)},
    "shoulder": {"flex": (-80, 190), "abduct": (-30, 170), "twist": (-90, 90)},
    "elbow": {"flex": (-8, 160), "abduct": (-40, 40), "twist": (-60, 60)},
    "neck": {"flex": (-60, 60), "abduct": (-35, 35), "twist": (-85, 85)},
}
# Sign of "natural" flexion per joint (knee flexes opposite to the elbow in the model's z); filled by calibration.
NATURAL_SIGN = {"knee_l": 1, "knee_r": 1, "elbow_l": -1, "elbow_r": -1,
                "hip_l": -1, "hip_r": -1, "shoulder_l": -1, "shoulder_r": -1}   # raw: a thigh/arm raised forward reads negative


@dataclass
class Trace:
    joints: list[str]
    per_joint: int
    marks: list[dict] = field(default_factory=list)
    players: dict[str, dict] = field(default_factory=dict)  # name -> {t, posture, flags, axes[n,J,6], state[n,19]}


def load(path) -> Trace:
    meta = None
    marks = []
    rows: dict[str, list] = {}
    for line in open(path, encoding="utf-8"):
        r = json.loads(line)
        if r.get("event") == "meta":
            meta = r
        elif r.get("event") == "mark":
            marks.append(r)
        elif "p" in r:
            rows.setdefault(r["p"], []).append(r)
    if meta is None:
        raise ValueError("trace has no meta line: it predates the animation suite's PoseTrace")
    t = Trace(meta["joints"], meta["perJoint"], marks)
    for name, rs in rows.items():
        rs.sort(key=lambda r: r["t"])
        t.players[name] = {
            "t": np.array([r["t"] for r in rs]),
            "posture": [r["st"] for r in rs],
            "flags": np.array([r["f"] for r in rs]),
            "axes": np.array([r["ax"] for r in rs], dtype=float).reshape(len(rs), len(meta["joints"]), meta["perJoint"]),
            "state": np.array([r["x"] for r in rs], dtype=float),
        }
    return t


def frames(axes: np.ndarray) -> np.ndarray:
    """[n,J,6] (+y, +z per joint) -> [n,J,3,3] right-handed frames, columns x y z."""
    y = axes[..., 0:3]
    z = axes[..., 3:6]
    y = y / np.maximum(np.linalg.norm(y, axis=-1, keepdims=True), 1e-9)
    z = z - (z * y).sum(-1, keepdims=True) * y
    z = z / np.maximum(np.linalg.norm(z, axis=-1, keepdims=True), 1e-9)
    x = np.cross(y, z)
    return np.stack([x, y, z], axis=-1)


def joint_angles(axes: np.ndarray, joints: list[str]) -> dict[str, np.ndarray]:
    """Per joint of {@link JOINTS}: [n,3] flex, abduct, twist in degrees."""
    fr = frames(axes)
    idx = {n: i for i, n in enumerate(joints)}
    out = {}
    for name, (parent, child) in JOINTS.items():
        rel = np.einsum("nji,njk->nik", fr[:, idx[parent]], fr[:, idx[child]])  # Rp^T Rc
        v = rel[:, :, 1]
        flex = np.degrees(np.arctan2(v[:, 2], v[:, 1]))
        abduct = np.degrees(np.arcsin(np.clip(v[:, 0], -1, 1)))
        # twist about the child's long axis: remove the swing that carries +y onto v
        swing = _arc(np.array([0.0, 1.0, 0.0]), v)
        rest = np.einsum("nji,njk->nik", swing, rel)  # swing^T rel = rotation about +y
        twist = np.degrees(np.arctan2(rest[:, 0, 2], rest[:, 0, 0]))
        out[name] = np.stack([NATURAL_SIGN.get(name, 1) * flex, abduct, twist], axis=1)
    return out


def _arc(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Shortest-arc rotation matrices [n,3,3] taking unit a onto each unit b[n]."""
    n = len(b)
    v = np.cross(np.broadcast_to(a, b.shape), b)
    c = b @ a
    s2 = (v * v).sum(-1)
    k = np.zeros((n, 3, 3))
    k[:, 0, 1], k[:, 0, 2] = -v[:, 2], v[:, 1]
    k[:, 1, 0], k[:, 1, 2] = v[:, 2], -v[:, 0]
    k[:, 2, 0], k[:, 2, 1] = -v[:, 1], v[:, 0]
    f = np.where(s2 > 1e-12, (1 - c) / np.maximum(s2, 1e-12), 0.5)
    return np.eye(3) + k + np.einsum("n,nij->nij", f, k @ k)


def limit_for(joint: str) -> dict:
    return LIMITS[joint.split("_")[0]]


def smooth(series: np.ndarray, t: np.ndarray, window: float) -> np.ndarray:
    """Centred moving mean over +-window ticks, series [n] or [n,k]."""
    out = np.empty_like(series, dtype=float)
    lo = np.searchsorted(t, t - window, "left")
    hi = np.searchsorted(t, t + window, "right")
    csum = np.concatenate([np.zeros((1,) + series.shape[1:]), np.cumsum(series, axis=0)])
    for i in range(len(t)):
        out[i] = (csum[hi[i]] - csum[lo[i]]) / max(hi[i] - lo[i], 1)
    return out


def metrics(trace: Trace, player: str, t0: float | None = None, t1: float | None = None, static: bool = True) -> dict:
    """Wobble and contortion of one player over [t0, t1] game ticks (default: all).

    static: the pose should hold still, so any movement of a joint angle is wobble (sway_*); for moving cases the
    wobble is the residual against a 0.1 s smoothed track instead (jitter_*): a stride is slow, noise is not.
    """
    p = trace.players.get(player)
    if p is None:
        raise KeyError(f"{player} not in trace (has {sorted(trace.players)})")
    sel = np.ones(len(p["t"]), bool)
    models = 1
    if p["state"].shape[1] > 19:   # a second model drawn for the same player (two draws per frame) is not the body on screen
        ids, counts = np.unique(p["state"][:, 19], return_counts=True)
        models = len(ids)
        sel &= p["state"][:, 19] == ids[counts.argmax()]
    if t0 is not None:
        sel &= p["t"] >= t0
    if t1 is not None:
        sel &= p["t"] <= t1
    if sel.sum() < 4:
        raise ValueError(f"{player}: only {int(sel.sum())} frames in the window")
    t = p["t"][sel]
    angles = joint_angles(p["axes"][sel], trace.joints)
    out = {"frames": int(sel.sum()), "ticks": float(t[-1] - t[0]), "models": models, "joints": {}}
    for name, a in angles.items():
        lim = limit_for(name)
        entry = {}
        for k, axis in enumerate(AXES):
            s = a[:, k]
            if static:
                dev = s - np.median(s)
                wob = float(np.sqrt(np.mean(dev ** 2)))
            else:
                dev = s - smooth(s, t, 1.0)
                wob = float(np.sqrt(np.mean(dev ** 2)))
            dt = np.maximum(np.diff(t), 1e-3)
            rate = np.abs(np.diff(s)) / dt  # deg per tick
            lo, hi = lim[axis]
            over = np.maximum(lo - s, 0) + np.maximum(s - hi, 0)
            entry[axis] = {
                "median": float(np.median(s)), "min": float(s.min()), "max": float(s.max()),
                ("sway" if static else "jitter"): wob,
                "max_rate": float(rate.max()) if len(rate) else 0.0,
                "over_frac": float((over > 0).mean()), "over_worst": float(over.max()),
            }
        out["joints"][name] = entry
    st = p["state"][sel]
    # stance state the animation reads (AHF): height and lean should be steady when held
    for key, col in (("lean", 3), ("height", 4), ("side", 5), ("body_yaw", 2)):
        c = st[:, col]
        out.setdefault("stance", {})[key] = {"median": float(np.median(c)), "sway": float(np.std(c)),
                                              "range": float(c.max() - c.min())}
    out["speed_bt"] = float(np.median(st[:, 13]))
    out["posture"] = max(set(p["posture"]), key=p["posture"].count)
    return out


def score(m: dict) -> dict:
    """Case-level numbers to rank by: worst wobble (deg), worst limit overshoot (deg) and the worst joint of each."""
    wob = ("", "", 0.0)
    con = ("", "", 0.0)
    for name, axes in m["joints"].items():
        for axis, e in axes.items():
            w = e.get("sway", e.get("jitter", 0.0))
            if w > wob[2]:
                wob = (name, axis, w)
            if e["over_worst"] > con[2]:
                con = (name, axis, e["over_worst"])
    return {"wobble": {"joint": wob[0], "axis": wob[1], "deg": round(wob[2], 2)},
            "contortion": {"joint": con[0], "axis": con[1], "deg": round(con[2], 1)}}
