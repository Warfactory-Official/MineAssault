#!/usr/bin/env python3
"""Stage and record the urban siege: a real Warforge siege fought by the scripted cast with MineAssault guns.

  warforge_battle.py --label city-siege-take01 --port 25583          record the take, print the replay ZIP
  warforge_battle.py --no-record --port 25583                         rehearse without recording

Needs the city set (warforge_city.py) and the cast (warforge_stage.py setup --scene scenes/city_siege.json).
The attack leader places the siege camp through the item's normal placement and sends the camp's start request;
everything after that is gameplay: bots pick visible enemies, fire bursts through MineAssault's server fire path
(ammunition, cadence, jams, FX, attributed kills), reload, die, respawn and rejoin. Warforge scores the kills.
The script only issues the movement beats below; who hits whom is not scripted.
"""
import argparse
import json
import sys
import time
from pathlib import Path

import warforge_camera
import warforge_stage
from ma_mcp import tool

SCENE = Path(__file__).with_name("scenes") / "city_siege.json"
GAME = Path.home() / ".local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft"
Y = -60

FRAG, SMOKE = "ma_grenades:m67", "ma_grenades:m18_white"

# Per-soldier kit and squad AI order (WFLib `com.wf.wflib.soldier.SoldierAi`): role, aim spread (deg), burst/pause ticks, mode, anchor, grenades
# (hotbar; frags are also used on the AI's own judgement) and fallback posts (a posted soldier who dies comes back
# at the next one instead of walking into the same sights).
ROLE = {
    "WF_A1": {"role": "rifle", "spread": 2.0, "burst": 4, "pause": 12, "mode": "post", "anchor": [20.5, -60, 11.5],
              "grenades": [FRAG, SMOKE]},
    "WF_A2": {"role": "medic", "spread": 2.2, "burst": 5, "pause": 12, "mode": "advance", "anchor": [19.5, -60, 8.5],
              "grenades": [FRAG]},
    "WF_A3": {"role": "rifle", "spread": 2.0, "burst": 4, "pause": 12, "mode": "hold", "anchor": [16.5, -60, -4.5],
              "radius": 4, "grenades": [SMOKE, FRAG]},
    "WF_A4": {"role": "mg", "spread": 3.0, "burst": 10, "pause": 12, "mode": "hold", "anchor": [19.5, -60, -5.5],
              "radius": 3},
    "WF_D1": {"role": "mg", "spread": 3.2, "burst": 7, "pause": 20, "mode": "post",
              "posts": [[39.4, -56, 6.0], [39.4, -52, 6.0]]},
    "WF_D2": {"role": "medic", "spread": 2.2, "burst": 4, "pause": 16, "mode": "hold", "radius": 4, "grenades": [FRAG]},
    "WF_D3": {"role": "marksman", "spread": 1.8, "burst": 3, "pause": 14, "mode": "post",
              "posts": [[39.4, -52, 21.5], [39.4, -56, 21.5]]},
    "WF_D4": {"role": "rifle", "spread": 2.2, "burst": 4, "pause": 16, "mode": "hold", "radius": 4, "grenades": [FRAG]},
}


def p(x, z, y=Y):
    return [x, y, z]


UP1, UP2 = p(45.5, 7.5, -56), p(48.5, 7.5, -52)       # north wing floors 1 and 2 (stairs from the courtyard door)

# (seconds after the take starts, label, [orders]): objectives and the two scripted grenades only. Cover, routes,
# stairs, bounding, peeking, suppression, reloads, other frags and target choice are the squad AI's; who hits whom
# is not scripted.
BEATS = [
    (2.0, "camp", []),                       # siege camp placed + start request once the leader is there, see take()
    (8.0, "A/firing-line", [
        {"name": "WF_A1", "mode": "advance", "anchor": p(26.5, 15.5)},
        {"name": "WF_A2", "mode": "advance", "anchor": p(19.5, 27.5)},
    ]),
    (13.0, "A/avenue-push", [
        {"name": "WF_A3", "mode": "advance", "anchor": p(23.5, -1.5)},
        {"name": "WF_A4", "mode": "advance", "anchor": p(23.5, 2.5)},
    ]),
    (20.0, "A/smoke-avenue", [
        {"name": "WF_A3", "throw": SMOKE, "at": p(13.0, -9.0)},
    ]),
    (22.0, "A/flank+D/fall-back", [
        {"name": "WF_A2", "mode": "advance", "anchor": p(39.5, 27.5)},
        {"name": "WF_A3", "mode": "advance", "anchor": p(31.5, 3.5)},
        {"name": "WF_A4", "mode": "hold", "anchor": p(23.5, 2.5)},
        {"name": "WF_D4", "mode": "hold", "anchor": p(41.5, 16.5)},
    ]),
    (36.0, "A/frag-courtyard", [
        {"name": "WF_A1", "throw": FRAG, "at": p(40.5, 14.5)},
    ]),
    (44.0, "A/breach+D/upstairs", [
        {"name": "WF_A1", "mode": "advance", "anchor": p(42.5, 14.5)},
        {"name": "WF_A2", "mode": "advance", "anchor": p(42.5, 18.5)},
        {"name": "WF_A3", "mode": "advance", "anchor": p(40.5, 11.5)},
        {"name": "WF_A4", "mode": "advance", "anchor": p(27.0, 2.5)},
        {"name": "WF_D2", "mode": "hold", "anchor": UP1, "radius": 4},
        {"name": "WF_D4", "mode": "hold", "anchor": UP2, "radius": 4},
    ]),
    (62.0, "A/clear-upstairs", [
        {"name": "WF_A1", "mode": "advance", "anchor": UP1, "path": [p(48.5, 10.5), UP1]},
        {"name": "WF_A3", "mode": "advance", "anchor": UP2, "path": [p(48.5, 10.5), UP2]},
    ]),
]

# Pacing: while the siege runs, the side that leads by k points aims worse (x1 + 0.12k, at most x2.2) and the trailing
# side better (x1 - 0.04k, at least x0.7), so the counter swings both ways; released for the last 25 s to resolve.
RUBBER_LEAD, RUBBER_TRAIL = 0.12, 0.04
RELEASE_BEFORE_END = 25.0
HOLD_AFTER_END = 10.0      # keep filming the finished panel and the aftermath


def call(port, name, args=None):
    return json.loads(tool(port, name, args)["content"][0]["text"])


def recorder(port):
    for player in call(port, "stage_players"):
        if not player["scripted"]:
            return player["name"]
    raise RuntimeError("no recording player online")


def prepare(port, data, camera, fire="burst"):
    """Register every bot with the squad AI: team, kit, respawn point, role, mode and anchor."""
    for faction in data["factions"]:
        for actor in faction["actors"]:
            x, y, z = actor["position"]
            post = actor.get("post", False)
            spawn = [x, y, z, actor.get("yaw", faction["yaw"])] if post else faction["spawn"]
            order = {"name": actor["name"], "team": faction["side"], "gun": actor["gun"], "mags": 6, "spawn": spawn,
                     "respawn_ticks": 140 if faction["side"] == "A" else 100, "sprint": True,
                     "crouch": True, "lean": 0, "fire": fire, "range": 90, "anchor": [x, y, z], "arm": True,
                     "squad": "flank" if actor["name"] in ("WF_A3", "WF_A4") else "main",
                     **ROLE.get(actor["name"], {})}
            call(port, "stage_bot", order)
    # The neutral recorder hovers at the shot's camera, outside both factions, in spectator.
    name = recorder(port)
    pose = warforge_camera.camera(camera["target"], camera["distance"], camera["yaw"], camera["pitch"])
    x, y, z = pose["position"]
    for command in (f"gamemode spectator {name}", f"tp {name} {x:.2f} {y:.2f} {z:.2f} {pose['yaw']:.1f} {pose['pitch']:.1f}"):
        warforge_stage.command(port, command)


def start_siege(port, camp):
    x, y, z = camp["pos"]
    placed = call(port, "stage_place", {"player": camp["officer"], "item": camp["item"], "x": x, "y": y, "z": z})
    dx, dz = camp["direction"]
    sieges = call(port, "stage_siege", {"officer": camp["officer"], "x": x, "y": y, "z": z, "dx": dx, "dz": dz})
    if not sieges:
        raise RuntimeError(f"Warforge refused the siege start (camp {placed}); check claims, roles and cooldowns")
    return sieges


def wait_near(port, name, pos, deadline, radius=6.0):
    """The camp goes down where its officer stands (the AI decides how it gets there)."""
    while time.monotonic() < deadline:
        for player in call(port, "stage_players"):
            if player["name"].casefold() == name.casefold() and \
                    (player["x"] - pos[0]) ** 2 + (player["z"] - pos[2]) ** 2 < radius ** 2:
                return
        time.sleep(0.25)


def mark(port, label, recording):
    if recording:
        for attempt in range(5):        # one marker per recording tick
            try:
                call(port, "recording", {"action": "mark", "label": label})
                break
            except RuntimeError as error:
                if "already has a take marker" not in str(error) or attempt == 4:
                    raise
                time.sleep(0.06)
    print(f"{time.strftime('%H:%M:%S')} {label}", flush=True)


def run(port, label, record, length, siege=True):
    data = warforge_stage.scene(SCENE)
    factions = warforge_stage.cast(4, SCENE)
    if siege and call(port, "stage_sieges"):
        # a previous take's siege (filming world only): end it so this take films a fresh start
        (x, _, z), (dx, dz) = data["camp"]["pos"], data["camp"]["direction"]
        warforge_stage.command(port, f"f siege terminate {x // 16 + dx} {z // 16 + dz} \"minecraft:overworld\"")
    tool(port, "stage_bots", {"clear": True})      # nobody fights or respawns while the cast is reset
    for actor in warforge_stage.selected(factions, "all"):   # a downed actor would bleed out mid-setup
        call(port, "stage_command", {"command": f"wfmedical reset {actor['name']}"})
    warforge_stage.setup(port, factions, platform=False)   # spawns anyone dead/offline, checks factions, resets
    if siege:
        # a won previous take leaves the target chunk conquered (siege-proof for an hour): clear it, filming world only
        (x, y, z), (dx, dz) = data["camp"]["pos"], data["camp"]["direction"]
        officer = data["camp"]["officer"]
        call(port, "stage_command", {"command": f"tp {officer} {(x // 16 + dx) * 16 + 8} {y} {(z // 16 + dz) * 16 + 8}"})
        call(port, "stage_command", {"command": "f conquered clear", "as_player": officer})
        call(port, "stage_unclaim", {"x": x, "y": y, "z": z})                     # a previous take's camp claim
        call(port, "stage_command", {"command": f"setblock {x} {y} {z} air"})     # ... and its block
        warforge_stage.reset(port, factions)                 # the officer back to its mark
    prepare(port, data, data["camera"], fire="off" if siege else "burst")
    time.sleep(2)                                   # teleports and stance requests settle before the take
    if record:
        call(port, "recording", {"action": "start", "label": label})
        deadline = time.monotonic() + 30
        while not call(port, "recording").get("ready"):
            if time.monotonic() > deadline:
                raise TimeoutError("recorder never became ready")
            time.sleep(0.25)
    try:
        return take(port, data, record, length, siege)
    except BaseException:
        if record:
            call(port, "recording", {"action": "finish"})    # don't leave the recorder running
        raise


def aim_factors(attack, elapsed, length):
    """Spread multipliers {side: factor} for attack progress {@code attack} (positive = attackers ahead)."""
    if elapsed > length - RELEASE_BEFORE_END or attack == 0:
        return {"A": 1.0, "D": 1.0}
    lead, trail = min(2.2, 1 + RUBBER_LEAD * abs(attack)), max(0.7, 1 - RUBBER_TRAIL * abs(attack))
    return {"A": lead, "D": trail} if attack > 0 else {"A": trail, "D": lead}


def take(port, data, record, length, siege):
    start = time.monotonic()
    log = {}
    telemetry = []
    sampled = -1.0

    def beat(label):
        mark(port, label, record)
        if record:
            log[label] = call(port, "recording").get("tick")

    beat("S62/start")
    if record:
        tool(port, "stage_resync", {})       # the yield/siege-day timers, which WarForge only sends at login
    sides = {f["side"]: [a["name"] for a in f["actors"]] for f in data["factions"]}
    sieges, finished, factors, polled = None, None, {}, 0.0
    pending = list(BEATS)
    end = start + length
    while time.monotonic() < end:
        now = time.monotonic() - start
        if now - sampled >= .5:
            telemetry.append({"seconds": round(now, 3), "bots": call(port, "stage_bots")})
            sampled = now
        while pending and pending[0][0] <= now:
            at, label, orders = pending.pop(0)
            if label == "camp":
                if siege:
                    wait_near(port, data["camp"]["officer"], data["camp"]["pos"], start + 8)
                    sieges = start_siege(port, data["camp"])
                    for actor in warforge_stage.selected(data["factions"], "all"):
                        call(port, "stage_bot", {"name": actor["name"], "fire": "burst"})
                    beat("siege/start")
                continue
            for order in orders:
                call(port, "stage_bot", order)
            beat(label)
        if siege and sieges and finished is None and now - polled > 2:
            polled = now
            running = call(port, "stage_sieges")
            if not running:
                finished = now
                beat("siege/end")
                end = min(end, time.monotonic() + HOLD_AFTER_END)
                for side in sides:
                    factors[side] = 1.0
            else:
                want = aim_factors(running[0]["attack"], now, length)
                if want != factors:
                    factors = want
                    for side, names in sides.items():
                        for name in names:
                            call(port, "stage_bot", {"name": name, "spread": round(ROLE[name]["spread"] * want[side], 2)})
        time.sleep(0.1)
    beat("S62/end")
    for bot in call(port, "stage_bots"):
        call(port, "stage_bot", {"name": bot["name"], "fire": "off", "path": [], "mode": "hold"})
    result = {"sieges": call(port, "stage_sieges"), "siege_at_start": sieges, "bots": call(port, "stage_bots"),
              "beats": log}
    if record:
        time.sleep(1)
        call(port, "recording", {"action": "finish"})
        deadline = time.monotonic() + 180
        while True:
            state = call(port, "recording")
            if not state.get("saving") and state.get("file"):
                result["replay"] = state["file"]
                break
            if time.monotonic() > deadline:
                raise TimeoutError("take did not finish saving")
            time.sleep(0.5)
        # beat ticks beside the replay, for warforge_shots.py
        replays = GAME / "flashback/replays"
        (replays / (Path(result["replay"]).stem + ".take.json")).write_text(json.dumps(log, indent=2))
        trace = replays / (Path(result["replay"]).stem + ".bots.json")
        with trace.open("x") as output:
            json.dump(telemetry, output, indent=2)
        result["telemetry"] = str(trace)
    return result


def main():
    global GAME
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=25583)
    ap.add_argument("--label", default="city-siege")
    ap.add_argument("--instance", default="Warforge Harness Dev")
    ap.add_argument("--length", type=float, default=120.0, help="seconds of action (ends 10 s after the siege does)")
    ap.add_argument("--no-record", action="store_true")
    ap.add_argument("--no-siege", action="store_true", help="rehearse the fight without placing the camp "
                    "(a real start puts the attackers on Warforge's siege cooldown)")
    a = ap.parse_args()
    GAME = Path.home() / ".local/share/PrismLauncher/instances" / a.instance / "minecraft"
    print(json.dumps(run(a.port, a.label, not a.no_record, a.length, not a.no_siege), indent=2))


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError, TimeoutError) as error:
        sys.exit(str(error))
