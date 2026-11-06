#!/usr/bin/env python3
"""Frame a Flashback shot with a 50-degree, diagonal, downward-facing camera.

  warforge_camera.py --target 0 82 0 --start 3 --end 87 --port 25583

Target is a world-space point at the cast's center. Distance is in blocks from
that point. Yaw/pitch use Minecraft's convention; -45/35 gives a three-quarter view.
The existing CAMERA and FOV tracks are replaced, using native editor undo history.
"""
import argparse
import json
import math
import sys

from ma_mcp import status, tool


def camera(target, distance, yaw, pitch):
    if not all(math.isfinite(n) for n in (*target, distance, yaw, pitch)) or distance <= 0 or not 0 < pitch < 90:
        raise ValueError("camera needs finite coordinates, a positive distance and pitch between 0 and 90")
    yr, pr = math.radians(yaw), math.radians(pitch)
    horizontal = distance * math.cos(pr)
    x, y, z = target
    # Flashback camera keyframes store feet position; the camera eye is 1.62 blocks higher.
    return {"type": "camera", "position": [x + horizontal * math.sin(yr),
            y + distance * math.sin(pr) - 1.62, z - horizontal * math.cos(yr)],
            "yaw": yaw, "pitch": pitch, "roll": 0, "interpolation_type": "SMOOTH"}


def frame(port, target, distance, yaw, pitch, start, end, to=None):
    """Fixed shot over start..end, or a move to {@code to} = (target, distance, yaw, pitch) at end (SMOOTH)."""
    pose = camera(target, distance, yaw, pitch)
    end_pose = camera(*to) if to else pose
    replay = status(port)["flashback"]
    if not replay.get("inReplay") or not 0 <= start < end <= replay.get("totalTicks", 0):
        raise ValueError("open a replay and choose 0 <= start < end <= totalTicks")
    if replay.get("exporting"):
        raise RuntimeError("wait for the current export before changing the camera")
    # Clear old positions: an intermediate keyframe would otherwise move the fixed camera.
    state = json.loads(tool(port, "get_editor_state")["content"][0]["text"])
    scene = state["scenes"][state["sceneIndex"]]
    for kind in ("CAMERA", "FOV"):
        first = next((t for t in scene["keyframeTracks"] if t["keyframeType"] == kind), None)
        if first and not first["enabled"]:
            raise RuntimeError(f"enable the first {kind} track in Flashback before framing")
    if any(t["enabled"] and t["keyframesByTick"] and t["keyframeType"] in
           ("CAMERA_ORBIT", "CAMERA_ROLL", "CAMERA_SHAKE", "TRACK_ENTITY") for t in scene["keyframeTracks"]):
        raise RuntimeError("disable other camera effect/orbit/entity tracks in Flashback before framing")
    for index, track in enumerate(scene["keyframeTracks"]):
        if track["keyframeType"] in ("CAMERA", "FOV"):
            tool(port, "remove_keyframes", {"track": index, "ticks": [int(t) for t in track["keyframesByTick"]]})
    tool(port, "set_keyframes", {"type": "CAMERA", "keyframes": {str(start): pose, str(end): end_pose}})
    fov = {"type": "fov", "fov": 50, "interpolation_type": "SMOOTH"}
    tool(port, "set_keyframes", {"type": "FOV", "keyframes": {str(start): fov, str(end): fov}})
    tool(port, "playback", {"tick": start, "paused": True})
    return pose


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--target", type=float, nargs=3, required=True, metavar=("X", "Y", "Z"))
    ap.add_argument("--distance", type=float, default=20)
    ap.add_argument("--yaw", type=float, default=-45)
    ap.add_argument("--pitch", type=float, default=35)
    ap.add_argument("--start", type=int, required=True)
    ap.add_argument("--end", type=int, required=True)
    ap.add_argument("--port", type=int, default=25581)
    args = ap.parse_args()
    pose = frame(args.port, args.target, args.distance, args.yaw, args.pitch, args.start, args.end)
    print(f"Framed ticks {args.start}..{args.end}: FOV 50, yaw {args.yaw}, pitch {args.pitch}, position {pose['position']}")


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError) as error:
        sys.exit(str(error))
