#!/usr/bin/env python3
"""Drive the MineAssault test harness MCP server (client/harness/HarnessMcp) from a terminal.

  ma_mcp.py start [--port 25581]       enable the harness, launch the Prism instance on Hyprland workspace 15, wait ready
  ma_mcp.py call <tool> ['{json}']      call a tool; text is printed, images are saved under /tmp/ma_mcp/ and the path printed
  ma_mcp.py tools                       list the tools
  ma_mcp.py wait-replay [--timeout S]   until a replay is open and its world is loaded
  ma_mcp.py wait-tick N [--timeout S]   until the replay has landed on tick N (seeks finish asynchronously)
  ma_mcp.py wait-export [--timeout S]   until Flashback's export has finished
  ma_mcp.py stop [--keep]               quit the game; remove harness.json (so a normal launch has no server) unless --keep

Register it for Claude Code with:  claude mcp add --transport http -s user ma-harness http://127.0.0.1:25581/mcp
(the server only listens while the game runs with the harness enabled)."""
import argparse, base64, json, os, subprocess, sys, time, urllib.request
from pathlib import Path

INSTANCE = "wf2-internal-client-0.1.0-internal.20261017-2139"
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
    return rpc(port, "tools/call", {"name": name, "arguments": args or {}}, timeout)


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
        return 25581


def java_running():
    return subprocess.run(["pgrep", "-f", f"^[^ ]*/java .*{INSTANCE}"], capture_output=True).stdout.strip() != b""


def game_pids():
    """PIDs of the game's java process only: windows are moved by owner, never by "new since launch"."""
    out = subprocess.run(["pgrep", "-f", f"^[^ ]*/java .*{INSTANCE}"], capture_output=True, text=True).stdout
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


def kill_game():
    for name in (f"^[^ ]*/java .*{INSTANCE}",):
        subprocess.run(["pkill", "-f", name], capture_output=True)
    subprocess.run(["pkill", "-x", "zenity"], capture_output=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd")
    ap.add_argument("rest", nargs="*")
    ap.add_argument("--port", type=int)
    ap.add_argument("--timeout", type=int, default=240)
    ap.add_argument("--keep", action="store_true")
    a = ap.parse_args()
    port = port_of(a)
    if a.cmd == "start":
        if java_running():
            sys.exit("the game is already running; close it first")
        HARNESS.parent.mkdir(parents=True, exist_ok=True)
        HARNESS.write_text(json.dumps({"mcp": port, "quiet": True}))
        # The game sometimes dies in start-up (a ConcurrentModificationException in UniversalModCore's client-tick
        # event, a race between its loading threads and the render thread): launch again, up to three times.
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
            sys.exit("the game did not start")
        time.sleep(3)
        print(f"ready on port {port}")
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
    elif a.cmd == "stop":
        try:
            tool(port, "quit_game", timeout=10)
        except Exception:
            pass
        for _ in range(60):
            if not java_running():
                break
            time.sleep(1)
        if not a.keep and HARNESS.exists():
            HARNESS.unlink()
        print("stopped" if not java_running() else "still running")
    else:
        sys.exit("unknown command")


main()
