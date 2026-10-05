# MineAssault next stage: code plan

Code work toward [`ANIMATION_RIG_STANDARD.md`](ANIMATION_RIG_STANDARD.md). Paths relative to repo root; **new** = file to add. Out of scope: Blender work, model edits, per-pack conversion.

## Rules
- One semantic runtime contract; no legacy path (stage 11).
- `WeaponPose` owns whole-weapon ADS, hip, recoil, sway, sprint, stance, wall. Animation = local motion; assembly constraints relate objects; arm IK last.
- Source-pack-specific runtime name aliases FORBIDDEN.
- Test packs: client / testing views = T1 canonical candidate (`ma.py canonicalize`: Warzone, Levka, Nakara 1.7, TACZ) + `ma_synth` + `ma_motions`. T2 unconverted, unlinked.

## Baseline (2026-10-05)
- Runtime canonical-only. T1 content = converted candidate; geometry baked from the HEAD 0f29f01 legacy resolution (`tools/malib/legacy.py`).
- `GunAnimator` plays `GunAction` clips; `GunActions` timer-driven (magazine reload = step chain, one timer); `MagDraw` has no detached magazine trajectory.

## 1. Semantic model contract and validation
**Status: CODE COMPLETE (2026-10-04).**
- Roles never inferred from node names.
- Java == Python (`tools/verify_baked_assets.py <packs> --gate`): every singleton role finite, invertible, uniform, orthogonal, non-mirrored; MOUNT -> MUZZLE axis on any attachment; posed roles (grips, MAG_SOCKET, MUZZLE, EJECT, mount sockets, rail ends) never under a hideable node (`hide`, `ammoModel`, round / shell nodes, magazineRender / placement `hide`); unnormalised quaternions normalised; model owner pack: own -> direct requires -> closure -> any.
- Link: canonical gun accepting a modelled magazine without MOUNT => error. Link diagnostics name the pack.
- Hand constraints (`HandConstraints`) compiled at load per canonical gun; failure => def error.
- Gap: MAG_SOCKET / MOUNT orientation compatibility unchecked: spec defines no seating axis convention.
- Gap: Python owner ties resolve in sorted directory order != Java pack load order.

**Files:** `anim/{RigRole,RigNode,SemanticRig}.java`; `pack/{GlbJson,ModelFrames,PackLoader,Content,Validator,RigValidator}.java`; `pack/def/{GunDef,MagazineDef,AttachmentDef}.java`; `tools/{verify_baked_assets.py,validate_glb_pack_schema.py}`; `docs/PACK_FORMAT.md`; tests `anim/`, `pack/`, `tools/test_verify_semantic_rigs.py`.

**Done when:** canonical def loads with a coherent rig or fails naming pack, def, model, role, requiring capability.

## 2. Gun geometry and sight selection on semantic frames
**Depends:** 1. **Status: CODE COMPLETE; asset verification open.**
- Iron line = SIGHT_REAR -> SIGHT_FRONT, eye at its CHEEK projection; ADS puts the eye frame (iron or SIGHT_EYE) at the camera (`SightAlign`, full 3D). Bore offset from BREECH / MUZZLE.
- One `SightGeometry` per shot, shared by flex check and zero solve (`LocalGun` predict, `ServerFire` launch).
- Optic cant = roll of `mount x SIGHT_EYE` (socket / rail roll included).
- `AttachmentDef.Sight.pipLens / worldZoom`: common side; `attach` no longer imports client code.
- Open: live check of canonical ADS, zero, muzzle / reticle, impacts.
- Gap: predicted-vs-server ray agreement has server-side GameTest coverage (`FireGameTest.steadyAdsShotsTakeTheAdsCone`) only.

**Files:** `client/view/{GunRig,ViewmodelRenderer,SightAlign,WeaponPose,MountRender}.java`; `attach/{Sights,SightFrames,SightGeometry}.java`; `fire/{Zeroing,ServerFire}.java`; `client/LocalGun.java`; `pack/Validator.java`; `pack/def/{GunDef,AttachmentDef}.java`.

**Done when:** annotated gun aims, zeros, fires, shows effects, aligns iron / optic from semantic frames; no per-gun sight number.

## 3. Independent magazine and attachment assembly
**Depends:** 1-2. **Status: CODE COMPLETE; live check open.**
- Every context: `parent socket x S(child / parent metres-per-unit) x inverse(child MOUNT)` (`SemanticMount`).
- Shot exit = `SemanticMount.muzzlePath`: deepest semantic barrel-slot part or suppressor; same path for `SightGeometry` and `MountRender.muzzle`.
- Rails top-level only (schema: attachment slots never rails). Overlap compared among siblings of the fitted level.
- Tests at unit ratios 2 / 0.5, nested barrel -> suppressor: `CanonicalGeometryTest`.
- Open: first / third-person check with annotated gun + magazine + attachments.

**Files:** `anim/SemanticMount.java`; `client/view/{GunRig,MagRig,GunModels,MagDraw,MountRender,ViewmodelRenderer}.java`; `client/item/PackItemAppearance.java`; `client/third/{ThirdPersonAnim,RigCheck}.java`; `attach/{Tree,Fit,AttachServer,Sights}.java`; `pack/{Validator,RigValidator}.java`.

**Done when:** gun, magazine, attachments assemble by interfaces in every render context, no weapon-specific placement transform.

## 4. Pose, origin, diagnostics, scope behaviour
**Depends:** 2-3. **Status: CODE COMPLETE; visual acceptance open.**
- Effects (flash, eject) from the drawn transform (pose + turn inertia); crosshair + shot origin from the shot pose (inertia view-only).
- Node overlay: pocket = view target; hip pivot / butt drawn with the gun. Semantic labels show node slot + glTF name.
- Pistol hip grip = GRIP_RIGHT on canonical guns.
- ADS clearance cache keyed by magnifier state.
- Open (visual): pistol / stocked contacts through motion; both Vudu channel pictures + reticles (reported second-channel opaque / missing-reticle regression).

**Files:** `client/view/{WeaponPose,ViewmodelRenderer,GunRig,NodePoints,PipScope,Reticle,ReticleMath,ReticleTextures,MountRender,PoseOverrides}.java`; `client/{ClientConfig,PoseTuner,MineAssaultClient}.java`; `pack/Validator.java`.

**Done when:** overlay shows every relevant frame; contacts stable through motion; both Vudu channels correct live.

**Queued after stage 6:** consolidate stage plans under `docs/`, dedupe docs, fix moved links.

## 5. Constraint primitives for assembly and arms
**Depends:** 3-4. **Status: CODE COMPLETE.**
- `anim.constraint`: COPY_TRANSFORM / POSITION / ROTATION, AIM (-Z to target, +Y from target up), TWO_BONE_IK; load-time reference, weight, cycle checks; mirrored frames rejected.
- COPY_POSITION / TWO_BONE_IK positional: target translation only, owner orientation kept => zero-scale (hidden) grips valid.
- TWO_BONE_IK yields the wrist goal; chain solve = `ArmIk` (third person). First person: `ArmViewPose` two-bone chain (stage 6).
- Runtime hand weight = summed blend weight of sampled clips authoring that hand channel.
- Gap: no frame hierarchy; constraining an owner does not move its children (e.g. `mag.MOUNT` -> `mag.GRAB`).
- Deferred: operation-timed weights, moving-control contacts (stage 7).

**Files:** `anim/constraint/{Constraint,ConstraintTarget,ConstraintSolver,HandConstraints}.java`; `anim/SemanticMount.java`; `client/view/{ArmIk,ArmTargets,ViewmodelRenderer,GunRig}.java`; `client/third/ThirdPersonAnim.java`.

**Done when:** repeated object / hand relationships have one implementation; no generic graph engine.

## 6. Arms and contacts independent of the weapon asset
**Depends:** 3-5. **Status: CODE COMPLETE; visual review open.**
- First person: vanilla-length arms (cross-section 0.7) from vanilla shoulders, two-bone IK to `HandConstraints` wrist goals (ARCHITECTURE 1P arms). No grip node: pack `rightArmModel` / `leftArmModel` hand frames (MW + TACZ clips animate them; static motion contacts held TACZ hands on the gun through reload). Arm crop (gun pulled toward the eye) removed.
- Third person: GRIP_RIGHT / GRIP_LEFT from the held idle palette; grip-vs-authored-pose choice shared with first person (`HandConstraints`); elbows pole outward + down; forearm inherits upper-arm twist; sleeves drawn; shoulder + fist caps; 2 px elbow overlap; support vanilla arm aimed at the solved wrist (armour sleeve, off-hand item follow).
- Grip frames = hand frames (`+Y` forearm -> fist): first-person arm orientation. Gap: third-person adapter still positional only.
- Gap: main-arm armour keeps the vanilla pose (gun hangs off that arm).
- Missing tests: pistol / rifle / detached-magazine interruption blending (needs stage 7-8 operations).

**Files:** `client/view/{ArmIk,ArmSkin,ArmTargets,ThirdPersonArmAdapter,ViewmodelRenderer,GunRig,MagRig}.java`; `client/third/{ThirdPersonAnim,RigCheck}.java`; `mixin/client/LivingEntityRendererMixin.java`.

**Done when:** player arms follow semantic contacts, not baked arm meshes or gun-specific hand offsets.

## 7. Mechanical operations and events replace monolithic action timing
**Depends:** 1-3; 6 for final contacts. **Status:** step slice only: `GunActions.magazineSteps` = load / swap + `charge` (chamber left empty, no `reloadEmpty`), one timer, state at its end, later steps broadcast at their start; no events; transfer and visual hiding share no event.

**Files:** **new** `gun/{WeaponOperation,WeaponProcedure,OperationEvent}.java`; `gun/{GunActions,ActionTimes,GunLogic,GunState,MagRef,Mount}.java`; `client/anim/GunAnimator.java`; `client/view/{MagDraw,ViewmodelRenderer}.java`; `client/LocalGun.java`; `net/{GunCommand,GunActionResult,GunEvent,GunNet}.java`; `fx/ServerGunFx.java`; `client/fx/GunFx.java`; `pack/def/{GunDef,GunAction}.java`.

1. Operation vocabulary from real mechanisms (`MAG_REMOVE`, `MAG_INSERT`, `CHARGE`, `BOLT_RELEASE`, `PUMP`, `SINGLE_LOAD`, ...). `WeaponProcedure`: request + `GunState` -> operations; `GunActions` owns sequencing, interruption, transitions. No tactical / empty / ADS clip-name multiplication.
2. Timed events (`MAG_GRABBED`, `MAG_DETACHED`, `MAG_ENTERED`, `MAG_SEATED`, `CHARGE_REAR`, `CHARGE_RELEASE`): state transfer, sound, casing, FX at the event, not timer end. Cancellation rule per transfer point.
3. Operation / step / event identity + authoritative start time in `GunEvent` and payloads; `GunNet` codec version; late join / item switch reconstructs visible ownership.
4. `GunAnimator`: named operation segments of existing clips, existing crossfade; no GLB split. Events at normalised time / frame, deterministic same-frame order. Coverage + durations validated at load.
5. Same model for single-round load at `LOAD_SOCKET`, pump, charging handle / slide / bolt, bolt release, selector / trigger, belt feed / box. Roles + legal transitions from `GunDef.feed()` + operations; no per-gun branches.

**Done when:** reload = state-driven procedure with observable transfer events, stable across interruption and latency.

## 8. First operation-based reload
**Depends:** 5-7. **Status:** no detached-magazine motion.

**Files:** `client/view/{MagDraw,MagRig,GunRig,ViewmodelRenderer}.java`; `client/anim/GunAnimator.java`; `client/view/ArmTargets.java`; `gun/{GunActions,GunLogic}.java`; `net/GunEvent.java`.

1. Rendered magazine state: seated / held / in transit / dropped / absent. Before `MAG_DETACHED`: `MAG_SOCKET x inverse(MOUNT)`; after: `GRAB` bound to support hand or motion channel; `MAG_SEATED` restores socket ownership. `ammoModel` visibility never an event source.
2. `MAG_REMOVE -> MAG_INSERT -> CHARGE | BOLT_RELEASE` by state; hands, controls, magazine, sound, gameplay on one timeline. Old clip playback = migration adapter only.
3. Tests: full / empty / tactical, magazine sizes, cancel before / after detach, rapid switch, replicated third person. Live check with a canonical fixture.
4. Procedure tests for internal-feed, belt-fed, cycling without magazine change; ownership via operation events + semantic sockets.

**Done when:** magazine leaves, travels in hand, seats; server and render ownership change at the same events.

## 9. Reusable authored motion and semantic retargeting
**Depends:** 8 (unfinished). **Status:** contact-relative slice (`mineassault-v2`): `ma_motions:ak_rifle` inspect (T1 `ma_motions`, source `wz.akm`) on TACZ AK47. `tools/ma.py motion-check ak_rifle_inspect` PASS: runtime exact (gun rotation / right hand 4e-7); every point within its geometric bound; family gate max proportion diff 8.8% (`mag_socket.below`); hand rotation: left turns 60 deg, 6.1 deg off (bound: grip offsets 9.8 + 3.0 deg + 1). `ak_rifle_reload` (source TACZ AK47 windows, reference pose `static_idle`): `unload`, `loadStart`, `reloadTactical`, `charge` PASS, self-retarget exact (paths 1e-6, hand rotation 0.03 deg). Family motions merged into gun animations at link. Open: live visual check; second AK-pattern target (TACZ `rpk` / `type_81`).
- Asset faults found (not code): v1 hand channels = CoD `j_wrist` (~10 cm behind the fist end = wrist goal); TACZ legacy grip names = hand bones a family clip leaves at rest => grips = pack arm hand frames (family clips override by hand channel). TACZ arm nodes sheared (columns 4.7 deg off orthogonal) => hand frames orthonormalized, `+Y` exact (was a 3 deg contact-orientation artefact). TACZ left hand 51 mm nearer the muzzle than the control: authored placement, reported not gated.
- Code faults fixed: weapon delta about model origin -> about `grip_right`; hand deltas in view space with model units, decoupled from the gun -> goals in the moving gun frame; delta applied to rest -> to the idle pose; 60 Hz resampling (0.6 deg) -> source keys; hand-copied `sourceMetresPerUnit` -> from the def; hand rotation dropped (arm aimed at a body anchor) -> hand frames end to end; motion hand goals on the shot pose while the gun drew with turn inertia -> drawn transform.

**Files:** **new** `anim/{MotionRig,MotionTargetRig,MotionChannel}.java`; `client/anim/{MotionBinding,GunAnimator}.java`; `pack/{PackLoader,Content,DefParser,Validator,MotionResolver}.java`; `pack/def/{GunDef,MotionDef}.java`; `tools/ma.py` + `tools/malib/`; `net/PackHandshake.java`; `docs/PACK_FORMAT.md`.

1. Motion descriptor via `PackLoader`: GLB / clip, operation, segment window, events, semantic channels, reference geometry. Extend `MotionRig` with magazine + control channels as operations migrate. Bind by role, never target node name.
2. `GunAnimator` samples a `MotionProgram` of clips + operation segments; keep timing, weapon motion, broad hand path; correct only contacts + component travel. Foreign root / viewmodel conversion offline, never a runtime per-pack branch.
3. `MotionResolver` precedence: exact weapon -> family -> mechanism -> family procedural -> generic procedural. Missing channels / events + ambiguity validated; motion descriptors in the content hash.
4. One motion on two weapon geometries, synthetic + live; only the retarget correction those differences require.

**Done when:** gun without embedded animation uses an external motion; same operation works on two semantic rigs.

## 10. Minimal procedural motion and progressive physical effects
**Depends:** 9 for fallback order; 2-6 for geometry. **Status:** recoil, sight flex, zeroing, whole-weapon pose exist, not all on canonical geometry.

**Files:** **new** `anim/{ProceduralMotion,MotionCurve}.java`; `anim/MotionProgram.java`; `client/anim/GunAnimator.java`; `client/view/{WeaponPose,ViewmodelRenderer,ArmIk,Reticle,PipScope}.java`; `fire/{Zeroing,SightDynamics,ServerFire}.java`; `client/LocalGun.java`; `net/{FireShot,ShotAck}.java`; `pack/def/{GunDef,AttachmentDef}.java`.

1. Primitives only as needed: timed phases, easing, quaternion interpolation, short Bezier, bounded spring. Procedural only where authored operations are absent.
2. Recoil rotation about BUTT / grip contact + bounded receiver travel from the rig; arms follow contacts; `WeaponPose` owns the gun. Aim-affecting parameters deterministic or synced.
3. Sight misalignment = bounded angular correction about SIGHT_EYE / iron line; identical static / flex angles for reticle / PiP axis, prediction, `ServerFire` zero target. `SightDynamics.matches` envelope tracks any recoil-law change. Zero solver: physical geometry + ballistics + range -> launch angular transform.
4. Tests: near / far zero, changed drag / gravity, off-axis muzzle, moving recoil, channel changes, server rejection of invalid flex. Live parallax / eye-box check.

**Done when:** procedural fallback + progressive recoil / sight effects on canonical contacts, same ballistic solution both sides.

## 11. Canonical contract only; retire migration paths
**Status: CODE COMPLETE (2026-10-05); live visual check open.**
- Removed: pack `anchors` / `sightHints`, `ModelAnchors` name frames, `SightHints`, node-name role fallbacks (muzzle, eject, butt, grips, hand sockets, `ammoModel`, `flashModel`), `viewmodel` / placement ADS, eye-relief push, slot / placement transforms + nodes, rail node geometry, `magazineRender.transforms`, sight `aimNode` / `lensNode` / `height`, attachment `mount`, clip-timed magazine swap, `mineassaultMotionContact` on targets, `pose.ads` / `pose.hip.gripNode`. Retired fields = unknown-field errors.
- Every gun / attachment / magazine model needs roles; every pack glTF hashed. Handshake registrar `PackHandshake` 3, `GunNet` 12.
- ADS: `SightAlign` puts the eye frame at the camera (was: model origin plane at depth `c.z`).
- Content: T1 = `tools/ma.py canonicalize` candidate (GLB_CONVERSION); T2 dependencies vendored. Java loader clean + Python gate 725/725 (`-PcheckPacks=<dir>`, `PackCheckTest`); GameTests 84/84 with it linked.
- Gap: magazine swap during a reload = server state change (no clip-timed swap until operations, stage 7-8).
- Gap: MW / TACZ importers emit legacy packs; `canonicalize` is the only bridge.
- Gap: legacy per-gun attachment placements disagree (Warzone p90 108 mm): one canonical socket per slot; vendored T2 sights floated ~1 m in legacy => clamped onto their own bounds.
- Gap: 144 breech, 21 eject, 8 magazine sockets, 7 bipods, 10 lenses, 1 grip synthesised (report lists ids).

**Files:** `pack/{PackLoader,Validator,ModelFrames,DefParser,Content}.java`; `pack/def/{GunDef,AttachmentDef}.java`; `client/view/{GunRig,MagDraw,MountRender,ViewmodelRenderer,PoseOverrides,SightAlign}.java`; `client/item/PackItemAppearance.java`; `attach/{Sights,SightFrames,Fit}.java`; `net/{PackHandshake,GunNet}.java`; `tools/{ma.py,malib/canonical.py,malib/legacy.py,malib/glbedit.py,verify_baked_assets.py,validate_glb_pack_schema.py}`.

## Gates per stage
- Narrow tests -> `gradle test`; `runGameTestServer -PwithDevPacks` after gameplay / net / attachment / load changes (73 GameTests green); Python semantic / schema tests after loader or contract changes.
- Visual stage done only after a canonical render fixture in first person, third person, ADS, hip, reload, fitted optic; node overlay vs meshes; impact vs selected zero.
- Record visual gaps, performance cost per milestone.
- Slices: **A** 1-2, **B** 3-4, **C** 5-8, **D** 9, **E** 10-11; tests + docs in the same change.
