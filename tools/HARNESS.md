# Warforge footage harness (Minecraft 1.21.1)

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


For another agent continuing development, start with
[WARFORGE_SHOWCASE_HANDOFF.md](../WARFORGE_SHOWCASE_HANDOFF.md).

The MineAssault MCP bridge drives Flashback and a disposable local filming world.
Use a dedicated Prism instance containing the updated MineAssault JAR, Warforge,
Flashback through Connector, the existing replay payload fix, and Carpet: NeoForged
1.0.8 for scripted players. The development instance is `Warforge Harness Dev`.

Save footage to
`/run/media/overlord/External/The Beginning/Rommie Gear Video Folder/Warforge Archive`
using an unused filename. Pass that destination explicitly to video exporters;
confirm the external drive is mounted before filming.

The custom PDA main menu has a **FLASHBACK REPLAYS** button when Flashback is
installed. It opens Flashback’s native replay browser; Back returns to the PDA.
The showcase takes live in the `Warforge Harness Dev` instance’s
`minecraft/flashback/replays` folder. The internal client has its own replay folder.
The menu change is in `WFModernCore-1.21.1`’s `client/title/TitleMenu.java` and has
been installed in both instances; a running client needs a restart to pick it up.

```bash
python3 tools/ma_mcp.py start --instance 'Warforge Harness Dev' --port 25583 --filming
python3 tools/ma_mcp.py call create_stage_world '{"name":"wf_showcase_take01"}' --port 25583
```

Wait until `get_status` reports `levelLoaded:true` and `screen:"none"`. Staging
commands refuse remote servers, replays and worlds without the `wf_showcase_`
prefix. Creating a world refuses existing saves.

On a later launch, use `open_stage_world` with the same name to reopen that save
instead of creating it again. Run it from the title screen. If Minecraft requests
a backup, this path takes the native backup before continuing.

```bash
python3 tools/warforge_stage.py setup --size 2 --port 25583
python3 tools/warforge_stage.py status --port 25583
python3 tools/warforge_stage.py act A 'move forward' --size 2 --port 25583
python3 tools/warforge_stage.py act all stop --size 2 --port 25583
python3 tools/warforge_stage.py reset --size 2 --port 25583
```

The preset in `scenes/warforge_cast.json` supports two or four members per faction.
Setup builds a small platform, spawns registered server players, places real
citadels, establishes faction membership and equips distinct armor. Cast commands
check that each target is a scripted player before changing equipment, movement
or position. Reset clears those actors' inventories and reapplies the preset.
The recording client remains neutral. Setup is off-camera staging; record normal
gameplay separately when demonstrating creation or equipment consumption.

Record and save a named take:

```bash
python3 tools/ma_mcp.py call recording '{"action":"start","label":"P4-squad-take01"}' --port 25583
python3 tools/ma_mcp.py wait-recording --port 25583
python3 tools/ma_mcp.py call recording '{"action":"mark","label":"S62/start"}' --port 25583
# Direct the cast. Markers need different recording ticks.
python3 tools/ma_mcp.py call recording '{"action":"mark","label":"S62/end"}' --port 25583
python3 tools/ma_mcp.py call recording '{"action":"finish"}' --port 25583
python3 tools/ma_mcp.py wait-save --port 25583
```

`wait-save` returns the completed replay ZIP's relative path. The harness temporarily
uses native quicksave, restores the previous setting and checks the ZIP metadata
before reporting completion. It refuses overlapping takes and replacing a marker
from the same harness tick. Use the existing `open_replay`, `playback`, `set_camera`,
`set_keyframes` and `export_video` tools to render angles from the recording.
Video export uses 20 Mbps rather than the previous incorrect 20 kbps constant.
For a fixed FOV or camera, put keyframes at both ends of the exported range (or
use HOLD interpolation); a lone SMOOTH keyframe does not cover later ticks.

The showcase camera defaults to **FOV 50, diagonal yaw -45°, downward pitch 35°**.
Once a replay is loaded, aim the reusable camera at the center of the action:

```bash
python3 tools/warforge_camera.py --target 0 82 0 --start 3 --end 87 --port 25583
```

`--distance` (default 20 blocks) adjusts framing without changing the lens;
`--yaw` and `--pitch` let individual shots use different three-quarter angles.
The command replaces the current scene's CAMERA/FOV keyframes, including old
intermediate keys, and covers the entire requested interval. Native editor undo
retains the previous keys. This is a perspective camera with an isometric feel.
For clean world exports, enable Flashback's **Hide GUI** export setting (already
enabled in the dev instance). Keep it off for shots requiring Warforge HUD.

`stage_command` executes a local console command and returns its actual result
and feedback. It also accepts `as_player` to supply an actor's entity/position
context for faction acceptance and other setup. Actor movement/use/melee comes
from Carpet. Existing `mineassault stance` and `mineassault shoot` commands can
stage pose and weapon-effect checks; shoot is a debug path, not a replacement
for normal weapon consumption or reload demonstrations.

```bash
python3 tools/ma_mcp.py stop --instance 'Warforge Harness Dev' --port 25583
python3 -m unittest discover -s tools -p test_harness.py -v
```

Startup enables the harness system for the session and preserves audio unless
`--quiet` is explicitly supplied. Stop restores the previous configuration and
trigger file. If someone edits a file during the session, it is preserved and
`mineassault/harness-session.json` retains the backup for review.
`--filming` additionally disables both existing JourneyMap minimap profiles for
the session, so it can hide the map while keeping other HUD elements available.

Recorded menu presentation and replay-correct Warforge HUD timers are separate
remaining work. A successful world replay does not establish those features.

## Verified first slice

The isolated 1.21.1 dev client passed live 2v2 and 4v4 setup: unique registered
players, real faction leaders/members, equipment, group actions, take markers,
ZIP save/reopen, seek and native MP4 export with an audio stream. All eight actors
were found in the reopened 4v4 replay. The latest angled proof exports ticks 15–87
at 1920×1080/60 FPS with FOV 50 and contains all eight actors throughout. Start,
middle and end frames were checked; the video decodes without errors. Live HUD
inspection confirmed JourneyMap is hidden independently of other HUD elements.
Existing filming-world reopen was checked after correcting duplicate backup
button activation. Session configuration restoration was
checked after exit. Nine Python tests and two filming-save validation tests pass.
A broader Java test run also found an unchanged architecture violation:
`view.CluScreen` calls `guided.client.GuidedClient` without a declared system
requirement. This harness change does not modify that code.

## Grenade reactions

Bots react to live WFLib `ThrownCharge` entities, including friendly grenades.
Sight needs an unobstructed ray, an 18-block range and a 140-degree forward cone.
Hearing comes from actual bounce sounds: up to 12 blocks at full volume, reduced
to 35% through an obstruction and further reduced for quieter impacts. Unseen,
silent grenades do not reveal their location to the bot. Last-confirmed positions
are remembered for five seconds; perception refreshes location, not reaction time.

After a 6–10-tick reaction delay, nearby danger overrides firing, reloading,
peeking, suppression and scripted paths. The actor stands, drops ADS/lean and
runs along a reachable route toward 12-block clearance from all known grenades.
It waits outside that area until the hazard is gone, then resumes its queued
order. A blocked exit uses the best reachable partial escape. This is avoidance,
not guaranteed protection from fragments. No precise fuse countdown is used to
schedule the reaction. Status exposes `known_grenades`, `grenade_escapes` and
`grenade_danger` (last perceived position and `seen`/`heard`).

For a repeatable native filming check, use **Warforge Harness Dev**, port **25583**.
From its title screen:

```bash
python3 tools/ma_mcp.py start --instance 'Warforge Harness Dev' --port 25583 --filming
python3 tools/warforge_grenades.py --port 25583 --instance 'Warforge Harness Dev'
```

The check creates a fresh `wf_showcase_grenades_…` world, records actual M67 throws,
tests a wall escape and a hearing-only escape, checks order resumption, and confirms
no reaction to a settled grenade behind the bot when perception starts after its
landing sound. It writes a trace into the external archive and retains the native
replay in the filming instance. It leaves a loaded fixture world afterward; use
`close_stage_world` before rerunning the command. Do not restart the user's active filming
instance just to run this check.

## City siege with squad AI (Warforge HUD in footage)

Needs the patched Warforge build (branch `showcase-replay-hud`, worktree `~/Codebases/WarForge-showcase`, installed
in the dev instance as `warforge-remaintained-1.21.1-neoforge-2.4.3-showcase.jar`; the original snapshot jar is
renamed `.disabled`). Its changes: opt-in `"Show HUD in replays"` client setting; HUD clock follows Flashback replay
time (pause, seek, export); siege entries age by replay time; WarForge is inert inside Flashback's replay server
(it used to tick stale state and send the viewer bogus siege packets); siege-camp/citadel `placer` read no longer
NPEs when Flashback's replay server loads a sync tag (that crash froze exports); the nameless "siege ended" placeholder
no longer draws a `106751991167 days` panel; vein HUD hidden in replays, unsynced yield timer hidden; bleed-out /
give-up deaths fall back to vanilla kill credit, so WFMedical kills score in PRECISE mode.

```bash
python3 tools/ma_mcp.py start --instance 'Warforge Harness Dev' --port 25583 --filming
python3 tools/ma_mcp.py call create_stage_world '{"name":"wf_showcase_city02"}' --port 25583   # or open_stage_world; build only on first creation
python3 tools/warforge_city.py --port 25583                       # build the set FIRST (it clears the volume)
python3 tools/warforge_stage.py setup --scene tools/scenes/city_siege.json --size 4 --port 25583
python3 tools/warforge_battle.py --no-record --no-siege --port 25583   # rehearsal
python3 tools/warforge_battle.py --label city-siege-expanded --length 120 --port 25583   # prints the replay ZIP
```

`--filming` now also sets, for the session only: `Show HUD in replays = true`, new-faction siege grace off, citadel
minimum Y -64 (flat set), siege cooldown 0. Each take terminates a previous take's siege, clears the target chunk's
conquered state, removes the old camp claim (`stage_unclaim`) and re-founds a disbanded defender faction via setup.

Export with the HUD: `export_video` with `"hide_gui": false`. Camera: `warforge_camera.py --target 28 -58 9
--distance 44` (overview) or `--target 27 -58 10 --distance 26 --yaw -60 --pitch 30` (close).

Bots (`stage_bot` / `stage_bots`, WFLib `com.wf.wflib.soldier.SoldierAi` + `BotTactics`): line-of-sight detection with reaction delay,
memory of last-seen positions, cover against known threats (kneel hidden, stand or side-step to shoot), danger-
weighted A* routes, bounding overwatch (at most half a team moving), suppression from near misses/hits (pinned,
low-crawl, worse aim), MG suppressive fire on last-seen positions, aim that settles on a held target plus burst
climb, reloads behind cover, friendly-fire hold. Shots go through `ServerFire.scriptedFire` (real MineAssault
ammunition, cadence, jams, FX, owner-attributed rounds). Downed bots give up through WFMedical's give-up path after
3 s and respawn re-armed. Orders: `mode` post|hold|advance + `anchor`; the battle script only moves objectives.
Kits: attackers Russian EMR + 6B47, defenders US UCP + ACH (scene `armor`). Clean exports: `"hide_gui": true`.

### Round 2: pacing, grenades, floors, shots

- **Shots** (`warforge_shots.py`): six moving shots (establish, camp, windows, avenue, breach, resolution) timed
  from the take's beat log `flashback/replays/<zip>.take.json` (written by `warforge_battle.py` in recording
  ticks). "Action" shots centre on the cast's actual positions at that tick. Each shot is a SMOOTH CAMERA/FOV move
  exported on its own and joined by ffmpeg (`-c copy`). `--clean` hides the GUI. A loaded replay is assumed to be
  `--replay` unless `--reopen`.
  `python3 tools/warforge_shots.py --replay 2026-11-05T21_25_29.zip --out "...cut HUD.mp4" --port 25583`
- **Back-to-back exports**: Flashback runs a set export job only while its editor UI is inactive, a flag updated
  per rendered frame; with the window on hidden workspace 15 nothing clears it after an export, so the second job
  used to wait forever. `FlashbackBridge` clears `ReplayUI.activeLastFrame` when it queues a job.
- **Pacing**: while the siege runs, the leading side aims worse and the trailing side better (rubber band), released
  for the last 25 s so it resolves; the take ends 10 s after the siege does, holding the outcome panel.
- **Grenades**: `stage_bot` `grenades` (hotbar) and `throw` + `at`; throws go through `GrenadeHandling.command`
  (pin with the arm cocked, then throw) on an arc solved for WFLib `ThrownCharge` (gravity 0.024525, drag 0.995). Bots
  also frag enemies who went behind cover 1.5-7 s ago, 8-26 blocks away, never within 6 blocks of a teammate.
- **Floors**: A* steps up/down one block (stairs, slabs); the HQ north wing has a courtyard door and two flights to
  floors 1 and 2 (`warforge_city.py` `hq_stairs`). The breach beat sends defenders upstairs and attackers after them.
- **Deaths**: a downed bot lies 4.5-7.5 s before giving up; a puff marks where Carpet removes the body. Posted
  bots rotate through `posts` on each respawn.
- **Timers in replays**: `stage_resync` resends WarForge's time update at take start (WarForge only sends it at login
  and on day changes), so "Next yields" is in the recording.
- **Verified in the editor (take 11)**: HUD pixel-identical after 30 s paused and after seeking back and forth;
  no panel before the siege start; tick 600 vs 1200 timers 30 s apart.

### Current continuation: deliberate peeking and larger playable district

See [WARFORGE_AI_NOTES.md](WARFORGE_AI_NOTES.md) for the review, Anomaly source
findings, movement changes, map layout and checks. Bots now hold exposure across
bursts and choose actual MineAssault corner lean; firing waits for a settled,
unobstructed eye. The **1.21.1 AHF JAR must also be rebuilt/installed** for the
slower shared lean and stand/kneel transitions. The new set is 240×176 blocks in
`wf_showcase_city02`; old city/takes are retained. The phase script defaults to
120 seconds and uses warehouse/market/service approaches. Do not rebuild the
set over existing factions or actors.

Repeat the small autonomous lean/grounding regression before a siege:

```bash
python3 tools/warforge_peek.py --port 25583 --label peek-grounded-check
```

It moves/rearms scripted A1/D2, clears a small west-side test area, temporarily
sets D2 creative, records 14 seconds, restores survival/medical state and writes
a `.peek.json` beside the replay. It refuses an active recording/save/siege and
fails if no shots fire, full lean is never reached, or the actor hops off the
ground. Use it as a movement check, not kill/scoring evidence.


## Squad and medical rehearsal (6 November)

Use **Warforge Harness Dev**, port **25583**, for every filming task.
Fixtures require the title screen and create fresh disposable worlds; save and
leave an active world before running them.
Start with `ma_mcp.py start --instance 'Warforge Harness Dev' --port 25583 --filming`.
From the title screen:

```bash
python3 tools/warforge_squad_check.py --kind medical --port 25583
# After finishing recording, save/leave that disposable filming world:
python3 tools/ma_mcp.py call close_stage_world '{}' --port 25583
python3 tools/warforge_squad_check.py --kind field --port 25583
```

Each check creates a new `wf_showcase_` save and records through native Flashback.
JSON traces and footage belong in the external Warforge Archive; existing names
are refused. Medical injury commands are fixture setup. Treatment uses normal
WFMedical channels, reach, item consumption, interruption and CPR chance.

`stage_bot` accepts `squad` and `role:medic`. Every armed actor gets one bandage,
splint, blood bag, medkit, painkiller and suture kit; medics get four of each.
Bleeding control and blood volume take priority over wound repair and pain relief.
An arm injury can prevent weapon/item use while the soldier remains mobile;
actual unconscious/downed state is separate. Healthy members approach casualties,
stabilize them and attempt native resuscitation while another member covers.
CPR can fail; supplies are finite until the next scripted respawn/rearm.

`stage_squad {"team":"A","squad":"main","anchor":[26.5,-60,14.5],"mode":"advance"}`
assigns formation slots with medic/MG behind rifles. Squad contact reports convey
last observed positions after a delay. The recipient must see a target before
acquiring it. Bounds rotate within each fire-team; routine self-care is staggered.
Actual gunfire can be heard through clear space up to 64 blocks, or up to 20
through an obstruction. Smoke blocks visual targeting, without muffling gunfire.
Friendly smoke is recognized; unknown grenade sounds still warrant caution.

For a city rehearsal in the filming instance, create a NEW flat filming world,
build with `warforge_city.py --port 25583`, then run:

```bash
python3 tools/warforge_battle.py --port 25583 --instance 'Warforge Harness Dev' --label squad-siege --length 120
```

The battle script writes `.take.json` beat ticks and `.bots.json` regular telemetry
beside the saved replay in the selected instance. Copy these with the native ZIP
into the external archive. The title-menu replay browser can open archive ZIPs.

## Animation suite

`tools/anim_suite/` stages a soldier in ~100 poses and movements, traces the rendered joints, photographs four angles and ranks the cases by wobble and contortion; see its README.
