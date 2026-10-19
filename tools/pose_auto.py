#!/usr/bin/env python3
"""Unattended pose test: drops <game dir>/mineassault/pose_auto.json, launches the Prism instance, keeps every new
window on Hyprland workspace 15 (out of sight), and prints the POSE / POSE_AUTO log lines when the client quits.
PoseAutoRun (in the mod) opens the replay, samples the recorded player and exits. Usage:
  pose_auto.py <replay.zip | name in flashback/replays> [--from TICK] [--ticks N] [--timeout SECONDS]
  pose_auto.py --live KNEEL [--level N] [--walk] [--ticks N]   same sampling on the local player in a throwaway
                                                               flat world (saves/ma_pose_test, deleted afterwards)"""
import argparse, json, os, shutil, subprocess, sys, time
from pathlib import Path

INSTANCE = "wf2-internal-client-0.1.0-internal.20261017-2139"
GAME = Path.home() / ".local/share/PrismLauncher/instances" / INSTANCE / "minecraft"
WS = "15"

ap = argparse.ArgumentParser()
ap.add_argument("replay", nargs="?")
ap.add_argument("--live")
ap.add_argument("--level", type=int, default=0)
ap.add_argument("--walk", action="store_true")
ap.add_argument("--flash-probe", action="store_true")
ap.add_argument("--front", action="store_true")
ap.add_argument("--flare-off", action="store_true")
ap.add_argument("--sweep", help="comma list of flare brightness multipliers, one per screenshot")
ap.add_argument("--shots", type=int, default=0)
ap.add_argument("--shot-gap", type=int, default=40)
ap.add_argument("--from", dest="start", type=int, default=0)
ap.add_argument("--ticks", type=int, default=1200)
ap.add_argument("--timeout", type=int, default=900)
a = ap.parse_args()

if not a.replay and not a.live:
    sys.exit("give a replay or --live POSTURE")
replay = Path(a.replay) if a.replay else None
if replay and not replay.is_absolute():
    replay = GAME / "flashback/replays" / (a.replay if a.replay.endswith(".zip") else a.replay + ".zip")
if replay and not replay.exists():
    sys.exit(f"no replay {replay}")
if subprocess.run(["pgrep", "-f", f"^[^ ]*/java .*{INSTANCE}"], capture_output=True).stdout.strip():
    sys.exit("the game is already running; close it first")

trigger = GAME / "mineassault/pose_auto.json"
trigger.parent.mkdir(parents=True, exist_ok=True)
cfg = {"live": a.live.upper(), "level": a.level, "walk": a.walk, "ticks": a.ticks} if a.live else \
    {"replay": str(replay), "from": a.start, "ticks": a.ticks, "flashProbe": a.flash_probe, "front": a.front, "shots": a.shots, "shotGap": a.shot_gap, "flareOff": a.flare_off, **({"sweep": [float(x) for x in a.sweep.split(",")]} if a.sweep else {})}
trigger.write_text(json.dumps(cfg))
log = GAME / "logs/latest.log"


def game_pids():
    """PIDs of the game's java process only: windows are moved by owner, never by "new since launch"."""
    out = subprocess.run(["pgrep", "-f", f"^[^ ]*/java .*{INSTANCE}"], capture_output=True, text=True).stdout
    return {int(x) for x in out.split()}


def clients():
    try:
        return json.loads(subprocess.run(["hyprctl", "clients", "-j"], capture_output=True, text=True).stdout or "[]")
    except Exception:
        return []


before = {c["address"] for c in clients()}
subprocess.Popen(["prismlauncher", "-l", INSTANCE], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
start = time.time()
moved, seen_log = set(), False
done = False
while time.time() - start < a.timeout:
    pids = game_pids()
    for c in clients():
        if c.get("pid") in pids and c["address"] not in moved and c["workspace"]["name"] != WS:
            subprocess.run(["hyprctl", "dispatch", f'hl.dsp.window.move({{ workspace = {WS}, follow = false, '
                            f'window = "address:{c["address"]}" }})'], capture_output=True)
            moved.add(c["address"])
    if log.exists() and log.stat().st_mtime > start - 5:
        seen_log = True
        if "POSE_AUTO exit" in log.read_text(errors="replace"):
            done = True
            break
    time.sleep(0.5)
if not done:
    print("TIMEOUT: killing the game", file=sys.stderr)
    subprocess.run(["pkill", "-f", f"^[^ ]*/java .*{INSTANCE}"], capture_output=True)
    time.sleep(3)
world = GAME / "saves" / "ma_pose_test"
if a.live and world.is_dir() and world.parent == GAME / "saves":
    time.sleep(5)
    shutil.rmtree(world, ignore_errors=True)
# the client takes a few seconds to shut down after the exit line
time.sleep(8)
for line in log.read_text(errors="replace").splitlines():
    if "POSE" in line:
        print(line.split("]: ", 1)[-1] if "]: " in line else line)
sys.exit(0 if done else 1)
