# Warforge showcase — agent handoff

Updated 5 November 2026 (America/Los_Angeles). This is the implementation-status
entry point. Read [the operating guide](tools/HARNESS.md) for normal usage and the
linked planning documents for the full shot list and future design. Proposed
features in those plans are not evidence that they are implemented.

## Update 5 November 2026 night: round 2 (shots, pacing, grenades, floors, export fix)

Accepted footage: `Warforge Showcase - city siege cut HUD.mp4` and `... cut clean.mp4` (92.4 s, six moving shots,
take 11 `flashback/replays/2026-11-05T21_25_29.zip`: smoke on the avenue, frag into the courtyard, defenders upstairs,
counter 5 -> 0 to defend, ends on "WFBlue held"). All clips, older proofs included, are copied to
`/run/media/overlord/External/The Beginning/Rommie Gear Video Folder/Warforge Archive`.
Warforge upstream fixes: branch `fix/flashback-replay-hud` (worktree `~/Codebases/WarForge-upstream-pr`, on
`origin/multi-version` 522797b, compiles on all four nodes, 40/40 tests) is local only: pushing and opening the PR
need the user's go-ahead. The PR text is in that worktree as `PR_BODY.md` (untracked).

## Update 5 November 2026 evening: city siege, squad AI, HUD in exports

User requests this round: MineAssault guns on the cast, a detailed city set, more intelligent combat in the spirit of
Steve's Army (GPL-3.0: behaviours reimplemented, no code copied), modern-military MineAssault pack armour, and the
Warforge HUD visible in footage. See the new section in [HARNESS.md](tools/HARNESS.md) for usage.

Verified in the dev client: real 4v4 siege started by a placed camp and the camp UI's start request; attributed kills
both ways moving the counters (take 9: 5/20 -> 2/23, defenders repelled it; take 8: attackers won and the defender
faction was disbanded); HUD timer advancing with replay time in exports; no replay-server crash; exports decode
cleanly. Accepted footage (Downloads): `Warforge Showcase - city siege take09 HUD.mp4` (90.8 s overview) and
`... take09 close HUD.mp4` (45 s close angle), from `flashback/replays/2026-11-05T20_46_10.zip`.
Earlier takes in the replay folder (20_04_38 rain/old AI, 20_27_23 and 20_28_17 aborted, 20_33_07 no kills,
20_36_39 aborted, 20_38_55 rain, 20_44_14 late camp) are not accepted footage.

Not done / not verified: pause-and-hold and backward-seek HUD checks in the editor (only sequential exports were
checked); the yield timer is hidden in replays rather than recorded; recorded menus; grenades; bots only fight on
one floor level (posts handle windows); Warforge changes are uncommitted on worktree branch `showcase-replay-hud`
(based on d60be4c, the installed snapshot's commit) and not upstreamed; MineAssault harness changes uncommitted.

## User intent and decisions

The user supplied `/home/overlord/Downloads/Warforge Showcase.txt` and requested:

- a complete, reasonable on-camera checklist for the script;
- automation to collect showcase footage, extending the existing harness;
- a separate study of [How to Actually Counter Drones](https://www.youtube.com/watch?v=zYZEOp9YiGc)
  and a way to create similar tactical explainers for Warforge;
- implementation, not just research or a proposed plan.

Decisions explicitly made by the user:

- **Flashback for the entire footage recording/export workflow.** Continue that
  approach for menus, HUD and tactical presentation. Do not substitute OBS or
  an external 3D rendering workflow.
- **Minecraft 1.21.1 / existing internal client.** Development uses an isolated
  copy of that client, not a different Minecraft version or a stripped-down pack.
- **Multiple visible faction members are essential, especially for the siege.**
  The target showcase cast is 4 attackers and 4 defenders plus a neutral recorder.
  The working backend also supports 2v2 for smaller validation runs.
- **No JourneyMap minimap in footage.** Preserve other HUD when a shot needs it.
- **FOV about 50 and interesting angled, pseudo-isometric views.** The implemented
  default is FOV 50, yaw -45°, downward pitch 35°; vary the diagonal/distance per
  shot as appropriate. Straight overhead remains useful for tactical diagrams.

The user has authorized harness development and the necessary local tests. No
commit, push, publication or modification of the original client was requested.

## Workspace and exact stopping point

Repository: `/home/overlord/Codebases/MineAssault`.
HEAD at handoff: `71d8e27` (`asset inclusions`). **The harness work is uncommitted**,
including new untracked files. Preserve it; do not reset or clean the working tree.

The dev client is **stopped**. Its harness session backup was removed after
successful restoration. Both JourneyMap minimap profiles were restored to their
prior enabled state; the next filming launch must use `--filming` again.

The following pre-existing changes are unrelated; leave them alone:

```text
 M .claude/worktrees/equipment-skins
?? .claude/worktrees/instance-build/
?? .claude/worktrees/maven-local-first.gradle
```

Original Prism instance, left untouched:

```text
/home/overlord/.local/share/PrismLauncher/instances/wf2-internal-client-0.1.0-internal.20261017-2139
```

Isolated working instance: **Warforge Harness Dev**. Its game directory is:

```text
/home/overlord/.local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft
```

Use MCP port **25583** for this instance. The CLI still defaults to the original
instance and port 25581 if not told otherwise: specify `--instance` on start/stop
and `--port` on calls. The launcher moves its own window to Hyprland workspace 15.
Do not kill other Java/Minecraft clients; an unrelated NTM client was running
during development. Pack startup typically takes roughly 90–130 seconds.

## Planning and delivered artifacts

| Artifact | Location and purpose |
|---|---|
| Original script | [Warforge Showcase.txt](</home/overlord/Downloads/Warforge Showcase.txt>) |
| Filming plan | [Warforge Showcase - Filming Plan.md](</home/overlord/Downloads/Warforge Showcase - Filming Plan.md>): scene batching, narration corrections, camera defaults, full checklist |
| Editable checklist | [Warforge Showcase - Shot List.csv](</home/overlord/Downloads/Warforge Showcase - Shot List.csv>): **63 entries, 57 core / 3 conditional / 3 optional** |
| Tactical reference study | [Warforge Showcase - Tactical Animation Brief.md](</home/overlord/Downloads/Warforge Showcase - Tactical Animation Brief.md>): visual analysis, original Warforge visual system and 75-second storyboard |
| Detailed development plan | [Warforge Showcase - Harness Development Plan.md](</home/overlord/Downloads/Warforge Showcase - Harness Development Plan.md>): state/UI hooks, actor requirements, next milestones and acceptance checks |
| Latest proof clip | [Warforge Harness - 4v4 angled proof.mp4](</home/overlord/Downloads/Warforge Harness - 4v4 angled proof.mp4>) |
| Decoded proof frame | [Warforge Harness - 4v4 angled proof.png](</home/overlord/Downloads/Warforge Harness - 4v4 angled proof.png>) |

Keep existing shot IDs stable. New entries 61 (membership), 62 (squad siege) and
63 (presence) were inserted into their logical sections, not sorted numerically.
The checklist is visual beats, not 63 mandatory separate recording sessions.

The tactical reference uses flat top-down terrain, simple colored units, paths,
translucent zones, labels and recap panels. The creator's actual software was
**not established**. The proposed Warforge version uses recorded world events
and replay-time presentation captured by Flashback. No tactical renderer has
been implemented yet. Native orthographic world projection was not established;
a captured 2D board is the proposed fully flat option.

## Implemented code

| File | What it now does |
|---|---|
| [FlashbackBridge.java](src/main/java/com/wf/mineassault/harness/FlashbackBridge.java) | Native recording start/status/mark/pause/finish through reflection; owned-take checks; labeled markers; async ZIP completion detection; refuses replay switching during recording/save; fixes export bitrate from 20,000 to **20,000,000 bps** |
| [HarnessMcp.java](src/main/java/com/wf/mineassault/harness/HarnessMcp.java) | Exposes `recording`, `create_stage_world`, `open_stage_world`, `stage_command`, `stage_players`, `stage_faction`; preserves audio by default and disables pause on lost focus during the session |
| [HarnessStage.java](src/main/java/com/wf/mineassault/harness/HarnessStage.java) | Creates/reopens disposable flat local worlds; server-thread commands with actual success/result/messages; real player/faction/role inspection; real citadel placement and faction creation |
| [ma_mcp.py](tools/ma_mcp.py) | Importable CLI, explicit instance/quiet/filming options, session configuration journal/restoration, recording/save polling, MCP error handling |
| [warforge_stage.py](tools/warforge_stage.py) | `setup/status/act/reset/despawn`; 2v2 or 4v4; rejects human cast-name collisions; uses Carpet player commands, real faction invitations/acceptance, loadouts and case-insensitive player lookup |
| [warforge_cast.json](tools/scenes/warforge_cast.json) | Stable `WF_A1..A4` / `WF_D1..D4` identities, two factions, positions, citadels, uniforms |
| [warforge_camera.py](tools/warforge_camera.py) | Fixed three-quarter shot around a target point; FOV 50; full-range endpoint keys; clears old CAMERA/FOV keys through native undoable editing; rejects disabled/conflicting camera tracks |
| [test_harness.py](tools/test_harness.py) | Nine Python checks for restoration, minimap hiding, human-player refusal, case folding, actual command failure, stable cast sizes, camera math and FOV endpoint coverage |
| [HarnessStageTest.java](src/test/java/com/wf/mineassault/harness/HarnessStageTest.java) | Two Java checks for allowed filming-save names and refusal of normal saves/path escapes |
| [HARNESS.md](tools/HARNESS.md) | Operating guide and verified scope |

No new compile-time Flashback or Carpet dependency was added. Reuse the existing
MCP transport, reflection bridge and native Flashback editor/exporter.

### Actor and world behavior

Carpet: NeoForged provides `carpet.patches.EntityPlayerMPFake`: registered
`ServerPlayer`s in the actual PlayerList. They are not decorative NPCs or generic
machine fake players. Real Warforge membership and roles were verified.

The current preset creates **WFOrange** (gold chestplates) and **WFBlue** (iron
chestplates). A1 and D1 are currently **leaders**; remaining actors are members.
The storyboard's attacker-officer role is a future setup adjustment. Skins are
currently vanilla profile defaults, not selected custom skins.

Citadels are at `(-64,81,0)` and `(64,81,0)`; setup builds a stone deck at y=80,
x=-80..80, z=-12..12. This is a test stage, not the planned industrial siege base.
Setup/reset uses operator helpers off camera. It does not establish that normal
creation clicks, resource costs, protection rules or reload consumption were filmed.

`--size 2` means two per side; default size is four per side. Use the matching
size on subsequent group/reset/despawn commands. Carpet may normalize profile
names to lowercase; lookup is deliberately case-insensitive. Unknown profile
lookup can take about 30 seconds before falling back to an offline profile.
Stable unique UUIDs across local worlds were checked.

Group actions are currently individual command submissions, **not a synchronized
server-tick action track**. Reset stops/repositions/heals/reequips the cast and
clears their inventories; it does not roll back terrain, factions or siege state.
Do not assume actors remain logged in after reopening a world; inspect and rerun
setup as needed. The recorder remains outside both factions.

Staging refuses remote servers, replays and worlds without the `wf_showcase_`
prefix. Names are restricted to `[A-Za-z0-9_-]{1,48}`. Creation refuses existing
saves. Reopen uses native Minecraft backups when prompted. **Keep the screen
identity guard after pressing the backup button**: the screen can remain visible
during asynchronous loading; pressing it twice started two servers in one test.
That bug was corrected and normal reopening then passed.

## Installed runtime and build

The dev pack has Minecraft 1.21.1, NeoForge 21.1.262, Flashback 0.39.10 through
Connector 2.0.0-beta.17, Warforge 2.4.3 snapshot, WFLib 1.8.38, MineAssault 0.1.21
and the existing `replayfix.jar`. A different `flashback_neoforge_fixed` JAR is
disabled; do not enable competing Flashback implementations.

Carpet was added **only to the dev instance**:

```text
neoforge-carpet-1.21.1-1.0.8+v251027.jar
https://cdn.modrinth.com/data/XqqOkvZz/versions/lnOeoKcQ/neoforge-carpet-1.21.1-1.0.8%2Bv251027.jar
SHA512: 1251195e45340b475b6ee8ea7712b33d9f5f84c87ec1f783e6276b12fc93cec877cefcfb083758395d09da5a890de5c659bbb1357e7092d5c70567b22629038e
```

Build and focused checks, from the repository:

```bash
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew jar test --tests com.wf.mineassault.harness.HarnessStageTest --offline --console=plain
python3 -m unittest discover -s tools -p test_harness.py -v
```

Both passed: nine Python tests and two Java tests. An earlier broader Java run
also passed nine pose-analysis tests but failed the existing `SystemBoundaryTest`:
`view.CluScreen.onGui` calls `guided.client.GuidedClient.lockState()` without a
declared system dependency. No change was made to that unrelated code. Do not
report the entire test suite as passing.

Built JAR: `build/libs/mineassault-0.1.21.jar` (about 165 MB). At handoff, its
SHA256 and the installed dev JAR's SHA256 both equal:

```text
85fa78d56e328cb086cf8b4f5e9744fcf7507bf288194fc0bbcdac1134ddd452
```

Some dev-instance mods were initially hardlinked from the original client.
**Replace the dev JAR atomically; never overwrite a potentially shared inode.**
With the dev game stopped, the installation used:

```python
import os, shutil
from pathlib import Path
source = Path("build/libs/mineassault-0.1.21.jar")
destination = Path("/home/overlord/.local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft/mods/mineassault-0.1.21.jar")
temporary = destination.with_suffix(".jar.new")
shutil.copyfile(source, temporary)
os.replace(temporary, destination)
```

## Verified recordings and camera reproduction

Paths below are relative to the dev game directory:

| Save/replay | Observed contents |
|---|---|
| `saves/wf_showcase_cast01` | Disposable 2v2 stage |
| `saves/wf_showcase_cast02` | Disposable 4v4 stage |
| `flashback/replays/2026-11-05T18_29_18.zip` | `cast-smoke-2v2`, 1,061 ticks, `S62/start` at 297 and `S62/end` at 338 |
| `flashback/replays/2026-11-05T18_36_42.zip` | `cast-proof-4v4`, 88 ticks, `S62/start` at 3 and `S62/end` at 87 |

The latest angled proof uses **ticks 15–87** of the 4v4 replay. The first few
ticks were trimmed because teleport interpolation had not settled. This proof
uses a compact formation near x=±6 and z=-4.5..4.5, rather than the cast preset's
citadel-side starting positions. It is **not an active siege or a scored-kill test**.

Output was verified as H.264, 1920×1080, 60 FPS, 3.6 seconds, with an AAC audio
stream. The whole file decoded without errors. Start/middle/end frames showed
all eight actors in the fixed diagonal view and no minimap. An audio stream is
not proof that a particular gameplay sound is audible; validate weapon/audio
events separately. Blue Warforge boundary beams appear toward the end; their
presentation/replay behavior has not been validated.

Older `2v2 proof.mp4` and `4v4 proof.mp4` clips in Downloads used the former bad
20 kbps export constant. Prefer the **angled proof** linked above. The new export
requests 20 Mbps; the static proof's actual encoded bitrate was about 6 Mbps.

To reopen and frame the known recording:

```bash
cd /home/overlord/Codebases/MineAssault
python3 tools/ma_mcp.py start --instance 'Warforge Harness Dev' --port 25583 --filming
python3 tools/ma_mcp.py call open_replay '{"name":"2026-11-05T18_36_42.zip"}' --port 25583
python3 tools/ma_mcp.py wait-replay --port 25583
python3 tools/warforge_camera.py --target 0 82 0 --start 15 --end 87 --port 25583
python3 tools/ma_mcp.py wait-tick 15 --port 25583
```

For a new export choose an unused output path; existing exporter code can
overwrite files. Example (do not overwrite the accepted proof):

```bash
python3 tools/ma_mcp.py call export_video '{"file":"/home/overlord/Downloads/Warforge Harness - 4v4 rerender.mp4","start_tick":15,"end_tick":87,"width":1920,"height":1080,"record_audio":true}' --port 25583
python3 tools/ma_mcp.py wait-export --port 25583
ffprobe -v error -show_streams -show_format '/home/overlord/Downloads/Warforge Harness - 4v4 rerender.mp4'
ffmpeg -hide_banner -loglevel error -i '/home/overlord/Downloads/Warforge Harness - 4v4 rerender.mp4' -f null -
python3 tools/ma_mcp.py stop --instance 'Warforge Harness Dev' --port 25583
```

`wait-export` currently only sees `exporting:false`: it cannot distinguish
success, cancellation or failure. Check the actual file and decoded frames.
Native FPS, codec, audio and no-GUI choices otherwise inherit editor settings.
The dev config `config/flashback/flashback.json` has `internalExport.noGui=true`
for clean world exports. Turn that off for a future HUD shot.

### Camera and launch details that must not be lost

- A **single SMOOTH FOV keyframe stops applying after its tick**. Cover the shot
  with endpoints, or use HOLD interpolation. The camera helper installs endpoints
  for both CAMERA and FOV and removes old intermediate keys. It changes the current
  editor scene's camera/FOV tracks; native undo retains the previous keys.
- Camera keyframes store **feet coordinates**, while `set_camera` takes **eye
  coordinates**. The helper subtracts 1.62 blocks. Minecraft yaw 0 faces +Z,
  +90 faces -X; positive pitch looks downward. Default target distance is 20 blocks.
- FOV 50 is installed by the helper into the replay; it is not a global change
  to the original client's gameplay options. Apply it for each new shot/replay.
- `--filming` temporarily disables both existing JourneyMap minimap profiles
  under `journeymap/config/*/journeymap.minimap*.config`. Live inspection confirmed
  the map was hidden while other HUD remained. This is independent of Hide GUI.
- Startup temporarily enables `config/mineassault-systems.toml`'s harness gate
  and writes `mineassault/harness.json`. Audio is preserved unless `--quiet` is
  explicitly supplied. Pause on lost focus is disabled for the session.
- `mineassault/harness-session.json` journals exact before/after file text.
  Stop restores unchanged session files. If a file was edited meanwhile, it is
  preserved and its backup remains for review. Do not blindly delete that backup.
- Screenshot MCP results include image/base64 content. Use CLI output handling,
  or save through the screenshot tool and inspect the file; do not dump raw
  screenshot results into the agent conversation.

For new live takes use [HARNESS.md](tools/HARNESS.md). Create a fresh uniquely named
`wf_showcase_...` world or reopen an existing one from the title screen. **Wait for
`levelLoaded:true` and `screen:"none"` before further dependent actions.** Record
only after cast movement/teleports have settled. Recorder markers must land on
different recording ticks. Finish/save before switching into a replay; save
completion is checked by opening the new ZIP and matching its take metadata.

## Remaining work and next concrete milestone

The first slice proves real cast membership, basic movement/poses/equipment,
recording, markers, save/reopen, seek, camera/FOV and native export. Still missing:

1. **Siege behavior acceptance:** real 2v2 siege, normal player-attributed kills,
   observed score/timer change, one attacker stays versus all leave, then scale
   the same checks to 4v4. Visible extras alone do not prove kill/presence semantics.
2. **Replay-correct Warforge state/HUD:** record missing client state, restore
   on snapshots/seeks, and derive visual deadlines from replay time. Pause and
   rewind must not keep aging timers against the current wall clock.
3. **Recorded UI presentation:** creation, claims/upgrades and insurance first.
   Input automation by itself does not make menus exportable. Playback must be
   read-only and render the observed state without issuing gameplay requests.
4. **Timed action tracks and gameplay loadouts:** repeatable routes/aim/actions,
   proper modded gun use/reload, selected skins and synchronized groups. Existing
   `mineassault shoot` debug rendering is not evidence of normal ammunition use,
   real combat attribution or replay-correct reloads.
5. **Shot runner:** explicit export settings, camera/presentation isolation,
   named outputs, preview frames, real success/failure reporting, manifest/take log.
6. **Actual base and tactical presentation:** construct readable staged scenery;
   implement chunk/unit/zone/path/label overlays or a flat captured board after
   recorded state/UI is reliable. No full showcase footage collection yet.

Continue with **one real 2v2 siege plus replay-correct siege HUD**. Verify a genuine
kill, timer progress and presence change; save/reopen, seek backward/directly to
the same event and compare with sequential playback. Hold a tick for 30 seconds:
its displayed timer must remain fixed. Export both clean and participant-HUD
versions through Flashback. Do this before automating dozens of takes.

### Source findings for the next agent

Relevant gameplay repository: `/home/overlord/Codebases/WarForge-1.21.1`.
The plan links specific classes and source evidence. Start with:

- `client/ClientPackets.java`, `ClientSiegeState.java`, `hud/SiegeHud.java`:
  client packet handling rebases deadlines onto `System.currentTimeMillis()`,
  HUD reads wall-clock time, and caches age on client ticks. Fix creation,
  consumption and seek restoration together; a one-line clock replacement is
  insufficient. Yield/vein effects also need auditing when those shots are built.
- An existing `FlashbackReplay` helper had no callers in the inspected source.
  Its presence is not evidence of functioning replay HUD integration.
- Flashback `getVisualMillis`, custom Action registration,
  `Recorder.submitCustomTask` and snapshot hooks are candidate integration points.
  Preserve initial/full snapshot state plus deltas, reset on replay changes,
  and restore in order before exporting frames.
- The inspected upstream Flashback ignores normal menu/container packets;
  `ExportJob` clears the active screen. Use a captured presentation pass for
  recorded UI, not a live screen that happens to look correct.
- `replayfix.jar` skips NeoForge negotiation restrictions for unnegotiated
  replay connections. It does not capture menus or reconstruct Warforge caches.
- Actor acceptance must use PlayerList membership and actual faction UUIDs.
  Online count/presence and PRECISE kill attribution depend on real server players.

Upstream research used Flashback branch 1.21, commit `483f1439a2e6` (source
properties said 0.39.9); the installed build is 0.39.10. The recorder/camera/export
APIs used here passed live tests. New state/action/UI hooks still require their
own installed-version checks. Partial reference source downloads may remain
under `/tmp/warforge-flashback-source` and `/tmp/warforge-carpet-source`; do not
depend on temporary files being complete or durable.

### Script/rules corrections already identified

Read the filming plan's narration corrections before recording demonstrations.
In particular: insurance redemption belongs to the defeated leader; physical
camp placement requires eligible cardinal adjacency; map declaration consumes
an item without placing a physical camp; siege zones are **square chunk radii
around the camp/launch anchor**, with a separate target chunk. The inspected
defaults use inner radius 1 (3×3) and battle radius 2 (5×5). MineTime is disabled
in the inspected default config; do not claim its protection is universally on.
Failed sieges do not roll back destroyed terrain, and cooldown is measured from
the previous start. Verify actual pack configuration and historical/release
claims before publishing narration.

## Pasteable continuation request

> Read `/home/overlord/Codebases/MineAssault/WARFORGE_SHOWCASE_HANDOFF.md` and
> `tools/HARNESS.md`, inspect the existing uncommitted harness changes, and
> continue the Warforge filming harness for the existing 1.21.1 internal client.
> Use the isolated `Warforge Harness Dev` instance, Flashback for all footage,
> the existing registered 2v2/4v4 cast backend, hidden JourneyMap, FOV 50 and
> angled pseudo-isometric cameras. Next validate a genuine 2v2 siege with kills,
> timer and presence changes, then make its HUD/state correct through replay
> pause, seek and native export. Preserve unrelated user changes and the original
> client. Clearly distinguish completed runtime checks from proposed features.
