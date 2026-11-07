#!/usr/bin/env python3
"""Animation suite runner: stage each case on the harness, trace the pose, photograph it, measure it, write a report.

  run_suite.py --list [--group G] [--quick]            what would run
  run_suite.py --quick                                 the ten smoke cases
  run_suite.py --group still --group hit               whole groups
  run_suite.py --case still/kneel-l0-leanp0-hip        specific cases (exact ids; --match SUBSTR filters by substring)
  run_suite.py --baseline runs/<old>/results.json      also print what changed against an earlier run
  run_suite.py compare OLD.json NEW.json               diff two runs without playing anything
  run_suite.py reanalyze runs/<stamp>                  re-measure the saved traces (after changing analysis.py or the flag levels)

Output: runs/<stamp>/ with results.json, report.md, index.html (gallery), per case shots/, a filmstrip, the raw trace.
Needs the harness up with a stage world open (see rig.py).
"""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import analysis  # noqa: E402
import cases as cases_mod  # noqa: E402
import report  # noqa: E402


def filmstrip(shots: dict[str, list[Path]], out: Path, cell: int = 300) -> Path:
    from PIL import Image
    rows = max(len(v) for v in shots.values())
    angles = list(shots)
    first = Image.open(next(iter(shots.values()))[0])
    cw, ch = cell, int(cell * first.height / first.width)
    sheet = Image.new("RGB", (cw * len(angles), ch * rows), (20, 20, 20))
    for c, angle in enumerate(angles):
        for r, p in enumerate(shots[angle]):
            sheet.paste(Image.open(p).resize((cw, ch)), (c * cw, r * ch))
    sheet.save(out)
    return out


def run_case(rig, case, out: Path, rows: int, keep_trace: bool = True) -> dict:
    d = out / case.id.replace("/", "__")
    d.mkdir(parents=True, exist_ok=True)
    rig.reset(case)
    events = sorted(case.script, key=lambda e: e[0])
    shot_at = list(case.shots) or [case.duration * (k + 0.5) / rows for k in range(rows)]
    rows = len(shot_at)
    shots = {a: [] for a in rig.ANGLES}
    rig.trace_start()
    t0 = time.monotonic()
    pending = list(events)
    taken = 0
    while True:
        now = time.monotonic() - t0
        while pending and pending[0][0] <= now:
            rig.action(pending.pop(0)[1])
        if taken < rows and now >= shot_at[taken]:
            for angle in rig.ANGLES:
                rig.look_at(angle)
                time.sleep(0.12)
                shots[angle].append(rig.shot(d / "shots" / f"{angle}_{taken}.png"))
            taken += 1
            continue
        if now >= case.duration and taken >= rows and not pending:
            break
        time.sleep(0.05)
    rig.cmd(f"player {rig.SUBJECT} stop")
    summary, trace = rig.trace_stop()
    result = {"id": case.id, "group": case.group, "desc": case.desc, "static": case.static, "posture": case.posture,
              "level": case.level, "lean": case.lean, "ads": case.ads, "gun": case.gun, "duration": case.duration,
              "legacy": report.parse_legacy(summary)}
    if trace and trace.exists():
        if keep_trace:
            shutil.copy(trace, d / "trace.jsonl")
        try:
            m = analysis.metrics(analysis.load(trace), rig.SUBJECT, static=case.static)
            result["metrics"] = m
            result["score"] = analysis.score(m)
        except (KeyError, ValueError) as e:
            result["error"] = str(e)
    else:
        result["error"] = "no trace file"
    result["filmstrip"] = str(filmstrip(shots, d / "filmstrip.png").relative_to(out))
    return result


def reanalyze(run: Path) -> None:
    """Measure the saved traces again: the numbers follow analysis.py, the photos stay."""
    data = json.loads((run / "results.json").read_text())
    for r in data["cases"]:
        trace = run / r["id"].replace("/", "__") / "trace.jsonl"
        if not trace.exists():
            continue
        r.pop("error", None)
        try:
            r["metrics"] = analysis.metrics(analysis.load(trace), "anim_a", static=r.get("static", True))
            r["score"] = analysis.score(r["metrics"])
        except (KeyError, ValueError) as e:
            r["error"] = str(e)
    (run / "results.json").write_text(json.dumps(data, indent=1))
    report.write(run, data["cases"])
    print(f"re-measured {len(data['cases'])} cases: {run / 'report.md'}")


def git_sha(path: Path) -> str:
    try:
        return subprocess.run(["git", "-C", str(path), "rev-parse", "--short", "HEAD"], capture_output=True, text=True).stdout.strip()
    except OSError:
        return "?"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("compare", nargs="*", help="compare OLD.json NEW.json | reanalyze RUN_DIR")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--quick", action="store_true")
    ap.add_argument("--group", action="append", default=[])
    ap.add_argument("--case", action="append", default=[])
    ap.add_argument("--match")
    ap.add_argument("--rows", type=int, default=2, help="photo times per case (4 angles each)")
    ap.add_argument("--baseline")
    ap.add_argument("--out", default=str(HERE / "runs"))
    ap.add_argument("--port", type=int, default=25583)
    a = ap.parse_args()

    if a.compare and a.compare[0] == "compare":
        if len(a.compare) != 3:
            ap.error("compare OLD.json NEW.json")
        print(report.compare(json.loads(Path(a.compare[1]).read_text()), json.loads(Path(a.compare[2]).read_text())))
        return
    if a.compare and a.compare[0] == "reanalyze":
        if len(a.compare) != 2:
            ap.error("reanalyze RUN_DIR")
        reanalyze(Path(a.compare[1]))
        return
    chosen = cases_mod.select(cases_mod.all_cases(), a.group, a.case, a.quick, a.match)
    if a.list:
        for c in chosen:
            print(f"{c.id:48} {c.group:10} {c.desc}")
        print(f"{len(chosen)} cases")
        return
    if not chosen:
        sys.exit("no case matches")
    from rig import Rig
    rig = Rig(a.port)
    rig.ready()
    out = Path(a.out) / datetime.now().strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True)
    results = []
    for i, case in enumerate(chosen, 1):
        print(f"[{i}/{len(chosen)}] {case.id}", flush=True)
        try:
            r = run_case(rig, case, out, a.rows)
        except Exception as e:  # a case that cannot run must not end the run
            r = {"id": case.id, "group": case.group, "desc": case.desc, "error": f"{type(e).__name__}: {e}"}
        results.append(r)
        s = r.get("score")
        print("   " + (f"wobble {s['wobble']['deg']}deg ({s['wobble']['joint']}.{s['wobble']['axis']}), contortion "
                       f"{s['contortion']['deg']}deg ({s['contortion']['joint']}.{s['contortion']['axis']})" if s else r.get("error", "?")), flush=True)
        (out / "results.json").write_text(json.dumps({"stamp": out.name, "ma": git_sha(HERE.parent.parent), "cases": results}, indent=1))
    base = json.loads(Path(a.baseline).read_text()) if a.baseline else None
    report.write(out, results, base)
    print(f"report: {out / 'report.md'}\ngallery: {out / 'index.html'}")


if __name__ == "__main__":
    main()
