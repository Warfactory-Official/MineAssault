#!/usr/bin/env python3
"""Cut a recorded city-siege take into a sequence of moving shots and export it through Flashback.

  warforge_shots.py --replay 2026-11-05T20_46_10.zip --out "~/Downloads/Warforge Showcase - city siege cut.mp4"
  warforge_shots.py --replay ... --out ... --clean            same cut without the HUD

Shots are timed from the take's beat log (<replay>.take.json, written by warforge_battle.py) and framed with the
showcase lens (FOV 50). "Action" shots centre on where the cast actually is at that moment in the replay (players
tool), so the soldiers fill the frame. Each shot is a SMOOTH camera move exported on its own; ffmpeg joins them
without re-encoding. Needs the replay open-able by the dev client (start it with ma_mcp.py start --filming).
"""
import argparse
import json
import math
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import warforge_camera
from ma_mcp import tool, status

GAME = Path.home() / ".local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft"
TPS = 20

# name, from (beat, seconds), to (beat, seconds), framing at the start -> at the end:
#   (target or "action:<x>,<z>" (cast centroid near that point), distance, yaw, pitch)
SHOTS = [
    ("establish", ("S62/start", 0.5), ("siege/start", 2.0),
     ((28, -58, 9), 58, -40, 38), ((28, -58, 9), 46, -48, 34)),
    ("camp", ("siege/start", 2.0), ("A/smoke-avenue", 1.0),
     ("action:21,11", 15, -75, 28), ("action:21,11", 12, -60, 24)),
    ("windows", ("A/smoke-avenue", 1.0), ("A/flank+D/fall-back", 0.0),
     ((38, -55, 9), 22, -100, 18), ((38, -55, 9), 19, -85, 16)),
    ("avenue", ("A/flank+D/fall-back", 0.0), ("A/frag-courtyard", 0.0),
     ("action:24,0", 24, -25, 32), ("action:28,2", 20, -35, 30)),
    ("breach", ("A/frag-courtyard", 0.0), ("A/clear-upstairs", 2.0),
     ((42, -58, 14), 22, -60, 42), ((42, -58, 14), 18, -70, 38)),
    ("resolution", ("A/clear-upstairs", 2.0), ("S62/end", 0.0),
     ((32, -58, 10), 40, -50, 36), ((32, -58, 10), 50, -42, 38)),
]


def ticks_for(log, beat, seconds, total):
    if beat not in log:
        raise KeyError(f"beat {beat} not in the take log")
    return max(0, min(total, int(log[beat] + seconds * TPS)))


def shot_ticks(log, first, last, total):
    if first[0] not in log:
        return None
    start = ticks_for(log, *first, total)
    end = ticks_for(log, *last, total) if last[0] in log else ticks_for(log, "S62/end", 0, total)
    return (start, end) if end - start >= TPS else None


def action_centre(port, tick, near, radius=26):
    """Centroid of the cast within {@code radius} of {@code near} at {@code tick} (falls back to {@code near})."""
    seek(port, tick)
    players = json.loads(tool(port, "players")["content"][0]["text"])
    pts = [(q["x"], q["y"], q["z"]) for q in players if q["name"].lower().startswith("wf_")
           and math.hypot(q["x"] - near[0], q["z"] - near[1]) < radius]
    if not pts:
        return (near[0], -58.0, near[1])
    return tuple(sum(c) / len(pts) for c in zip(*pts))


def seek(port, tick):
    """Seek and land (Flashback restores its editor state for a moment after an export and can swallow a seek)."""
    for _ in range(4):
        tool(port, "playback", {"tick": tick, "paused": True})
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            fb = status(port)["flashback"]
            if fb.get("tick") == tick and not fb.get("fastForwarding"):
                time.sleep(1.0)
                return
            time.sleep(0.3)
    raise TimeoutError(f"could not seek to tick {tick}")


def export(port, part, start, end, clean):
    """Export and confirm by the file: the export blocks the render thread, so status only answers once it is over,
    and a job set while Flashback is still restoring the editor after the previous export is dropped silently."""
    for _ in range(3):
        tool(port, "export_video", {"file": str(part), "start_tick": start, "end_tick": end, "width": 1920,
                                    "height": 1080, "record_audio": True, "hide_gui": clean})
        wait_export(port)
        deadline = time.monotonic() + 15
        while not part.exists() and time.monotonic() < deadline:
            time.sleep(0.5)                 # the encoder moves its temp file into place
        if part.exists():
            return
        time.sleep(3)
    raise RuntimeError(f"Flashback never exported {part.name}")


def framing(port, spec, tick):
    target, distance, yaw, pitch = spec
    if isinstance(target, str):
        x, z = (float(v) for v in target.split(":")[1].split(","))
        cx, cy, cz = action_centre(port, tick, (x, z))
        target = (cx, cy + 1.0, cz)
    return tuple(target), distance, yaw, pitch


def wait_export(port, timeout=1800):
    end = time.monotonic() + timeout
    time.sleep(2)
    while time.monotonic() < end:
        try:
            if not status(port)["flashback"].get("exporting"):
                return
        except Exception:
            pass                      # the render thread is busy exporting
        time.sleep(3)
    raise TimeoutError("export did not finish")


def main():
    global GAME
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--replay", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--clean", action="store_true", help="hide the GUI (no Warforge HUD)")
    ap.add_argument("--reopen", action="store_true", help="open --replay even if a replay is already loaded "
                    "(by default a loaded replay is assumed to be it)")
    ap.add_argument("--port", type=int, default=25583)
    ap.add_argument("--instance", default="Warforge Harness Dev")
    a = ap.parse_args()
    GAME = Path.home() / ".local/share/PrismLauncher/instances" / a.instance / "minecraft"
    out = Path(a.out).expanduser()
    if out.exists():
        sys.exit(f"refusing to overwrite {out}")
    log = json.loads((GAME / "flashback/replays" / (Path(a.replay).stem + ".take.json")).read_text())
    if a.reopen or not status(a.port)["flashback"].get("inReplay"):
        tool(a.port, "open_replay", {"name": a.replay})
    deadline = time.monotonic() + 240
    while True:
        try:
            s = status(a.port)
        except Exception:                   # busy loading
            time.sleep(2)
            continue
        if s["flashback"].get("inReplay") and s["flashback"].get("totalTicks", 0) > 0 and s["screen"] == "none":
            break
        if time.monotonic() > deadline:
            raise TimeoutError("replay did not open")
        time.sleep(2)
    total = s["flashback"]["totalTicks"]
    work = Path(tempfile.mkdtemp(prefix="wf_shots_", dir=out.parent))
    parts = []
    for name, (b0, s0), (b1, s1), first, last in SHOTS:
        span = shot_ticks(log, (b0, s0), (b1, s1), total)
        if span is None:
            print(f"skip {name}: unavailable or shorter than one second", flush=True)
            continue
        start, end = span
        f0 = framing(a.port, first, (start + end) // 2)
        f1 = framing(a.port, last, (start + end) // 2)
        warforge_camera.frame(a.port, *f0, start, end, to=f1)
        part = work / f"{len(parts):02d}_{name}.mp4"
        export(a.port, part, start, end, a.clean)
        time.sleep(3)                       # let Flashback finish restoring the editor after the export
        if not part.exists():
            raise RuntimeError(f"export of {name} produced no file")
        print(f"{name}: ticks {start}..{end} -> {part.name}", flush=True)
        parts.append(part)
    if not parts:
        raise RuntimeError("no available shots in this take's beat log")
    listing = work / "parts.txt"
    listing.write_text("".join(f"file '{q}'\n" for q in parts))
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(listing),
                    "-c", "copy", str(out)], check=True)
    for q in parts:
        q.unlink()
    listing.unlink()
    work.rmdir()
    print(out)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError, KeyError, TimeoutError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
