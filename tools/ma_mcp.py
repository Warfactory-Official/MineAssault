#!/usr/bin/env python3
"""Drive the MineAssault test harness MCP server (harness/HarnessMcp) from a terminal.

  ma_mcp.py start [--port 25583] [--quiet] [--filming]  enable the harness, launch Prism, wait ready
  ma_mcp.py call <tool> ['{json}']      call a tool; text is printed, images are saved under /tmp/ma_mcp/ and the path printed
  ma_mcp.py tools                       list the tools
  ma_mcp.py wait-replay [--timeout S]   until a replay is open and its world is loaded
  ma_mcp.py wait-tick N [--timeout S]   until the replay has landed on tick N (seeks finish asynchronously)
  ma_mcp.py wait-export [--timeout S]   until Flashback's export has finished
  ma_mcp.py wait-recording              until the recorder can accept markers
  ma_mcp.py wait-save                   until the take ZIP is complete; prints its relative path
  ma_mcp.py stop [--keep]               quit the game and restore pre-session harness settings unless --keep

All commands accept --instance NAME (default Warforge Harness Dev).

Register it for Claude Code with:  claude mcp add --transport http -s user ma-harness http://127.0.0.1:25583/mcp
(the server only listens while the game runs with the harness enabled)."""
import argparse, base64, json, os, re, subprocess, sys, time, tomllib, urllib.request
from pathlib import Path

INSTANCE = "Warforge Harness Dev"
GAME = Path.home() / ".local/share/PrismLauncher/instances" / INSTANCE / "minecraft"
HARNESS = GAME / "mineassault/harness.json"
OUT = Path("/tmp/ma_mcp")
WS = "15"


def rpc(port, method, params=None, timeout=200):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}).encode()
    req = urllib.request.Request(f"http://127.0.0.1:{port}/mcp", body, {"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        out = json.loads(r.read())
    if "error" in out:
        raise RuntimeError(out["error"]["message"])
    return out["result"]


def tool(port, name, args=None, timeout=200):
    result = rpc(port, "tools/call", {"name": name, "arguments": args or {}}, timeout)
    if result.get("isError"):
        raise RuntimeError("; ".join(i.get("text", "") for i in result.get("content", []) if i["type"] == "text"))
    return result


def show(result):
    OUT.mkdir(parents=True, exist_ok=True)
    for item in result.get("content", []):
        if item["type"] == "text":
            print(item["text"])
        elif item["type"] == "image":
            p = OUT / f"shot_{int(time.time() * 1000)}.png"
            p.write_bytes(base64.b64decode(item["data"]))
            print(f"image: {p}")
    if result.get("isError"):
        sys.exit(1)


def status(port):
    return json.loads(tool(port, "get_status")["content"][0]["text"])


def port_of(a):
    if a.port:
        return a.port
    try:
        return json.loads(HARNESS.read_text())["mcp"]
    except Exception:
        return 25583


def java_running():
    return bool(game_pids())


def game_pids():
    """PIDs of the game's java process only: windows are moved by owner, never by "new since launch"."""
    # Prism-launched games only: another dev client whose classpath merely names the instance's mods folder is not this one.
    out = subprocess.run(["pgrep", "-f", f"^[^ ]*/java .*{re.escape(INSTANCE)}.*org\\.prismlauncher\\.EntryPoint"],
                         capture_output=True, text=True).stdout
    return {int(x) for x in out.split()}


def clients():
    try:
        return json.loads(subprocess.run(["hyprctl", "clients", "-j"], capture_output=True, text=True).stdout or "[]")
    except Exception:
        return []


def hide_until_ready(port, before, timeout):
    """Move the game's windows to workspace WS once it answers. NeoForge's early-display window is handed to
    Minecraft during start-up; moving it before that ("trouble handing off the window") leaves the game stuck on an
    error dialog. The server answers get_status from the render thread, which only runs after the handoff."""
    start = time.time()
    while time.time() - start < timeout:
        try:
            tool(port, "get_status", timeout=3)
        except Exception:
            time.sleep(0.5)
            continue
        pids = game_pids()
        for c in clients():
            if c.get("pid") in pids and c["workspace"]["name"] != WS:
                subprocess.run(["hyprctl", "dispatch", f'hl.dsp.window.move({{ workspace = {WS}, follow = false, '
                                f'window = "address:{c["address"]}" }})'], capture_output=True)
        return True
    return False


def harness_rule(on):
    """Switch the Hyprland rule (hyprland.lua, HARNESS_RULE) that opens the game's window on workspace 15 without focus:
    on while this tool is launching a game, off again afterwards so the user's own Minecraft is left alone."""
    subprocess.run(["hyprctl", "dispatch", f"function() HARNESS_RULE:set_enabled({'true' if on else 'false'}) end"],
                   capture_output=True)


def kill_game():
    for name in (f"^[^ ]*/java .*{re.escape(INSTANCE)}",):
        subprocess.run(["pkill", "-f", name], capture_output=True)


def enable_session(game, port, quiet=False, filming=False):
    """Record exact before/after text so stop never overwrites someone else's subsequent edit."""
    session = game / "mineassault/harness-session.json"
    if session.exists():
        raise RuntimeError("a harness session already exists; run stop to restore it before starting again")
    system = game / "config/mineassault-systems.toml"
    before = system.read_text() if system.exists() else None
    text = before or "[systems]\n"
    settings = tomllib.loads(text)
    if "systems" not in settings:
        text += "\n[systems]\n"
    section = re.search(r"(?m)^\[systems\][^\n]*(?:\n|$)", text)
    if section is None:
        raise RuntimeError("cannot locate [systems] in mineassault-systems.toml")
    following = re.search(r"(?m)^\[", text[section.end():])
    end = section.end() + following.start() if following else len(text)
    body = text[section.end():end]
    if re.search(r"(?m)^\s*harness\s*=", body):
        body = re.sub(r"(?m)^(\s*harness\s*=\s*)(?:true|false)", r"\g<1>true", body)
    else:
        body = "harness = true\n" + body
    after = text[:section.end()] + body + text[end:]
    if tomllib.loads(after)["systems"].get("harness") is not True:
        raise RuntimeError("could not enable the harness system")
    trigger = game / "mineassault/harness.json"
    changes = [
        {"path": str(system), "before": before, "after": after},
        {"path": str(trigger), "before": trigger.read_text() if trigger.exists() else None,
         "after": json.dumps({"mcp": port, "quiet": quiet})},
    ]
    if filming:
        for path in sorted((game / "journeymap/config").glob("*/journeymap.minimap*.config")):
            before_map = path.read_text()
            after_map, count = re.subn(r'("enabled"\s*:\s*)"(?:true|false)"', r'\g<1>"false"', before_map)
            if count != 1:
                raise RuntimeError(f"cannot disable JourneyMap minimap in {path}")
            changes.append({"path": str(path), "before": before_map, "after": after_map})
        # Warforge HUD in replays/exports (absent key = older Warforge, appended); no 24 h new-faction siege grace,
        # so a freshly staged defender can be sieged on camera; citadels allowed on the flat set (ground y -61);
        # no cooldown, so a terminated take's attackers can start the next take's siege.
        for name, key, value in (("warforge-client.toml", "Show HUD in replays", "true"),
                                 ("warforge-common.toml", "Enable New Faction Siege Grace", "false"),
                                 ("warforge-common.toml", "Citadel Minimum Y", "-64"),
                                 ("warforge-common.toml", "Cooldown between sieges after failure", "0")):
            path = game / "config" / name
            if not path.exists():
                continue
            earlier = next((c for c in changes if c["path"] == str(path)), None)
            current = earlier["after"] if earlier else path.read_text()
            after_cfg, count = re.subn(rf'(?m)^(\s*"{re.escape(key)}"\s*=\s*)\S+', rf"\g<1>{value}", current)
            if count == 0 and name == "warforge-client.toml":
                after_cfg = current.rstrip("\n") + f'\n"{key}" = {value}\n'
            elif count != 1:
                raise RuntimeError(f"cannot set {key} in {path}")
            if earlier:
                earlier["after"] = after_cfg
            else:
                changes.append({"path": str(path), "before": current, "after": after_cfg})
    session.parent.mkdir(parents=True, exist_ok=True)
    session.write_text(json.dumps(changes))
    for change in changes:
        path = Path(change["path"])
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(change["after"])


def restore_session(game):
    session = game / "mineassault/harness-session.json"
    if not session.exists():
        return
    pending = []
    for change in json.loads(session.read_text()):
        path = Path(change["path"])
        current = path.read_text() if path.exists() else None
        if current == change["before"]:
            continue
        if current != change["after"] and path.name.startswith("journeymap.minimap"):
            # JourneyMap rewrites its own minimap config at exit (it flips preferredMapType with the time of day), which
            # used to leave the session stuck and the next start refused. The minimap is the user's: put it back as it was.
            path.write_text(change["before"])
            continue
        if current != change["after"]:
            print(f"preserving edited file; session backup retained: {path}", file=sys.stderr)
            pending.append(change)
        elif change["before"] is None:
            path.unlink()
        else:
            path.write_text(change["before"])
    if pending:
        session.write_text(json.dumps(pending))
    else:
        session.unlink()



def _launch(a, port):
    """Start the game (up to three attempts) and wait until its harness answers; exits on failure."""
    for attempt in range(1, 4):
        before = {c["address"] for c in clients()}
        subprocess.Popen(["prismlauncher", "-l", INSTANCE], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        launched, ok = time.time(), False
        while time.time() - launched < min(a.timeout, 240):
            hide_until_ready(port, before, 2)
            try:
                if status(port).get("ready"):
                    ok = True
                    break
            except Exception:
                pass
            if time.time() - launched > 45 and not java_running():
                break  # it died
            time.sleep(2)
        if ok:
            break
        print(f"attempt {attempt}: the game died or got stuck in start-up", file=sys.stderr)
        kill_game()
        for _ in range(60):
            if not java_running():
                break
            time.sleep(1)
        time.sleep(5)
    else:
        restore_session(GAME)
        sys.exit("the game did not start")


def main():
    global INSTANCE, GAME, HARNESS
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd")
    ap.add_argument("rest", nargs="*")
    ap.add_argument("--port", type=int)
    ap.add_argument("--timeout", type=int, default=240)
    ap.add_argument("--keep", action="store_true")
    ap.add_argument("--quiet", action="store_true", help="mute diagnostics; filming keeps the current audio volume")
    ap.add_argument("--filming", action="store_true", help="hide both JourneyMap minimaps for this session")
    ap.add_argument("--instance", default=INSTANCE)
    a = ap.parse_args()
    INSTANCE = a.instance
    GAME = Path.home() / ".local/share/PrismLauncher/instances" / INSTANCE / "minecraft"
    HARNESS = GAME / "mineassault/harness.json"
    port = port_of(a)
    if a.cmd == "start":
        if java_running():
            sys.exit("the game is already running; close it first")
        if not GAME.is_dir():
            sys.exit(f"no such Prism instance: {INSTANCE}")
        enable_session(GAME, port, a.quiet, a.filming)
        # The game sometimes dies in start-up (a ConcurrentModificationException in UniversalModCore's client-tick
        # event, a race between its loading threads and the render thread): launch again, up to three times.
        harness_rule(True)
        try:
            _launch(a, port)
        finally:
            harness_rule(False)
        time.sleep(3)
        print(f"ready on port {port}")
    elif a.cmd == "call":
        args = json.loads(a.rest[1]) if len(a.rest) > 1 else {}
        show(tool(port, a.rest[0], args))
    elif a.cmd == "call":
        args = json.loads(a.rest[1]) if len(a.rest) > 1 else {}
        show(tool(port, a.rest[0], args))
    elif a.cmd == "tools":
        for t in rpc(port, "tools/list")["tools"]:
            print(f"{t['name']}: {t['description'][:110]}")
    elif a.cmd == "wait-replay":
        end = time.time() + a.timeout
        while time.time() < end:
            s = status(port)
            fb = s["flashback"]
            if fb.get("inReplay") and fb.get("totalTicks", 0) > 0 and s["levelLoaded"] and s["screen"] == "none":
                print("replay ready:", fb["replay"], fb["totalTicks"], "ticks")
                return
            time.sleep(2)
        sys.exit("timed out waiting for the replay")
    elif a.cmd == "wait-tick":
        want = int(a.rest[0])
        end = time.time() + a.timeout
        while time.time() < end:
            fb = status(port)["flashback"]
            if fb.get("tick") == want and not fb.get("fastForwarding"):
                time.sleep(1.5)  # a few frames to land
                print(f"at tick {want}")
                return
            time.sleep(0.5)
        sys.exit("timed out waiting for the tick")
    elif a.cmd == "wait-export":
        end = time.time() + a.timeout
        time.sleep(1)
        while time.time() < end:
            if not status(port)["flashback"].get("exporting"):
                print("export finished")
                return
            time.sleep(1)
        sys.exit("timed out waiting for the export")
    elif a.cmd in ("wait-recording", "wait-save"):
        end = time.monotonic() + a.timeout
        while time.monotonic() < end:
            recording = json.loads(tool(port, "recording")["content"][0]["text"])
            if a.cmd == "wait-recording" and recording.get("recording") and recording.get("ready"):
                print("recorder ready:", recording.get("tick"))
                return
            if a.cmd == "wait-save" and not recording.get("saving") and recording.get("file"):
                print(recording["file"])
                return
            time.sleep(0.5)
        sys.exit(f"timed out: {a.cmd}")
    elif a.cmd == "stop":
        try:
            tool(port, "quit_game", timeout=10)
        except Exception:
            pass
        for _ in range(60):
            if not java_running():
                break
            time.sleep(1)
        if not a.keep and not java_running():
            restore_session(GAME)
        print("stopped" if not java_running() else "still running")
    else:
        sys.exit("unknown command")


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError) as error:
        sys.exit(str(error))
