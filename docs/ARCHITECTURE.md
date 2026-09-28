# Architecture

NeoForge 1.21.1, Java 21, ModDevGradle. Deps: WFLib `[1.7.0,2)` required, AHF `[1.0.3,2)` required, GemRender `[0.1.1,1)` required CLIENT, PlayerAnimator required CLIENT, WFMedical + WFWeight optional.

## Repos touched
| repo | role |
|---|---|
| `Advanced-Hitbox-Framework` (AHF) | humanoid hit parts, entity history (lag comp), stance state + pose + render, RTT probe, pose library (PA JSON as rig data) |
| `WF-Ballistics` (WFLib) | rounds: AHF sweep + rewind, parts on strike, per-round damage scale, pierce seam, spawn shooter/seq, client prediction + adoption, virtual flight, block pen (data map table), impact effects, energy-scaled armour pen |
| `WFMedical` | rig -> AHF; downed/crawl -> AHF posture; strike classification; sway yield + export |
| `ywzj_vehicle`, `Warfactory-Modern-Core`, `Warfactory-2` | consume WFLib 1.6.3 + AHF 1.0.3 |
| `MineAssault` | content, items, input, netcode, viewmodel, FX, stance rules |
| `modular-archive-gltf` | `convert_mineassault.py`: MW enhanced guns -> MineAssault packs |

## Jars
- One source per jar: `WF-Ballistics/build/libs`, `GemRender/versions/1.21.1/build/libs`, `Advanced-Hitbox-Framework/versions/1.21.1/build/libs`. Consumers copy atomically (`cp x.tmp && mv`).
- Version bump on every API change; consumers declare ranges. `wflib-1.2.0.jar` exists in 4 different builds on disk => stale copies undetectable without bumps.
- GemRender jar name `gemrender-*.jar` (mc-harness regex).

## Content packs
- `<gamedir>/mineassault/packs/<dir|zip>`, scanned at mod construction (both sides).
- Layout: `pack.mcmeta` + `assets/<ns>/...` + `mineassault/<ns>/{rounds,magazines,guns,attachments}/<id>.json`.
- Definitions read once per launch; items + WFLib presets registered in `RegisterEvent` (single-threaded; mod construction is parallel). Definition reload FORBIDDEN.
- Client: packs = required always-on resource packs (`AddPackFindersEvent`).
- Handshake: `ICustomConfigurationTask` + configuration payload `(packId, sha256 defs)`; runs AFTER NeoForge registry sync => catches drift only when item ids match. Missing pack => NeoForge unknown-keys disconnect; append namespace->pack hint. Singleplayer skips registry sync.
- Credit groups (nakara, warzone, levka) = own packs, own namespace, `CREDITS.md`.

## Definitions
### Round
| field | meaning |
|---|---|
| `calibre` | RL, acceptance key (`7.62x39` != `7.62x51`) |
| `caliberMm` | WFLib threat (`<20` => SMALL_ARMS) |
| `projectileMassKg`, `speed` (m/s), `drag`, `quadraticDrag` | flight |
| `damagePerKJ` | HP per kJ at impact |
| `pellets` | projectiles per round (shotshell), <= 256 (keys one ack carries) |
| `tracer` rgb, `pierce {dt, dr}`, `explosive {warhead, size}` | |
| `massKg` | carried mass (WFWeight) |
| `blockPen` | mm steel at muzzle -> `KineticPreset.blockPen` (pierce, blocks kept; WFLib guide §29b); motor => refused. WFLib `penetration` (drill, destroys) 0 |
| `effects` | `[{id, on, chance, ...params}]` -> `KineticPreset.effect` (WFLib guide §29c); `wflib:*` bound at parse, others at `RegisterEvent` (registered after parse) => `PackException` there |
| `casing` | spent case kind (casing model, phase 9) |
| `sounds` | `impact[.<surface>]`, `flyby`, `crack` (SOUND_PROPOSAL adopted; pass rules per row 9, PACK_FORMAT); explosive => refused |

### Magazine
`calibre`, `capacity`, `feed: box|belt`, `maxLinks` (belt), `massKg`.

### Gun
| field | meaning |
|---|---|
| `feed` | `magazine{accepts: #tag|[ids]}` / `internal{capacity, perRound}` / `belt{accepts}` |
| `action` | `open` / `closed` (+1 chamber) / `manual` (cycle per shot) |
| `fireModes`, `burst`, `rpm` | |
| `ballistics` | `velocityFactor`, `damageFactor` (per-gun; shared round) |
| `spread` | deg: `stand, kneel, prone, move, ads` |
| `recoil` | pitch/yaw curves + recovery |
| `ads` | `time`, `aimNode`, `zoom` |
| `slots` | `slot -> {accepts, node, placement per attachment}` |
| `animations` | action -> `{clip, start, end, speed}` |
| `sounds`, `massKg`, `coopReload`, `bipod` | |
| `flash` | muzzle preset; `none` => no flash |

### Attachment
`slot`, `modifiers` (TACZ form `{addend, percent, multiplier}` per stat; MW factors -> `multiplier`), `sight {aimNode, zoom[], pip, lensNode, reticle}`, `massKg`.

## Items + components
| item | components |
|---|---|
| gun | `gun_state {mag: Optional<MagRef(Holder<Item>, MagContents)>, internal: MagContents, chamber: Optional<round>, bolt: READY|SPENT, mode, attachments: Map<slot, Holder<Item>>}` |
| magazine | `mag_contents {runs: List<(round, count)>, links}` bottom -> top; top fires first |
| round, attachment | none |
- Value-equal records only (`ItemStack` has identity equality; breaks `matches` + WFWeight cache). `List.copyOf`.
- Capacity = `def.capacity * links`; overfill refused, never clamped.
- Load: top. Belt link: insert runs at bottom; `links = ceil(n/capacity) + belt.links` (spent links dropped); refuse `> maxLinks`. Eject: split into `ceil(n/capacity)` belt items; partial keeps top runs; empty belt => none.
- Reload = swap; ejected keeps rounds. Allowed when candidate runs differ (AP swap); magazine selection key.
- Internal feed (tubes, revolvers, launchers = `internal{capacity:1}`): per-round load clips.
- Action time = animation segments; no clip => fallback (`ActionTimes`). Any load/reload end chambers if empty (non-open) => launcher needs no cycle after loading.
- `shouldCauseReequipAnimation` false for same item.

## Rounds (WFLib)
- Preset per round id; registered in `RegisterEvent`, both sides. WFLib registry made concurrent.
- `Rounds.launch(..., damageScale, rewindTicks, shooterSeq)`: per-round columns in `RoundBatch`.
- Damage = `0.5 * m * (v*20)^2 / 1000 * damagePerKJ * damageScale` (v blocks/tick).
- Pellets: N launches per shot, one seq.
- Launchers (`motor`): `RocketEntity.fire`; no damage scale / rewind / `velocityFactor` there. Ack key = entity id.
- `damagePerKJ` 0 => launch `damageScale` 0: WFLib perKJ 0 falls back to 0.1 of energy (TODO in `ServerFire`).
- Presets `noChunkLoading` (never tickets) => virtual flight over unloaded ground (WFLib >= 1.4.0). `LOST` gone; `RoundEnd.DEFERRED`: no client FX.

## Fire netcode
- `FireShot(seq, clientTick, viewTick, shots[{subTick, dYaw, dPitch}])`, <= 16 shots, sent once per client tick; shot `i` = seq `seq + i`, contiguous across packets. Seq ahead => packet refused, expected seq resynced forward; behind (replay) => refused, expected seq kept. `clientTick` not above the last accepted => refused.
- Packets: bucket 1 per 50 ms of wall, burst 10 (stalled connection). Shots: bucket `rpm/1200` per 50 ms of wall, cap 10 ticks' worth + 1; every shot past cadence takes a token, refused or not (flood of off-aim shots = bounded `aimOk` cost; wall time, not server ticks: lag never starves it).
- `clientTick` = `LocalGun` clock: client ticks in world, monotonic per session; fire + sway time. `viewTick` = client level time - own `lagCompInterpTicks`.
- Camera rotation = server `player` rot (move packets ordered with payloads; client fires at `ClientTickEvent.Post`, after its move packet). `d*` = weapon offset from camera.
- Gates = `weaponsBlocked || WFMedical isHandsDisabled`; also refuse ADS on, and the server releases a held ADS. Cadence on client ticks; client clock vs server wall time: lead <= 5 ticks (refused lead moves the anchor a tick: a late anchor packet heals), lag banked <= 10. Gap: client picks its shot time (sway phase) within those 15 ticks.
- Direction: `min_a |offset - pain - lead - a * pattern| <= deadzoneCap + 0.75 + leadSlack`, `a` over the amplitude interval of what the server cannot know:
  | unknown | bound |
  |---|---|
  | WFWeight load (no server snapshot API) | `[0, LOAD_CAP]`; absent mod => 0 |
  | owner ADS ramp phase | 3 ramps at rates slow (load cap) .. fast (load 0) follow the AHF `ads` intent; band = their hull +- 3 ticks at fastest. One lo/hi pair FORBIDDEN: intent flicker widened it to [0, 1] |
  | rest | synced and recomputed; stored rest unsupported > 3 ticks => server downgrades it (release was request-only => stale BIPOD kept the 0.1 band) |
  Recoil lead from the server's shot ring (index resets on slot/item change) at ADS midpoint; `leadSlack` = half the lo/hi lead difference. Fatigue: WFWeight stamina attachment; pain: WFMedical API.
- Residual: cheat can hide sway inside deadzone cap.
- Spread seed = `hash(serverSecret per process, player, server shot serial)`; seq-keyed FORBIDDEN (seq replay => same cone offset => no-spread cheat). ADS term at the unwidened ramp hull midpoint; jitter-widened band midpoint FORBIDDEN: steady ADS kept `lo = 1 - 3 fast` (Lynx `ads.time` 0.063 s => 0.5 => 0.69 deg cone, rifle 0.44 vs 0.2).
- `ShotAck(seq, accepted, roundKeys)` per shot, one `ShotAck.Batch` per player per tick (<= 256; rest of a flood unacked), flushed at `ServerTickEvent.Post` (after that tick's inventory sync). Client: overlay per batch = stack (server) state with the still-unacked shots consumed again; none unacked => dropped. RTT = send tick of the packet holding the batch's last seq (ring of 64 packets).
- Rewind anchored to `broadcastTick` at handling == first step's key only between ticks (packets). In-tick callers (gametests) queue a `TickTask`.
- Predicted round: client launches the unspread round at its shot (`ClientRounds.predict`, rockets excluded); server spawn with shooter + seq adopts it (flight kept); unadopted after RTT + 2 ticks (RTT = FireShot send -> ShotAck, <= 40) => removed. Server spread => adopted prediction re-aimed onto the server round; ended prediction no longer swallows it (WFLib 1.6.1). Own tracer from the eye: 1P + 3P-back views lie on its ray => degenerate streak.
- Origin = server eye at handling (AHF leaned + clamped).

## Lag compensation (AHF)
- History ring per living entity near players: `{gameTime, pos, bbox, bodyYaw}`; players + full `LocalRig`. Captured `LevelTickEvent.Pre` (after packet drain, before broadcast) => entry N == what clients got for N.
- Rewind = `serverTick - viewTick`; accepted within `[0, RTT + interp + slack]`, cap 10 ticks. RTT = AHF probe (~1 s, min-filter), not `connection.latency()` (15 s keepalive EMA, client-deferrable).
- Each round step looks up `broadcastTick - rewind` at that step (WFLib >= 1.5.0; retry fix 1.6.0: `rounds.rewindWholeFlight`, default true; false == off past the first sweeping step: AHF DESIGN 'Lag comp' table).
- Broadphase: iterate history entries whose rewound bbox hits segment; live query for untracked.
- Clear ring on teleport > 8 blocks (corrections keep history), respawn, dimension change, logout; never rewind across.
- Vehicle passengers: rewind 0 (hull live).

## Hits
- Parts: `StrikeContext.parts()` (pierce order) classified before `ProjectileStrikeEvent`; old event ctor kept.
- Headshot: parts non-null => HEAD factor; null (wide mobs) => eye band. `ArmorSystem.playerResolutionClaimed() && victim is Player` => factor 1 (WFMedical owns HP); predicate claim for OpenPersistence bodies.
- WFLib-owned armour + parts => `resolveSlot(slotFor(part))`.
- AHF segment path: `RoundDamageSource` implements AHF `AhfHitSource` (segment, tick, part) => AHF classification uses it, never shooter eye x 64. `classifyRay` -> `RayHit(part, t, limb)`, pierced -> entry-ordered list.
- WFMedical: `StrikeContext` => SMALL_ARMS/KINETIC -> BALLISTIC, HE/HEAT/TANDEM_HEAT -> EXPLOSION; config override first. All via `compat/wflib` (WFLib optional there).

## Stances (AHF mechanism, MineAssault rules)
- Synced attachment: `{posture STAND|KNEEL|PRONE|DOWNED, leanTarget, rest NONE|RESTED|BIPOD, ads, aimOffset, bodyYaw, seq}`; custom sync handler merges, keeps local easing (`current`, `previous`).
- Owner predicts with shared rule code; C2S intent on change; server validates (rules, space, easing rate), echoes seq. Remote clients apply stamped updates at view time (aligned with position lerp).
- Pose: resolver priority DOWNED > medical crawl > PRONE > KNEEL; `setForcedPose` both sides (PRONE/DOWNED/crawl = SWIMMING, KNEEL = CROUCHING + `EntityEvent.Size` 1.2 / eye 1.0); `refreshDimensions` both sides on change; space check first. Clear on mount, sleep, elytra, water, death, respawn; not copyOnDeath. DOWNED held through all but death/spectator. `LocalPlayer.isCrouching` = shift key => KNEEL movement via rules.
- Body yaw: AHF-owned, synced; both sides write `yBodyRot`; rig + render use it.
- Lean: blocked while PRONE/DOWNED. `eyeOffset(player, pt)` -> both `getEyePosition` mixins, `Camera.setup` position, `ComputeCameraAngles` roll. Clamp: COLLIDER ray from body centre at eye height, margin 0.1, recomputed at use. `getEyeY` unaffected.
- Render: PlayerAnimator procedural layer from the same state; per-posture table `vanilla contribution | PA delta | Stance.apply` (vanilla SWIMMING tilt counted once).
- `weaponsBlocked(player)`: DOWNED etc.; gates fire, reload, ADS, co-op, stance requests.
- Rules (`StanceRules`) = one AHF rule, last AHF check => cooldown stamps set on a true return. Refused: body change or ADS on while gates blocked; posture change airborne, in cooldown, sprint -> PRONE, slide in slide cooldown; lean while sprinting; rest change the rest function does not support. Server cooldowns shorter by 4 ticks (intent jitter).
- Movement (owner input only; server never validates speed): KNEEL x sneak speed unless vanilla already slowed (shift key), PRONE extra on vanilla crawl, sprint only STAND. Slide = sprint -> KNEEL: fixed yaw, speed falling to 0, no input.
- Keys: lean Z / C (hold | toggle), kneel X, prone Y, bipod N. C / X collide with creative hotbar save/load.
- Rest (`RestLogic`, both sides): block top (not inside) under the forend window ahead of the eye => RESTED; never lying (prone is its own support). BIPOD = wanted && `bipod` && (rested || lying). Sway + recoil scaled. A request keeping the rest skips the support check (prone BIPOD -> stand keeps BIPOD) => server re-checks per tick (Fire netcode).

## Long range (1000-block acceptance)
- Vanilla tracking: entity chunk must be tracked by viewer, range `min(512 scaled, viewDistance*16)` (`ChunkMap.TrackedEntity.updatePlayer`) => target invisible beyond view distance.
- Far entities + LOD terrain = Voxy + Boxy (`Warfactory-Official/Boxy` branch `1.21.1`, NeoForge 21.1.248): `MixinChunkMapTrackedEntity` widens both tracking gates (range `entityTrackingDistanceChunks`, `isChunkTracked`) for Boxy-session players => far players are ordinary vanilla-paired entities (vanilla lerp) => `viewTick` + rewind unchanged. Server needs Boxy only; client Boxy + Voxy + Sodium.
- Stance attachment sync must reach Boxy-paired trackers (attachment sync follows pairing).
- Voxy jar: private build input (all rights reserved); test client gets it from the org release URL.
- Virtual flight over unloaded ground (taczwf terrain port); re-entering loaded chunks resumes sweep incl. rewind. Ungenerated = air. `blockPen` pierces there too; stop => deferred impact.
- Gap (Boxy 2.0.0-alpha.1): chunks saved while a Boxy client is connected enter a reload loop (save => dirty => client request => FULL reload => save); `liveDirtyUpdates` on: whole strip, ~4.7 FULL loads/tick. Ground between players then flickers loaded; each load drops WFLib's decoded column. Acceptance rig: `liveDirtyUpdates` off, gap edits offline (harness README 'MineAssault acceptance').
- Client LOD of far edits: wall built offline drawn after rejoin (`malr-b-ads`); edits while connected: reload loop above.
- `Rounds.prefetch` unused (no chunk loads). Harness long-range instance takes WFLib from `MineAssault/libs` (repo classpath).

## Client
- Viewmodel: `RenderHandEvent` main hand cancelled + submit via `DirectRenderer.submit(palette)`; offhand event cancelled; vanilla xBob/yBob countered, `bobView` x ADS. FOV: world `/ zoom`, hand projection = client `viewmodelFov` -> `adsViewmodelFov`. Weapon offset drawn under hand projection: `tan h = tan w * f_world / f_hand`, `f = 1/tan(fov/2)`, zoomed world FOV => sight lands where the server-validated offset points.
- Recoil camera: stepped per frame (view rot not tick-lerped); per shot camera gets `kick(t) - applied`, weapon leads `total - applied`. Shot index = shots since equip / slot change; server recompute resets on the same rule.
- Timed actions: client predicts animation from the same rules as `GunActions.start` + sends `GunCommand`; refusal => `GunActionResult` cancels the clip.
- Animator states: draw, idle, fire, fireLast, reload tactical/empty, load start/loop/end, unload, cycle (bolt/pump), mode switch, inspect, aim, sprint, belt link, bipod.
- Crossfade: outgoing poses stacked (<= 6), newest `w = remaining * smooth(p)`, oldest the rest => interrupted fade continues from the drawn pose; outgoing clip time runs on, held at its segment end (MW timeline = every action in one clip); scrubbed (aim, bipod) + static held. Layers -> GemRender `AnimationBlend` + `BlendEvaluator` (nlerp; single layer = single-clip path). GemRender `Crossfade` unused: entry = `(clip, t0, speed)`, no scrub, no segment-end hold. Additive unused: MW + TACZ fire clips are full poses (TACZ additive baked).
- Arms: vanilla `PlayerModel` arms at glTF arm nodes; MW frame: mesh `X = Yv`, `Y = -0.7 Xv`, `Z = 0.7 Zv` (px), fitted from stripped arm UVs, 36/47 MW guns.
- ADS progress: `AdsRamp` linear per `ads.time` (+ `adsTime` stat) x load/fatigue; sway + recoil factors take the linear value, viewmodel + zoom its smoothstep. AHF's own `adsProgress` (fixed rate) unused for aim; server bounds the ramp (Fire netcode).
- Sway fatigue blends a faster breath in (phase continuous); a rate change x absolute clock time jumped the phase on every stamina update.
- ADS hold | toggle; intent synced (C2S) for third person + `gunAimProgress`.
- Hit feedback: none by default; hip crosshair per-server config.
- Item icons (`GeneratedModels`, bottom resource pack): glTF => `builtin/entity`; none => `item/generated` of `<ns>:item/<path>`, pack texture absent => `fallback_<kind>.png` silhouette. GUI: posed boxes connected to the largest (gaps < 1/4 its diagonal) = body; longest side 0.95 of the cell, centred, then the pack `gui` transform; parked parts off the body hidden in every non-first-person context.
- HUD ammo: magazine silhouette (vector, per magazine def `hudShape` or generated from feed type) filled bottom -> top by `rounds / capacity`, quantized; no count. Belt/internal feeds get their own shapes.
- Impacts (`client/fx/ImpactFx`, `RoundObserver`): `pierced` entry + exit, `ended` `BLOCK` => 4 block-dust + 1 smoke; stopped pierce => entry only (its `BLOCK` end lies inside the block); <= 24 puffs per client tick (reset `ClientTickEvent.Pre`; game-time reset froze under `/tick freeze`), camera <= 32 blocks; other ends none.
- Suppression (`client/fx/Suppression`): `ClientRounds` observer, own rounds excluded; per step closest approach to the eye, radius `3.5 * clamp(v/900 m/s, 0.4, 1.5)`, impulse `0.45 (1 - d/r)^2`, eye -> closest point blocked => none; level <= 1, held 20 ticks, then `x0.93`/tick. Cosmetic. Post at `AFTER_LEVEL` (hand + HUD after => sharp): down main -> 1/2 -> 1/4, up -> 1/2, up blended onto main (alpha `0.9 s`), vignette `0.55 s`; offset `1 + 2s`; code-built targets. WFMedical's blurs run at GUI stage over it.
- Muzzle flash (`MuzzleFlash`): gun `flash: none` => none; `socket_muzzle`, else drawn barrel tip (longest posed bound box along the shot axis, forward face, 0.75 up); length 0.35 x gun body; 1 tick. MW `flashModel` never drawn / never a position (black-keyed additive texture; node off the drawn barrel). Hand pass + item render: `MultiBufferSource` batches drew nothing (additive or alpha) => immediate alpha draws: 1P in the hand pass, 3P queued to `AFTER_PARTICLES` (a `lightning` batch there drew nothing). `GunFx.forceFlash` (harness) holds every window open.
- Sounds (`fx/GunSoundKeys` both sides): shooter predicts own; others: `GunSound` payload by range (`fire3p` chain <= its range, else `fireDistant`; suppressed => no `fireDistant`). Gap: `fireTail`, `casing`, `holster`, `hit*`, round `sounds` parsed + validated, not played (phase 9). Client instance (`RangedSounds`): resolved sound's attenuation = pack `range`, volume = pack `volume`. Vanilla sound packet FORBIDDEN: reach `max(v,1)*16` from one number => volume < 1 shortened the reach, loudness clamped 1. Action sounds `<action>` / `<action>.<i>` at segment starts: local from the animator's queued steps, others from `GunEvent`. Others' `GunSound` held to view time with the shot's `GunEvent` (sound with the drawn shot).
- `GunEvent(entity, action, stamp)` S2C to trackers (never shooter): shot (`FIRE`/`FIRE_LAST`), timed-action step (headline at start, `LOAD_LOOP`/`LOAD_END` per phase) => 3P clip, flash window, sounds. `stamp` = AHF `broadcastTick`; played when `gameTime - lagCompInterpTicks >= stamp` (as stance updates): immediate => drawn one-shot ahead of the history the shot rewinds to (reload arms 0.78 off).
- Third person: held item via `GemRenderItemRenderer`; body = TACZ player-animator JSON (`tacz_default_gun/.../player_animator/{rifle_default, pistol_default, minigun}`, shipped `assets/mineassault/player_animator/`) on PlayerAnimator layers 93 lower / 94 loop upper / 95 once (fire, reload) / 96 rotation, AHF stance 10000 above. Clip choice = AHF `GunPoses.select` (TACZ port; KNEEL keeps AHF kneel legs, no lower clip; vanilla sneak => `crouch_*`); strides = AHF `PhasedClip` at the synced walk position; one-shot names `GunPoses.onceClip`. Gun def `thirdPerson.animation` (converter: pistol/revolver => pistol set; default rifle). Melee clips unused (no melee).
- Rig == render: `PoseSets` registers the JSON with AHF `PoseLibrary` at construction (both sides); server rig = AHF pose library (rest-frame loops, phased strides, one-shots via `GunPoses.playOnce` from `ServerGunFx`) instead of `GunArmPose` / procedural PRONE legs; client rig = PA sample. Set without `lie*` (minigun) => procedural PRONE.
- Rigging test (`client/third/RigCheck` + `anim/RigProbe`, singleplayer harness, subject = bot `Model` drawn as a remote player): every frame, the model cubes from the real pose stack at `renderToBuffer` (mixin) vs the rig the server's history recorded (`EntityHistory.snapshot`), entity-local (pose only), max/mean corner distance, blocks; `hitreg` = vs the entry a shot at that frame rewinds to (`floor(t) - interp`). `RigCheck.onRenderLevel` draws that entry white over the body. Scenario `mc-harness/scenarios/ma_rigcheck.mjs`. Measured (2026-09-28, AHF 1.0.3, M4, max / mean):
  | state | head | torso | arms | legs |
  |---|---:|---:|---:|---:|
  | hold, aim | 0.011 / 0.006 | 0.011 / 0.007 | 0.067 / 0.061 | 0.009 / 0.006 |
  | kneel, sneak | 0.011 / 0.006 | 0.011 / 0.007 | 0.067 / 0.061 | 0.000 |
  | prone, prone aim | 0.003 / 0.002 | 0.016 / 0.006 | 0.060 / 0.058 | 0.003 / 0.002 |
  | fire | 0.011 / 0.004 | 0.045 / 0.011 | 0.109 / 0.064 | 0.009 / 0.006 |
  | reload | 0.193 / 0.018 | 0.062 / 0.009 | 0.369 / 0.081 | 0.009 / 0.007 |
  | walk | 0.038 / 0.011 | 0.052 / 0.015 | 0.089 / 0.063 | 0.535 / 0.118 |
  | run | 0.061 / 0.014 | 0.149 / 0.028 | 0.523 / 0.097 | 0.668 / 0.134 |
  Arms constant 0.06: slim skin (3 px arm) inside the 4 px rig box. Before 1.0.3: kneel/sneak head 0.136, arms 0.24 (render offset); reload 0.78; walk legs 0.97. Residual = phase: stride/one-shot drawn at `t - interp + pt`, shot rewinds to the integer key (mean <= 1/2 tick of motion; walk best lag k = 4 legs 0.040 mean). Gap: history interpolated between keys not done. Cost (`RigBench`, server `HumanoidRig.compute` per call): hold 0.79 µs, walk 1.56, walk + reload 2.0.

## WFWeight
- No own weight/stamina system (user). WFWeight optional: absent => `massKg` = tooltip only; load + stamina terms in sway/ADS = 0.
- MineAssault `IWeightCompatProvider` (priority > 100, `ModList`-gated): gun = def mass + attachments + magazine + internal + chamber; magazine = def mass + Σ runs x round mass. Masses from defs; never `weightOf` inside provider (recursion swallowed as Throwable).

## Co-op reload
- Pack flag `coopReload` (default true: belt, launcher).
- WFProbe timed entity action `mineassault:coop_reload` on gunner; `CoopReload.plan` both sides (probe row, start, hold, finish): belt => assistant's belt linked at the bottom (same item as seated, `maxLinks`) or seated into an empty gun, `beltLink` clip (fallback 2 s); internal => one round loaded + chambered if empty, 1.5 s.
- Refused: gunner in a timed action, assistant gates blocked, nothing fitting / full.
- Gunner hurt => `ProbeJobs.cancelOn(gunner, TARGET_HURT)`. Reach = vanilla pick range (~3 blocks). Gap: gunner-side `beltLink` clip not played.

## Phases
| # | scope | exit | status |
|---|---|---|---|
| 1 | AHF: wrapper, own config, composable hooks, medical catch-up (sampler, segment, gap pad, envelope mixin via `@WrapOperation`), history + rewind API, RTT probe, stance attachment + pose + eye + PA render, `classifyRayPierced` | `:1.21.1:build` green; common classes in jar; ported rig tests + new history/stance gametests green; 1.20.1/26.1 compile for shared edits | done (1.21.1; server-side tests only; client render/camera/RTT echo unverified => phase 5). AHF 1.0.2 (2026-09-28): pose library (`PoseClip` == PA bitwise), `addPoseSet`, `GunPoses`, `computeServer`, PA `body` transform in the rig, remote pose release fix; 63 JUnit + 77 GT; 1.20.1/26.1 compile. AHF 1.0.3 (2026-09-28): crouch render offset in the rig (`POSE_ADJUST` CROUCHING dropped), sampler client entities only, synced server walk (`WALK`), phased strides + server one-shots, camera roll 0.4 first person only, own boxes hidden in 1P, DOWNED drops ADS, stance layer `isActive` per tick; 64 JUnit + 79 GT |
| 2 | WFLib 1.3.0: AHF dep, rewind sweep, parts, damage scale, headshot rules, tunnel fix, pierce seam, spawn shooter/seq/end pos, concurrent preset registry, GemRender jar refresh | WFLib suite green; ywzj + wfcore on 1.3.0 + AHF green | done: WFLib 1.3.1 + AHF 1.0.1 (`candidates(pad)`, `segmentHits`, `classifyRay*(Snapshot)`). Review fixes 2026-09-27: source tick per body (live/passenger => `LIVE`); pierce on `RoundDamageSource`, thread context untouched; step `when = broadcastTick - rewind`; rockets strike every body then the wall; listener-ended round ends its step; rewound candidates padded 0.3; box + envelope reject before AHF; client end deferred until first tick, re-sync in place; wire `rounds-3`, varint `+1`; taczwf out of pack. Rejected: `End` as floats (ulp 2 at 3e7; observers place effects at `at`). Open: wfcore `build` red on pre-existing ModularUI break (`PlainRecipeViewerSlot`, `RecipeViewerSlotWidgetMixin`) => pack `wfcore-1.3.1` stale (requires `wfballistics`); ywzj intermittent, cause unknown: `anemplacementbuildspowerwithitsenginerunning` (both failures power 2.0), `anotchdeploysattherotationspeed` (flap level 0.1 / 0.033 of 0.5; 2 of 4 runs, both under parallel load; alone green). WFLib 1.3.2 (2026-09-27): segment ending unloaded sweeps its loaded part (was lost unswept); distributed to 5 consumers, ranges `[1.3.2,2)`; WFLib 68 GT + 233 JUnit, WFMedical 383 JUnit + GT 96 / 104 (`afulldrawarrowinflightwoundsthetorso` 1 of 3 runs, vanilla arrow), ywzj 254/256 (known terrain 2), wfcore not run. WFLib 1.3.3 (2026-09-28): `ClientRounds.predict` + adoption, tracer streak <= flown distance; AHF 1.0.2 + WFLib 1.3.3 in all 6 consumers. AHF 1.0.3 (2026-09-28) in all 6 consumers (+ `Warfactory-2/pakku.json`): WFLib tree GT 87/87, WFMedical 383 JUnit + GT 96 / 104 (`afulldrawarrowinflightwoundsthetorso` failed 2 of 4 runs, arrow never ticked), ywzj 253/256 x 2 (known terrain 2 + one intermittent: `anotchdeploysattherotationspeed`, then `asubmarinegroundsonashoal`), wfcore red (pre-existing ModularUI break), AHF 1.20.1/26.1 compile. WFLib 1.6.3 (2026-09-28, final phase 7 tree) + AHF 1.0.3 in all 6 consumers (+ `pakku.json`); rebuilt on it, ranges `[1.6.3,2)`: ywzj 0.5.11 (-> wfcore libs, pack), WFMedical 0.3.2 (-> pack), MineAssault 0.1.3; consumer sources unchanged (compile clean on 1.6.x). WFLib 254 JUnit + GT 89/89; AHF 64 JUnit + GT 79/79; ywzj 253-254/256 x 3 (known terrain 2; `asubmarinegroundsonashoal` 2 of 3, no WFLib in the test); wfcore: only the ModularUI break (13 errors, 2 files; rest compiles) => pack `wfcore-1.3.1` still stale (requires `wfballistics`) |
| 3 | WFMedical: rig -> AHF, downed/crawl -> AHF posture, delete own downed render/dims, strike classification in compat, sway suppress + export, config migration | unit + gametests green with and without `-PwithWFLib` | partial. Done: rig -> AHF (tests ported), downed/crawl -> AHF locks, own downed render/dims deleted, TACZ removed, sway suppress + export (client: remote players neutral), hitbox keys dropped (no migration), strike classification (WFLib 1.3.0 optional; caller-classified part => never gap, in AHF). Review fixes 2026-09-27: derived segments (vanilla projectile, eye + reach) unbounded (bounded => full-draw arrows, full-reach melee gap-rejected); DOWNED not suspended by water/mount; WFLib-only gametests registered per mode (96 / `-PwithWFLib` 104). Re-verified on AHF 1.0.3 + WFLib 1.6.3 (0.3.2): 383 JUnit, GT 96 / 104 green. Open: downed lay-on-back pose not in AHF; client unverified; Open Persistence envelope hook untested |
| 4 | MineAssault core: skeleton, packs, defs, items, magazines, fire netcode, reload, stance rules, rest, WFWeight, co-op reload | JUnit + gametests green | done (0.1.3: 138 JUnit + 40 GT, WFLib 1.6.3 + AHF 1.0.3). Fire netcode (validation, spread, pellets, rockets, rewind, acks, client overlay), `GunActionResult`, stance rules + movement + slide, rest + bipod, gates (AHF + WFMedical hands), co-op reload (belt link, launcher load, hurt cancel), attachment stats. Harness (singleplayer M4): 6 shots fired + acked, husk killed, lean eye 0.46 right + camera roll, kneel eye 1.0, RESTED on a 1.5 wall, prone SWIMMING. Open: load-preset UI, gunner-side `beltLink` clip. B3 2026-09-28: dedicated server + latency proxy run (below). Netcode review fixes 2026-09-28: seq replay refused (seed = server serial), server rest re-check, packet + shot budgets, batched acks, ADS 3-rate band, clock 5/10, pellets <= 256, ADS gated by hands, overlay replay, RTT per packet. Rejected: RTT-probe backtrack (AHF DESIGN 'Lag comp'); `BlockPen` azimuth from `(shooter, seq)` (WFLib, deterministic by design; seq forward-only, each skip costs a refused packet) |
| 5 | MineAssault client: viewmodel, animator, ADS, recoil/sway/deadzone, suppression FX, third person; latency proxy | harness screenshots; 80/120/180 ms bot test | partial. Done (Warzone M4, harness client): viewmodel + arms, animator + crossfade, predicted timed actions, ADS hold/toggle + AHF intent + zoom, shared sway/recoil/deadzone (`aim/`, per-frame `RecoilCamera`), HUD (outlined exact silhouettes), third person (TACZ PA layers, phased strides, stamped one-shots), fire FX (1P/3P flash, fire clips, ranged `GunSound`), predicted tracer (WFLib 1.3.3), suppression (observer + dual Kawase + vignette), item icons (glTF fit, flat fallback), latency proxy, rigging test (table above). B3 0/80/120/180 ms bot test: AHF DESIGN 'Lag comp' (unreleased WFLib tree snapshot). Verified 2026-09-28 (`mc-harness/instances/{fx-rig,fx-vis}/screenshots/harness/`): 3P flash at the muzzle (`fx-flash3p-*` forced, `fx6-flash3p-real-*` 3 of 8 frames), kneel/sneak boxes on the body (`fxrig-kneel`), server history rig (white) on the stride (`fxrig-walk-mid`), 1P lean roll 12 deg + 3P camera level (`fx3-lean-r-*`), own boxes hidden in 1P (`fx4-overlay-1p-down`), icons without missing textures, M4 spans the cell (`fx2-icons`), daylight tracer in its colour (`fxsnap-tracer-day-*`). Open: attachment models, remote first-person state, sounds unheard (headless `ALSOFT_DRIVERS=null`), stride/one-shot hitreg residual (rigging table), fire-tick rewind retry untested (WFLib 1.6.1). |
| 6 | MW converter: enhanced guns (215) -> packs; Warzone M4 + a launcher | M4 fires, reloads, animates in client | converter done: 212 guns / 14 packs, validator 0 errors, damage parity 350/352; loads in MineAssault (6 Warzone-closure packs, 0 errors). Polish 2026-09-27: flat icons (179 defs w/o glTF), per-family `hudShape`, `thirdPerson`/`ground` scaled to real length (report `thirdPerson`); harness-verified. In-client fire check waits phase 5 |
| 7 | Long range: virtual flight; Boxy + Voxy in test instances | 1000-block acceptance test | done (2026-09-28). WFLib 1.6.3 + AHF 1.0.3 in all consumers; acceptance re-run on it at 120 ms: a 5/5, b, c pass. `blockPen`: pack format, both converters (`block_pen.py`, load factors), `ImpactFx`; GT `blockPenRoundPiercesAPlank` / `roundWithoutBlockPenStopsAtAPlank`. Acceptance `mc-harness/scenarios/ma_longrange.mjs` a,b,c (two player clients through proxies) + `lagcomp.mjs rig=lr` + `ma_pen.mjs`: every check throws; checks, mutations, results: harness README 'MineAssault acceptance', AHF DESIGN 'Lag comp'. Divergences: `malr:lynx_bipod` (no pack gun has a bipod); firing solution computed by the scenario; lagcomp target = harness bot. Open: Boxy reload loop (Long range; Boxy fix) |
| 7b | WFLib impact effects (user 2026-09-28): `ImpactEffects.register(id, ctx -> ...)`, ctx = level, hit (block face / entity + AHF part), v + energy at impact, shooter; triggers `hit`/`block`/`pierceIn`/`pierceOut`/`end`; preset effect list + params; built-ins `ignite`, `damage{type, amount}`, `explode{warhead, size}` (warhead registry); other mods register in code. Target systems stay separate (WFLib armour = protection types DT/DR; vehicle = mm RHA + explosive), NOT unified. Round side only: `armorPenetrationMm` scaled by impact energy (as `blockPen`). Thermal (thermite) = effect contributing extra pen + plate/insert wear on the threat, no separate system. MineAssault round def `effects: [{id, on, chance, ...}]`; packs use them in phase 8 (tracer-incendiary, HEI) Block pen table (user 2026-09-28): datapack JSON `wflib:penetration` per block/tag -> resistance mm/m (replaces 8 fixed classes as authority; current order = fallback); wfcore entries (concrete, reinforced concrete, sandbags, armour plate); drill (`penetration(blocks, resistance)`) reads same table. | JUnit + GT per built-in + trigger; energy-scaled vehicle pen at 0/500/1000 blocks; no-effect round hot-path cost unchanged; datapack value overrides class; reload rebuilds table; drill + blockPen agree on one block | done (2026-09-28): WFLib 1.7.0 (API added: minor; jar in MineAssault `libs` only, other consumers 1.6.3), merged to master in MineAssault 0.1.6 `[1.7.0,2)`. WFLib guide §29b (data map `wflib:penetration`, synced; wfcore sandbags/hesco 40, concrete 130, reinforced 250, ballistic glass 300, hardened steel 1000, tungsten 1500 mm/m shipped by WFLib under `mod_loaded wfcore`; reload drops decoded unloaded columns), §29c (effects, `thermal` = threat pen + `Threat.wearFactor`, energy-scaled pen; effects only at loaded points, unloaded stop => `block` + `end` once when loaded; `damage` type / `explode` warhead checked at server start), §31 (tests, mutations, cost). Drill: mm/m from the table; shipped `ap`/`heat` 250 (METAL) keep pre-1.6.4 vanilla outcome. WFLib 259 JUnit + GT 104/104 (fresh dir + main tree); MineAssault 147 JUnit + GT 44/44 x2 (`EffectGameTest`: `matest:fx_{ignite,damage,explode,thermal}`); effects dropped in `RoundPresets` => 4 GT + 2 JUnit fail. Vehicle pen read via `StrikeContext` of the damage source on a husk (ywzj input), ywzj not run. Remote-client table sync verified (`mc-harness/scenarios/pentable_sync.mjs`). Effect-free step cost 1.6.3 == 1.6.4 within noise (guide §31). Master 0.1.6: 158 JUnit + GT 45/45, `-PwithDevPacks` 45/45. Converters emit `effects` ungated; `validate_pack.py` effect rules = WFLib built-ins. Open: client prediction on datapack values unverified |
| 8 | Content regen + render refresh: converters drop MW `flashModel` meshes (user 2026-09-28), emit `socket_muzzle` at bore exit (MW from drawn barrel tip, TACZ `muzzle_flash` bone (where TACZ draws the flash; `muzzle_pos` kept as `socket_muzzle_pos`, 43/46 guns 0.125 block behind), basic) + `socket_eject` (ejection port; TACZ `shell` pos) + `flash` preset + casing kind per round (calibre -> casing model); regenerate with `--basic` (802 basic guns); sound proposal adopted into PACK_FORMAT + loader; GemRender jar (blending) into consumers; MineAssault `PoseBlend` -> GemRender blend | validator 0 errors; M4 + a basic gun + a TACZ gun fire/reload/animate in client | done (2026-09-28, master: MineAssault 0.1.6, modular-archive-gltf). MineAssault: GemRender 0.1.1 `[0.1.1,1)`; `PoseBlend` deleted, crossfade stack (Client) on `AnimationBlend` via `GunRig.blend`; loader + `Validator` + PACK_FORMAT: SOUND_PROPOSAL gun keys + round `sounds` (pass rules per row 9), gun `flash`, round `casing`, sockets meshless; `fire3p` chain, near/distant split at `fire.range`, suppressed => no distant. Fade cost M4 (127 nodes, `GunRigTest.bench`): 1 layer 6.7 us, 2 13.0, 7 41.8; `mc-harness/scenarios/ma_blend.mjs`. Converters: flash meshes dropped, `socket_muzzle` (MW drawn tip; TACZ `muzzle_flash` = hider end) + `socket_eject` outside hideable nodes, `flash`, `casing`, sounds inline, synthesized crack, 802 basic guns default: 46 packs, 2554 defs, validator 0 errors, Khronos 0 errors / 1722. Client exit `mc-harness/scenarios/ma_guns.mjs` (Warzone M4, MW basic AK74M, TACZ M4A1: draw, reload, fire, `socket_muzzle` flash; `instances/p8-guns-c/screenshots/harness/`); socket lookup renamed => all 3 fail. Divergences: `flash` none for integral suppressors (no `suppressed` preset: row 9); TACZ `socket_muzzle` = hider end, not `muzzle_pos`. Open: GemRender 0.1.1 into WF-Ballistics, ywzj_vehicle, Warfactory-Modern-Core (owners) |
| 9 | All FX on GemRender particles (user 2026-09-28): muzzle (flash, smoke, sparks, suppressed variant; `MuzzleFlash` quad + bbox tip heuristic deleted); block impact + pierce exit per surface (dust tinted from block texture, sparks on metal, splinters on wood, splash on water; replaces vanilla-particle `ImpactFx`); bullet mark = black quad on the hit face, 1..3 s fade, budgeted; casings = model particles from `socket_eject` (1P + 3P), collide + bounce + rest, fade; dropped guns/mags lie flat on ground (largest face down, random yaw, no spin/bob; `ItemEntity` subclass + GemRender visual); sound playback (actions timed to clips, close/distant/suppressed + distance falloff + speed-of-sound delay, near-miss via `RoundObserver` (user 2026-09-28): closest approach of the round segment to the listener <= ~8 blocks, speed > 343 m/s => sonic crack, else flyby; once per round per listener; shooter excluded; crack timed from the Mach-cone emission point (heard before the muzzle report); crack = synthesized N-wave (`sound_fx.py`, `ma_synth`), variant by calibre class (small/medium/large), default for ALL packs (MW `crack` plays at the hit block in MW => impact layer, not pass), surface impacts, casing contact) | 1P/3P screenshots (impact per surface, mark fading, casings on ground, dropped M4 + mag flat); particle cost at 600 rpm sustained; sound event log vs expected timings; crack/flyby: log of pass distance, speed, delay vs closed form | queued |
| 10 | PiP scopes on `OffscreenView` (reticles, zoom, eye relief, scope shadow); Voxy/Boxy offscreen size gap fixed upstream-side (Voxy viewport realloc) | far player (Boxy) visible in 512 px scope at 1000 blocks | queued |
| 11 | Attachments (user 2026-09-28): models on sockets (1P/3P/item) + UI; rail slots = segment (start/end node, pitch 10 mm) + attachment mount length, per-attachment notch in `gun_state`, server fit/overlap check; nested slots (attachment declares slots: piggyback RMR on optic, 45 deg offset mount); sight list from mounted tree `{aimNode, zoom, cant roll, pip, heightOverBore}`, cycle key while ADS (~0.3 s, GemRender blend), active sight synced to server; per-sight zero (page up/down steps; shot direction solved so sight line meets WFLib trajectory at zero range). Rails hand-authored on test guns (M4, MG338); converted packs keep fixed slots. Flip magnifier = toggle. Small gaps: load-preset UI, gunner `beltLink` clip, WFMedical downed lay-on-back pose | screenshots (rail slide, piggyback, canted switch); JUnit + GT: rail fit/overlap refused, zero hit at 100/300/800 blocks per sight | queued |
| later | non-humanoid rigs, vehicle rewind | | not queued |

AHF 1.20.1 + 26.1: shared (`:common` / byte-identical) edits only; new features 1.21.1-only.
