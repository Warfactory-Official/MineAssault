#!/usr/bin/env python3
"""Record an autonomous corner-peek check in a local filming world with WF_A1/WF_D2 online.

Moves/rearms those scripted actors and clears a small test area at x=-78..-60,
z=-6..8. Run before a siege. The target is temporarily creative/invulnerable; this checks
lean, normal MineAssault firing and grounded feet, not damage or siege scoring.
Writes the replay and a .peek.json trace beside it. Build the city/cast first.
"""
import argparse
import json
import sys
import time

from ma_mcp import tool
from warforge_battle import GAME, call, recorder
from warforge_stage import checked_players, command


def check(samples):
    shots = max(s["shots"] for s in samples)
    lean = max(abs(s.get("lean_amount", 0)) for s in samples)
    hop = max(abs(s["position"][1] + 60) for s in samples)
    if shots == 0 or lean < 0.9 or hop > 0.05:
        raise RuntimeError(f"peek check failed: shots={shots}, lean={lean:.2f}, vertical drift={hop:.3f}")
    return {"shots": shots, "max_lean": lean, "vertical_drift": hop,
            "cycles": max(s["peek_cycles"] for s in samples)}


def run(port, label):
    checked_players(port, [{"name": "WF_A1"}, {"name": "WF_D2"}])
    state = call(port, "recording")
    if state.get("recording") or state.get("saving") or call(port, "stage_sieges"):
        raise RuntimeError("finish the current recording/save/siege before the peek check")
    tool(port, "stage_bots", {"clear": True})
    for text in ("fill -78 -60 -6 -60 -55 8 air", "fill -78 -61 -6 -60 -61 8 smooth_stone",
                 "fill -70 -60 -2 -70 -58 1 stone_bricks", "fill -72 -60 -2 -70 -58 -2 stone_bricks"):
        result = call(port, "stage_command", {"command": text})
        if not result["success"] and result["messages"] != ["No blocks were filled"]:
            raise RuntimeError(f"{text}: {result['messages']}")
    for name, team, at in (("WF_A1", "A", [-71.5, -60, 3.5]), ("WF_D2", "D", [-61.5, -60, 1.5])):
        command(port, f"tp {name} {at[0]} {at[1]} {at[2]} {'-90' if team == 'A' else '90'} 0")
        call(port, "stage_bot", {"name": name, "team": team, "mode": "post", "anchor": at, "crouch": False,
             "sprint": False, "fire": "off", "gun": "vics:akm", "arm": True, "spread": 0.6,
             "burst": 3, "pause": 18, "range": 40})
    viewer = recorder(port)
    command(port, f"gamemode spectator {viewer}")
    command(port, f"tp {viewer} -76 -51 -6 -45 30")
    started = False
    samples = []
    call(port, "stage_command", {"command": "wfmedical reset WF_D2"})
    command(port, "gamemode creative WF_D2")
    try:
        time.sleep(1)  # acquire the visible target before moving into cover
        call(port, "recording", {"action": "start", "label": label})
        started = True
        deadline = time.monotonic() + 30
        while not call(port, "recording").get("ready"):
            if time.monotonic() > deadline:
                raise TimeoutError("recorder never became ready")
            time.sleep(0.2)
        call(port, "stage_bot", {"name": "WF_A1", "mode": "hold", "anchor": [-71.5, -60, 1.5],
                                 "radius": 2, "crouch": True, "fire": "burst"})
        deadline = time.monotonic() + 14
        while time.monotonic() < deadline:
            samples.append(next(s for s in call(port, "stage_bots") if s["name"].casefold() == "wf_a1"))
            time.sleep(0.2)
    finally:
        tool(port, "stage_bots", {"clear": True})
        call(port, "stage_command", {"command": "wfmedical reset WF_D2"})
        command(port, "gamemode survival WF_D2")
        if started:
            call(port, "recording", {"action": "finish"})
    deadline = time.monotonic() + 120
    while True:
        saved = call(port, "recording")
        if saved.get("file") and not saved.get("saving"):
            break
        if time.monotonic() > deadline:
            raise TimeoutError("peek recording did not finish saving")
        time.sleep(0.3)
    trace = GAME / "flashback/replays" / (saved["file"].removesuffix(".zip") + ".peek.json")
    trace.write_text(json.dumps({"replay": saved["file"], "samples": samples}, indent=2))
    return {"replay": saved["file"], "trace": str(trace), **check(samples)}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=25583)
    parser.add_argument("--label", default="peek-grounded-check")
    args = parser.parse_args()
    try:
        print(json.dumps(run(args.port, args.label), indent=2))
    except (RuntimeError, ValueError, OSError, TimeoutError) as error:
        sys.exit(str(error))
