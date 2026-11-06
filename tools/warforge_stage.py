#!/usr/bin/env python3
"""Direct a reusable Warforge cast in a disposable local wf_showcase_ world.

Requires Carpet: NeoForged in the filming instance. Start the updated ma_mcp.py first.
  warforge_stage.py setup --size 2
  warforge_stage.py status
  warforge_stage.py act A 'move forward'
  warforge_stage.py act all stop
  warforge_stage.py reset
  warforge_stage.py despawn
  warforge_stage.py setup --scene scenes/city_siege.json     (city set: build it first with warforge_city.py)

Actions use server gameplay paths; Flashback records the resulting scene. No real-player
identity or inventory is changed. The neutral recording client stays out of both factions.
"""
import argparse
import json
import sys
import time
from pathlib import Path

from ma_mcp import tool

CAST = Path(__file__).with_name("scenes") / "warforge_cast.json"


def call(port, name, args=None):
    result = tool(port, name, args)
    return json.loads(result["content"][0]["text"])


def command(port, text, actor=None):
    args = {"command": text}
    if actor:
        args["as_player"] = actor
    result = call(port, "stage_command", args)
    if not result["success"]:
        raise RuntimeError(f"{text}: {'; '.join(result['messages'])}")
    return result


def scene(path=None):
    """A cast list (the original platform preset) or a scene object {"factions": [...], "camp": ..., "camera": ...}."""
    data = json.loads(Path(path or CAST).read_text())
    return data if isinstance(data, dict) else {"factions": data, "platform": True}


def cast(size, path=None):
    data = scene(path)["factions"]
    if size not in (2, 4):
        raise ValueError("cast size must be 2 or 4 per faction")
    factions = []
    names = set()
    for faction in data:
        faction = {**faction, "actors": faction["actors"][:size]}
        for actor in faction["actors"]:
            name = actor["name"]
            if name in names or not name.startswith("WF_") or not name.replace("_", "").isalnum() or len(name) > 16:
                raise ValueError(f"invalid or duplicate cast identity: {name}")
            names.add(name)
        factions.append(faction)
    return factions


def selected(factions, group):
    actors = [a for f in factions for a in f["actors"]
              if group.casefold() in ("all", f["side"].casefold(), a["name"].casefold())]
    if not actors:
        raise ValueError("select A, D, all, or a cast player name")
    return actors


def checked_players(port, actors):
    online = {p["name"].casefold(): p for p in call(port, "stage_players")}
    for actor in actors:
        player = online.get(actor["name"].casefold())
        if player is None:
            raise RuntimeError(f"actor is not online: {actor['name']}")
        if not player["scripted"]:
            raise RuntimeError(f"refusing to control a real player: {actor['name']}")
    return online


def reset(port, factions):
    actors = selected(factions, "all")
    checked_players(port, actors)
    for faction in factions:
        for actor in faction["actors"]:
            name = actor["name"]
            x, y, z = actor["position"]
            # WFMedical wounds/downed state outlive a Carpet respawn; absent mod => unknown command, ignored.
            call(port, "stage_command", {"command": f"wfmedical reset {name}"})
            command(port, f"player {name} stop")
            command(port, f"tp {name} {x} {y} {z} {actor.get('yaw', faction['yaw'])} 0")
            # An empty inventory is already clear (the vanilla command returns zero).
            call(port, "stage_command", {"command": f"clear {name}"})
            command(port, f"effect give {name} minecraft:instant_health 1 10 true")
            if actor.get("gun"):
                tool(port, "stage_arm", {"player": name, "gun": actor["gun"], "mags": actor.get("mags", 4)})
            else:
                command(port, f"item replace entity {name} weapon.mainhand with minecraft:iron_sword")
            # modern-military kit from the MineAssault packs (scene "armor": slot -> item), else the old chestplate
            for slot, item in (actor.get("armor") or faction.get("armor") or {"chest": faction["chestplate"]}).items():
                command(port, f"item replace entity {name} armor.{slot} with {item}")
            command(port, f"give {name} minecraft:bread 16")


def setup(port, factions, timeout=120, platform=True):
    actors = selected(factions, "all")
    online = {p["name"].casefold(): p for p in call(port, "stage_players")}
    for actor in actors:
        if actor["name"].casefold() in online and not online[actor["name"].casefold()]["scripted"]:
            raise RuntimeError(f"cast name collides with a real player: {actor['name']}")
    if platform:
        deck = call(port, "stage_command", {"command": "fill -80 80 -12 80 80 12 minecraft:stone"})
        # Native fill reports failure when the existing platform already matches.
        if not deck["success"] and deck["messages"] != ["No blocks were filled"]:
            raise RuntimeError("platform setup: " + "; ".join(deck["messages"]))
    else:
        # Dead scripted players disconnect; keep their kit for the respawn instead of littering the set.
        command(port, "gamerule keepInventory true")
        # the same clear midday light in every take
        for rule in ("gamerule doWeatherCycle false", "weather clear", "gamerule doDaylightCycle false", "time set 6000"):
            command(port, rule)
    deadline = time.monotonic() + timeout
    spawned = 0.0
    while True:
        online = {p["name"].casefold(): p for p in call(port, "stage_players")}
        if all(a["name"].casefold() in online for a in actors):
            checked_players(port, actors)
            break
        if time.monotonic() >= deadline:
            raise TimeoutError("scripted players did not finish joining; inspect Carpet/profile errors")
        # (Re)spawn the missing: an actor saved downed by WFMedical can bleed out right after joining.
        if time.monotonic() - spawned > 10:
            spawned = time.monotonic()
            for faction in factions:
                for actor in faction["actors"]:
                    if actor["name"].casefold() not in online:
                        x, y, z = actor["position"]
                        command(port, f"player {actor['name']} spawn at {x} {y} {z} facing {actor.get('yaw', faction['yaw'])} 0 in minecraft:overworld in survival")
        time.sleep(0.5)
    for faction in factions:
        leader = faction["actors"][0]["name"]
        current = online[leader.casefold()].get("faction")
        if current and current != faction["name"]:
            raise RuntimeError(f"{leader} belongs to another faction: {current}")
        if not current:
            x, y, z = faction["citadel"]
            call(port, "stage_faction", {"leader": leader, "name": faction["name"],
                 "colour": faction["colour"], "x": x, "y": y, "z": z})
        for actor in faction["actors"][1:]:
            name = actor["name"]
            if online[name.casefold()].get("faction") == faction["name"]:
                continue
            if online[name.casefold()].get("faction"):
                raise RuntimeError(f"{name} already belongs to another faction")
            command(port, f"f invite {name} {faction['name']}")
            command(port, f"f accept {faction['name']}", actor=name)
    online = checked_players(port, actors)
    for faction in factions:
        for actor in faction["actors"]:
            if online[actor["name"].casefold()].get("faction") != faction["name"]:
                raise RuntimeError(f"membership was not established for {actor['name']}")
    reset(port, factions)
    return [p for p in call(port, "stage_players") if p["name"].casefold() in {a["name"].casefold() for a in actors}]


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("action", choices=["setup", "status", "act", "reset", "despawn"])
    ap.add_argument("group", nargs="?", default="all")
    ap.add_argument("instruction", nargs="?")
    ap.add_argument("--size", type=int, choices=[2, 4], default=4)
    ap.add_argument("--port", type=int, default=25583)
    ap.add_argument("--scene", help="scene or cast JSON (default scenes/warforge_cast.json)")
    args = ap.parse_args()
    factions = cast(args.size, args.scene)
    if args.action == "setup":
        result = setup(args.port, factions, platform=scene(args.scene).get("platform", False))
    elif args.action == "status":
        result = call(args.port, "stage_players")
    elif args.action == "reset":
        reset(args.port, factions)
        result = "cast reset"
    else:
        actors = selected(factions, args.group)
        checked_players(args.port, actors)
        instruction = "kill" if args.action == "despawn" else args.instruction
        if not instruction or (args.action == "act" and instruction.split()[0] not in
                {"stop", "move", "look", "turn", "sneak", "unsneak", "sprint", "unsprint", "attack", "use", "jump", "hotbar"}):
            ap.error("give a Carpet movement/action instruction, e.g. act A 'move forward'")
        for actor in actors:
            command(args.port, f"player {actor['name']} {instruction}")
        result = f"{len(actors)} actors: {instruction}"
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError) as error:
        sys.exit(str(error))
