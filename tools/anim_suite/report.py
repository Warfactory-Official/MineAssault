"""Report writers for the animation suite: report.md, index.html (gallery) and run-to-run comparison."""
from __future__ import annotations

import html
import re
from pathlib import Path

# Provisional flag levels, degrees. A baseline run shows where the game really is; tighten them as poses get fixed.
WOBBLE_STATIC = 4.0      # a held pose whose joint angle swings more than this (rms) wobbles
WOBBLE_MOVING = 3.0      # residual to a 0.1 s smoothed track while moving
CONTORTION = 20.0        # a joint further than this beyond its anatomical limit


def parse_legacy(summary: str) -> dict:
    """The in-game PoseAnalysis findings (leg_splay / leg_twist / joint_snap / yaw_snap): {kind: [count, worst]}."""
    out = {}
    for m in re.finditer(r"^(\w+) \[live\]: (\d+), worst ([\d.]+)", summary, re.M):
        out[m.group(1)] = [int(m.group(2)), float(m.group(3))]
    return out


def flags(r: dict) -> list[str]:
    s = r.get("score")
    if not s:
        return ["ERROR"]
    out = []
    limit = WOBBLE_STATIC if r.get("static") else WOBBLE_MOVING
    if s["wobble"]["deg"] > limit:
        out.append("WOBBLE")
    if s["contortion"]["deg"] > CONTORTION:
        out.append("CONTORT")
    if r.get("metrics", {}).get("models", 1) > 1:
        out.append("DOUBLE-DRAW")
    if r.get("legacy", {}).get("joint_snap"):
        out.append("SNAP")
    return out


def _rank(r: dict) -> float:
    s = r.get("score")
    if not s:
        return 1e9
    return s["wobble"]["deg"] / (WOBBLE_STATIC if r.get("static") else WOBBLE_MOVING) + s["contortion"]["deg"] / CONTORTION


def _row(r: dict) -> str:
    s = r.get("score")
    if not s:
        return f"| {r['id']} | {r.get('error', '?')} | | | |"
    w, c = s["wobble"], s["contortion"]
    legacy = ", ".join(f"{k} {v[0]}x(<={v[1]:g})" for k, v in sorted(r.get("legacy", {}).items())) or "-"
    return (f"| {r['id']} | {' '.join(flags(r)) or 'ok'} | {w['deg']:.1f} {w['joint']}.{w['axis']} | "
            f"{c['deg']:.0f} {c['joint']}.{c['axis']} | {legacy} |")


def write(out: Path, results: list[dict], baseline: dict | None = None) -> None:
    ranked = sorted(results, key=_rank, reverse=True)
    lines = ["# Animation suite report", "",
             f"{len(results)} cases. Wobble: rms joint-angle movement of a held pose (moving cases: residual to a 0.1 s smoothed "
             f"track). Contortion: how far a joint sits past its anatomical limit. Flags are provisional "
             f"(wobble > {WOBBLE_STATIC:g} deg held / {WOBBLE_MOVING:g} moving, contortion > {CONTORTION:g} deg).", "",
             "## Worst offenders", "", "| case | flags | wobble (deg, joint) | contortion (deg, joint) | in-game checks |",
             "|---|---|---|---|---|"]
    lines += [_row(r) for r in ranked[:15]]
    for group in dict.fromkeys(r["group"] for r in results):
        lines += ["", f"## {group}", "", "| case | flags | wobble (deg, joint) | contortion (deg, joint) | in-game checks |",
                  "|---|---|---|---|---|"]
        lines += [_row(r) for r in sorted((r for r in results if r["group"] == group), key=_rank, reverse=True)]
    if baseline:
        lines += ["", "## Against the baseline", "", "```", compare(baseline, {"cases": results}), "```"]
    (out / "report.md").write_text("\n".join(lines) + "\n")
    cards = []
    for r in ranked:
        s = r.get("score")
        img = f'<a href="{html.escape(r["filmstrip"])}"><img loading="lazy" src="{html.escape(r["filmstrip"])}"></a>' if r.get("filmstrip") else ""
        meta = (f"wobble {s['wobble']['deg']:.1f}&deg; {s['wobble']['joint']}.{s['wobble']['axis']} &middot; contortion "
                f"{s['contortion']['deg']:.0f}&deg; {s['contortion']['joint']}.{s['contortion']['axis']}") if s else html.escape(r.get("error", ""))
        cards.append(f'<section class="{" ".join(f.lower() for f in flags(r))}"><h3>{html.escape(r["id"])} '
                     f'<b>{" ".join(flags(r))}</b></h3><p>{html.escape(r["desc"])} &mdash; {meta}</p>{img}</section>')
    (out / "index.html").write_text(
        "<!doctype html><meta charset=utf-8><title>Animation suite</title><style>body{background:#161616;color:#ddd;"
        "font:14px system-ui;margin:16px}section{margin:0 0 22px}img{max-width:100%;border:1px solid #333}h3{margin:0}"
        "b{color:#e88}p{margin:2px 0 6px;color:#999}</style><h1>Animation suite</h1>" + "".join(cards))


def compare(old: dict, new: dict) -> str:
    """Per case: wobble and contortion before -> after, regressions first."""
    a = {c["id"]: c for c in old["cases"] if c.get("score")}
    b = {c["id"]: c for c in new["cases"] if c.get("score")}
    rows = []
    for cid in sorted(a.keys() & b.keys()):
        dw = b[cid]["score"]["wobble"]["deg"] - a[cid]["score"]["wobble"]["deg"]
        dc = b[cid]["score"]["contortion"]["deg"] - a[cid]["score"]["contortion"]["deg"]
        if abs(dw) >= 0.5 or abs(dc) >= 3:
            rows.append((dw / max(WOBBLE_STATIC, 1e-9) + dc / CONTORTION, cid, a[cid], b[cid]))
    rows.sort(reverse=True)
    lines = [f"{len(a.keys() & b.keys())} cases in both, {len(rows)} changed (worse first)"]
    for _, cid, x, y in rows:
        xs, ys = x["score"], y["score"]
        lines.append(f"{cid:48} wobble {xs['wobble']['deg']:6.1f} -> {ys['wobble']['deg']:6.1f}   "
                     f"contortion {xs['contortion']['deg']:5.0f} -> {ys['contortion']['deg']:5.0f}")
    only = sorted(set(b) - set(a))
    if only:
        lines.append(f"new in this run: {len(only)}")
    return "\n".join(lines)
