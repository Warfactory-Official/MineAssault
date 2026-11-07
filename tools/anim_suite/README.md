# Animation suite

Stages one soldier in a long list of poses and movements, traces every joint of the rendered body, photographs it from four
sides, and ranks the cases by how badly the animation misbehaves. The point is to make "the crouch wobbles" and "the body
is contorted" into numbers and pictures you can compare before and after a fix.

```bash
# harness up (ma_mcp.py start ... --filming), then from tools/anim_suite:
python3 run_suite.py --list                      # the 108 cases (groups: still, gun, move, transition, hit)
python3 run_suite.py --quick                     # 10 smoke cases, ~2 min
python3 run_suite.py                             # everything, ~20 min
python3 run_suite.py --group still --match kneel # a slice
python3 run_suite.py --baseline runs/<old>/results.json --group hit   # slice, with the diff against an old run
python3 run_suite.py compare runs/<old>/results.json runs/<new>/results.json
python3 run_suite.py reanalyze runs/<stamp>      # re-measure saved traces after changing analysis.py / flag levels
python3 -m unittest ../test_anim_suite           # the maths, on synthetic traces (no game)
```

Each run writes `runs/<stamp>/`: `report.md` (worst offenders, then every group), `index.html` (a gallery of one filmstrip
per case, worst first; open it in a browser), `results.json` (all numbers, for `compare`), and per case the four-angle x two-time
`filmstrip.png`, the raw `shots/` and `trace.jsonl`.

## What is measured

The game's `PoseTrace` (MCP tool `pose_trace`) samples every drawn player frame: the +y and +z axes of ten joints of the jointed
body (torso, both legs and shins, head, both arms and forearms), entity-local. `analysis.py` turns each parent/child pair
(hip, knee, shoulder, elbow, neck) into **flexion, abduction and twist** of the child in its parent's frame. Judged at the joints,
the numbers do not depend on which way the entity faces or on the renderer's handedness (a flexed knee turns its own z
axis backwards, which fooled the older leg-twist rule).

- **wobble** - for a held pose (`still`, `gun`): rms movement of each joint angle around its median; anything but ~0 means the
  pose is not steady. For moving cases: rms residual against a 0.1 s smoothed track, i.e. high-frequency jitter (a stride is not
  wobble). Reported as the worst joint and axis.
- **contortion** - how far (degrees) a joint angle sits beyond `analysis.LIMITS` (knee and elbow hyper-extension, a twisted shin,
  a head turned past the shoulder...). The limits are provisional; tighten them as poses get fixed.
- **in-game checks** - the original `PoseAnalysis` findings (`leg_splay`, `leg_twist`, `joint_snap`, `yaw_snap`), kept for
  continuity. `leg_twist` fires on a flexed knee (see above); trust the joint angles first.
- Flags: `WOBBLE`, `CONTORT`, `SNAP`, with provisional levels in `report.py`.

## Cases

`cases.py`, plain data: posture x height level x lean x aim (`still`), each gun in stand and kneel (`gun`), walking in four
directions per posture plus sprint (`move`), stance sequences that must glide (`transition`), and the stalker hit clips in
each posture (`hit`). Add a case by appending a `Case(...)`; its `script` is a list of `(seconds, action)` with actions
`("stance", POSTURE, lean, ads, level)`, `("cmd", "player {n} ...")` and `("hit", "reaction"|"flinch", zone, front, side)`.

## Working a fix

1. `run_suite.py` for a baseline (keep the `runs/` folder you like as the reference).
2. Pick an offender from `report.md`, look at its filmstrip, change the animation code.
3. Re-run just that slice with `--baseline`, then `compare` or read the diff section of the report.
4. Before calling it done, run the whole matrix once: a fix to one posture tends to move another.

## Limits

One subject at a time (a Carpet soldier without armour, so the vanilla skin, not the kit), photographed at two instants, not
filmed: for motion use the Flashback route in `tools/warforge_*` and the trace's numbers. The camera is the local player in
spectator, so the harness client must be up with a stage world open. The first baseline set the flag levels by eye.
