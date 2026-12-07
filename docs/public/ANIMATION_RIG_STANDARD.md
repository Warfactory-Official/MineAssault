# MineAssault Semantic Rig & Animation Specification

## 1. Design goals

MineAssault weapon assets use glTF/GLB as the serialization format, but glTF itself does not define weapon semantics.

MineAssault therefore defines a semantic rig specification on top of glTF.

The system must support:

- independently authored guns;
- independently authored magazines;
- independently authored attachments;
- keyframed animation;
- procedural animation;
- mixtures of both;
- generic animations shared by mechanically similar weapons;
- weapon-specific animations;
- first-person hand constraints/IK;
- deadzone aiming;
- mathematical ADS alignment;
- moving mechanical components;
- arbitrary attachment placement;
- linear rails;
- optics and multiple sight channels;
- belt feeds;
- internal magazines;
- launchers;
- unusual weapon mechanisms without forcing irrelevant nodes onto simpler weapons.

Project is opinionated on the format, we will not make concessions for a perceived attempt at accessibility.

Converters, Blender authoring tools and pack validators are responsible for turning foreign content into canonical MineAssault assets.

---

# 2. Terminology

Four concepts MUST remain distinct.

## 2.1 glTF Node

A node is simply an element of the glTF transform hierarchy.

Conceptually:

```text
Node
├── translation
├── rotation
├── scale
├── children
├── optional mesh
└── optional metadata
```

A node has no inherent firearm meaning.

These are all nodes:

```text
receiver
pump
magazine
socket_muzzle
grip_l
sight_eye
Cube.047
```

A node may contain geometry or may be completely meshless.

---

## 2.2 Semantic Role

A semantic role tells MineAssault what a node means.

Example:

```text
glTF node "ShotgunPump.003"
        ↓
role = PUMP
```

Runtime code asks for:

```java
rig.require(PUMP);
```

It does NOT search for:

```text
pump
Pump
shotgun_pump
foreend
handguard
PumpMeshThing
...
```

Source node names therefore do not become compatibility APIs.
Semantic roles SHOULD be stored as MineAssault glTF metadata/extras.
Exact standardized names may remain useful for authoring/debugging, but semantic lookup should not fundamentally depend on them.

---

## 2.3 Socket / Anchor / Target

These are semantic uses of nodes.

### Anchor

Describes a physical reference frame.

Examples:

```text
MUZZLE
BREECH
SIGHT_REAR
SIGHT_FRONT
```

### Socket

Describes an interface where another object belongs.

Examples:

```text
MAG_SOCKET
ATTACHMENT_RAIL
LOAD_SOCKET
```

### Interaction target

Describes where a character interacts with an object.

Examples:

```text
GRIP_LEFT
MAG_GRAB
PUMP_GRAB
CHARGING_GRAB
```

All are still ordinary glTF nodes.

---

## 2.4 Constraint

A constraint defines a runtime relationship between transforms.

Example:

```text
magazine.MOUNT
      constrained to
gun.MAG_SOCKET
```

or:

```text
player.leftHand
      constrained to
magazine.GRAB
```

Constraints are runtime relationships.

They are not glTF hierarchy.

---

# 3. Canonical coordinate frame

Every MineAssault semantic frame uses:

```text
-X / +X = left/right
+Y      = up
-Z      = forward
```

Specifically:

```text
-Z = primary forward/directional axis
+Y = semantic up
+X = semantic right
```

This applies regardless of the original model's orientation.
A model imported facing `+X` is acceptable.
Its MineAssault semantic frames must still use local `-Z` as forward.
This is already the convention used by MineAssault's current anchor system.

Semantic frame transforms:

- MUST be finite;
- MUST have valid orientation;
- SHOULD have unit scale;
- MUST NOT depend on zero-scale ancestors.

---

# 4. Semantic roles should be metadata

Preferred representation:

```text
Node: "ShotgunPump.003"

extras:
{
    "mineassaultRole": "pump"
}
```

Another node:

```text
Node: "Empty.012"

extras:
{
    "mineassaultRole": "pump_grab"
}
```

Runtime:

```java
Node pump = rig.require(RigRole.PUMP);
Node grab = rig.require(RigRole.PUMP_GRAB);
```

The actual Blender/glTF name remains available for debugging.
This lets converters preserve useful original names while establishing a strict semantic contract.

---

# 5. Do not semantically annotate everything

A weapon may contain hundreds of nodes.

Example:

```text
receiver
pin_01
pin_02
screw_01
trigger_guard
rear_plate
front_plate
spring_mesh
...
```

MineAssault does not need to understand most of them.

Only components used by:

- gameplay;
- animation;
- constraints;
- attachment placement;
- sights;
- effects;
- IK;

need semantic roles.

A 200-node gun may therefore contain only 15 semantic nodes.

---

# 6. Separate asset rigs

MineAssault MUST treat these as independent assets:

```text
Gun
Magazine
Attachment
```

A magazine is not fundamentally part of the gun model.

An optic is not fundamentally part of the gun model.

The runtime assembles them through semantic interfaces.

Conceptually:

```text
PLAYER
  │
  └── GUN
       │
       ├── GunRig
       │
       ├── MagazineRig
       │
       ├── OpticRig
       │
       ├── MuzzleAttachmentRig
       │
       └── OtherAttachmentRigs
```

This mirrors the existing gameplay model where magazines are actual items carrying their own contents rather than abstract ammunition counters.

---

# 7. Gun rig

There should NOT be a huge universal mandatory node list.

Requirements are derived from the gun's actual mechanics and enabled features.

A conventional fully equipped rifle might look conceptually like:

```text
weapon_root
│
├── receiver
│
├── BREECH
├── MUZZLE
├── EJECT
│
├── BUTT
├── CHEEK
│
├── GRIP_RIGHT
├── GRIP_LEFT
│
├── SIGHT_REAR
├── SIGHT_FRONT
│
├── MAG_SOCKET
│
├── charging_handle
│   └── CHARGING_GRAB
│
├── bolt
├── selector
├── trigger
│
└── RAIL_TOP_START
    RAIL_TOP_END
```

This is an example, not a universal requirement.

---

# 8. Fundamental gun roles

Recommended semantic role vocabulary:

```java
enum RigRole {
    ROOT,

    BREECH,
    MUZZLE,
    EJECT,

    BUTT,
    CHEEK,

    GRIP_RIGHT,
    GRIP_LEFT,

    SIGHT_REAR,
    SIGHT_FRONT,

    MAG_SOCKET,
    LOAD_SOCKET,

    PUMP,
    PUMP_GRAB,

    CHARGING_HANDLE,
    CHARGING_GRAB,

    BOLT,
    BOLT_GRAB,

    SLIDE,

    TRIGGER,
    SELECTOR,

    STOCK,

    BIPOD,
    BIPOD_LEFT_CONTACT,
    BIPOD_RIGHT_CONTACT,

    BELT_FEED,
    BELT_BOX_SOCKET,

    // etc.
}
```

Do not treat this enum as "every model requires every role."
Much of it depends on what you are trying to implement and is optional.

---

# 9. Bore

Ballistic firearms require:

```text
BREECH
MUZZLE
```

These define the physical bore.

The muzzle controls:

- projectile origin;
- muzzle flash;
- muzzle smoke;
- suppressor chaining;
- ballistic orientation.

The breech establishes the rear of the bore and allows the complete physical bore line to be reconstructed.
The existing MineAssault anchor contract already distinguishes bore geometry from sight geometry.

---

# 10. Iron sights

Weapons with usable integral iron sights require:

```text
SIGHT_REAR
SIGHT_FRONT
```

They describe the actual physical sight line.
The sight line is not assumed to coincide with the bore.
This is particularly important for offset sights such as the RPG examples already handled by MineAssault.
The long-term canonical system should not require a manually authored `sight_aim` offset when complete physical sight frames exist.

---

# 11. Hand interfaces

## GRIP_RIGHT

Required when the weapon has a conventional primary hand position.

Defines the hand frame: origin = fist end (player arm `arm_right_fist`), `+Y` = forearm -> fist,
`X` / `Z` = vanilla arm cube axes. First-person forearm takes its axis and roll.
Roll about `+Y` = the bound motion's `grip_right` contact (`GRIP_LEFT` likewise); `ma.py check` gates it.

## GRIP_LEFT

Required when MineAssault should constrain the support hand to the weapon.

Optional for weapons where this is inappropriate.

For example:

```text
rifle             normally yes
shotgun           normally yes
machine gun       normally yes
two-handed pistol optional/yes
one-handed pistol optional
```

MineAssault already has a working prototype where hand IK follows `grip_r`/`grip_l` after weapon posing and releases those constraints during reload/inspect.

---

# 12. Butt and cheek

## BUTT

Represents the weapon's rear contact point.

For shoulder-fired weapons:

```text
BUTT = shoulder contact
```

If the stock itself moves:

```text
stock
└── BUTT
```

so the contact frame moves automatically.

## CHEEK

Optional.

Represents the preferred cheek/eye relationship.

It is deliberately distinct from the sight.

```text
CHEEK != SIGHT_REAR
```

This lets MineAssault model actual weapon ergonomics rather than treating the player's eye as glued to the rear sight.

---

# 13. Ejection

Weapons that eject spent cases require:

```text
EJECT
```

The frame defines:

```text
position    = casing spawn
orientation = initial casing orientation
-Z          = nominal ejection direction
```

Weapons without casing ejection do not provide it.
MineAssault's existing ammunition model already associates casing behavior with `socket_eject`.

## CHAMBER_SEAT

Optional, `closed` and `manual` actions:

```text
CHAMBER_SEAT
position = rim centre of the chambered round, on the bore
axes     = weapon root (-Z toward the muzzle)
```

A static, meshless frame. It must not ride the bolt, slide or charging handle: the runtime reads how far those are open
and adds the travel itself. With it, the chambered round or fired case is shown whenever the action is open, in any
animation, with no per-clip authoring. Exact behaviour: PACK_FORMAT.md.

With `EJECT` beside it, first person may also turn the gun so the player can see in (port presentation; skipped where
the clip's arms would then cover more of the view). Place `EJECT` on
the side of the bore the port is on: its offset from `CHAMBER_SEAT` is read as the port's facing (a `slide` gun's port
counts as open upward).

---

# 14. Magazine rig

Magazines are separate assets.
Canonical basic magazine:

```text
magazine_root
│
├── MOUNT
├── GRAB
│
├── ROUND_TOP       optional
├── FOLLOWER        optional
└── BELT_EXIT       optional
```

---

# 15. Magazine MOUNT

Every detachable magazine model requires:

```text
MOUNT
```

This is the magazine-side interface corresponding to the gun's:

```text
MAG_SOCKET
```

When seated:

```text
Gun.MAG_SOCKET
        ⇅
Magazine.MOUNT
```

Placement:

```text
Mmag =
    MgunSocket
    × S(magazineMetresPerUnit / gunMetresPerUnit)
    × inverse(MmagMount)
```

Consequently the gun does not need to know whether the inserted magazine is:

- short;
- long;
- curved;
- straight;
- drum;
- quad-stack;
- coupled.

The interface determines seating.

---

# 16. Magazine GRAB

A magazine supporting procedural manipulation requires:

```text
GRAB
```

This is where the manipulating hand holds the magazine.

It belongs to the magazine, not the gun.

Therefore:

```text
30-round magazine
    → its own GRAB

20-round magazine
    → its own GRAB

drum
    → its own GRAB
```

A generic reload automatically adapts hand placement to different magazine geometry.

---

# 17. Optional magazine roles

## ROUND_TOP

Position/orientation of the top cartridge.

Useful for:

- visible rounds;
- mixed loads;
- feeding animation;
- inspection.

## FOLLOWER

Only necessary when the follower is actually rendered/animated.

## BELT_EXIT

For belt containers:

```text
belt box
└── BELT_EXIT
```

The belt can procedurally span:

```text
Magazine.BELT_EXIT
        →
Gun.BELT_FEED
```

---

# 18. Magazine constraints

When seated:

```text
Magazine.MOUNT
    COPY_TRANSFORM
Gun.MAG_SOCKET
```

During removal:

```text
MAG_SOCKET constraint released

LeftHand
    →
Magazine.GRAB
```

During insertion:

```text
Magazine.GRAB follows hand
        ↓
Magazine.MOUNT approaches MAG_SOCKET
        ↓
MAG_SEATED event
        ↓
Magazine.MOUNT constrained to MAG_SOCKET
```

The magazine is therefore a real independently transformed object throughout the reload.

---

# 19. Internal-feed weapons

Internal-feed weapons do not need fake magazine nodes.

Examples:

- tube shotgun;
- revolver;
- single-shot launcher.

They may instead expose:

```text
LOAD_SOCKET
```

This represents where individual ammunition enters the weapon.

A tube-fed shotgun could therefore have:

```text
LOAD_SOCKET
PUMP
PUMP_GRAB
```

but no:

```text
MAG_SOCKET
```

---

## Revolvers

```text
CYLINDER
└── EXTRACTOR      rod + star, rest = home
```

`EXTRACTOR` is pushed along the cylinder's +Z by the runtime during a `loadStart` / `unload` that has something to
eject, timed from the gun's `ejectDelay`, and the chambered cases and cartridges ride it. Chamber nodes left empty show the actual loaded cartridges and fired cases
(PACK_FORMAT.md, "Round and case models").

---

# 20. Pump shotgun

A pump-action shotgun illustrates the distinction between nodes and roles.

The source glTF might contain:

```text
ShotgunBody
PumpMeshThing
BarrelMesh
Empty.003
Empty.004
```

The converter/author assigns:

```text
ShotgunBody     → BODY
PumpMeshThing   → PUMP
Empty.003       → PUMP_GRAB
Empty.004       → LOAD_SOCKET
```

The runtime never searches for a generically named shotgun pump.

It asks:

```java
Node pump = rig.require(PUMP);
```

`PUMP_GRAB` should normally be parented beneath the pump:

```text
pump
└── PUMP_GRAB
```

Therefore:

```text
pump moves
    ↓
PUMP_GRAB moves
    ↓
left-hand target moves
    ↓
arm IK follows
```

---

# 21. Charging handles and bolts

A hand-manipulated charging component uses:

```text
CHARGING_HANDLE
└── CHARGING_GRAB
```

Examples:

AR:

```text
charging_handle
└── CHARGING_GRAB
```

AK:

```text
bolt_carrier
└── CHARGING_GRAB
```

The source mechanical component may differ.

The semantic operation remains:

```text
CHARGE
```

The animation family decides how that weapon performs it.

---

# 22. Mechanical component nodes

Moving components SHOULD generally be actual glTF nodes containing their geometry.

Examples:

```text
pump
bolt
bolt_carrier
charging_handle
slide
trigger
selector
stock
cylinder
bipod
```

Only components MineAssault needs to manipulate or query require semantic roles.

Authored glTF clips may animate these same nodes.

Procedural animation may also manipulate them when no suitable clip exists.

---

# 23. Attachments are independent rigs

Attachments MUST be independently authored assets.

Basic attachment:

```text
attachment_root
└── MOUNT
```

The gun exposes a compatible mounting interface.

The attachment provides the frame describing how it seats.

Placement uses:

```text
Mattachment =
    MgunMount
    × inverse(MattachmentMount)
```

Manual XYZ offsets should not be the primary placement mechanism in canonical packs.

---

# 24. Linear rails

A linear rail is represented by two semantic frames:

```text
RAIL_<id>_START
RAIL_<id>_END
```

Example:

```text
RAIL_TOP_START ●────────────────────● RAIL_TOP_END
```

The two frames define:

- mounting interval;
- rail direction;
- orientation;
- usable fore/aft positioning.

Attachment position can be represented by:

```text
t ∈ [0,1]
```

or discrete rail notches.

MineAssault already requires fore/aft sight positioning on rails, so this directly supports an existing requirement.

---

# 25. Attachment footprint

Basic attachments require:

```text
MOUNT
```

Optional:

```text
MOUNT_END
```

`MOUNT_END` defines the physical mounting footprint.

This permits validation such as:

```text
attachment fits on rail
attachment overhang
notch occupancy
attachment collision
```

without forcing simple attachments to provide unnecessary information.

---

# 26. Optic rig

Canonical optic:

```text
optic_root
│
├── MOUNT
├── SIGHT_EYE
└── SIGHT_LENS
```

`SIGHT_EYE`:

- located at intended exit pupil;
- `-Z` along optical axis;
- `+Y` reticle up.

`SIGHT_LENS` identifies the relevant lens/picture geometry.

Multi-channel optic:

```text
optic_root
│
├── MOUNT
│
├── primary_eye
├── primary_lens
│
├── alternate_eye
└── alternate_lens
```

MineAssault already supports multiple node-authored sight channels and uses the authored frame's cant rather than requiring per-gun manual rotations.

---

# 27. Muzzle attachments

A muzzle attachment exposes:

```text
MOUNT
```

and may expose:

```text
MUZZLE
```

For example:

```text
suppressor_root
├── MOUNT
└── MUZZLE
```

Once attached, its `MUZZLE` becomes the effective muzzle for appropriate visual effects and geometry.

This allows attachment composition without weapon-specific suppressor offsets.

---

# 28. Bipods

A bipod-capable object may expose:

```text
BIPOD_LEFT_CONTACT
BIPOD_RIGHT_CONTACT
```

or initially a simpler:

```text
BIPOD_CONTACT
```

The contact frames describe physical support geometry.

This can eventually drive:

- weapon resting;
- surface placement;
- stance constraints;
- recoil behavior.

---

# 29. Belt-fed weapons

Only belt-fed weapons expose belt semantics.

Gun:

```text
BELT_FEED
BELT_BOX_SOCKET      if box mounted
```

Belt container:

```text
MOUNT
GRAB
BELT_EXIT
```

This also creates useful geometry for MineAssault's planned cooperative reload system.

A pistol does not contain dummy belt nodes.

---

# 30. Requirements are capability/mechanism derived

Do not make authors redundantly declare facts already present in `GunDef`.

MineAssault already knows whether feed is:

```text
magazine
internal
belt
```

from the gun definition.

Validation derives semantic requirements from those mechanics.

Example:

```text
feed = magazine
    → require MAG_SOCKET

feed = belt
    → require BELT_FEED

case-producing ammunition
    → require EJECT

procedural pump action
    → require PUMP + PUMP_GRAB

two-handed constraint enabled
    → require GRIP_LEFT
```

Explicit capability metadata should only exist for properties that cannot already be inferred.

For a mechanic that the current gun schema cannot distinguish, declare its semantic operation capability in the
gun's `operations` list rather than inferring it from a generic legacy animation action such as `cycle`. The initial
keys are `pump`, `charging_handle`, `bolt`, `bolt_manipulation`, `single_round_load`, `slide`, `trigger`, and
`selector`. Validation maps each key to the semantic roles it needs; for example, `pump` requires `PUMP` and
`PUMP_GRAB`, while `charging_handle` requires `CHARGING_HANDLE` and `CHARGING_GRAB`. A per-round internal feed is
already explicit in `feed.internal.perRound`, so it requires `LOAD_SOCKET` and the `single_round_load` entry without
duplicating that fact elsewhere. This declaration establishes mechanism capability and rig completeness only. It does
not define operation timing, animation segments, or gameplay sequencing; those remain part of the later operation
system.

---

# 31. Strict validation

Canonical packs MUST satisfy their inferred rig requirements.

Example error:

```text
Gun example:m4 uses detachable magazine feed
but its model has no MAG_SOCKET role.
```

Another:

```text
Gun example:870 uses pump-action animation family
but has no PUMP role.
```

Another:

```text
Attachment example:acog is an optic
but has no SIGHT_EYE role.
```

Do not silently guess positions.

Do not maintain lists of source-pack node aliases in runtime.

Foreign packs are fixed by:

```text
Foreign content
      ↓
Converter
      ↓
Blender cleanup where necessary
      ↓
Canonical MineAssault GLB
      ↓
Validator
      ↓
Runtime
```

This is consistent with the existing pack format's general preference for rejecting malformed/unknown data rather than silently repairing it.

---

# 32. Constraint engine

MineAssault does not need Blender's complete constraint system.

Start with a very small set.

## COPY_TRANSFORM

```text
A follows B position + orientation.
```

Typical:

```text
Magazine.MOUNT → Gun.MAG_SOCKET
```

## COPY_POSITION

Position follows while orientation remains separately controlled.

## COPY_ROTATION

Orientation follows while position remains separately controlled.

## AIM

```text
node.-Z → target direction
node.+Y → desired up
```

Useful for sight/camera and future articulated systems.

## Typed references and evaluation

Every relationship has an explicit owner and target. Address either a semantic frame by component, role, and optional
repeatable-interface ID, or a sampled motion channel by component and channel. Node names are never constraint keys.
Missing owner/target references fail when the constraint plan is compiled against the loaded semantic and motion-target
catalogs. Referenced frames must be finite affine transforms with uniform scale and no shear; invalid frames fail
validation rather than being decomposed approximately.

Constraints on one owner must use the same type and their weights must sum to at most `1`. The unweighted remainder
preserves the owner's input frame. Translation and uniform scale use weighted sums; rotations use a hemisphere-aligned
weighted quaternion average. `COPY_POSITION` changes only position, while `COPY_ROTATION` and `AIM` change only
orientation. `AIM` points local `-Z` at the target origin and aligns local `+Y` to the target's `+Y`; coincident targets
or a parallel up axis are invalid. `TWO_BONE_IK` blends a wrist target position, after which the arm solver resolves
the chain.

When one constrained frame targets another, the target is evaluated first. Independent owner groups retain their
definition order. Cycles, mixed constraint types on one owner, and over-weighted groups fail during compilation. The
current operation system will supply time-varying weights when operation procedures are added; whole-gun placement
remains owned by `WeaponPose`.

## TWO_BONE_IK

```text
shoulder
   ↓
 elbow
   ↓
 hand → target
```

Used for player arms.

---

# 33. Constraint weights

Every blendable constraint has:

```java
float weight; // 0..1
```

Example:

Idle:

```text
leftHand → GRIP_LEFT
weight = 1
```

Reload starts:

```text
GRIP_LEFT
1 → 0
```

Hand reaches magazine:

```text
Magazine.GRAB
0 → 1
```

Return after reload:

```text
Magazine.GRAB
1 → 0

GRIP_LEFT
0 → 1
```

This is the foundation for blending authored arm motion and procedural constraints.

---

# 34. Transform ownership

This must be explicit.

## WeaponPose owns

Complete weapon placement relative to the player/camera:

- hip placement;
- ADS placement;
- deadzone;
- sway;
- recoil;
- sprint orientation;
- wall interaction;
- stance effects.

## Animation system owns

Local rig motion:

- reload body motion;
- pump movement;
- bolt movement;
- magazine manipulation;
- charging handle;
- selector;
- stock;
- authored fire animation.

## Constraint system owns

Relationships between objects:

- magazine ↔ gun;
- attachment ↔ rail;
- hand ↔ grip;
- hand ↔ magazine;
- hand ↔ pump.

## Arm IK owns

Final arm joint solution after weapon transforms and constraints are known.

---

# 35. Final transform pipeline

Conceptually:

```text
Reference Rig
     ↓
Base Animation
     ↓
Mechanical / Action Animation
     ↓
Procedural Local Motion
     ↓
Object Constraints
     ↓
Weapon-local final pose
     ↓
WeaponPose
  ├── stance
  ├── hip / ADS
  ├── deadzone
  ├── sway
  ├── recoil
  ├── sprint
  └── wall interaction
     ↓
World/view transforms
     ↓
Hand Targets
     ↓
Arm IK
     ↓
Render
```

ADS continues to solve from the appropriate reference sight frame rather than continuously correcting the fully animated gun back onto the sight line.

---

# 36. Animation architecture

The animation system operates on **mechanical operations**, not giant gameplay-state clips.

Do NOT make:

```text
reload_tactical
reload_empty
reload_tactical_ads
reload_empty_ads
...
```

the fundamental abstraction.

Instead:

```text
Gameplay Procedure
        ↓
Mechanical Operations
        ↓
Animation phases/events
```

---

# 37. Reload composition

For a detachable-magazine weapon with a chambered round:

```text
RELOAD
├── MAG_REMOVE
└── MAG_INSERT
```

For an empty weapon requiring charging:

```text
RELOAD
├── MAG_REMOVE
├── MAG_INSERT
└── CHARGE
```

For a weapon whose bolt locks open:

```text
RELOAD
├── MAG_REMOVE
├── MAG_INSERT
└── BOLT_RELEASE
```

The gun's actual mechanical state determines the sequence.

---

# 38. Mechanical operation vocabulary

Initial general vocabulary:

```text
DRAW
HOLSTER

FIRE

MAG_REMOVE
MAG_INSERT

CHARGE

BOLT_OPEN
BOLT_CLOSE
BOLT_RELEASE

PUMP_BACK
PUMP_FORWARD

ROUND_INSERT

BREAK_OPEN
BREAK_CLOSE

CYLINDER_OPEN
CYLINDER_CLOSE

BELT_COVER_OPEN
BELT_PLACE
BELT_COVER_CLOSE

MODE_SWITCH

INSPECT
```

Only implement operations required by actual weapons.

This is a vocabulary, not a mandatory clip list.

---

# 39. Correct animation granularity

An operation should represent one meaningful mechanical manipulation.

Good:

```text
MAG_REMOVE
MAG_INSERT
CHARGE
PUMP_BACK
PUMP_FORWARD
```

Too coarse:

```text
RELOAD_EMPTY
```

because it combines conditionally required mechanics.

Too fine:

```text
HAND_LEAVE_GRIP
HAND_MOVE_4CM
HAND_TOUCH_MAG
HAND_CLOSE_FINGERS
HAND_MOVE_8CM
```

Those are internal animation phases, not gameplay-level operations.

---

# 40. Animation phases

An operation may internally contain phases.

Example:

```text
MAG_REMOVE
│
├── reach
├── acquire
├── release magazine
├── extract
└── clear weapon
```

`MAG_INSERT`:

```text
MAG_INSERT
│
├── acquire replacement
├── approach
├── enter magwell
├── seat
└── release
```

`CHARGE`:

```text
CHARGE
│
├── reach
├── acquire
├── pull
├── release
└── return
```

These phases control curves, constraints and events.

They do not need to become independent gameplay actions.

---

# 41. Animation events

Mechanical operations emit semantic events.

Recommended:

```text
MAG_GRABBED
MAG_RELEASED
MAG_DETACHED
MAG_ENTERED
MAG_SEATED

CHARGE_GRABBED
CHARGE_REAR
CHARGE_RELEASED

BOLT_OPEN
BOLT_CLOSED

ROUND_INSERTED

ACTION_COMPLETE
```

These events synchronize animation with gameplay/object constraints.

Example:

```text
MAG_DETACHED
    ↓
remove magazine→gun constraint
```

and:

```text
MAG_SEATED
    ↓
attach magazine.MOUNT → gun.MAG_SOCKET
```

---

# 42. Animation source abstraction

Gameplay does not care whether an operation is:

- imported keyframes;
- MineAssault-authored keyframes;
- generic procedural motion;
- weapon-family procedural motion;
- composite motion.

Conceptually:

```java
interface MotionProgram {
    void begin(AnimationContext context);

    void evaluate(
        AnimationContext context,
        float time,
        PoseOutput output
    );

    float duration(AnimationContext context);
}
```

Implementations:

```text
ClipMotion
ProceduralMotion
CompositeMotion
```

---

# 43. Animation resolution

For each mechanical operation:

```text
weapon-specific implementation
          ↓ missing
weapon-family implementation
          ↓ missing
generic implementation
          ↓ missing
error/fallback where appropriate
```

Example:

```text
AK-74 MAG_REMOVE
    → custom imported clip

AK-103 MAG_REMOVE
    → generic AK family motion

generic AR MAG_REMOVE
    → AR family procedural motion
```

---

# 44. Animation families

Families describe mechanical architecture, not broad visual category.

Good families:

```text
MAG_PISTOL
AR_RIFLE
AK_RIFLE
BULLPUP_MAG
BOLT_ACTION
PUMP_SHOTGUN
TUBE_SHOTGUN
BELT_FED
REVOLVER
BREAK_ACTION
LAUNCHER
```

Bad abstraction:

```text
RIFLE
```

because an AR, AK, bullpup and bolt-action rifle do not manipulate the same way.

---

# 45. Keyframed clips

A canonical MineAssault-authored weapon SHOULD ideally expose granular clips such as:

```text
idle
fire
mag_remove
mag_insert
charge
inspect
```

rather than only:

```text
reload
reload_empty
```

Imported monolithic animations may be segmented by the converter where practical.

Long-term canonical content should target mechanical-operation clips.

---

# 46. Procedural animation primitives

Keep the procedural engine deliberately small.

Required primitives:

```text
pose interpolation
quaternion interpolation
easing curves
timed phases
Bezier paths
springs
constraints
```

That is enough for a large amount of weapon manipulation.

Do NOT build a general animation scripting language initially.

---

# 47. Composite animation

Operations may combine keyframes and procedural systems.

Example `MAG_REMOVE`:

```text
weapon body
    → authored keyframes

magazine
    → procedural constraint/path

left arm
    → IK to magazine.GRAB

secondary weapon reaction
    → procedural spring
```

This should be normal.

MineAssault does not need to choose between "procedural" and "keyframed" as mutually exclusive animation systems.

---

# 48. Separate magazine animation

The gun clip should not need to permanently contain the magazine geometry.

During reload:

```text
GunRig
   +
MagazineRig
```

are animated as separate objects.

The magazine may:

1. begin constrained to `MAG_SOCKET`;
2. transfer to hand manipulation;
3. leave the weapon;
4. be replaced by another MagazineRig;
5. approach the weapon;
6. become constrained to `MAG_SOCKET`.

This makes actual magazine inventory state and visual state correspond naturally.

---

# 49. Generic reload adaptation

Suppose one rifle accepts:

```text
20-round box
30-round box
60-round quad-stack
drum
```

Each magazine provides:

```text
MOUNT
GRAB
```

The generic operation does not contain magazine-specific coordinates.

It says:

```text
move hand → magazine.GRAB

detach:
magazine.MOUNT from gun.MAG_SOCKET

extract relative to MAG_SOCKET frame

replace magazine

move replacement.MOUNT → gun.MAG_SOCKET

seat

return hand → GRIP_LEFT
```

Different magazine geometry therefore naturally affects manipulation.

---

# 50. Pump shotgun example

Rig:

```text
weapon_root
│
├── BREECH
├── MUZZLE
├── EJECT
├── LOAD_SOCKET
│
├── GRIP_RIGHT
│
├── pump
│   ├── role = PUMP
│   └── PUMP_GRAB
│
├── SIGHT_REAR
└── SIGHT_FRONT
```

Cycle procedure:

```text
PUMP_BACK
    ↓
extract/eject
    ↓
PUMP_FORWARD
    ↓
feed/chamber
```

During the cycle:

```text
leftHand → PUMP_GRAB
```

Since `PUMP_GRAB` is beneath the moving pump, the hand follows automatically.

---

# 51. Arms are not part of weapon assets

Canonical MineAssault gun assets should not require authored player arms.

Weapons expose interaction targets.

Player arms are MineAssault-controlled.

Evaluation:

```text
evaluate gun animation
        ↓
evaluate magazine/attachments
        ↓
resolve constraints
        ↓
obtain GRIP / GRAB world transforms
        ↓
solve player arm IK
        ↓
render
```

This allows the same gun to work with player appearance and different manipulation procedures.

---

# 52. Imported animations

Foreign animations may contain:

- useful mechanical motion;
- foreign viewmodel offsets;
- foreign arm rigs;
- huge root translations;
- source-specific coordinate assumptions.

The converter should normalize them.

MineAssault runtime should not maintain per-source corrections.

Useful local animation can be expressed relative to a reference pose:

```text
Delta(t) =
    inverse(SourceReference)
    × SourceAnimation(t)
```

and applied against the canonical MineAssault rest transform.

Root/viewmodel placement belongs to MineAssault's WeaponPose, not imported animation.

---

# 53. Existing packs versus target spec

Legacy packs are converted offline (`tools/ma.py canonicalize`); the runtime reads only the result.

```text
Legacy source
     ↓
converter
     ↓
semantic role assignment
     ↓
anchor generation/manual authoring
     ↓
animation segmentation/normalization
     ↓
strict validation
     ↓
canonical pack
```

Once migrated, canonical runtime should not need to know whether the asset originally came from TACZ, Modern Warfare, STALKER, or anywhere else.

---

# 54. glTF versus pack JSON responsibility

## glTF owns physical/model facts

Examples:

```text
which node is the pump
where the muzzle is
where the magazine mounts
where the hand grabs the magazine
where the optic exit pupil is
where a rail begins/ends
node hierarchy
mesh geometry
keyframed animation
```

## Pack JSON owns gameplay/behavior

Examples:

```text
feed mechanism
calibre
capacity
RPM
action type
animation family
operation → clip/program
attachment compatibility
ballistics
```

Do not encode gameplay logic into Blender metadata unnecessarily.

Do not encode physical model geometry as hand-entered JSON offsets unnecessarily.

---

# 55. Validation philosophy

The validator should answer:

> Does this asset contain all physical information required to implement the gameplay features it declares?

Examples:

```text
detachable magazine feed
    → MAG_SOCKET required

procedural detachable-mag reload
    → magazine MOUNT + GRAB required

pump action
    → PUMP required

procedural pump manipulation
    → PUMP_GRAB required

optic
    → MOUNT + SIGHT_EYE required

case ejection
    → EJECT required

linear rail
    → START + END required
```

Optional features do not require dummy nodes.

A pistol does not need belt-feed semantics.

A revolver does not need `MAG_SOCKET`.

An RPG does not need a casing ejector when its ammunition mechanics do not produce one.

---

# 56. Authoring workflow

Ideal canonical workflow:

```text
Model / imported model
        ↓
Blender
        ↓
identify meaningful components
        ↓
assign MineAssault semantic roles
        ↓
author missing meshless frames
        ↓
author/segment animation operations
        ↓
export GLB
        ↓
MineAssault validator
        ↓
in-game test
```

The current Empty-based authoring workflow already demonstrates that model-space frames can be safely patched while preserving mesh and animation data.
Full mesh/rig/animation editing continues through the audited full-gun workflow rather than blindly overwriting staged GLBs.

---

# 57. Grenade rig

| role | node | required |
|---|---|---|
| `root` | grenade root | y |
| `grip_right` | meshless frame; fist end, +Y forearm -> fist | y |
| `pin` | moving node (ring + pin meshes as children); off fist grips its origin; hidden once pulled | y |
| `spoon` | moving node at the lever hinge (lever mesh as child) | n |
| `spoon_released` | meshless frame: released pose of `spoon`, same parent | with `spoon` |

- Spoon release = `Hinge.partial(released x rest^-1, t) x rest`; fully released => hidden, the `spoon` subtree alone falls as client debris.
- Thrown / dropped grenades: `pin` and `spoon` hidden.
