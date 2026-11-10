#!/usr/bin/env python3
"""Warforge B-roll: long cinematic takes on the checker range (plan: Warforge Archive/Notes/showcase-capture/broll-plan.md).

  broll.py record B1        stage 8v8 in the loaded range world and save one native replay (minutes long)
  broll.py render B1        open the replay and export every camera pass for the take (clean frame, audio on, 1080p60)

Reuses showcase_scene.py (range reset, Take, corpse cleanup, AI orders). Every take is clean: no HUD, no nametags, no
spectator head. Corpses stay at most 2.5 s after a kill (fight() in showcase_scene).
"""
import json
import subprocess
import sys
import time

import showcase_scene as s
import warforge_camera
import warforge_stage
from ma_mcp import status, tool

N = 8                                                    # soldiers per side
A_GUNS = ["vics:akm", "vics:aks74u", "vics:akm74s", "vics:pkm"]
D_GUNS = ["vics:pkp", "vics:akm74s", "vics:asval", "vics:malyuk"]
ATT = [f"WF_A{i + 1}" for i in range(N)]
DEF = [f"WF_D{i + 1}" for i in range(N)]


def cast8():
    """The range cast grown to N per side: same factions, kits and armour, more soldiers on a line."""
    out = []
    for faction in s.range_scene()["factions"]:
        side, tag, guns, x = (("A", "A", A_GUNS, -30.5) if faction["side"] == "A" else ("D", "D", D_GUNS, 44.5))
        actors = [{"name": f"WF_{tag}{i + 1}", "position": [x, -60, -13.5 + 4 * i], "gun": guns[i % len(guns)]} for i in range(N)]
        out.append({**faction, "actors": actors})
    return out


_reset = s.reset_range


def reset_fresh(*args, **kwargs):
    """Leftover soldiers from the last take are still fighting and die mid-reset: dismiss them all first, setup respawns them."""
    for n in ATT + DEF:
        s.cmd(f"player {n} dismiss", must=False)
    time.sleep(2)
    for attempt in range(5):                              # a soldier respawned with its old wounds can die before the stage tp: spawn again
        try:
            return _reset(*args, **kwargs)
        except RuntimeError as error:
            if "No entity was found" not in str(error) or attempt == 4:
                raise
            print("  reset: a soldier died during staging; retrying", flush=True)
            time.sleep(3)


s.reset_range = reset_fresh


# ---- respawn guard: a soldier that respawns carries its old WFMedical wounds (1 hp) and dies again at once ----------------
import threading

SPAWNS = [(-30.5, 8.5), (46.5, 12.5), (306.5, 12.5), (352.5, 14.5)]     # range spawns, then the city's (attackers, defenders)


def _in_shelter(p):
    return any((p["x"] - x) ** 2 + (p["z"] - z) ** 2 <= 8.0 ** 2 for x, z in SPAWNS)


class Guard(threading.Thread):
    """While a take runs: every soldier standing in a spawn shelter is fully healed, its wounds cleared, and given a few
    seconds of resistance so it leaves the shelter alive."""
    daemon = True

    def __init__(self):
        super().__init__()
        self.stop = threading.Event()
        self.last = {}

    def run(self):
        while not self.stop.wait(1.0):
            try:
                for p in s.call("stage_players"):
                    n = p["name"]
                    if not n.lower().startswith("wf_") or not _in_shelter(p):
                        continue
                    if time.monotonic() - self.last.get(n, 0) < 4.0:
                        continue
                    self.last[n] = time.monotonic()
                    s.cmd(f"wfmedical reset {n}", must=False)
                    s.cmd(f"effect give {n} minecraft:instant_health 1 10 true", must=False)
                    s.cmd(f"effect give {n} minecraft:resistance 8 3 true", must=False)
            except Exception:
                pass


_enter, _exit = s.Take.__enter__, s.Take.__exit__


def _take_enter(self):
    result = _enter(self)
    self.guard = Guard()
    self.guard.start()
    return result


def _take_exit(self, *a):
    getattr(self, "guard", None) and self.guard.stop.set()
    return _exit(self, *a)


s.Take.__enter__, s.Take.__exit__ = _take_enter, _take_exit
s.cast_factions = cast8                                  # reset_range, register_bots and the stage helpers all read the cast here
s.ATTACKERS, s.DEFENDERS = ATT, DEF


REGION = (-42, -60, -20, 58, -56, 24)                    # x0 y0 z0 x1 y1 z1 of the field (20k blocks: one fill)
SPAWN_A, SPAWN_D = (-30, 8), (46, 12)                    # the spawn points of the range cast (x, z)
RANGE_AI = 55                                            # soldiers only engage inside this many blocks: no shooting from spawn to spawn


def clear_field():
    x0, y0, z0, x1, y1, z1 = REGION
    s.cmd(f"fill {x0} {y0} {z0} {x1} {y1} {z1} minecraft:air", must=False)


def bunker(cx, cz, solid):
    """A walled spawn shelter: four walls 5 high round the spawn point; the side facing the enemy is solid, the far side has
    a 4-wide gap, so nobody spawns in the open and the enemy has no line of sight in."""
    x0, x1, z0, z1 = cx - 5, cx + 5, cz - 6, cz + 6
    blk = "minecraft:stone_bricks"
    s.cmd(f"fill {x0} -60 {z0} {x1} -56 {z0} {blk}", must=False)
    s.cmd(f"fill {x0} -60 {z1} {x1} -56 {z1} {blk}", must=False)
    s.cmd(f"fill {x0} -60 {z0} {x0} -56 {z1} {blk}", must=False)
    s.cmd(f"fill {x1} -60 {z0} {x1} -56 {z1} {blk}", must=False)
    gx = x0 if solid == "east" else x1                       # the gap is on the side away from the enemy
    s.cmd(f"fill {gx} -60 {cz - 2} {gx} -56 {cz + 1} minecraft:air", must=False)


def obstacles(seed=5):
    """Dense cover across the field: wall runs, pillars and container blocks, never across the spawn shelters."""
    import random
    rng = random.Random(seed)
    for _ in range(36):
        x, z = rng.randint(-20, 40), rng.randint(-16, 20)
        if abs(x - SPAWN_A[0]) < 14 and abs(z - SPAWN_A[1]) < 10 or abs(x - SPAWN_D[0]) < 14 and abs(z - SPAWN_D[1]) < 10:
            continue
        kind = rng.choice(("wall", "wall", "pillar", "box"))
        if kind == "wall":
            ln, h = rng.randint(3, 7), rng.choice((1, 2, 2, 3))
            if rng.random() < 0.5:
                s.cmd(f"fill {x} -60 {z} {x + ln} {-60 + h - 1} {z} minecraft:stone_bricks", must=False)
            else:
                s.cmd(f"fill {x} -60 {z} {x} {-60 + h - 1} {z + ln} minecraft:stone_bricks", must=False)
        elif kind == "pillar":
            s.cmd(f"fill {x} -60 {z} {x + 1} -57 {z + 1} minecraft:smooth_stone", must=False)
        else:
            s.cmd(f"fill {x} -60 {z} {x + 3} -59 {z + 1} minecraft:gray_concrete", must=False)


def cover():
    bunker(*SPAWN_A, "east")
    bunker(*SPAWN_D, "west")
    obstacles()


def clear_cover():
    clear_field()


def engage_range(names=None):
    """Fight orders for the line: every soldier engages inside RANGE_AI and holds its lane (the cast's own anchors are the
    spawn shelters, which would have them sit inside the walls)."""
    for n in names or ATT + DEF:
        i = int(n[4:]) - 1
        if n.startswith("WF_A"):
            order = {"name": n, "range": RANGE_AI, "mode": "hold", "anchor": [-8.5, -60, -13.5 + 4 * i]}
        else:
            order = {"name": n, "range": RANGE_AI, "mode": "hold", "anchor": [36.5, -60, -13.5 + 4 * i]}
        s.call("stage_bot", order)


def record_b1(world=""):
    """Open-field assault: the attackers advance in three bounds against a defending line; smoke and MG as the roles give."""
    s.reset_range(fire="burst")
    clear_cover()
    cover()
    for i, n in enumerate(ATT):
        s.cmd(f"tp {n} -12.5 -60 {-13.5 + 4 * i} -90 0", must=False)
    for i, n in enumerate(DEF):
        s.cmd(f"tp {n} 36.5 -60 {-13.5 + 4 * i} 90 0", must=False)
    s.spectate_at((12, -58, 0), distance=60, yaw=0, pitch=45)
    s.set_fire(ATT + DEF, "burst")
    engage_range()
    with s.Take("B1", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        for bound, x in enumerate((8, 20, 31), start=1):
            for i, n in enumerate(ATT):
                s.call("stage_bot", {"name": n, "mode": "advance", "anchor": [x + (i % 2), -60, -13.5 + 4 * i],
                                     "sprint": True, "crouch": True, "fire": "burst"})
            take.mark(f"bound{bound}")
            s.fight(take, 45)
        take.mark("final")
        s.fight(take, 40)
    s.purge_corpses()
    clear_cover()
    return s.finish_take(take, "B1", world)


def line_up(att_x=-12.5, def_x=36.5):
    for i, n in enumerate(ATT):
        s.cmd(f"tp {n} {att_x} -60 {-13.5 + 4 * i} -90 0", must=False)
    for i, n in enumerate(DEF):
        s.cmd(f"tp {n} {def_x} -60 {-13.5 + 4 * i} 90 0", must=False)


def bounds(take, xs, seconds, lanes=None):
    """The attackers advance bound by bound toward each x, fighting as they go."""
    for bound, x in enumerate(xs, start=1):
        for i, n in enumerate(lanes or ATT):
            s.call("stage_bot", {"name": n, "mode": "advance", "anchor": [x + (i % 2), -60, -13.5 + 4 * ATT.index(n)],
                                 "sprint": True, "crouch": True, "fire": "burst", "range": RANGE_AI})
        take.mark(f"bound{bound}")
        s.fight(take, seconds)


def finish_b(take, key, world, **extra):
    s.purge_corpses()
    return s.finish_take(take, key, world, **extra)


def record_b3(world=""):
    """Siege assault: the wall is breached with TNT and the squad pushes through the gap toward the citadel."""
    s.reset_range(fire="off")
    clear_cover()
    s.build_walls()                                                      # the breach target; the field's cover goes round it
    cover()
    line_up(att_x=14.5, def_x=44.5)
    s.spectate_at((38, -58, 0), distance=50, yaw=0, pitch=40)
    engage_range()
    with s.Take("B3", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        s.start_siege()                                                  # the officer must be alive and unshot: fire only after
        take.mark("siege")
        s.set_fire(ATT + DEF, "burst")
        bounds(take, (24, 30), 40)
        for dx in (-1, 0, 1):                                            # inside the zone the TNT takes the wall
            s.cmd(f"summon minecraft:tnt {38 + dx} -57 1 {{fuse:60}}", must=False)
        take.mark("tnt")
        s.fight(take, 6)
        take.mark("breach")
        bounds(take, (38, 42), 45)
        take.mark("final")
        s.fight(take, 30)
    s.end_siege()
    s.repair_floor()
    s.cmd("fill 30 -60 -3 44 -56 1 minecraft:air replace minecraft:cobblestone", must=False)
    s.build_walls()
    return finish_b(take, "B3", world)


def record_b4(world=""):
    """B1 at night: muzzle flashes, tracers, headlamps."""
    s.reset_range(fire="burst")
    clear_cover()
    cover()
    s.cmd("time set 18000")
    s.cmd("gamerule doDaylightCycle false")
    line_up()
    s.spectate_at((12, -58, 0), distance=50, yaw=0, pitch=40)
    s.set_fire(ATT + DEF, "burst")
    engage_range()
    with s.Take("B4", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        bounds(take, (8, 20, 31), 45)
        take.mark("final")
        s.fight(take, 40)
    clear_cover()
    s.cmd("time set 6000")
    return finish_b(take, "B4", world)


def record_b5(world=""):
    """Flank and counter-attack: four pin from the front, four swing around the north, the defenders counter."""
    s.reset_range(fire="burst")
    clear_cover()
    cover()
    line_up()
    s.spectate_at((14, -58, 0), distance=55, yaw=0, pitch=42)
    s.set_fire(ATT + DEF, "burst")
    engage_range()
    pin, flank = ATT[:4], ATT[4:]
    with s.Take("B5", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        for i, n in enumerate(pin):                                      # the pinning half goes to the first cover and holds
            s.call("stage_bot", {"name": n, "mode": "hold", "anchor": [7 + (i % 2), -60, -13.5 + 4 * i], "fire": "burst"})
        for i, n in enumerate(flank):                                    # the flank runs the north edge, then turns in
            z0 = -13.5 + 4 * (i + 4)
            way = [[-4, -60, z0 + 6], [14, -60, z0 + 14], [30, -60, z0 + 16], [34, -60, z0 + 6]]
            s.call("stage_bot", {"name": n, "mode": "advance", "path": way, "anchor": way[-1], "sprint": True,
                                 "crouch": False, "fire": "burst"})
        take.mark("pin")
        s.fight(take, 70)
        take.mark("counter")
        for i, n in enumerate(DEF):                                      # the defenders push out
            s.call("stage_bot", {"name": n, "mode": "advance", "anchor": [24 + (i % 2), -60, -13.5 + 4 * i], "sprint": True,
                                 "fire": "burst"})
        s.fight(take, 60)
        take.mark("final")
        s.fight(take, 40)
    clear_cover()
    return finish_b(take, "B5", world)


def patrol(names, loops, seconds, take, base_z=0.0, x0=-20, x1=40):
    """A squad that keeps moving: walks east and back along a lane each leg (no soldier standing idle)."""
    end = time.monotonic() + seconds
    east = True
    while time.monotonic() < end:
        for i, n in enumerate(names):
            way = [[x0 + (x1 - x0) * k / 4 if east else x1 - (x1 - x0) * k / 4, -60, base_z + 3 * i] for k in range(1, 5)]
            s.call("stage_bot", {"name": n, "mode": "advance", "path": way, "anchor": way[-1], "sprint": False,
                                 "crouch": False, "fire": "off"})
        east = not east
        s.fight(take, min(30, max(1, end - time.monotonic())))


def record_c1(world=""):
    """A squad on patrol at golden hour; the camera orbits it."""
    s.reset_range(fire="off")
    clear_cover()
    s.cmd("time set 12500")
    for i, n in enumerate(ATT[:6]):
        s.cmd(f"tp {n} {-20 + 2 * i} -60 {-4 + 3 * i} -90 0", must=False)
    s.spectate_at((10, -58, 0), distance=40, yaw=0, pitch=30)
    with s.Take("C1") as take:
        take.wait(3)
        take.mark("start")
        patrol(ATT[:6], 4, 120, take, base_z=-6)
    s.cmd("time set 6000")
    return finish_b(take, "C1", world)


def record_c2(world=""):
    """The siege zones with a slow fight in them, flown over from high up (the long version of scene 17)."""
    s.reset_range(fire="off")
    clear_cover()
    for i, n in enumerate(ATT):
        s.cmd(f"tp {n} 51.5 -60 {-13.5 + 4 * i} -90 0", must=False)
    s.spectate_at((46, -58, 8), distance=60)
    engage_range()
    with s.Take("C2", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        s.start_siege()                                                  # before anyone fires: the officer must live
        s.engage()
        s.fight(take, 120)
    s.end_siege()
    return finish_b(take, "C2", world)


def record_c3(world=""):
    """Dawn over the plain: the time of day runs from 23000 to 1000 under a fixed wide shot, a patrol crossing it."""
    s.reset_range(fire="off")
    clear_cover()
    s.cmd("gamerule doDaylightCycle false")
    for i, n in enumerate(ATT[:4]):
        s.cmd(f"tp {n} {-20 + 2 * i} -60 {3 * i} -90 0", must=False)
    s.spectate_at((10, -58, 0), distance=70, yaw=0, pitch=25)
    with s.Take("C3") as take:
        take.wait(3)
        take.mark("start")
        end = time.monotonic() + 120
        t0 = time.monotonic()
        while time.monotonic() < end:
            frac = (time.monotonic() - t0) / 120
            s.cmd(f"time set {int((23000 + 2000 * frac) % 24000)}", must=False)
            if int(time.monotonic() - t0) % 30 == 0:
                patrol(ATT[:4], 1, 2, take, base_z=0)
            time.sleep(1)
    s.cmd("time set 6000")
    return finish_b(take, "C3", world)


def record_c4(world=""):
    """A squad marches from its citadel to the front along a long path."""
    s.reset_range(fire="off")
    clear_cover()
    s.spectate_at((-2, -58, 8), distance=50, yaw=0, pitch=20)
    with s.Take("C4") as take:
        take.wait(3)
        take.mark("start")
        for i, n in enumerate(ATT):
            pl = next(p for p in s.call("stage_players") if p["name"].casefold() == n.casefold())
            gx, gz = 30.5 + 2 * (i % 3), -10 + 3 * i
            way = [[pl["x"] + (gx - pl["x"]) * k / 12, -60, pl["z"] + (gz - pl["z"]) * k / 12] for k in range(1, 13)]
            s.call("stage_bot", {"name": n, "mode": "advance", "path": way, "anchor": way[-1], "sprint": False,
                                 "crouch": False, "fire": "off"})
        s.fight(take, 130)
    return finish_b(take, "C4", world)


def record_c5(world=""):
    """The citadel and the siege camp with their beams; the squad moves between them."""
    s.reset_range(fire="off")
    clear_cover()
    s.spectate_at((42, -58, 8), distance=40, yaw=0, pitch=30)
    with s.Take("C5") as take:
        take.wait(3)
        take.mark("start")
        s.start_siege()
        patrol(DEF[:4], 1, 80, take, base_z=2, x0=36, x1=52)
    s.end_siege()
    return finish_b(take, "C5", world)


# ---- B2: the city, built inside the checker range at an offset ------------------------------------------------------------
CITY_OX = 300


def build_city():
    """warforge_city's set (deterministic) shifted CITY_OX blocks east: fill and setblock lines only, x and z moved."""
    import warforge_city
    done = s.cmd("execute if block 330 -60 -2 minecraft:air", must=False)
    cmds = warforge_city.City(11).build()
    x0, z0, x1, z1 = warforge_city.BOUNDS
    s.cmd(f"forceload add {x0 + CITY_OX} {z0} {x1 + CITY_OX} {z1}", must=False)
    for line in cmds:
        w = line.split()
        if w[0] == "fill":
            w[1], w[4] = str(int(w[1]) + CITY_OX), str(int(w[4]) + CITY_OX)
        elif w[0] == "setblock":
            w[1] = str(int(w[1]) + CITY_OX)
        s.cmd(" ".join(w), must=False)


def record_b2(world=""):
    """Street fight through the city: the attackers push from their car park along the avenue into the defenders' HQ."""
    s.reset_range(fire="off")
    build_city()
    ox = CITY_OX
    for i, n in enumerate(ATT):
        s.cmd(f"tp {n} {ox + 8 + (i % 4) * 3} -60 {5 + 2 * i} -90 0", must=False)
        s.call("stage_bot", {"name": n, "spawn": [ox + 6.5, -60, 12.5, -90], "range": RANGE_AI, "mode": "hold",
                             "anchor": [ox + 9 + (i % 4) * 3, -60, 5 + 2 * i]})
    for i, n in enumerate(DEF):
        s.cmd(f"tp {n} {ox + 44 + (i % 4) * 3} -60 {5 + 2 * i} 90 0", must=False)
        s.call("stage_bot", {"name": n, "spawn": [ox + 52.5, -60, 14.5, 90], "range": RANGE_AI, "mode": "hold",
                             "anchor": [ox + 44 + (i % 4) * 3, -60, 5 + 2 * i]})
    s.spectate_at((ox + 30, -50, 8), distance=60, yaw=0, pitch=40)
    s.set_fire(ATT + DEF, "burst")
    with s.Take("B2", corpses_allowed=True) as take:
        take.wait(3)
        take.mark("start")
        for bound, x in enumerate((ox + 22, ox + 32, ox + 40), start=1):
            for i, n in enumerate(ATT):
                s.call("stage_bot", {"name": n, "mode": "advance", "anchor": [x + (i % 3), -60, -2 + (i % 4) * 2 + (4 if i % 2 else 0)],
                                     "sprint": True, "crouch": True, "fire": "burst", "range": RANGE_AI})
            take.mark(f"bound{bound}")
            s.fight(take, 55)
        take.mark("final")
        s.fight(take, 45)
    return finish_b(take, "B2", world)


def record_c6(world=""):
    """The FOB: a squad carries supplies between its citadel and the forward base."""
    s.clear_fob()
    s.reset_range(fire="off", digger=["WF_A1"])
    officer = s.siege_camp()["officer"]
    x, y, z = s.FOB_AT
    s.cmd(f"give {officer} warforge:fobblock 1", must=False)
    s.cmd(f"tp {officer} {x - 2.5} {y} {z - 2.5}", must=False)
    try:
        s.call("stage_place", {"player": officer, "item": "warforge:fobblock", "x": x, "y": y, "z": z})
    except RuntimeError:
        pass
    time.sleep(1)
    s.cmd('f fob establish "Forward Base"', actor=officer, must=False)
    s.spectate_at((-22, -58, 7), distance=40, yaw=0, pitch=30)
    with s.Take("C6") as take:
        take.wait(3)
        take.mark("start")
        patrol(ATT[1:6], 3, 110, take, base_z=2, x0=-36, x1=-12)
    s.end_siege()
    s.clear_fob()
    return finish_b(take, "C6", world)


def record_c7(world=""):
    """Smoke: three soldiers throw smoke grenades across the plain and the squad walks through the drifting clouds."""
    s.reset_range(fire="off")
    clear_cover()
    s.spectate_at((14, -58, 4), distance=45, yaw=0, pitch=25)
    for i, n in enumerate(ATT[:4]):
        s.cmd(f"tp {n} {-6 + 2 * i} -60 {-4 + 4 * i} -90 0", must=False)
    with s.Take("C7") as take:
        take.wait(3)
        take.mark("start")
        for k in range(6):
            n = ATT[k % 3]
            s.cmd(f"item replace entity {n} weapon.mainhand with {s.SMOKE}", must=False)
            s.cmd(f"mineassault grenade {n} PULL_PIN_COCKED", must=False)
            s.cmd(f"mineassault grenade {n} THROW", must=False)
            patrol(ATT[3:6], 1, 14, take, base_z=-2 + 3 * (k % 3), x0=-10, x1=36)
    return finish_b(take, "C7", world)


RECORD = {"B1": record_b1, "B3": record_b3, "B4": record_b4, "B5": record_b5, "C1": record_c1, "C2": record_c2,
          "C3": record_c3, "C4": record_c4, "C5": record_c5,
          "B2": record_b2, "C6": record_c6, "C7": record_c7}

# camera passes: name -> keyframes [(fraction of the take, (target, distance, yaw, pitch)), ...]
FIELD = [
    ("wide push", [(0.0, ((12, -58, 0), 52, 0, 38)), (1.0, ((16, -59, 0), 36, -15, 28))]),
    ("tracking side", [(0.0, ((-6, -59, 0), 30, 0, 20)), (0.35, ((10, -59, 0), 30, 0, 18)),
                       (0.7, ((24, -59, 0), 30, 0, 18)), (1.0, ((30, -59, 0), 28, 0, 20))]),
    ("defenders low", [(0.0, ((24, -59.5, 0), 24, 90, 8)), (1.0, ((20, -59.5, 0), 20, 80, 10))]),
]
PASSES = {}
PASSES.update({"B2": [("avenue tracking", [(0.0, ((310, -59, -1), 28, 0, 20), ), (0.5, ((330, -59, -1), 28, 0, 20)), (1.0, ((346, -59, -1), 26, 0, 22))]),
                      ("city wide", [(0.0, ((325, -52, 8), 70, 0, 42)), (1.0, ((335, -54, 8), 50, -25, 35))])],
               "C6": [("fob dolly", [(0.0, ((-24, -59, 7), 26, 0, 22)), (1.0, ((-12, -59, 7), 18, -40, 18))])],
               "C7": [("smoke wide", [(0.0, ((14, -58, 2), 48, 0, 24)), (1.0, ((20, -58, 2), 40, -15, 22))])],
               "B1": FIELD, "B4": FIELD, "B5": FIELD,
               "B3": [("breach close", [(0.0, ((36, -59, 2), 30, -30, 25)), (1.0, ((40, -59, 2), 22, -45, 22))]),
                      ("wide", [(0.0, ((34, -58, 4), 52, 0, 40)), (1.0, ((40, -58, 4), 40, -20, 32))])],
               "C1": [("orbit", [(f, ((10, -59, 0), 18, 360 * f, 14)) for f in (0.0, 0.25, 0.5, 0.75, 1.0)])],
               "C2": [("flyover", [(0.0, ((20, -58, 8), 90, 0, 55)), (1.0, ((60, -58, 8), 60, -30, 45))])],
               "C3": [("dawn wide", [(0.0, ((10, -58, 0), 70, 0, 25)), (1.0, ((10, -58, 0), 70, 0, 25))])],
               "C4": [("march tracking", [(0.0, ((-24, -59, 2), 20, 0, 15)), (1.0, ((26, -59, 2), 20, 0, 15))]),
                      ("march front", [(0.0, ((-10, -59, 2), 14, 90, 10)), (1.0, ((20, -59, 2), 14, 90, 10))])],
               "C5": [("crane", [(0.0, ((42, -60, 8), 10, 0, 5)), (1.0, ((42, -50, 8), 45, 0, 40))])]})


def frame_path(poses):
    """Camera keyframes at ticks: poses = [(tick, (target, distance, yaw, pitch)), ...], smooth between them."""
    state = json.loads(tool(s.PORT, "get_editor_state")["content"][0]["text"])
    scene = state["scenes"][state["sceneIndex"]]
    for index, track in enumerate(scene["keyframeTracks"]):
        if track["keyframeType"] in ("CAMERA", "FOV"):
            tool(s.PORT, "remove_keyframes", {"track": index, "ticks": [int(t) for t in track["keyframesByTick"]]})
    tool(s.PORT, "set_keyframes", {"type": "CAMERA",
                                   "keyframes": {str(t): warforge_camera.camera(*p) for t, p in poses}})
    fov = {"type": "fov", "fov": 50, "interpolation_type": "SMOOTH"}
    tool(s.PORT, "set_keyframes", {"type": "FOV", "keyframes": {str(poses[0][0]): fov, str(poses[-1][0]): fov}})
    tool(s.PORT, "playback", {"tick": poses[0][0], "paused": True})


def render_b(key):
    entry = s.tracker().get(key, {})
    replay = entry.get("replay")
    if not replay:
        raise RuntimeError(f"no recorded replay for {key}")
    st = status(s.PORT)
    if not st["flashback"].get("inReplay") and st["levelLoaded"]:
        s.call("close_stage_world")
        time.sleep(5)
    if status(s.PORT)["flashback"].get("replay") != replay:
        s.hide_clutter(replay)
        s.call("open_replay", {"name": replay})
    fb = s.wait_replay()
    beats = json.loads((s.GAME / "flashback" / "replays" / f"{replay}.take.json").read_text())
    start, end = beats["start"] + 10, min(fb["totalTicks"], beats["end"])
    out_dir = s.ARCHIVE / "B-roll" / key
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, keys in PASSES[key]:
        poses = [(int(start + f * (end - start)), p) for f, p in keys]
        frame_path(poses)
        target = out_dir / f"{key} {name}.mp4"
        n = 2
        while target.exists():
            target = out_dir / f"{key} {name} take{n}.mp4"
            n += 1
        parts = []                                       # long exports in 1200-tick pieces (one 3-minute export killed the client)
        for a in range(start, end, 1200):
            b = min(end, a + 1200)
            if b - a < 20:
                continue
            piece = target.with_name(f"_{target.stem}.part{len(parts)}.mp4")
            print(f"  exporting {key} / {name}: ticks {a}..{b} -> {piece.name}", flush=True)
            s.call("export_video", {"file": str(piece), "start_tick": a, "end_tick": b, "width": 1920, "height": 1080,
                                    "record_audio": True, "hide_gui": True})
            s.wait_export()
            parts.append(piece)
        listing = target.with_name("_join.txt")
        listing.write_text("".join(f"file '{p}'\n" for p in parts))
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy",
                        str(target)], check=True)
        listing.unlink()
        for p in parts:
            p.unlink()
        print("clip:", target, flush=True)


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("record", "render") or sys.argv[2] not in RECORD:
        sys.exit(__doc__)
    key = sys.argv[2]
    if sys.argv[1] == "record":
        try:                                              # a re-founded faction must not hit the rejoin cooldown
            s.set_config(Faction_Rejoin_Cooldown_Minutes=0, Enable_Citadel_Upgrade_System=False)
            RECORD[key]()
        finally:
            s.restore_config()
    else:
        render_b(key)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, KeyError, OSError) as error:
        sys.exit(f"{type(error).__name__}: {error}")
