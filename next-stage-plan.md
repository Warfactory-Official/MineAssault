# MineAssault next stage: code implementation plan

This is the code work remaining to implement [`animation-rig-standard.md`](animation-rig-standard.md) from the current tree. Paths below are relative to this repository. **Existing** means the file is present; **new** means the implementation should add it. This plan covers runtime, loading, validation, tooling, tests, and documentation. It does not assign Blender work, model edits, pack-by-pack conversion, or other asset adaptation.

## Current baseline (2 October 2026)

- **Implemented:** `RigRole`, `RigNode`, and `SemanticRig` read exact `extras.mineassaultRole` values; `PackLoader` keeps rigs in `Content.semanticRigs()`; `RigValidator` checks the current capability-derived core roles. Canonical validation is opt-in when role metadata exists and the owning pack enables anchors.
- **Implemented:** `SemanticMount` computes `Gun.MAG_SOCKET × inverse(Magazine.MOUNT)`. `GunRig`, `MagRig`, `GunModels`, `ViewmodelRenderer`, and `PackItemAppearance` use it for annotated gun/magazine pairs; `Validator` disallows manual magazine transforms for such pairs. The magazine still changes visibility at the old reload clip's hidden point; it has no independent hand-held motion yet.
- **Implemented separately, but still based partly on legacy geometry:** `Zeroing` solves a WFLib flight path and returns an angular transform; `SightDynamics` adds bounded static error and recoil flex; `NodePoints` has a `ClientConfig.DEBUG_NODES` switch and `/mineassault pose nodes`; PiP/reticle rendering exists. These are **integration and verification** tasks below, not fresh implementations.
- **Still legacy:** `Sights` and `AnchorSightGeometry` derive much geometry from named `ModelAnchors`, JSON offsets, and sight hints. `MountRender` uses named slots/rails and manual placement. `GunAnimator` plays `GunAction` clips/segments; `GunActions` advances timer-based actions. `MagDraw` does not own a detached magazine trajectory. `ArmIk` has no operation-specific contact constraints. `PoseOverrides` remains a diagnostic tuning facility.
- **Verification limit:** the current staged packs have no role-annotated models, so the canonical rendering paths have math and loader tests but no asset-backed visual proof. Do not mark a visual milestone complete from unit tests alone.

The target is one semantic runtime contract. Preserve working legacy paths while content remains unconverted, then remove those paths after equivalent canonical coverage exists. Keep `WeaponPose` responsible for whole-weapon ADS, hip placement, recoil, sway, sprint, stance, and wall interaction. Animation produces local motion; assembly constraints relate objects; arm IK runs after their targets are known. Do not add source-pack-specific runtime name aliases.

## 1. Finish the semantic model contract and validation

**Status:** foundation present; hierarchy, role families, and several conditional rules remain.

**Files:** `src/main/java/com/wf/mineassault/anim/{RigRole,RigNode,SemanticRig}.java`; `pack/{GlbJson,ModelAnchors,PackLoader,Content,Validator,RigValidator}.java`; `pack/def/{GunDef,MagazineDef,AttachmentDef}.java`; `tools/{verify_baked_assets.py,validate_glb_pack_schema.py}`; `docs/PACK_FORMAT.md`; tests in `src/test/java/com/wf/mineassault/{anim,pack}/` and `tools/test_verify_semantic_rigs.py`.

1. Give `SemanticRig` one explicit, immutable lookup for unique roles and a separate lookup for repeatable interfaces (rail segments, indexed rounds/chambers, multiple contact points if required). Extend `RigRole` only for actual semantic mechanics, not source node spellings. Keep the glTF node name solely for resolving a node slot and diagnostics.
2. Retain parent index, local/world reference matrices, and node slot in `RigNode` or a companion immutable structure. `GlbJson`/`ModelAnchors` must calculate parent transforms once. Check finite/invertible matrices, nonzero uniform scale where an interface requires it, valid parent relationships, and authored axis conventions. Reject duplicate singleton roles and ambiguous repeated IDs.
3. Make `RigValidator` requirements derive from feed, hold, active sights, casing behavior, attachment kind, and the operations a definition can execute. Add contact and moving-component pairs (`PUMP`/`PUMP_GRAB`, `CHARGING_HANDLE`/`CHARGING_GRAB`, etc.) when used. Validate `MAG_SOCKET`/`MOUNT` frame compatibility and sight/bore direction rather than compensating for missing frames in runtime code.
4. Keep `PackLoader` as the single parse/link boundary and `Validator` as the full definition/model cross-check. Report pack ID, definition ID, model path, missing or invalid role, and the capability requiring it. Apply the same checks in `tools/verify_baked_assets.py --semantic` and GLB schema tooling so offline errors agree with Java load errors. Include metadata and any future motion descriptors in the pack handshake hash (`net/PackHandshake.java`).
5. Add small synthetic GLB/JSON fixtures and tests for role lookup, transformed parents, repeatable IDs, duplicate/degenerate frames, conditional requirements, and diagnostic text. Do not make canonical validation depend on current staged packs becoming canonical.
6. Consolidate baked physical frames and the separate `extras.mineassaultSight`/`SightHints` path into the canonical anchor/role contract. Keep optic channel parameters in definition data, but identify their physical eye/lens frames through anchors. Update `ModelAnchors`, `SightHints`, `DefParser`, both validators, Python schema checks, and `docs/PACK_FORMAT.md` together; reject contradictory duplicate declarations.

**Done when:** a canonical definition either loads with a complete, coherent semantic rig or fails with a specific authored-data error; no runtime role is inferred from a foreign node name.

## 2. Move gun geometry and sight selection onto semantic frames

**Depends on:** stage 1. **Status:** `GunRig` uses roles for muzzle/eject/grips/butt; common sight selection and ADS still mix named frames and JSON offsets.

**Files:** `src/main/java/com/wf/mineassault/client/view/{GunRig,ViewmodelRenderer,SightAlign,WeaponPose,MountRender}.java`; `attach/{Sights,AnchorSightGeometry}.java`; `fire/{Zeroing,ServerFire}.java`; `client/LocalGun.java`; `pack/{Validator,SightHints}.java`; `pack/def/{GunDef,AttachmentDef}.java`; corresponding sight, zeroing, fire, and view tests.

1. Add a shared, immutable sight geometry result in `attach/` (new `SightGeometry.java` is the preferred owner). It must resolve the active iron pair or optic channel, eye/sight line, physical bore (`BREECH` → `MUZZLE`), muzzle frame, cheek/butt contacts, and selected zero from the semantic rig plus fitted tree. Keep it common-side so prediction and server launch use the same geometry.
2. Make `Sights.active` and `AnchorSightGeometry` consume that result for annotated rigs. `ViewmodelRenderer`/`SightAlign` align ADS using `SIGHT_REAR` and `SIGHT_FRONT`, or an optic `SIGHT_EYE`; `CHEEK` and `BUTT` provide depth/contact constraints where present. Explicitly keep the muzzle's animated world transform as the projectile origin. Pass only physical sight/bore geometry and chosen range to `Zeroing`; its existing angular correction matrix remains the single ballistic correction applied to the launch ray.
3. Route `LocalGun` prediction, `ServerFire` authoritative shot, crosshair projection, and muzzle/reticle rendering through the same sight geometry and zero range. Test iron and canted optic channels, changed zero settings, muzzle attachment effects, offset sights, and moving weapon poses. Compare predicted and server rays with identical inputs.
4. Reject conflicting legacy aim/height/placement offsets on complete canonical rigs in `Validator`; retain them only for unannotated models during migration. Replace `SightHints` dependence for fully semantic optics with role metadata, preserving explicit gameplay fields (zoom, available zeros, reticle ID, etc.) in definitions.

**Done when:** an annotated gun can aim, zero, fire, show effects, and line up iron/optic sights from one set of semantic frames, with no per-gun sight placement number needed for the canonical path.

## 3. Complete independent magazine and attachment assembly

**Depends on:** stages 1–2. **Status:** seated canonical magazine placement is implemented; attachments are still primarily named-node/manual-transform based.

**Files:** `src/main/java/com/wf/mineassault/anim/SemanticMount.java`; `client/view/{GunRig,MagRig,GunModels,MagDraw,MountRender,ViewmodelRenderer}.java`; `client/item/PackItemAppearance.java`; `client/third/{ThirdPersonAnim,RigCheck}.java`; `attach/{Tree,Fit,AttachServer,Sights}.java`; `pack/{Validator,RigValidator}.java`; `pack/def/{GunDef,MagazineDef,AttachmentDef,Slot}.java`; assembly tests in `src/test/java/com/wf/mineassault/{anim,client/view,pack,attach}/`.

1. Centralize seat/attachment frame multiplication using `SemanticMount` or a narrowly named `anim/AssemblyFrames.java` (new). All first-person, item, third-person, dropped-item, and debug renders must use the same model-unit conversion and `parent socket × inverse(child MOUNT)` rule. Ensure the gun's legacy `ammoModel` is hidden for a semantic pair and the separate magazine is drawn exactly once.
2. Represent each attachment's semantic `MOUNT` frame and each gun/attachment socket or rail as named **semantic interfaces**. Implement linear rail placement by rail start/end, notch, and footprint using `Tree`/`Fit`/`AttachServer`; validate the chosen notch and collisions on the server. `MountRender` should evaluate the authoritative tree and frame transforms, including nested attachments. Keep numerical offsets only where the canonical spec explicitly defines an adjustable mechanism, such as a rail notch.
3. Feed the resulting optic frames to stage 2's common sight geometry; feed suppressor/muzzle attachment exits to muzzle effect/ballistic geometry where appropriate. Validate optic lens and eye roles, rail/socket compatibility, and attachment reference frames at pack load.
4. Ensure changing a magazine or attachment invalidates cached render/sight geometry on both sides. Test two different magazine geometries and nested attachments in pure matrix tests plus first/third-person render checks.

**Done when:** independent gun, magazine, and attachment models assemble by interfaces in every render context without weapon-specific placement transforms.

## 4. Lock down pose, origin, diagnostics, and scope behavior

**Depends on:** stages 2–3 for final canonical behavior. These are regressions and integration work requested during the current migration.

**Files:** `src/main/java/com/wf/mineassault/client/view/{WeaponPose,ViewmodelRenderer,GunRig,NodePoints,PipScope,Reticle,ReticleMath,ReticleTextures,MountRender,PoseOverrides}.java`; `client/{ClientConfig,PoseTuner,MineAssaultClient}.java`; `pack/Validator.java`; view/reticle/node tests.

1. Keep the existing node-point toggle, but make `NodePoints` capture all resolved semantic interfaces as well as raw glTF node origins, including gun, magazine, mounted optics, and arm/contact targets. Label roles and source node IDs; show each model's origin, `ROOT`, hip pivot, pocket, sight axis, and hand targets. Verify its projection after ADS, recoil, animations, and attachment placement. Keep it a client debug setting/command, disabled by default.
2. For pistols, derive hip pivot and translation from `GRIP_RIGHT`, weapon dimensions, and the intended hand pocket; for shoulder weapons, use `BUTT` and stock contact. Review `WeaponPose.pocket/pistol/plausibleGrip` and `ViewmodelRenderer` composition so rotating a handgun also places the whole gun/arms correctly. Avoid treating a large model-origin displacement as a gameplay pose setting. Keep `PoseOverrides` as a temporary diagnostic, with canonical pose checks that expose bad asset origin/contact frames.
3. Use the same composed transforms for visible gun, arms, reticle, PiP lens, and muzzle. Add tests for a deliberately offset root and for pistol versus stocked geometry; verify that animation local motion does not silently move the camera-space pivot.
4. For each optic channel, `MountRender` must exclude only the lens surface being replaced, leaving the housing visible. `PipScope` must render the scene and reticle through the selected lens, and `Reticle` must render non-PiP channels with correct alpha/depth and reticle texture. Check primary/alternate channel switching, including the reported Vudu second-channel opaque/missing-reticle regression. Keep a visual game/client test because frame-buffer and transparency behavior cannot be established by pure JUnit.

**Done when:** the debug overlay exposes every relevant frame; pistols and stocked weapons have stable contacts through motion; both Vudu sight channels show their intended view and reticle in a live render.

## 5. Introduce only the constraint primitives assembly and arms need

**Depends on:** stages 3–4. **Status:** matrix relationships are currently hand-coded; extract them only after canonical assembly is exercised.

**Files:** new `src/main/java/com/wf/mineassault/anim/constraint/{Constraint,ConstraintTarget,ConstraintSolver}.java` (or equivalent minimal package); existing `anim/SemanticMount.java`; `client/view/{ArmIk,ViewmodelRenderer,GunRig,MagRig,MountRender}.java`; `client/third/ThirdPersonAnim.java`; pure constraint tests.

1. Implement `COPY_TRANSFORM`, `COPY_POSITION`, `COPY_ROTATION`, `AIM`, and a weighted two-bone IK target. A constraint references semantic frames or operation channels, has an explicit owner, target, and blend weight, and evaluates in a documented order. Detect cycles and missing targets during definition/load validation.
2. Express magazine seating and attachment mounting through the shared frame calculation, then use weighted contact constraints for hands and moving controls. Keep rigid weapon-local animation under `WeaponPose`; the constraint layer must not own whole-gun ADS/recoil.
3. Make evaluation allocation-conscious and deterministic for a given pose/time. Test full/partial weights, parent rotations, nested attachments, and missing-target errors before replacing existing `ArmIk` usage.

**Done when:** the repeated object/hand relationships have one implementation and no generic graph engine is required for unrelated Blender constructs.

## 6. Make arms and object contacts independent of the weapon asset

**Depends on:** stages 3–5. **Status:** current arm rendering/IK uses gun model grips but lacks a canonical player arm rig and action contact schedule.

**Files:** `src/main/java/com/wf/mineassault/client/view/{ArmIk,ArmSkin,ViewmodelRenderer,GunRig,MagRig}.java`; `client/third/{ThirdPersonAnim,RigCheck}.java`; `anim/{RigRole,SemanticRig}.java`; new `client/anim/ArmTargets.java` (or equivalent); tests for IK/contact targets.

1. Define a player-owned arm reference rig and hand targets in `client/anim/ArmTargets.java`; keep weapon meshes and player arms separate. At rest the dominant hand follows `GRIP_RIGHT`, support hand follows `GRIP_LEFT` when available, and stance can blend the support hand off the weapon.
2. During operations, retarget hands to `Magazine.GRAB`, `PUMP_GRAB`, `CHARGING_GRAB`, load socket, or another validated semantic target. Set contact weights from operation phases/events; solve `ArmIk` last, after object transforms and `WeaponPose` have been composed.
3. Make first and third person share semantic target choice, with appropriate arm skeleton adapters in `ArmSkin`/`ThirdPersonAnim`. Define behavior for missing optional support contacts. Test reachability, elbow continuity, and interruption blending across pistol, rifle, and detached magazine poses.

**Done when:** player arms follow semantic contacts rather than baked arm meshes or gun-specific hand offsets.

## 7. Replace monolithic action timing with mechanical operations and events

**Depends on:** stages 1–3; stage 6 supplies final hand contacts. **Status:** `GunActions` drives reload/cycle/mode timers, and `GunAnimator` maps `GunAction` clips/segments; gameplay transfer and visual hiding are not governed by a shared semantic event.

**Files:** new `src/main/java/com/wf/mineassault/gun/{WeaponOperation,WeaponProcedure,OperationEvent}.java`; `gun/{GunActions,ActionTimes,GunLogic,GunState,MagRef,Mount}.java`; `client/anim/GunAnimator.java`; `client/view/{MagDraw,ViewmodelRenderer}.java`; `client/LocalGun.java`; `net/{GunCommand,GunActionResult,GunEvent,GunNet}.java`; `fx/ServerGunFx.java`; `client/fx/GunFx.java`; `pack/def/{GunDef,GunAction}.java`; gameplay/animation/net tests.

1. Introduce a small operation vocabulary (`MAG_REMOVE`, `MAG_INSERT`, `CHARGE`, `BOLT_RELEASE`, `PUMP`, `SINGLE_LOAD`, etc.) based on actual gun mechanisms. `WeaponProcedure` resolves a reload/unload/cycle request from `GunState` into operations; `GunActions` owns authoritative sequencing, interruption, and state transitions. Avoid multiplying tactical/empty/ADS clip names.
2. Define time-stamped operation events such as `MAG_GRABBED`, `MAG_DETACHED`, `MAG_ENTERED`, `MAG_SEATED`, `CHARGE_REAR`, and `CHARGE_RELEASE`. Transfer inventory/chamber/bolt state and emit sound/casing/FX at the specified event, not merely when the timer ends. Decide and encode cancellation behavior before each transfer point.
3. Add operation/step/event identity and authoritative start time to `GunEvent` and related payloads; keep `GunNet` codec/version and client prediction/reconciliation consistent. Ensure a late join or item switch can reconstruct the current visible ownership/state from server data.
4. Adapt `GunAnimator` to play named operation segments from existing clips and reuse its current crossfade infrastructure. A segment window must not require splitting an existing GLB. Bind events to normalized time/frame boundaries with deterministic ordering if multiple events share a frame. Validate coverage and durations at pack load.
5. Cover the other mechanical procedures defined by the rig standard in the same operation model: internal single-round loading at `LOAD_SOCKET`, pump travel and hand contact, charging handles/slides/bolts, bolt release, selector/trigger motion, and belt feed/box transfer. Derive required roles and legal state changes from `GunDef.feed()` and operation capability; do not add one-off animation branches per gun.

**Done when:** reload is a state-driven procedure with observable transfer events and stable client/server results across interruption and latency.

## 8. Render the first complete operation-based reload

**Depends on:** stages 5–7. **Status:** no independent detached-magazine motion yet.

**Files:** `src/main/java/com/wf/mineassault/client/view/{MagDraw,MagRig,GunRig,ViewmodelRenderer}.java`; `client/anim/GunAnimator.java`; `client/anim/ArmTargets.java` (new in stage 6); `gun/{GunActions,GunLogic}.java`; `net/GunEvent.java`; operation, magazine, view, and GameTests.

1. Give each rendered magazine an explicit state: seated, held, in transit, dropped, or absent. Until `MAG_DETACHED`, derive its transform from `MAG_SOCKET × inverse(MOUNT)`; after detach, bind its `GRAB` to the support hand or sampled motion channel; at `MAG_SEATED`, restore socket ownership. Do not use `ammoModel` visibility as the gameplay event source.
2. Sequence `MAG_REMOVE` → `MAG_INSERT` → `CHARGE` or `BOLT_RELEASE` as dictated by state. Drive both hands, moving controls, magazine mesh, sound, and gameplay from the same operation timeline. Keep old clip playback only as a migration adapter.
3. Test full/empty/tactical reloads, different magazine sizes, cancelled reloads before/after detach, rapid weapon switch, and replicated third-person rendering. Complete a live visual check with a canonical fixture before claiming this milestone.
4. Add corresponding procedure tests for internal-feed and belt-fed reloads and for cycling without a magazine change. Their visual objects may need separate rigs, but ownership transitions must still use operation events and semantic sockets.

**Done when:** a magazine leaves the gun, travels in a hand, and seats into the gun with server and render ownership changing at the same events.

## 9. Add reusable authored motion assets and semantic retargeting

**Depends on:** first operation reload (stage 8). **Status:** animation lives in weapon GLBs/`GunDef` clip names.

**Files:** new `src/main/java/com/wf/mineassault/anim/{MotionRig,MotionAsset,MotionProgram,MotionResolver,MotionBinding}.java`; `client/anim/GunAnimator.java`; `anim/PoseSets.java`; `pack/{PackLoader,Content,DefParser,Validator}.java`; `pack/def/GunDef.java`; `net/PackHandshake.java`; `docs/PACK_FORMAT.md`; motion resolver/retarget tests.

1. Define a motion descriptor loaded through `PackLoader` that names a GLB/clip, operation, segment window, events, semantic motion channels, and reference geometry. `MotionRig` channels should include weapon, hands, magazine, and mechanical controls; bind by role to the current gun, magazine, and player arms, never by target GLB node name.
2. Let `GunAnimator` sample a `MotionProgram` composed of authored clips and operation segments. Preserve authored timing, weapon movement, and broad hand path. Correct only semantic contact and component travel to target rig geometry. Convert foreign root/viewmodel motion in an **offline tool**, not a runtime per-pack branch.
3. Add `MotionResolver` precedence: exact weapon → family → mechanism → family procedural → generic procedural. Validate missing channels/events and ambiguous resolution. Keep family/mechanism declarations in pack definitions and include motion descriptors in the content hash.
4. Demonstrate one authored motion bound to two different weapon geometries in synthetic tests and a live render, then implement only the retarget correction that those differences reveal. Avoid building a broad skeleton retargeter in advance.

**Done when:** a gun with no embedded animation can use an external authored motion asset, and the same operation works on two different semantic rigs.

## 10. Add minimal procedural motion and progressive physical effects

**Depends on:** stage 9 for fallback order; geometry/pose work in stages 2–6. **Status:** recoil, sight flex, zeroing, and whole-weapon pose already exist but are not all driven by the canonical interface geometry.

**Files:** new `src/main/java/com/wf/mineassault/anim/{ProceduralMotion,MotionCurve}.java` (or equivalent); `anim/MotionProgram.java` (stage 9); `client/anim/GunAnimator.java`; `client/view/{WeaponPose,ViewmodelRenderer,ArmIk,Reticle,PipScope}.java`; `fire/{Zeroing,SightDynamics,ServerFire}.java`; `client/LocalGun.java`; `net/{FireShot,ShotAck}.java`; `pack/def/{GunDef,AttachmentDef}.java`; motion/zero/recoil tests.

1. Add only needed primitives: timed phases, easing, quaternion interpolation, short Bezier travel, and bounded spring recovery. Use procedural programs where authored operations are absent; do not replace good authored movement.
2. Derive recoil rotation about the appropriate `BUTT`/grip contact and its limited receiver travel from the rig, then let arms follow their contact targets. Preserve `WeaponPose` as the whole-gun owner. Keep simulation parameters deterministic or explicitly synced when they affect aim.
3. Express optic/sight misalignment as a bounded angular correction around `SIGHT_EYE`/iron line. Apply identical static/flex angles to visible reticle/PiP axis, local prediction, and `ServerFire` zero target. Keep `SightDynamics.matches` server envelope checks in sync with any changed recoil law. The zero solver still takes physical geometry, round ballistics, and desired range, returning the launch angular transform.
4. Test zero at near/far ranges and changed ammo drag/gravity, off-axis muzzle geometry, moving recoil, optic channel changes, and server rejection of invalid reported flex. Check live rendering for parallax/eye-box and alignment because those depend on the actual projection pass.

**Done when:** procedural fallback and progressive recoil/sight effects are tied to canonical contacts and use the same ballistic solution on both sides.

## 11. Tighten the canonical contract and retire migration paths

**Depends on:** stages 1–10 plus canonical visual/gameplay coverage. **Status:** current legacy paths are necessary for staged packs; removal is a later code milestone.

**Files:** `src/main/java/com/wf/mineassault/pack/{PackLoader,Validator,ModelAnchors,SightHints,DefParser,Content}.java`; `pack/def/{GunDef,AttachmentDef,MagazineDef}.java`; `client/view/{GunRig,MagDraw,MountRender,ViewmodelRenderer,PoseOverrides}.java`; `client/item/PackItemAppearance.java`; `attach/{Sights,AnchorSightGeometry}.java`; `net/PackHandshake.java`; `tools/{verify_baked_assets.py,validate_glb_pack_schema.py}`; `docs/{PACK_FORMAT,ARCHITECTURE}.md`.

1. Introduce an explicit pack/definition schema version or canonical marker so validation never guesses migration status from a half-converted model. Keep legacy support only while the currently shipped content still needs it; add diagnostics that identify each remaining legacy reliance.
2. When canonical tests and content coverage are ready, remove runtime name lookups for physical roles, `ammoModel` assembly, manual canonical magazine/attachment offsets, JSON sight geometry overrides, and source-specific pose assumptions. Keep authored JSON for gameplay choices, motion references, and allowed adjustments.
3. Version all changed network and pack descriptors; ensure `PackHandshake` rejects mismatched content semantics. Update format and architecture docs to reflect the actual final ownership and supported schema, not intermediate behavior.

**Done when:** the supported runtime accepts one validated semantic format and has no permanent foreign-pack compatibility logic.

## Verification and delivery gates

At the end of each stage, run the narrow unit tests for that subsystem, then the full Java suite via `gradle test`. Run `runGameTestServer -PwithDevPacks` after gameplay, net, attachment, or load changes; keep the existing 73 GameTests green. Run the Python semantic/schema tests after loader or contract changes. Inspect one synthetic canonical render fixture in first person, third person, ADS, hip fire, reload, and fitted-optic views before declaring the corresponding visual stage done. Use the node overlay to compare model origin, role frames, arms, and visible meshes; check projectile impact against the selected zero. Record remaining legacy usages, visual gaps, and performance cost at each milestone.

Recommended reviewable implementation slices are: **A** stages 1–2 (semantic gun), **B** stages 3–4 (semantic assembly and optics/pose checks), **C** stages 5–8 (constraints and first operation reload), **D** stage 9 (reusable authored motion), **E** stages 10–11 (procedural fallback and canonical-only runtime). Each slice should update its tests and docs in the same change.
