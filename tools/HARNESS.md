# Warforge footage harness (Minecraft 1.21.1)

For another agent continuing development, start with
[WARFORGE_SHOWCASE_HANDOFF.md](../WARFORGE_SHOWCASE_HANDOFF.md).

The MineAssault MCP bridge drives Flashback and a disposable local filming world.
Use a dedicated Prism instance containing the updated MineAssault JAR, Warforge,
Flashback through Connector, the existing replay payload fix, and Carpet: NeoForged
1.0.8 for scripted players. The development instance is `Warforge Harness Dev`.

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
python3 tools/ma_mcp.py call create_stage_world '{"name":"wf_showcase_city01"}' --port 25583   # or open_stage_world
python3 tools/warforge_city.py --port 25583                       # build the set FIRST (it clears the volume)
python3 tools/warforge_stage.py setup --scene scenes/city_siege.json --size 4 --port 25583
python3 tools/warforge_battle.py --no-record --no-siege --port 25583   # rehearsal
python3 tools/warforge_battle.py --label city-siege-take10 --length 90 --port 25583   # prints the replay ZIP
```

`--filming` now also sets, for the session only: `Show HUD in replays = true`, new-faction siege grace off, citadel
minimum Y -64 (flat set), siege cooldown 0. Each take terminates a previous take's siege, clears the target chunk's
conquered state, removes the old camp claim (`stage_unclaim`) and re-founds a disbanded defender faction via setup.

Export with the HUD: `export_video` with `"hide_gui": false`. Camera: `warforge_camera.py --target 28 -58 9
--distance 44` (overview) or `--target 27 -58 10 --distance 26 --yaw -60 --pitch 30` (close).

Bots (`stage_bot` / `stage_bots`, `HarnessBots` + `BotTactics`): line-of-sight detection with reaction delay,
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
