# Warforge bot movement and expanded city

## One filming instance — current setup, 6 November

Use **Warforge Harness Dev**, MCP **25583**, for all filming, recording, replay
editing and native checks. The CLI defaults now select it. All **42** native
replays from the development/test/internal libraries, their editor states and
sidecars, and all **10** development/test filming worlds are available there.
Open **FLASHBACK REPLAYS** on its main menu.

Latest city take: `2026-11-06T06_27_11.zip` (`squad-siege-take04`). Latest medical
proof: `2026-11-06T06_24_46.zip`. For the all-eight-fire/in-battle revival take,
choose `2026-11-06T06_18_14.zip` (`squad-siege-take03`). The readable index is
`minecraft/flashback/LATEST-WARFORGE-RECORDINGS.txt`.

The extra Warforge AI Grenade Dev instance is retired outside Prism's active
instances folder, preserved intact at `/home/overlord/.local/share/PrismLauncher/instance-backups/Warforge AI Grenade Dev-20261106T111245`.
Its six filming worlds and complete replay/editor-state library were copied and
hash-verified first. The original internal production pack is retained. Do not
create another filming instance. Historical references to port 25584 below are
provenance, not launch instructions. Native replay ZIP integrity and unique UUIDs
were checked; older archive editor-state versions were retained separately.

Unified archive copies are under `Warforge Archive/Flashback/Warforge Harness Dev/`.
Migration receipts and current instructions are in `Warforge Archive/Notes/consolidation-20261106/`.


Continuation of MineAssault commit `71cecc4` (city siege / squad AI), November 2026.
User priorities: more MineAssault peeking, slower and less abrupt peeks, and a
larger combat space with more ways to maneuver. Keep Flashback, hidden JourneyMap,
FOV 50 and the existing 1.21.1 internal pack.


## Squad, perception and medicine (6 November, current continuation)

Supersedes the earlier grenade-only limits below. Added `BotSenses`, `BotSquad`,
`BotMedical` and `BotMovement`; the gunfire path posts `ShotFired` only after a
real round fires. No WFMedical source changes were needed.

- Vision uses a forward cone, actual block rays and WFLib smoke occlusion.
  Idle guards scan smoothly. Gunshot hearing gives an approximate snapshot,
  with shorter range through obstacles. A report/heard location is not an
  acquired target; visual confirmation and reaction time are still required.
- Fire-teams rotate four-second bound leases, keep support guns in overwatch,
  share delayed observed contacts, stagger routine self-treatment and assign
  one rescuer plus a covering member. `stage_squad` assigns formation objectives.
- Reachable cover is checked before selection; explicit paths use the same A*
  as combat. Allies reserve cells, yield by deterministic priority and back out
  or sidestep on blockage. Jumping requires an actual planned step up.
- Hands-disabled soldiers can still move. Only real unconscious/downed soldiers
  enter the casualty wait. Healthy allies use real timed WFMedical treatment,
  finite carried items and native CPR. Bleeding/blood volume come before wound
  repair, fractures and pain. Grenades, hits and disabled hands interrupt care.
- Standard bandages, splints, blood bags, medkits, painkillers and suture kits
  are supported; medics carry four each, other roles one each. No drug-dose
  planner, casualty dragging or omniscient enemy tracking was added.

Final native medical proof: `2026-11-06T06_24_46.zip`, trace
`Warforge Showcase - squad medical final check.json`: mobile arm injury,
two real self-care supply consumptions with stopped bleeding/restored blood,
one successful teammate CPR and 61 actual covering rounds. Actual incapacitation now requests prone posture; effective AHF stance is included in telemetry and required by the clinical check. The second medical take is retained as framing calibration. Paused seeking misleadingly showed an upright actor; decoded frames from the final sequential export show the correct downed animation. The first medical
check is calibration (insufficient arm trauma and asynchronous equipment setup).

Native field proof: `2026-11-06T05_56_53.zip`, trace
`Warforge Showcase - squad field second check.json`: silent rear enemy unseen,
turn/acquire after actual gunfire, delayed shared contact, real M18 smoke hides
a previously acquired enemy without friendly grenade panic, and two soldiers
cross a narrow doorway in opposite directions without jumping. The first field
check used an over-short throw that overshot the sightline and post anchors that
returned actors after crossing; retain it as calibration, not accepted evidence.

Grenade regression: `2026-11-06T05_57_25.zip`, trace
`Warforge Showcase - grenade squad regression.json`: visible escape 10.66 blocks,
heard-only escape 9.04 blocks, queued-order resumption in both, unseen/silent
control zero awareness/movement. Friendly smoke is now recognized.

Focused verification: **31 harness Java tests and 19 Python checks** pass.
The unrelated pre-existing architecture test failure remains outside this run.
`close_stage_world` saves/leaves only disposable filming saves; it must call
`mc.level.disconnect()` before `mc.disconnect(...)`, as the native menu does.
The earlier incomplete disconnect hung the isolated test client; it was stopped
and corrected. Recordings were already saved and retained before that test. The command now replies only after native disconnect/save completes, preventing queued follow-up requests from being discarded. Immediate status polling passed on the final build.

Accepted full city rehearsal: **2026-11-06T06_18_14.zip**, 120 seconds,
**275 real rounds, 32 completed item treatments and one successful native teammate
revival**. Every member of the 4v4 cast fired (A1 55, A2 100, A3 28, A4 49;
D1 16, D2 4, D3 15, D4 8). No stall recoveries were recorded. Main/flank bounds,
overwatch, rescue and rescue-cover all occurred. A1/A3 reached upper floors;
when the medic was impaired, marksman D3 performed the successful resuscitation.
The siege remained active at the end; this is combat/AI evidence, not a completed
siege-result demonstration. Detailed half-second telemetry is in the `.bots.json`
sidecar, with native beat markers in `.take.json`.

Long route proof: `Warforge Showcase - squad city long route check.json` records
a healthy actor going from [4.5,-60,-3.5] to [50.29,-52,7.02] near its second-floor
objective, with zero stalls. The earlier local stairs check also passed. City
rehearsals 01/02 are retained as calibration: late flanker arrival and unavailable
upper-wing routes were corrected before rehearsal 03. The corrected set opens
six keep/wing doorways; reapply these if using an older saved city.


Final posture-build rehearsal: **2026-11-06T06_27_11.zip**, 120 seconds,
**281 rounds and 49 completed treatments**. The actual incapacitated stance was
`downed` in telemetry. No successful revival happened in that random battle;
the separate final clinical take demonstrates a successful native revive. Earlier
rehearsal 03 supplies the all-eight-fire and in-battle revival evidence. Preserve
both takes; outcomes and casualties are gameplay, not scripted.

Delivered native Flashback exports in the archive: **Warforge Showcase - squad
medical proof.mp4** (36.15 s) and **Warforge Showcase - squad street engagement
proof.mp4** (21 s, rehearsal 03 ticks 60–480). Both are 1920×1080, 60 fps, H.264
with AAC audio, FOV 50 and angled cameras. Both decoded without errors. The clinical
clip's actual export frame was checked for the downed animation; do not judge it
from a paused seek snapshot alone. Editor-state snapshots, all source ZIPs, beat
logs, telemetry, build/test logs and a dated checksum manifest are archived.
The isolated client is stopped and its filming settings restored. Source changes
are uncommitted; no production/internal-instance update or repository push was made.

## Grenade avoidance (6 November 2026)

`BotGrenades` holds only the soldier's confirmed visual/auditory grenade memories.
WFLib `com.wf.wflib.soldier.SoldierAi` senses live WFLib grenade entities, handles actual bounce-sound events,
and gives emergency locomotion priority over combat and scripted movement.
`BotTactics.escape` reuses the terrain search, aiming for clearance from every
known grenade, retaining turns around obstacles and using a reachable partial
escape when no safe endpoint exists. Queued orders remain intact. Detection has
a 6–10-tick reaction delay; it does not read the exact fuse to time a dodge.
See the operating guide for ranges, memory lifetime and the repeatable fixture.

Live check: `Warforge AI Grenade Dev`, port 25584, native replay
`2026-11-06T01_56_13.zip` (**392 ticks / 19.6 seconds**). This separate instance
was created because the user was using `Warforge Harness Dev` in singleplayer.
Their active world was left alone. In the controlled check:

- A seen M67 caused a route around a full-height wall; maximum displacement 9.50
  blocks, followed by resumption of the conflicting scripted path.
- An M67 behind the actor was detected only through its landing sound; maximum
  displacement 8.88 blocks, followed by order resumption.
- A settled live grenade behind the actor, with perception starting after the
  landing sound, caused zero awareness and zero displacement.
- Neither responding case produced a downed actor.

Archive artifacts: `Warforge Showcase - grenade awareness first check.json`
(all 171 samples) and `Warforge Showcase - grenade reaction proof.mp4`.
The preview uses native Flashback export, FOV 50, yaw -135, pitch 48. These are
controlled behavior checks; a full expanded-city siege has not been rerun with
the grenade response yet. Friendly grenades count as danger; outgoing throws by
the bot itself are ignored for their first eight ticks.

Verification: **22 harness Java tests** (including six new perception/memory
tests) and **17 Python checks** pass. The existing unrelated architecture failure
below remains outside this focused test run. AHF animation timing was unchanged
in this continuation. Restart a filming client to load the updated MineAssault JAR.

## Review of the previous implementation

The previous agent supplied a substantial working foundation: registered Carpet
players, real MineAssault shots/reloads, cover search, suppression, grenades,
multi-floor routes, real Warforge sieges/HUD and moving Flashback exports. The
previous city cut was inspected. This continuation keeps those systems.

Movement problems found in that implementation:

- Exposure was tied directly to a short burst's rest counter, repeatedly toggling
  stand/kneel instead of maintaining a firing posture across several bursts.
- Burst length counted attempted fire ticks, including cadence refusals, rather
  than actual rounds fired. Most apparent bursts were much shorter than ordered.
- `prepare()` set lean to zero; terrain cover selection never selected an actual
  MineAssault/AHF left/right lean.
- A side-step firing position competed with the home-cover movement goal.
- Perception checked an imagined standing eye while the actor was crouched.
- Danger-weighted A* was followed by smoothing that could cut the safe detour
  straight through exposed terrain. Failed routes fell back to running at walls.
- The "crawl" state requested kneeling rather than the actual prone posture.
- Suppression extended along an unlimited aim line even beyond an intervening
  wall. The unstick logic also overwrote a route's step-up jump.

## What changed

`BotPeek` now owns hidden -> entering -> watching -> returning phases. Entering
and returning each allow 12 ticks for the stance transition; watching holds for
40–70 ticks (2–3.5 seconds), followed by 26–50 ticks hidden. Reloads and being
pinned interrupt exposure. A firing pause does not change the body pose.

`BotTactics` tests corner peeks using AHF `StancePose` eye geometry. It prefers
an actual left/right lean from a small 0.22-block positioning step where the
neutral eye is blocked, then standing over low cover, then a clear side-step.
The requested eye displacement is collision-checked. The movement tolerance at
a firing edge is 0.04 blocks; the previous 0.12 tolerance stopped the actor short
enough that its real eye could remain behind the wall. Firing still requires
actual eye-to-target visibility, settled posture/lean, and settled yaw/pitch.

Bot status includes phase, cycle count, requested and actual lean, posture,
position and eye coordinates. These are useful for diagnosing a chosen peek
that cannot actually shoot. Burst counts now advance only on `FIRED`; aim turns
are limited to 10 degrees per server tick, and target retention ignores case.
Prone low crawling uses the real stance path. Failed route retries are throttled;
safe-route smoothing preserves covered detours. Bot driving is disabled in the
Flashback replay server and outside local `wf_showcase_` worlds.

The shared animation timing lives in a **second repository**:
`/home/overlord/Codebases/Advanced-Hitbox-Framework`.
Only its **1.21.1** version was changed: full center-to-side lean takes 10 ticks
(0.5 s, previously 5 ticks), and stand/kneel takes 8 ticks (0.4 s, previously 5).
Owner prediction, server hitboxes and remote playback use the same constants.
Other Minecraft-version sources were not changed. This is shared movement timing,
not a filming-only trick. Install the updated AHF JAR as well as MineAssault.

## What was learned from Anomaly

Source examined at
`/home/overlord/Codebases/anomalymod-xray-monolith-028ccf5f5189`:

- `src/xrGame/stalker_combat_actions.cpp`: lookout has a minimum inertia period;
  holding position lasts roughly 1–3 seconds rather than choosing a new action
  for every shot. Last-seen position/time and cover decisions are separate.
- `src/xrGame/smart_cover_loophole_planner_actions.cpp`: cover has lookout,
  firing, reload and transition actions. A transition's completion changes the
  planner state; it does not assume the body is ready the instant an order changes.
- `src/xrGame/stalker_combat_action_base.cpp`: aim readiness gates firing, and
  weapon type/distance determine burst size and spacing.
- `src/xrGame/ai/stalker/ai_stalker_cover.cpp`: cover selection and its retention
  are explicit tasks, rather than a new random movement each frame.
- `src/xrGame/stalker_combat_planner.cpp`: evaluators expose facts such as seeing
  an enemy, being seen, usable ammunition, cover and readiness to detour; actions
  have conditions and effects. `agent_enemy_manager.cpp` separately assigns enemy
  pressure across squad members. Those are useful later extensions if individual
  target choice/bounding stops being enough; this continuation does not claim
  to implement that full planner or squad assignment system.

The useful ideas here are action persistence, animation readiness, actual firing
positions and remembered threats. No X-Ray source or animation assets were copied
into MineAssault. A general GOAP/planner port is not required for this cast.

## Larger playable set

`warforge_city.py` now builds **240×176** blocks, versus 176×128: 87.5% more area.
The forced rectangle is 165 chunks, below vanilla's 256-chunk command limit.
It adds an enterable loading warehouse with two exits and a stair/mezzanine,
ground-floor passages through three shops, an alternate HQ service entrance,
full-height L-shaped corner cover and more perimeter streets/buildings.
All fills remain within the command block-volume limit.

`city_siege.json` starts A3/A4 in the warehouse and puts attacker reinforcements
behind the market. A1/A2 still start near the existing camp; camp, target and
citadel coordinates remain compatible. `warforge_battle.py` sends different
members along market, avenue and service approaches and allows 120 seconds by
default before the late breach/upstairs beats. The actual ready set is in
`wf_showcase_city02`; the old `wf_showcase_city01` and previous accepted replays
were preserved. Building the city clears its volume: use a fresh filming world
for future layout changes and build before faction/cast setup.

## Checks and reproduction

From MineAssault:

```bash
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew jar test --tests 'com.wf.mineassault.harness.*Test' --offline --console=plain
python3 -m unittest discover -s tools -p test_harness.py -v
```

From Advanced-Hitbox-Framework:

```bash
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew :1.21.1:test --tests com.norwood.ahf.stance.StanceTransitionTest :1.21.1:jar --offline --console=plain
```

Passed: **16 MineAssault Java tests, 16 Python checks and 6 AHF transition tests**.
Checks include phase duration/interruption, lean geometry, non-snapping reversal,
map/chunk command limits and clear space/floors at cast spawns, objectives and
new flank doors. They do not replace the live combat/Flashback checks below.

Install the built MineAssault JAR and
`Advanced-Hitbox-Framework/versions/1.21.1/build/libs/ahf-1.21.1-NeoForge-1.0.10.jar`
into **Warforge Harness Dev**, using temporary copies plus `os.replace` while
stopped (some instance mods were originally hardlinked). Keep the original
internal client untouched. See [HARNESS.md](HARNESS.md) for launch/record/export.

Runtime observations and proof paths are recorded in the main handoff after
the live checks. The first positioning experiment selected/held real lean but
did not fire, exposing the tolerance problem; do not use its replay
`2026-11-05T22_56_54.zip` as accepted combat evidence.

The final `warforge_peek.py` fixture passed live with 15 actual shots, three
exposure cycles and zero vertical drift (`2026-11-05T23_13_07.zip` and its
`.peek.json` trace). The earlier calibrated run still contained an unstick hop;
fine cover corrections now bypass jumping entirely. The fixture temporarily
sets the target creative, then resets its medical state and restores survival.
Potion resistance alone did not prevent WFMedical wounds in this pack.

The revised field take is `2026-11-05T23_22_50.zip`, exported as the six-shot
`Warforge Showcase - expanded city rehearsal HUD.mp4` in Downloads. It contains
188 actual rounds across the cast and reached the flank/grenade/breach markers;
A3/A4 did not fire in that particular revised take, so flanker engagement pacing
remains a concrete next task. Fire is now held until siege declaration; early
outcomes truncate/skip unavailable shots. The grounded peek preview, larger
layout PNG, replay paths and detailed verification are linked in the main handoff.
The dev client is stopped and its session configuration restored.
