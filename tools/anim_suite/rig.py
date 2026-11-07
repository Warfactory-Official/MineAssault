"""Drives the harness for the animation suite: one Carpet soldier on a flat field, one spectator camera, the pose trace.

Needs the harness client up with a stage world open (ma_mcp.py start ... --filming; open_stage_world wf_showcase_city03;
the field is far from the city). The camera is the local player in spectator mode, teleported around the subject.
"""
from __future__ import annotations

import base64
import io
import json
import math
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from ma_mcp import tool  # noqa: E402

from cases import GUNS, Case  # noqa: E402


class Rig:
    SUBJECT = "anim_a"
    HOME = (150.5, -60.0, 150.5)
    YAW = 180.0                      # the subject faces -z; "forward" walking goes that way

    def __init__(self, port: int = 25583, camera: str | None = None):
        self.port = port
        self.camera_player = camera
        self.gun: str | None = "unset"

    # -- plumbing ------------------------------------------------------------------------------------------------
    def tool(self, name: str, args: dict | None = None):
        return tool(self.port, name, args or {})

    def text(self, name: str, args: dict | None = None) -> str:
        return self.tool(name, args)["content"][0]["text"]

    def cmd(self, command: str, strict: bool = False) -> dict:
        r = json.loads(self.text("stage_command", {"command": command}))
        if strict and not r.get("success"):
            raise RuntimeError(f"{command}: {'; '.join(r.get('messages', []))}")
        return r

    def players(self) -> list[dict]:
        return json.loads(self.text("players"))

    def status(self) -> dict:
        return json.loads(self.text("get_status"))

    # -- setup ---------------------------------------------------------------------------------------------------
    def ready(self, world: str = "wf_showcase_city03", timeout: float = 180) -> None:
        s = self.status()
        if not s.get("levelLoaded"):
            self.tool("open_stage_world", {"name": world})
            end = time.monotonic() + timeout
            while time.monotonic() < end:
                time.sleep(2)
                try:
                    s = self.status()
                except Exception:
                    continue
                if s.get("levelLoaded") and s.get("screen") == "none":
                    break
            else:
                raise TimeoutError("the stage world did not open")
        local = [p for p in self.players() if not p.get("scripted", False) and p["name"].lower() != self.SUBJECT]
        if not local:
            raise RuntimeError("no local player to use as the camera")
        self.camera_player = self.camera_player or local[0]["name"]
        for rule in ("gamerule doWeatherCycle false", "weather clear", "gamerule doDaylightCycle false", "time set 6000",
                     "gamerule keepInventory true", f"gamemode spectator {self.camera_player}"):
            self.cmd(rule)
        self.spawn()

    def spawn(self) -> None:
        if not any(p["name"].lower() == self.SUBJECT for p in self.players()):
            x, y, z = self.HOME
            self.cmd(f"player {self.SUBJECT} spawn at {x} {y} {z} facing {self.YAW} 0 in minecraft:overworld in survival")
            end = time.monotonic() + 30
            while time.monotonic() < end and not any(p["name"].lower() == self.SUBJECT for p in self.players()):
                time.sleep(0.5)
            if not any(p["name"].lower() == self.SUBJECT for p in self.players()):
                raise TimeoutError("the subject did not join")
        self.gun = "unset"

    def arm(self, gun: str | None) -> None:
        if gun == self.gun:
            return
        n = self.SUBJECT
        if gun is None:
            self.cmd(f"clear {n}")
        else:
            self.cmd(f"clear {n}")
            self.tool("stage_arm", {"player": n, "gun": GUNS[gun]})
            self.cmd(f"player {n} hotbar 1")
        self.gun = gun

    # -- driving a case ---------------------------------------------------------------------------------------------
    def stance(self, posture: str, lean: float, ads: bool, level: int) -> None:
        self.cmd(f"mineassault stance {self.SUBJECT} {posture} {lean} {str(ads).lower()} {level}")

    def action(self, a: tuple) -> None:
        n = self.SUBJECT
        kind = a[0]
        if kind == "stance":
            self.stance(*a[1:])
        elif kind == "cmd":
            self.cmd(a[1].format(n=n))
        elif kind == "hit":
            _, mode, zone, front, side = a
            self.cmd(f"wfmedical {mode} {n} {zone} {front} {side}")
        else:
            raise ValueError(f"unknown action {a}")

    def reset(self, case: Case, settle: float = 2.0) -> None:
        n = self.SUBJECT
        if self.SUBJECT not in {p["name"].lower() for p in self.players()}:
            self.spawn()
        self.cmd(f"player {n} stop")
        self.cmd(f"mineassault downed {n} false")
        self.arm(case.gun)
        x, y, z = self.HOME
        self.cmd(f"tp {n} {x} {y} {z} {self.YAW} 0")
        self.stance("STAND", 0.0, False, 0)
        time.sleep(0.6)
        self.stance(case.posture, case.lean, case.ads, case.level)
        time.sleep(settle)

    def subject(self) -> dict:
        return next(p for p in self.players() if p["name"].lower() == self.SUBJECT)

    # -- camera ----------------------------------------------------------------------------------------------------
    ANGLES = {"front": 0.0, "front_left": 45.0, "left": 90.0, "back": 180.0}   # degrees round the subject, from its front

    def look_at(self, angle: str, dist: float = 2.1, height: float = 1.1) -> None:
        s = self.subject()
        yaw = math.radians(s["yaw"])
        around = math.radians(self.ANGLES[angle])
        # the subject's forward is (-sin yaw, cos yaw), its left (cos yaw, sin yaw); step round from the front toward the left
        fx, fz = -math.sin(yaw), math.cos(yaw)
        lx, lz = math.cos(yaw), math.sin(yaw)
        dx = fx * math.cos(around) + lx * math.sin(around)
        dz = fz * math.cos(around) + lz * math.sin(around)
        cx, cz = s["x"] + dx * dist, s["z"] + dz * dist
        eye = s["y"] + height
        aim = s["y"] + (0.4 if s["pose"] == "SWIMMING" else 0.8)
        cyaw = math.degrees(math.atan2(dx, -dz))   # facing back toward the subject: vector (-dx, -dz)
        pitch = math.degrees(math.atan2(eye - aim, dist))
        self.cmd(f"tp {self.camera_player} {cx:.3f} {eye - 1.62:.3f} {cz:.3f} {cyaw:.2f} {pitch:.2f}")

    def shot(self, path: Path, crop=(0.30, 0.28, 0.70, 0.80)) -> Path:
        from PIL import Image
        img = [c for c in self.tool("screenshot", {"max_width": 1920})["content"] if c.get("type") == "image"][0]["data"]
        im = Image.open(io.BytesIO(base64.b64decode(img))).convert("RGB")
        w, h = im.size
        im = im.crop((int(w * crop[0]), int(h * crop[1]), int(w * crop[2]), int(h * crop[3])))
        path.parent.mkdir(parents=True, exist_ok=True)
        im.save(path)
        return path

    # -- the trace ----------------------------------------------------------------------------------------------------
    def trace_start(self) -> None:
        self.text("pose_trace", {"action": "start"})

    def trace_stop(self) -> tuple[str, Path | None]:
        out = self.text("pose_trace", {"action": "stop"})
        m = re.search(r"files: (.+?)\.txt\s*$", out.strip())
        return out, (Path(m.group(1) + ".jsonl") if m else None)
