#!/usr/bin/env python3
"""Record and render the Warforge showcase scenes (see "Warforge Showcase - Scenes to Record.md").

  showcase_scene.py list                         the tick-off list with what is done
  showcase_scene.py record 06 [--world NAME]     choreograph one scene in the loaded filming world, save the native replay
  showcase_scene.py render 06 [--replay ZIP]     open the scene's replay, frame the shots, export to the archive
  showcase_scene.py status                       tracker.json as a table

Needs the harness client (ma_mcp.py start --filming) with a wf_showcase_ world loaded for `record`, and the title
screen or a replay for `render`. Everything lands in the Warforge Archive; the tracker is Notes/showcase-capture/.
The shot sheet (shot-sheet.json) holds the camera, wall and time of day shared by scenes 3, 4, 6, 18 and 19, so those
cut together.
"""
import argparse
import json
import subprocess
import sys
import time
from pathlib import Path

import warforge_camera
from ma_mcp import status, tool

PORT = 25583
ARCHIVE = Path("/run/media/overlord/External/The Beginning/Rommie Gear Video Folder/Warforge Archive")
NOTES = ARCHIVE / "Notes" / "showcase-capture"
TRACKER = NOTES / "tracker.json"
SHEET = NOTES / "shot-sheet.json"
GAME = Path.home() / ".local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft"
TPS = 20

# The shared look: the siege footage already in the archive is FOV 50, yaw -45, pitch 35.
DEFAULT_SHEET = {
    "fov": 50, "yaw": -45, "pitch": 35, "time_of_day": 6000, "weather": "clear",
    "wall": {"from": [70, 81, 5], "to": [76, 84, 5], "block": "minecraft:stone_bricks", "centre": [73, 82.5, 5],
             "note": "inside WFBlue's claim; scenes 3, 4, 6, 18, 19 film this wall from the same angle"},
    "framing": {"wide": {"target": [68, 82, 3], "distance": 40}, "wall": {"target": [73, 82.5, 5], "distance": 15}},
}

# number -> (title, recorder, automatable here)
SCENES = {
    "01": ("Making a team in FTB Teams", "OBS", False), "02": ("Claiming land on the FTB Chunks map", "OBS", False),
    "03": ("The FTB claim nobody can touch", "OBS", False), "04": ("Explosions and the FTB claim", "OBS", False),
    "05": ("The FTB peace or war switch", "OBS", False),
    "06": ("Protected wall, then an explosion on it", "Flashback", True),
    "07": ("Citadel to faction", "OBS", False), "08": ("Chat message, name tag, flag, members", "Flashback+OBS", False),
    "09": ("Claiming land and the limit", "OBS", False), "10": ("Upgrading", "OBS", False),
    "11": ("Costs are configurable", "screen", False), "12": ("Putting items in insurance", "OBS", False),
    "13": ("Base destroyed, then insurance recovery", "Flashback+OBS", False),
    "14": ("Getting and placing the siege camp", "Flashback", True),
    "15": ("Starting the siege from the camp", "OBS", False), "16": ("Starting the siege from the map", "OBS", False),
    "17": ("The siege zones", "Flashback", True), "18": ("Inside the zone: break, build, explode", "Flashback", True),
    "19": ("Outside the zone: still protected", "Flashback", True), "20": ("MineTime", "OBS", False),
    "21": ("The score bar: kills and the timer", "Flashback", True), "22": ("Leaving the siege (presence)", "Flashback", True),
    "23": ("The 4v4 assault", "have it", False), "24": ("Attackers win, then momentum", "Flashback+OBS", True),
    "25": ("Defenders win, then the penalty", "Flashback+OBS", True),
    "26": ("Walking to the fight, no free teleporting", "Flashback", True), "27": ("FOBs", "Flashback+OBS", True),
    "28": ("Veins", "Flashback+OBS", True), "29": ("Other mods and the API", "Flashback+OBS", False),
}


def call(name, args=None):
    text = tool(PORT, name, args)["content"][0]["text"]
    try:
        return json.loads(text)
    except ValueError:
        return {"text": text}


def cmd(text, must=True, actor=None):
    args = {"command": text}
    if actor:
        args["as_player"] = actor
    r = call("stage_command", args)
    if must and not r["success"]:
        raise RuntimeError(f"{text}: {'; '.join(r['messages'])}")
    return r


def sheet():
    NOTES.mkdir(parents=True, exist_ok=True)
    if not SHEET.exists():
        SHEET.write_text(json.dumps(DEFAULT_SHEET, indent=2))
    return json.loads(SHEET.read_text())


def tracker():
    NOTES.mkdir(parents=True, exist_ok=True)
    return json.loads(TRACKER.read_text()) if TRACKER.exists() else {}


def note(scene, **fields):
    data = tracker()
    entry = data.setdefault(scene, {})
    entry.update(fields)
    entry["updated"] = time.strftime("%Y-%m-%d %H:%M:%S")
    TRACKER.write_text(json.dumps(data, indent=2))


def recording():
    return call("recording")


CORPSE = "@e[type=corpse:corpse]"


def corpses():
    """How many corpses the world holds (an unintended body on screen ruins a take)."""
    return int(cmd(f"execute if entity {CORPSE}", must=False).get("result") or 0)


def purge_corpses():
    cmd(f"kill {CORPSE}", must=False)


def now_tick():
    return recording().get("tick", 0)


class Take:
    """A native Flashback recording with named marks; the beat log is saved beside the replay like warforge_battle.py."""

    def __init__(self, label, corpses_allowed=False):
        self.label, self.beats, self.stray = label, {}, []
        self.corpses_allowed = corpses_allowed

    def __enter__(self):
        call("recording", {"action": "start", "label": self.label})
        for _ in range(120):
            if recording().get("recording") and recording().get("ready"):
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("the recorder never became ready")
        time.sleep(1)
        self.mark("start")
        return self

    def mark(self, name):
        tick = now_tick()
        if tick in self.beats.values():
            time.sleep(0.2)
            tick = now_tick()
        self.beats[name] = tick
        call("recording", {"action": "mark", "label": f"{self.label}/{name}"})
        if not self.corpses_allowed and corpses():
            self.stray.append((name, tick))
            purge_corpses()
            print(f"  !! a corpse appeared before '{name}' (tick {tick}); purged, take will be rejected")
        print(f"  mark {name} @ {tick}")

    def wait(self, seconds):
        time.sleep(seconds)

    def __exit__(self, kind, value, trace):
        if kind:
            try:
                call("recording", {"action": "finish"})
            except Exception:
                pass
            return False
        self.mark("end")
        call("recording", {"action": "finish"})
        for _ in range(240):
            r = recording()
            if not r.get("saving") and r.get("file"):
                self.file = r["file"]
                return False
            time.sleep(0.5)
        raise RuntimeError("the take never finished saving")

    def check(self):
        if self.stray:
            raise RuntimeError(f"unintended corpse(s) on screen at {self.stray}: re-record this scene")


def save_log(zipname, beats):
    (GAME / "flashback" / "replays" / f"{zipname}.take.json").write_text(json.dumps(beats, indent=2))


def prepare_world(s):
    cmd(f"time set {s['time_of_day']}")
    cmd("gamerule doDaylightCycle false")
    cmd("gamerule doMobSpawning false")
    cmd(f"weather {s['weather']}")
    cmd("kill @e[type=minecraft:tnt]", must=False)
    cmd("kill @e[type=minecraft:item]", must=False)
    purge_corpses()
    if corpses():
        raise RuntimeError("could not clear the corpses")


# ---- Warforge settings for filming: changed through here only, backed up, and restored (see README) ------------------

CONFIG = GAME / "config" / "warforge-common.toml"
BACKUP = NOTES / "config-backup.json"


def set_config(**values):
    """Set warforge-common.toml keys (given with underscores for spaces, e.g. Enable_Citadel_Upgrade_System=False), remember
    what they were, and /f reload. Restore with restore_config()."""
    import re
    text = CONFIG.read_text()
    saved = json.loads(BACKUP.read_text()) if BACKUP.exists() else {}
    for raw, value in values.items():
        key = raw.replace("_", " ")
        pattern = re.compile(rf'(?m)^(\s*"?{re.escape(key)}"?\s*=\s*)(.+)$')
        found = pattern.search(text)
        if not found:
            raise RuntimeError(f"no setting '{key}' in {CONFIG.name}")
        saved.setdefault(key, found.group(2))
        shown = json.dumps(value) if isinstance(value, (list, str)) else str(value).lower()
        text = pattern.sub(lambda m: m.group(1) + shown, text, count=1)
    CONFIG.write_text(text)
    NOTES.mkdir(parents=True, exist_ok=True)
    BACKUP.write_text(json.dumps(saved, indent=2))
    cmd("f reload", must=False)


def floor_shield():
    """Warforge setting overrides that keep the checker (and what holds it up) from being blasted away inside a siege zone:
    a per-zone 'never broken' list. The wall's bricks are not on it, so they still fall."""
    r = range_scene()["range"]
    floor = [r["light"], r["dark"], "minecraft:dirt", "minecraft:bedrock"]
    return {f"{profile} - Break Blacklist": floor for profile in ("SiegedFoe", "SiegedFriend", "WarFoe", "WarFriend")}


def restore_config():
    import re
    if not BACKUP.exists():
        return
    text = CONFIG.read_text()
    for key, original in json.loads(BACKUP.read_text()).items():
        text = re.sub(rf'(?m)^(\s*"?{re.escape(key)}"?\s*=\s*)(.+)$', lambda m: m.group(1) + original, text, count=1)
    CONFIG.write_text(text)
    BACKUP.unlink()


# ---- the range: a large checkered floor, flat and nothing else (Factorio tutorial-area look) ---------------------------

RANGE = Path(__file__).with_name("scenes") / "showcase_range.json"


def range_scene():
    return json.loads(RANGE.read_text())


def _clone(box, dest):
    """clone in pieces under the 32768-block limit (split along x)."""
    (x0, y, z0), (x1, _, z1) = box
    h = z1 - z0 + 1
    step = max(1, 32768 // h)
    dx, dz = dest[0] - x0, dest[1] - z0
    for xs in range(x0, x1 + 1, step):
        xe = min(x1, xs + step - 1)
        cmd(f"clone {xs} {y} {z0} {xe} {y} {z1} {xs + dx} {y} {z0 + dz}")


def build_floor(rng=None):
    """A size x size checker of 4x4-block tiles centred on the origin at the flat ground, covering every chunk in view
    so no grass or void shows. Idempotent. Needs a live filming world; leaves no chunks force-loaded."""
    r = rng or range_scene()["range"]
    n, tile, y = r["size"], r["tile"], r["floor_y"]
    lo, hi = -n // 2, n // 2 - 1
    cell = tile * 2
    for qx in range(lo, hi + 1, 256):                                # forceload takes at most 256 chunks per command
        for qz in range(lo, hi + 1, 256):
            cmd(f"forceload add {qx} {qz} {qx + 255} {qz + 255}", must=False)
    time.sleep(25)
    rows = max(1, 32768 // n)                                       # fill stops at 32768 blocks: lay the light base in strips
    for z in range(lo, hi + 1, rows):
        cmd(f"fill {lo} {y} {z} {hi} {y} {min(hi, z + rows - 1)} {r['light']}", must=False)
    for ox, oz in ((0, 0), (tile, tile)):
        cmd(f"fill {lo + ox} {y} {lo + oz} {lo + ox + tile - 1} {y} {lo + oz + tile - 1} {r['dark']}")
    w = cell                                                       # double the cell along x, then along z
    while w < n:
        _clone(((lo, y, lo), (lo + w - 1, y, lo + cell - 1)), (lo + w, lo))
        w *= 2
    h = cell
    while h < n:
        _clone(((lo, y, lo), (hi, y, lo + h - 1)), (lo, lo + h))
        h *= 2
    cmd("forceload remove all", must=False)
    print(f"checker floor {n}x{n}, {tile}-block tiles, at y {y}")


def build_walls(r=None):
    r = r or range_scene()["range"]
    for key in ("wall", "outer_wall"):
        w = r[key]
        cmd("fill {} {} {} {} {} {} {}".format(*w["from"], *w["to"], w["block"]), must=False)



def repair_floor(x0=-2, z0=-14, x1=70, z1=20):
    """Re-lay the checker (and the dirt and bedrock under it) over a rectangle: TNT leaves craters, and a hole in the floor
    must never be left in view or carried into the next scene. Tiles keep the global checker phase."""
    r = range_scene()["range"]
    y, tile, lo = r["floor_y"], r["tile"], -r["size"] // 2
    cmd(f"fill {x0} {y - 3} {z0} {x1} {y - 3} {z1} minecraft:bedrock replace minecraft:air", must=False)
    cmd(f"fill {x0} {y - 2} {z0} {x1} {y - 1} {z1} minecraft:dirt replace minecraft:air", must=False)
    cmd(f"fill {x0} {y} {z0} {x1} {y} {z1} {r['light']}", must=False)
    gx0, gz0 = (x0 - lo) // tile, (z0 - lo) // tile
    gx1, gz1 = (x1 - lo) // tile, (z1 - lo) // tile
    for i in range(gx0, gx1 + 1):
        for j in range(gz0, gz1 + 1):
            if (i + j) % 2:
                continue
            bx, bz = lo + i * tile, lo + j * tile
            cmd(f"fill {max(bx, x0)} {y} {max(bz, z0)} {min(bx + tile - 1, x1)} {y} {min(bz + tile - 1, z1)} {r['dark']}", must=False)
    cmd(f"fill {x0} {y + 1} {z0} {x1} {y + 6} {z1} minecraft:air replace minecraft:fire", must=False)


# ---- range control: reset, combat AI, siege ----------------------------------------------------------------------------

import warforge_stage

FRAG, SMOKE = "ma_grenades:m67", "ma_grenades:m18_white"
# squad AI role per actor (WFLib SoldierAi): the cast's gun, spread, bursts and grenades; mode hold at its own spot
ROLES = {
    "WF_A1": {"role": "rifle", "spread": 2.0, "burst": 4, "pause": 12, "grenades": [FRAG, SMOKE]},
    "WF_A2": {"role": "medic", "spread": 2.2, "burst": 5, "pause": 12, "grenades": [FRAG]},
    "WF_A3": {"role": "rifle", "spread": 2.0, "burst": 4, "pause": 12, "grenades": [FRAG, SMOKE]},
    "WF_A4": {"role": "mg", "spread": 3.0, "burst": 10, "pause": 12},
    "WF_D1": {"role": "mg", "spread": 3.2, "burst": 7, "pause": 20},
    "WF_D2": {"role": "medic", "spread": 2.2, "burst": 4, "pause": 16, "grenades": [FRAG]},
    "WF_D3": {"role": "marksman", "spread": 1.8, "burst": 3, "pause": 14},
    "WF_D4": {"role": "rifle", "spread": 2.2, "burst": 4, "pause": 16, "grenades": [FRAG]},
}


EXTRAS = False          # scene 24 adds a second defender (WFGreen) far north, for the attackers' follow-up siege


def cast_factions():
    factions = warforge_stage.cast(4, str(RANGE))
    if EXTRAS:
        factions += range_scene()["extras"]["factions"]
    return factions


def camp_for(defender="WFBlue"):
    sc = range_scene()
    return sc["camp"] if defender == "WFBlue" else {**sc["camp"], **sc["extras"]["camp"]}


def siege_camp():
    return range_scene()["camp"]


def siege_target_chunk(camp=None):
    c = camp or siege_camp()
    return c["pos"][0] // 16 + c["direction"][0], c["pos"][2] // 16 + c["direction"][1]


def end_siege(outcome="NEUTRAL"):
    """Terminate every running siege (operator, off camera); the next scene starts from a known state."""
    running = call("stage_sieges")
    for siege in running:
        cx, cz = siege_target_chunk(camp_for(siege["defendingFaction"]))
        cmd(f'f siege terminate {cx} {cz} "minecraft:overworld" {outcome}', must=False)
    if running:
        time.sleep(1.5)
    officer = siege_camp()["officer"]                                   # a won siege locks its chunk; the clear works where the officer stands
    online = {p["name"].casefold() for p in call("stage_players")}
    if officer.casefold() not in online:                                # a fresh client: the cast joins in the setup that follows
        return
    for camp in [siege_camp()] + ([camp_for("WFGreen")] if EXTRAS else []):
        cx, cz = siege_target_chunk(camp)
        cmd(f"tp {officer} {cx * 16 + 8} {camp['pos'][1]} {cz * 16 + 8}", must=False)
        cmd("f conquered clear", must=False, actor=officer)
    home = next(a["position"] for f in cast_factions() for a in f["actors"] if a["name"].casefold() == officer.casefold())
    cmd(f"tp {officer} {home[0]} {home[1]} {home[2]}", must=False)        # not left standing on the citadel's block


def remove_extras():
    """Scene 24's second defender (WFGreen, far north) must not linger as a claim border on the horizon of other scenes."""
    if EXTRAS:
        return
    green = range_scene()["extras"]["factions"][0]
    info = cmd(f"f info {green['name']}", must=False)["messages"]
    if info and not info[0].startswith("Could not find"):
        cmd(f"f disband {green['name']}", must=False)
    for actor in green["actors"]:
        cmd(f"player {actor['name']} dismiss", must=False)
    x, y, z = green["citadel"]
    cmd(f"setblock {x} {y} {z} air", must=False)
    camp = camp_for("WFGreen")["pos"]
    try:
        call("stage_unclaim", {"x": camp[0], "y": camp[1], "z": camp[2]})
    except RuntimeError:
        pass
    cmd(f"setblock {camp[0]} {camp[1]} {camp[2]} air", must=False)


def reset_range(bots=None, fire="off", digger=None):
    """Back to the known start: no siege, no camp, cast home and re-kitted, AI registered, walls whole, nothing stray."""
    sc = range_scene()
    data = sc
    remove_extras()
    end_siege()
    repair_floor()                                                      # craters from a previous blast
    call("stage_bots", {"clear": True})
    factions = cast_factions()
    for actor in warforge_stage.selected(factions, "all"):
        cmd(f"wfmedical reset {actor['name']}", must=False)
    for faction in factions:                                            # a won siege disbands the defender and conquers its chunk
        info = cmd(f"f info {faction['name']}", must=False)["messages"]
        if not info or info[0].startswith("Could not find"):
            cx, cy, cz = faction["citadel"]
            cmd(f"setblock {cx} {cy} {cz} air", must=False)
            for ox, oy, oz in range_scene()["range"]["outer_claims"] if faction["name"] == "WFBlue" else []:
                cmd(f"setblock {ox} {oy} {oz} air", must=False)
    end_siege()
    warforge_stage.setup(PORT, factions, platform=False)
    outer = range_scene()["range"]["outer_claims"]
    if not any(f"{len(outer) + 2} claims" in m for m in cmd("f info WFBlue", must=False)["messages"][:1]):
        for ox, oy, oz in outer:                                          # the defenders' second chunk (scene 19)
            cmd(f"tp {range_scene()['range']['defender_leader']} {ox} {oy} {oz - 3}", must=False)
            try:
                call("stage_place", {"player": range_scene()["range"]["defender_leader"], "item": "warforge:basicclaimblock",
                                     "x": ox, "y": oy, "z": oz})
            except RuntimeError:
                pass                                                       # reported as refused although the claim is taken
    warforge_stage.reset(PORT, factions)                                # the claim placement above moved the defenders' leader
    for camp in [siege_camp()] + ([camp_for("WFGreen")] if EXTRAS else []):
        x, y, z = camp["pos"]
        try:
            call("stage_unclaim", {"x": x, "y": y, "z": z})               # a previous scene's camp claim
        except RuntimeError:
            pass
        cmd(f"setblock {x} {y} {z} air", must=False)
    build_walls()
    cmd("fill 30 -60 -3 44 -56 1 minecraft:air replace minecraft:cobblestone", must=False)     # a previous scene's building
    prepare_world(sheet())
    register_bots(bots, fire, digger)
    cmd("gamemode spectator SilentYeti69", must=False)


def register_bots(names=None, fire="off", exclude=None):
    """Combat-AI orders for the cast (everyone, or {@code names}); {@code exclude} stays a plain Carpet player."""
    exclude = {e.casefold() for e in ([exclude] if isinstance(exclude, str) else (exclude or []))}
    for faction in cast_factions():
        for actor in faction["actors"]:
            n = actor["name"]
            if n.casefold() in exclude or (names and n not in names):
                continue
            x, y, z = actor["position"]
            order = {"name": n, "team": faction["side"], "gun": actor["gun"], "mags": 6, "spawn": faction["spawn"],
                     "respawn_ticks": 140 if faction["side"] == "A" else 100, "sprint": True, "crouch": True, "lean": 0,
                     "fire": fire, "range": 90, "anchor": [x, y, z], "arm": True, "mode": "hold", "radius": 4,
                     "squad": "main", **ROLES.get(n, {})}
            call("stage_bot", order)


def start_siege(camp=None):
    sc = camp or siege_camp()
    x, y, z = sc["pos"]
    cmd(f"tp {sc['officer']} {x} {y} {z - 2}", must=False)
    time.sleep(1)
    try:
        call("stage_place", {"player": sc["officer"], "item": sc["item"], "x": x, "y": y, "z": z})
    except RuntimeError:
        pass                                                           # Warforge sometimes reports a refusal for a placement that took
    dx, dz = sc["direction"]
    sieges = call("stage_siege", {"officer": sc["officer"], "x": x, "y": y, "z": z, "dx": dx, "dz": dz})
    if not sieges:
        raise RuntimeError("Warforge refused the siege start")
    return sieges


def glide(name, points, seconds, hz=10):
    """Move a player along a polyline at a steady pace with repeated teleports (the recorder's own walk: Warforge's area
    toasts follow the recorded player's chunk, not the free camera)."""
    import math
    legs = list(zip(points, points[1:]))
    total = sum(math.dist(a, b) for a, b in legs) or 1.0
    steps = max(1, int(seconds * hz))
    for i in range(steps + 1):
        d = total * i / steps
        for a, b in legs:
            leg = math.dist(a, b)
            if d <= leg or (a, b) == legs[-1]:
                t = min(1.0, d / leg) if leg else 1.0
                x, y, z = (a[k] + (b[k] - a[k]) * t for k in range(3))
                yaw = math.degrees(math.atan2(-(b[0] - a[0]), b[2] - a[2]))
                cmd(f"tp {name} {x:.2f} {y:.2f} {z:.2f} {yaw:.1f} 10", must=False)
                break
            d -= leg
        time.sleep(1.0 / hz)


def spectate_at(target, distance=46, yaw=-45, pitch=35):
    """The neutral recorder hovers at the shot's camera so the chunks around the action are in the recording."""
    pose = warforge_camera.camera(target, distance, yaw, pitch)
    x, y, z = pose["position"]
    cmd("gamemode spectator SilentYeti69", must=False)
    cmd(f"tp SilentYeti69 {x:.2f} {y:.2f} {z:.2f} {pose['yaw']:.1f} {pose['pitch']:.1f}", must=False)


# ---- scene recipes -----------------------------------------------------------------------------------------------

def record_06(s, world):
    """A wide shot of WFBlue's base, a survival player digging at its wall (nothing), then three TNT on it (nothing)."""
    w = s["wall"]
    x0, y0, z0 = w["from"]
    x1, y1, z1 = w["to"]
    cx = (x0 + x1) // 2
    prepare_world(s)
    cmd(f"fill {x0} {y0} {z0} {x1} {y1} {z1} {w['block']}", must=False)   # "no blocks filled" when it is already whole
    cmd(f"fill {x0 - 2} {y0 - 1} {z0 - 6} {x1 + 2} {y0 - 1} {z0 + 3} minecraft:stone", must=False)
    attacker = "wf_s06a"
    with Take("S06") as take:
        take.wait(9)                                                       # establishing: the base, the wall, nothing yet
        take.mark("attacker-arrives")
        cmd(f"player {attacker} spawn at {cx} {y0} {z0 - 4} facing 0 0 in minecraft:overworld")
        time.sleep(2)
        cmd(f"give {attacker} minecraft:iron_pickaxe")
        cmd(f"player {attacker} look at {cx} {y0 + 1} {z0}")
        take.mark("attacker-digs")
        cmd(f"player {attacker} attack continuous")
        take.wait(11)
        cmd(f"player {attacker} stop")
        take.mark("attacker-stops")
        cmd(f"player {attacker} kill")
        take.wait(2)
        take.mark("tnt")
        for dx in (-1, 0, 1):
            cmd(f"summon minecraft:tnt {cx + dx} {y0} {z0 - 1} {{fuse:60}}")
        take.wait(3.5)
        take.mark("blast")
        take.wait(7)                                                        # the wall, still standing
    take.check()
    intact = cmd(f"execute if block {cx} {y0 + 1} {z0} {w['block'].replace('minecraft:', '')}")["success"]
    zipname = take.file
    save_log(zipname, take.beats)
    note("06", replay=zipname, beats=take.beats, wall_intact=intact, world=world, recorded=True)
    print("replay:", zipname, "| wall intact:", intact)
    return zipname


def carpet(name, action):
    return cmd(f"player {name} {action}", must=False)


def dig(name, blocks, seconds=1.6):
    """A survival player breaks the given blocks one after the other (look, hold attack, release)."""
    for x, y, z in blocks:
        carpet(name, f"look at {x + .5} {y + .5} {z + .5}")
        carpet(name, "attack continuous")
        time.sleep(seconds)
        carpet(name, "stop")


def record_18(sheet_, world):
    """Inside the siege zone the wall falls: the attacker digs into it, builds, and the squad's frag takes the rest."""
    reset_range(fire="off", digger="WF_A2")
    r = range_scene()["range"]["wall"]
    x0, y0, z0 = r["from"]
    wz = z0
    spectate_at((38, -58, 4))
    ai = ["WF_A1", "WF_A3", "WF_A4", "WF_D1", "WF_D2", "WF_D3", "WF_D4"]
    call("stage_bots", {"clear": True})
    register_bots(names=ai, fire="burst")
    with Take("S18", corpses_allowed=True) as take:
        take.wait(3)
        start_siege()
        take.mark("siege/start")
        take.wait(2)
        # the squad takes the north side of the wall; its AI picks cover and posture on the way
        for n, (x, z) in {"WF_A1": (44.5, -3.5), "WF_A4": (47.5, -1.5), "WF_A3": (50.5, -3.5)}.items():
            call("stage_bot", {"name": n, "mode": "advance", "anchor": [x, -60, z]})
        take.mark("squad/advance")
        cmd("tp wf_a2 37.5 -60 -1.5 0 10", must=False)
        cmd("item replace entity wf_a2 weapon.mainhand with minecraft:iron_pickaxe", must=False)
        take.wait(3)
        take.mark("dig")
        dig("wf_a2", [(36, y0 + 1, wz), (37, y0 + 1, wz), (38, y0 + 1, wz)])
        take.mark("dug")
        cmd("item replace entity wf_a2 weapon.mainhand with minecraft:cobblestone 16", must=False)
        for level in (-60.0, -59.0):                                    # two cobblestone blocks, one on the other
            carpet("wf_a2", f"look at 37.5 {level} 0.5")
            time.sleep(0.4)
            carpet("wf_a2", "use once")
            time.sleep(0.8)
        take.mark("build")
        take.wait(2)
        carpet("wf_a2", "kill")                                         # out of the blast, without a body
        take.wait(1)
        for dx in (-1, 0, 1):                                            # TNT: block-damaging, and legal inside the zone
            cmd(f"summon minecraft:tnt {38 + dx} {y0} {wz - 1} {{fuse:60}}")
        take.mark("tnt")
        take.wait(3.5)
        take.mark("blast")
        take.wait(8)
    take.check()
    zipname = take.file
    save_log(zipname, take.beats)
    end_siege()
    left = sum(1 for dx in range(0, 9) if cmd(f"execute if block {x0 + dx} {y0 + 1} {wz} stone_bricks", must=False)["success"])
    note("18", replay=zipname, beats=take.beats, wall_blocks_left_midrow=left, world=world, recorded=True)
    print("replay:", zipname, "| mid-row bricks left:", left, "of 9")
    return zipname


def record_19(sheet_, world):
    """Outside the inner zone the same dig and the same TNT do nothing: the defenders' other chunk stays protected."""
    reset_range(fire="off", digger="WF_A2")
    r = range_scene()["range"]["outer_wall"]
    x0, y0, z0 = r["from"]
    wz = z0
    spectate_at((30, -58, 4), distance=52)
    call("stage_bots", {"clear": True})
    register_bots(names=["WF_A1", "WF_A3", "WF_A4", "WF_D1", "WF_D2", "WF_D3", "WF_D4"], fire="burst")
    with Take("S19", corpses_allowed=True) as take:
        take.wait(3)
        start_siege()
        take.mark("siege/start")
        take.wait(2)
        for n, (x, z) in {"WF_A1": (30.5, -4.5), "WF_A4": (33.5, -2.5), "WF_A3": (28.5, -6.5)}.items():
            call("stage_bot", {"name": n, "mode": "advance", "anchor": [x, -60, z]})
        take.mark("squad/advance")
        cmd("tp wf_a2 21.5 -60 -1.5 0 10", must=False)
        cmd("item replace entity wf_a2 weapon.mainhand with minecraft:iron_pickaxe", must=False)
        take.wait(3)
        take.mark("dig")
        dig("wf_a2", [(20, y0 + 1, wz), (21, y0 + 1, wz), (22, y0 + 1, wz)], seconds=2.2)
        take.mark("dug")
        take.wait(1)
        carpet("wf_a2", "kill")
        take.wait(1)
        for dx in (-1, 0, 1):
            cmd(f"summon minecraft:tnt {21 + dx} {y0} {wz - 1} {{fuse:60}}")
        take.mark("tnt")
        take.wait(3.5)
        take.mark("blast")
        take.wait(7)
    take.check()
    zipname = take.file
    save_log(zipname, take.beats)
    end_siege()
    intact = all(cmd(f"execute if block {x} {y} {wz} stone_bricks", must=False)["success"]
                 for x in range(x0, x0 + 9) for y in range(y0, y0 + 4))
    note("19", replay=zipname, beats=take.beats, wall_intact=intact, world=world, recorded=True)
    print("replay:", zipname, "| outer wall fully intact:", intact)
    return zipname


def wait_near(name, pos, seconds, radius=5.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        for pl in call("stage_players"):
            if pl["name"].casefold() == name.casefold() and (pl["x"] - pos[0]) ** 2 + (pl["z"] - pos[2]) ** 2 < radius ** 2:
                return True
        time.sleep(0.4)
    return False


ATTACKERS = ["WF_A1", "WF_A2", "WF_A3", "WF_A4"]
DEFENDERS = ["WF_D1", "WF_D2", "WF_D3", "WF_D4"]


def finish_take(take, scene, world, **extra):
    take.check()
    save_log(take.file, take.beats)
    note(scene, replay=take.file, beats=take.beats, world=world, recorded=True, **extra)
    print("replay:", take.file)
    return take.file


def record_14(sheet_, world):
    """The squad walks to the enemy base and its officer puts the siege camp down in the chunk beside the claim."""
    reset_range(fire="off")
    camp = siege_camp()
    cx, cy, cz = camp["pos"]
    spectate_at((40, -58, 8), distance=60)
    cmd(f"give {camp['officer']} {camp['item']} 1", must=False)
    # two chunks short of the camp chunk, as the script asks
    for i, n in enumerate(ATTACKERS):
        cmd(f"tp {n} 22.5 -60 {2.5 + 4 * i} -90 0", must=False)
    with Take("S14") as take:
        take.wait(3)
        take.mark("squad/advance")
        for n, (x, z) in {"WF_A1": (cx - 2.5, cz - 2.0), "WF_A2": (cx - 4.5, cz + 2.5), "WF_A3": (cx - 6.5, cz - 4.5), "WF_A4": (cx - 7.5, cz + 5.5)}.items():
            call("stage_bot", {"name": n, "mode": "advance", "anchor": [x, -60, z]})
        arrived = wait_near(camp["officer"], camp["pos"], 40, radius=5.5)
        take.mark("officer/arrives")
        take.wait(1.5)
        try:
            call("stage_place", {"player": camp["officer"], "item": camp["item"], "x": cx, "y": cy, "z": cz})
        except RuntimeError:
            pass
        take.mark("camp/placed")
        take.wait(6)
    path = finish_take(take, "14", world, officer_arrived=arrived)
    try:
        call("stage_unclaim", {"x": cx, "y": cy, "z": cz})
    except RuntimeError:
        pass
    cmd(f"setblock {cx} {cy} {cz} air", must=False)
    return path


def record_17(sheet_, world):
    """The siege zones: a siege running with a real fight in it, so the borders can be flown over."""
    reset_range(fire="burst")
    for i, n in enumerate(ATTACKERS):                                    # in the zone when the siege starts
        cmd(f"tp {n} 51.5 -60 {1.5 + 4 * i} -90 0", must=False)
    spectate_at((46, -58, 8), distance=60)
    with Take("S17", corpses_allowed=True) as take:
        take.wait(2)
        start_siege()
        take.mark("siege/start")
        engage()
        fight(take, 22)
    end_siege()
    purge_corpses()
    return finish_take(take, "17", world)


def walk_away(names, anchor):
    """Leave the siege on foot: the squad AI follows a waypoint path at a run (an advance order stops to peek and bound)."""
    for i, n in enumerate(names):
        pl = next(p for p in call("stage_players") if p["name"].casefold() == n.casefold())
        x, z = pl["x"], pl["z"]
        ax, az = anchor[0] + 3 * i, anchor[1]
        way = [[x + (ax - x) * t / 4, -60, z + (az - z) * t / 4] for t in (1, 2, 3, 4)]
        call("stage_bot", {"name": n, "mode": "advance", "path": way, "anchor": way[-1], "sprint": True, "crouch": False,
                           "fire": "off"})


def record_22(sheet_, world):
    """Presence: the attackers all leave the siege and lose on the timer; in a second take the defenders leave and lose."""
    set_config(**{"Attacker_Desertion_Timer_[s]": 12, "Defender_Desertion_Timer_[s]": 12,
                  "Defender_Square_Chunk_Radius_From_Siege": 3})          # default 15 chunks: nobody could walk out of it on camera
    results = {}
    for label, leavers, far in (("attackers-leave", ATTACKERS, (50.5, -52.5)), ("defenders-leave", DEFENDERS, (44.5, -52.5))):
        reset_range(fire="off")
        spectate_at((46, -58, 8), distance=70)
        for i, n in enumerate(ATTACKERS):                                # the attackers are in the zone when the siege starts
            cmd(f"tp {n} 51.5 -60 {1.5 + 4 * i} -90 0", must=False)
        with Take("S22-" + label) as take:
            take.wait(2)
            start_siege()
            take.mark("siege/start")
            take.wait(6)
            walk_away(leavers, far)
            take.mark("leave")
            ended = False
            for _ in range(120):                                        # up to 60 s: the walk out of the zone, then the timer
                time.sleep(0.5)
                if not call("stage_sieges"):
                    ended = True
                    break
            take.mark("siege/end")
            take.wait(6)
        take.check()
        save_log(take.file, take.beats)
        results[label] = {"replay": take.file, "beats": take.beats, "siege_ended": ended}
        print(label, "->", take.file, "| siege ended:", ended)
        end_siege()
    note("22", takes=results, world=world, recorded=True, replay=results["attackers-leave"]["replay"])
    restore_config()
    return results


def engage():
    """Everyone fights for real: both sides fire, the attackers push toward the citadel and the defenders hold and answer
    (no soldiers standing idle while a siege runs)."""
    set_fire(ATTACKERS + DEFENDERS, "burst")
    for i, n in enumerate(ATTACKERS):
        call("stage_bot", {"name": n, "mode": "advance", "anchor": [46.5, -60, 2.5 + 4 * i]})


def record_result(scene, label, outcome, sheet_, world):
    """A siege that ends by an operator's terminate (off camera), after a real fight."""
    reset_range(fire="burst")
    for i, n in enumerate(ATTACKERS):                                    # in the zone when the siege starts
        cmd(f"tp {n} 51.5 -60 {1.5 + 4 * i} -90 0", must=False)
    spectate_at((46, -58, 8), distance=48)
    with Take(label, corpses_allowed=True) as take:
        take.wait(2)
        start_siege()
        take.mark("siege/start")
        engage()
        fight(take, 16)
        cx, cz = siege_target_chunk()
        cmd(f'f siege terminate {cx} {cz} "minecraft:overworld" {outcome}', must=False)
        take.mark("siege/end")
        set_fire(ATTACKERS + DEFENDERS, "off")
        fight(take, 9)
    purge_corpses()
    return finish_take(take, scene, world, outcome=outcome)


MOMENTUM = ["0=01:00", "1=00:40", "2=00:25"]     # filming round lengths: the second siege shows a shorter bar


def record_24(sheet_, world):
    """Attackers win WFBlue's chunk (an operator's terminate), then the same attackers siege WFGreen with the momentum
    they just earned: the round timer on the bar is shorter the second time."""
    global EXTRAS
    EXTRAS = True
    set_config(SiegeMomentumMultipliers=MOMENTUM)
    reset_range()
    start_siege()                                                        # off camera: a lost siege zeroes the attackers' momentum
    time.sleep(2)
    end_siege("LOSE")
    reset_range()
    green = camp_for("WFGreen")
    spectate_at((46, -58, 8), distance=48)
    with Take("S24", corpses_allowed=True) as take:
        take.wait(2)
        start_siege()
        take.mark("siege/start")
        engage()
        fight(take, 10)                                                  # the bar at the full round, in a real fight
        cx, cz = siege_target_chunk()
        cmd(f'f siege terminate {cx} {cz} "minecraft:overworld" WIN', must=False)
        take.mark("siege/win")
        take.wait(7)
        spectate_at((46, -58, 88), distance=48)
        take.wait(2)
        start_siege(green)
        take.mark("siege2/start")
        fight(take, 10)                                                  # the shorter round
        gx, gz = siege_target_chunk(green)
        cmd(f'f siege terminate {gx} {gz} "minecraft:overworld" NEUTRAL', must=False)
        take.mark("siege2/end")
        take.wait(2)
    return finish_take(take, "24", world, outcome="WIN then momentum")


def record_25(sheet_, world):
    """Defenders win."""
    return record_result("25", "S25", "LOSE", sheet_, world)


def fight(take, seconds):
    """Let the shooting run; corpses stay a moment (a kill reads better with the body) and are then cleared."""
    seen = None
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        time.sleep(0.5)
        if corpses():
            seen = seen or time.monotonic()
            if time.monotonic() - seen > 2.5:
                purge_corpses()
                seen = None
        else:
            seen = None


def set_fire(names, mode):
    for n in names:
        call("stage_bot", {"name": n, "fire": mode})


def record_21(sheet_, world):
    """The score bar: the attackers shoot (kills move it one way), the defenders shoot back (the other way), then nobody
    fires and the short round's timer moves it without a kill."""
    set_config(SiegeMomentumMultipliers=["0=00:50", "1=00:40"])
    reset_range(fire="off")
    spectate_at((46, -59, 8), distance=34, yaw=-75, pitch=40)
    for i, n in enumerate(ATTACKERS):                                    # the attackers are in the zone when the siege starts
        cmd(f"tp {n} 51.5 -60 {1.5 + 4 * i} -90 0", must=False)
    with Take("S21", corpses_allowed=True) as take:
        take.wait(2)
        start_siege()
        take.mark("siege/start")
        take.wait(4)
        set_fire(ATTACKERS, "burst")
        take.mark("attackers/fire")
        fight(take, 14)
        set_fire(ATTACKERS, "off")
        set_fire(DEFENDERS, "burst")
        take.mark("defenders/fire")
        fight(take, 14)
        set_fire(DEFENDERS, "off")
        take.mark("quiet")
        fight(take, 26)                                                  # the round ends on the timer
        for _ in range(60):                                              # and the siege with it, or the operator ends it
            if not call("stage_sieges"):
                break
            time.sleep(0.5)
        take.mark("round/end")
        take.wait(4)
    purge_corpses()
    return finish_take(take, "21", world)


def record_26(sheet_, world):
    """The squad walks from its own citadel to the front, on foot."""
    reset_range(fire="off")
    spectate_at((-2, -58, 8), distance=60, yaw=0, pitch=25)
    with Take("S26") as take:
        take.wait(3)
        take.mark("squad/leaves")
        for i, n in enumerate(ATTACKERS):
            pl = next(p for p in call("stage_players") if p["name"].casefold() == n.casefold())
            x, z = pl["x"], pl["z"]
            gx, gz = 22.5 + 2 * i, 2.5 + 4 * i
            way = [[x + (gx - x) * k / 6, -60, z + (gz - z) * k / 6] for k in range(1, 7)]
            call("stage_bot", {"name": n, "mode": "advance", "path": way, "anchor": way[-1], "sprint": False, "crouch": False,
                               "fire": "off"})
        arrived = wait_near(ATTACKERS[0], (22.5, -60, 2.5), 45, radius=5.0)
        take.mark("arrived")
        take.wait(3)
    return finish_take(take, "26", world, arrived=arrived)


FOB_AT = (-8, -60, 7)                  # the centre of chunk (-1, 0)'s FOB structure


def clear_fob():
    x, y, z = FOB_AT
    cmd(f"setblock {x} {y} {z} air", must=False)                           # the FOB block going removes the registered FOB
    cmd(f"fill {x - 4} {y} {z - 3} {x + 3} {y} {z + 4} air", must=False)
    repair_floor(-24, -14, 0, 20)


def record_27(sheet_, world):
    """An officer sets down a FOB and names it; with a siege running another attacker warps to it (10 s)."""
    clear_fob()
    reset_range(fire="off", digger=["WF_A1", "WF_A2"])               # WF_A1 and WF_A2 stay a plain player: the AI would step and cancel the warp
    officer = siege_camp()["officer"]
    x, y, z = FOB_AT
    cmd(f"give {officer} warforge:fobblock 1", must=False)
    cmd(f"tp {officer} {x - 2.5} {y} {z - 2.5}", must=False)
    spectate_at((-19, -58, 7), distance=40, yaw=0, pitch=35)
    with Take("S27") as take:
        take.wait(2)
        try:
            call("stage_place", {"player": officer, "item": "warforge:fobblock", "x": x, "y": y, "z": z})
        except RuntimeError:
            pass
        take.mark("fob/placed")
        take.wait(3)
        cmd('f fob establish "Forward Base"', actor=officer)
        take.mark("fob/established")
        take.wait(4)
        start_siege()                                                    # off the FOB: the officer goes to the camp
        take.mark("siege/start")
        take.wait(3)
        cmd("f fob warp", must=False, actor="WF_A2")
        take.mark("warp/start")
        take.wait(13)                                                    # 200 ticks, then the arrival
        take.mark("warp/arrived")
        take.wait(4)
    path = finish_take(take, "27", world)
    end_siege()
    clear_fob()
    return path


VEIN_ROW = [("warforge.veins.iron", "POOR"), ("warforge.veins.iron", "FAIR"), ("warforge.veins.iron", "RICH"),
            None, ("warforge.veins.copper", "RICH")]                    # chunks (0..4, -10): poor, normal, rich, empty, rich copper
VEIN_Z = -10


def record_28(sheet_, world):
    """Walking along a row of chunks with their veins set by command: the vein indicator at the top of the screen."""
    for cx, vein in enumerate(VEIN_ROW):
        if vein:
            cmd(f"f vein set {vein[0]} {vein[1]} at {cx} {VEIN_Z}")
        else:
            cmd(f"f vein clear at {cx} {VEIN_Z}")
    call("stage_bots", {"clear": True})                                   # no leftover fight from the previous scene
    end_siege()
    purge_corpses()
    prepare_world(sheet())
    z = VEIN_Z * 16 + 8
    cmd("gamemode spectator SilentYeti69", must=False)
    cmd(f"tp SilentYeti69 -20 -58 {z} -90 20", must=False)
    time.sleep(3)
    with Take("S28") as take:
        cmd("f reload", must=False)                                       # resends the vein table to the recorded player: a replay does not hold the login sync
        take.wait(3)
        take.mark("walk/start")
        glide("SilentYeti69", [(-20.0, -58, z), (-2.0, -58, z)], 4.5)
        take.mark("walk/enter")
        for k in range(len(VEIN_ROW)):
            cmd("f reload", must=False)                                  # a seek drops the login sync: the vein table goes out again just before each chunk
            end_x = 16.0 * k + 14.0 if k < len(VEIN_ROW) - 1 else 79.0
            glide("SilentYeti69", [(16.0 * k - 2.0, -58, z), (end_x, -58, z)], 4.0)
        take.mark("walk/end")
        take.wait(3)
    return finish_take(take, "28", world)


RECORD = {"06": record_06, "14": record_14, "17": record_17, "18": record_18, "19": record_19, "22": record_22, "24": record_24, "25": record_25,
          "21": record_21, "26": record_26, "27": record_27, "28": record_28}

# Shots: (name, from beat + s, to beat + s, framing at start, framing at end) with framing = (target, distance, yaw, pitch)
SHOTS = {
    "06": [
        ("base", "start", 0.5, "attacker-digs", 0.0, ("wide", 0), ("wide", 0)),
        ("dig", "attacker-digs", 0.0, "attacker-stops", 0.0, ("wall", 0), ("wall", 0)),
        ("blast", "tnt", 0.0, "end", 0.0, ("wall", 0), ("wall", 0)),
    ],
    # Warforge's area toast ("Entering WFBlue") fires when the replay camera crosses into a claim: every opening shot starts
    # outside the defenders' land and pushes in.
    "14": [
        ("approach", "squad/advance", 0.0, "officer/arrives", -3.0, ("approach-out", 0), ("approach", 0)),
        ("placement", "officer/arrives", -3.0, "end", 0.0, ("camp", 0), ("camp", 0)),
    ],
    "17": [("zones", "siege/start", 0.5, "end", 0.0, ("approach-out", 0), ("top", 0))],
    "18": [
        ("approach", "start", 1.0, "dig", -1.0, ("outside", 0), ("wide", 0)),
        ("dig", "dig", -1.0, "dug", 1.0, ("wall", 0), ("wall", 0)),
        ("build and blast", "dug", 0.0, "end", 0.0, ("wall", 0), ("wall", 0)),
    ],
    "19": [
        ("approach", "start", 1.0, "dig", -1.0, ("outside", 0), ("wide", 0)),
        ("dig", "dig", -1.0, "dug", 1.0, ("outer", 0), ("outer", 0)),
        ("blast", "dug", 0.0, "end", 0.0, ("outer", 0), ("outer", 0)),
    ],
    "22a": [("attackers leave", "siege/start", 0.0, "end", 0.0, ("result-out", 0), ("leave", 0))],
    "22b": [("defenders leave", "siege/start", 0.0, "end", 0.0, ("result-out", 0), ("leave", 0))],
    "24": [("attackers win", "siege/start", 0.0, "siege/win", 7.0, ("result-out", 0), ("result", 0)),
           ("second siege", "siege2/start", -1.0, "end", 0.0, ("green-out", 0), ("green", 0))],
    "25": [("defenders win", "siege/start", 0.0, "end", 0.0, ("result-out", 0), ("result", 0))],
    "21": [("fight", "siege/start", 0.0, "quiet", 34.0, ("fight", 0), ("fight", 0))],
    "26": [("walk", "squad/leaves", -1.0, "arrived", 3.0, ("walk-start", 0), ("walk-end", 0))],
    "27": [("fob", "start", 0.0, "end", 0.0, ("fob", 0), ("fob", 0))],
    "28": [("walk", "walk/enter", -0.5, "walk/end", 1.0, ("vein-start", 0), ("vein-end", 0))],
}
# what each shot list is rendered from: scene -> (tracker scene, replay key), and whether the HUD stays (the siege bar)
PLAN = {"06": ("06", None, False), "14": ("14", None, False), "17": ("17", None, False), "18": ("18", None, False),
        "19": ("19", None, False), "22a": ("22", "attackers-leave", False), "22b": ("22", "defenders-leave", False),
        "24": ("24", None, False), "25": ("25", None, False),
        "21": ("21", None, False), "26": ("26", None, False), "27": ("27", None, False), "28": ("28", None, False)}      # third: hide the GUI. False everywhere: the Warforge siege bar, panels and toasts are part of the video
TITLES = {"06": "Warforge Showcase - 06 protected wall then TNT", "14": "Warforge Showcase - 14 siege camp placed",
          "17": "Warforge Showcase - 17 siege zones flyover", "18": "Warforge Showcase - 18 inside the zone wall falls",
          "19": "Warforge Showcase - 19 outside the zone still protected", "22a": "Warforge Showcase - 22 attackers leave",
          "22b": "Warforge Showcase - 22 defenders leave", "24": "Warforge Showcase - 24 attackers win then momentum",
          "25": "Warforge Showcase - 25 defenders win", "21": "Warforge Showcase - 21 the score bar",
          "26": "Warforge Showcase - 26 walking to the fight", "27": "Warforge Showcase - 27 FOB set up and warp",
          "28": "Warforge Showcase - 28 veins"}


def frame_for(s, key, yaw=None, pitch=None):
    f = s["framing"][key]
    return (tuple(f["target"]), f["distance"], f.get("yaw", s["yaw"]) if yaw is None else yaw,
            f.get("pitch", s["pitch"]) if pitch is None else pitch)


STATES = GAME / "flashback" / "editor_states"


def hide_clutter(replay):
    """Flashback keeps 'Render Nametags' and 'Hide All Spectators' per replay in its editor state. Set them (nametags off, the
    recorder's spectator head hidden) before the replay is opened; a replay that is open right now keeps its in-memory copy."""
    import zipfile
    with zipfile.ZipFile(GAME / "flashback" / "replays" / replay) as z:
        uuid = json.loads(z.read("metadata.json"))["uuid"]
    path = STATES / f"{uuid}.json"
    if not path.exists():                                               # a replay never opened has no state yet: start from a patched copy of another one
        donors = sorted((p for p in STATES.glob("*.json")), key=lambda p: p.stat().st_mtime, reverse=True)
        if not donors:
            return False
        path.write_text(donors[0].read_text())
    state = json.loads(path.read_text())
    if not state["replayVisuals"].get("renderNametags", True) is False or not state.get("hideAllSpectators"):
        state["replayVisuals"]["renderNametags"] = False
        state["hideAllSpectators"] = True
        path.write_text(json.dumps(state, indent=2))
    return True


def wait_replay(timeout=240):
    end = time.time() + timeout
    while time.time() < end:
        st = status(PORT)
        fb = st["flashback"]
        if fb.get("inReplay") and fb.get("totalTicks", 0) > 0 and st["levelLoaded"] and st["screen"] == "none":
            return fb
        time.sleep(2)
    raise RuntimeError("timed out waiting for the replay")


def wait_export(timeout=900):
    end = time.time() + timeout
    time.sleep(2)
    while time.time() < end:
        if not status(PORT)["flashback"].get("exporting"):
            return
        time.sleep(2)
    raise RuntimeError("timed out waiting for the export")


def render(key, replay=None, clean=True):
    """Render plan {@code key} (a scene, or 22a / 22b): open its replay, frame the shots, export to the archive."""
    s = sheet()
    scene, take, clean_plan = PLAN[key]
    entry = tracker().get(scene, {})
    replay = replay or (entry["takes"][take]["replay"] if take else entry.get("replay"))
    if not replay:
        raise RuntimeError(f"no recorded replay for {key}; record it first")
    st = status(PORT)
    if not st["flashback"].get("inReplay"):
        if st["levelLoaded"]:
            call("close_stage_world")
            time.sleep(5)
    if status(PORT)["flashback"].get("replay") != replay:
        hide_clutter(replay)
        call("open_replay", {"name": replay})
    fb = wait_replay()
    beats = json.loads((GAME / "flashback" / "replays" / f"{replay}.take.json").read_text())
    parts = []
    out_dir = ARCHIVE / "Showcase scenes" / f"scene {scene}"
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, b0, s0, b1, s1, f0, f1 in SHOTS[key]:
        start = max(0, int(beats[b0] + s0 * TPS))
        end = min(fb["totalTicks"], int(beats[b1] + s1 * TPS))
        if end - start < TPS:
            continue
        pose0, pose1 = frame_for(s, f0[0]), frame_for(s, f1[0])
        warforge_camera.frame(PORT, *pose0, start, end, to=pose1 if pose1 != pose0 else None)
        target = out_dir / f"{key} {name}.mp4"
        n = 2
        while target.exists():
            target = out_dir / f"{key} {name} take{n}.mp4"
            n += 1
        print(f"  exporting {key} / {name}: ticks {start}..{end} -> {target.name}", flush=True)
        call("export_video", {"file": str(target), "start_tick": start, "end_tick": end, "width": 1920, "height": 1080,
                              "record_audio": True, "hide_gui": clean and clean_plan})
        wait_export()
        parts.append(target)
    note(scene, **{f"shots_{key}": [str(p) for p in parts], f"rendered_{key}": time.strftime("%Y-%m-%d %H:%M:%S")})
    return parts


def join(scene, parts):
    """Concatenate the shots into one clip next to them; stream copy."""
    out = parts[0].parent / f"{TITLES.get(scene, 'Warforge Showcase - scene ' + scene)}.mp4"
    n = 2
    while out.exists():
        out = out.with_name(f"{out.stem.split(' take')[0]} take{n}.mp4")
        n += 1
    listing = parts[0].parent / "_join.txt"
    listing.write_text("".join(f"file '{p}'\n" for p in parts))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy",
                    str(out)], check=True)
    listing.unlink()
    note(scene, clip=str(out))
    return out


def table():
    data = tracker()
    rows = ["| # | Scene | Recorder | Automated here | Status |", "|---|---|---|---|---|"]
    for n, (title, rec, auto) in SCENES.items():
        e = data.get(n, {})
        state = "clip made" if e.get("clip") else "rendered" if e.get("rendered") else "recorded" if e.get("recorded") else ""
        rows.append(f"| {n} | {title} | {rec} | {'yes' if auto else 'no'} | {state} |")
    return "\n".join(rows)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("action", choices=["list", "status", "record", "render"])
    ap.add_argument("scene", nargs="?")
    ap.add_argument("--replay")
    ap.add_argument("--world", default="")
    ap.add_argument("--hud", action="store_true", help="export with the Warforge HUD instead of a clean frame")
    a = ap.parse_args()
    if a.action in ("list", "status"):
        print(table())
        return
    scene = a.scene.zfill(2) if a.scene[:1].isdigit() and len(a.scene) <= 2 else a.scene
    if a.action == "record":
        if scene not in RECORD:
            sys.exit(f"scene {scene} has no recipe yet")
        record = RECORD[scene]
        try:                                                            # a won siege disbands the defender: re-founding needs no cooldown
            set_config(Faction_Rejoin_Cooldown_Minutes=0, Enable_Citadel_Upgrade_System=False, **floor_shield())
            record(sheet(), a.world)
        finally:
            restore_config()
    else:
        for key in ([scene] if scene in PLAN else [k for k in PLAN if k.startswith(scene)]):
            parts = render(key, a.replay, clean=not a.hud)
            if parts:
                print("clip:", join(key, parts), flush=True)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, KeyError, OSError) as error:
        sys.exit(f"{type(error).__name__}: {error}")
