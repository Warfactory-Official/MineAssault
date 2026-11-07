"""The animation suite's case matrix: one subject soldier, one pose or sequence per case.

A case is a setup (posture, level, lean, ads, held gun), an optional timed script and a duration. `static` cases should hold
still (any joint movement is wobble); moving ones are judged on jitter and snaps. Everything is plain data so the matrix
can be listed, filtered and extended without touching the runner. Add a case by appending to `all_cases`.
"""
from __future__ import annotations

from dataclasses import dataclass, field

# Posture -> the AHF height levels it has (Posture.minLevel..maxLevel in AHF).
LEVELS = {"STAND": (-2, -1, 0), "KNEEL": (-1, 0, 1), "PRONE": (0, 1), "DOWNED": (0,)}
GUNS = {"rifle": "vics:akm", "smg": "vics:aks74u", "lmg": "vics:pkm", "dmr": "vics:asval"}
ZONES = ("head", "torso", "arm_l", "arm_r", "leg_l", "leg_r")
MOVES = {"forward": "move forward", "back": "move backward", "left": "move left", "right": "move right"}


@dataclass
class Case:
    id: str
    group: str
    desc: str
    posture: str = "STAND"
    level: int = 0
    lean: float = 0.0
    ads: bool = False
    gun: str | None = "rifle"          # key of GUNS, None = empty hands
    # (seconds after the trace starts, action): ("stance", posture, lean, ads, level) | ("cmd", "player {n} ...")
    # | ("hit", mode, zone, front, side) with mode "reaction" (stagger) or "flinch"
    script: list[tuple] = field(default_factory=list)
    duration: float = 6.0
    shots: tuple[float, ...] = ()      # photo times (s); default: evenly spread over the case
    static: bool = True
    tags: tuple[str, ...] = ()


def _stance_id(p: str, lvl: int, lean: float, ads: bool) -> str:
    return f"{p.lower()}-l{lvl}-lean{lean:g}-{'ads' if ads else 'hip'}"


def all_cases() -> list[Case]:
    cases: list[Case] = []

    # --- still poses: every posture x height level x lean x aim state, rifle in hand --------------------------------
    for posture, levels in LEVELS.items():
        for lvl in levels:
            for lean in ((-1.0, 0.0, 1.0) if posture in ("STAND", "KNEEL") else (0.0,)):
                for ads in ((False, True) if posture != "DOWNED" else (False,)):
                    cases.append(Case(f"still/{_stance_id(posture, lvl, lean, ads)}", "still",
                                      f"{posture} level {lvl}, lean {lean:g}, {'aiming' if ads else 'low ready'}",
                                      posture, lvl, lean, ads, tags=("quick",) if lean == 0 and not ads and lvl == 0 else ()))

    # --- held item: the arms follow the gun, so each gun in two postures ---------------------------------------------
    for gun in (None, "smg", "lmg", "dmr"):
        for posture, lvl in (("STAND", 0), ("KNEEL", 0)):
            for ads in (False, True):
                if gun is None and ads:
                    continue
                cases.append(Case(f"gun/{gun or 'empty'}-{posture.lower()}-{'ads' if ads else 'hip'}", "gun",
                                  f"{gun or 'empty hands'}, {posture}, {'aiming' if ads else 'low ready'}",
                                  posture, lvl, 0.0, ads, gun))

    # --- moving: four directions in each posture, plus a sprint -------------------------------------------------------
    for posture, lvl in (("STAND", 0), ("STAND", -2), ("KNEEL", 0), ("KNEEL", -1), ("PRONE", 0)):
        for name, cmd in MOVES.items():
            if posture == "PRONE" and name != "forward":
                continue
            cases.append(Case(f"move/{posture.lower()}-l{lvl}-{name}", "move",
                              f"{posture} level {lvl}, walking {name}", posture, lvl,
                              script=[(0.0, ("cmd", f"player {{n}} {cmd}"))], duration=4.0, static=False,
                              tags=("quick",) if name == "forward" and lvl == 0 else ()))
    cases.append(Case("move/stand-sprint", "move", "sprinting", script=[(0.0, ("cmd", "player {n} sprint")),
                      (0.0, ("cmd", "player {n} move forward"))], duration=4.0, static=False))
    cases.append(Case("move/stand-sprint-ads", "move", "sprinting, then aiming mid-run", script=[
        (0.0, ("cmd", "player {n} sprint")), (0.0, ("cmd", "player {n} move forward")),
        (2.0, ("stance", "STAND", 0.0, True, 0))], duration=4.0, static=False))

    # --- transitions: a stance change must glide, not snap or overshoot ----------------------------------------------
    cases += [
        Case("transition/stand-kneel-prone-back", "transition", "STAND -> KNEEL -> PRONE -> KNEEL -> STAND", static=False,
             duration=10.0, script=[(1.0, ("stance", "KNEEL", 0.0, False, 0)), (3.0, ("stance", "PRONE", 0.0, False, 0)),
                                    (5.5, ("stance", "KNEEL", 0.0, False, 0)), (7.5, ("stance", "STAND", 0.0, False, 0))],
             tags=("quick",)),
        Case("transition/levels-stand", "transition", "STAND levels 0 -> -1 -> -2 -> 0", static=False, duration=8.0,
             script=[(1.0, ("stance", "STAND", 0.0, False, -1)), (3.0, ("stance", "STAND", 0.0, False, -2)),
                     (5.0, ("stance", "STAND", 0.0, False, 0))]),
        Case("transition/levels-kneel", "transition", "KNEEL levels 0 -> 1 -> -1 -> 0", posture="KNEEL", static=False,
             duration=8.0, script=[(1.0, ("stance", "KNEEL", 0.0, False, 1)), (3.0, ("stance", "KNEEL", 0.0, False, -1)),
                                   (5.0, ("stance", "KNEEL", 0.0, False, 0))]),
        Case("transition/lean-sweep", "transition", "lean 0 -> -1 -> +1 -> 0 standing", static=False, duration=8.0,
             script=[(1.0, ("stance", "STAND", -1.0, False, 0)), (3.0, ("stance", "STAND", 1.0, False, 0)),
                     (5.0, ("stance", "STAND", 0.0, False, 0))]),
        Case("transition/lean-sweep-kneel", "transition", "lean 0 -> -1 -> +1 -> 0 kneeling", posture="KNEEL", static=False,
             duration=8.0, script=[(1.0, ("stance", "KNEEL", -1.0, False, 0)), (3.0, ("stance", "KNEEL", 1.0, False, 0)),
                                   (5.0, ("stance", "KNEEL", 0.0, False, 0))]),
        Case("transition/ads-toggle", "transition", "aim up and down three times", static=False, duration=8.0,
             script=[(1.0, ("stance", "STAND", 0.0, True, 0)), (2.5, ("stance", "STAND", 0.0, False, 0)),
                     (4.0, ("stance", "STAND", 0.0, True, 0)), (5.5, ("stance", "STAND", 0.0, False, 0)),
                     (7.0, ("stance", "STAND", 0.0, True, 0))]),
        Case("transition/ads-toggle-kneel", "transition", "aim up and down kneeling", posture="KNEEL", static=False,
             duration=8.0, script=[(1.0, ("stance", "KNEEL", 0.0, True, 0)), (2.5, ("stance", "KNEEL", 0.0, False, 0)),
                                   (4.0, ("stance", "KNEEL", 0.0, True, 0)), (5.5, ("stance", "KNEEL", 0.0, False, 0))]),
        Case("transition/downed-and-up", "transition", "STAND -> DOWNED -> STAND", static=False, duration=8.0,
             script=[(1.0, ("cmd", "mineassault downed {n} true")), (4.5, ("cmd", "mineassault downed {n} false"))]),
    ]

    # --- hit reactions: the stalker clips, one hit per case, in each posture -------------------------------------------
    for posture, lvl in (("STAND", 0), ("KNEEL", 0), ("PRONE", 0)):
        for zone in ZONES:
            cases.append(Case(f"hit/{posture.lower()}-{zone}-stagger", "hit", f"{posture}: stagger, {zone} hit from the front",
                              posture, lvl, script=[(1.0, ("hit", "reaction", zone, 1.0, 0.0))], duration=4.5, static=False, shots=(1.5, 2.1),
                              tags=("quick",) if posture == "STAND" and zone in ("head", "torso") else ()))
    for name, (front, side) in {"front": (1, 0), "back": (-1, 0), "right": (0, 1), "left": (0, -1)}.items():
        for posture in ("STAND", "KNEEL"):
            cases.append(Case(f"hit/{posture.lower()}-flinch-{name}", "hit", f"{posture}: flinch from the {name}",
                              posture, 0, script=[(1.0, ("hit", "flinch", "torso", float(front), float(side)))],
                              duration=3.0, static=False, shots=(1.3, 1.6)))
    return cases


def select(cases: list[Case], groups=(), ids=(), quick=False, match=None) -> list[Case]:
    out = []
    for c in cases:
        if groups and c.group not in groups:
            continue
        if ids and c.id not in ids:
            continue
        if quick and "quick" not in c.tags:
            continue
        if match and match not in c.id:
            continue
        out.append(c)
    return out
