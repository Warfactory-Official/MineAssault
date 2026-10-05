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

The fundamental philosophy is:

> Assets conform to MineAssault. MineAssault does not accumulate runtime compatibility paths for malformed or underspecified assets.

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

It is a vocabulary.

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

# 57. Runtime architecture

Target architecture:

```text
                    GAMEPLAY
                       │
                       ▼
                Mechanical State
                       │
                       ▼
               Procedure Builder
                       │
          ┌────────────┴────────────┐
          ▼                         ▼
     MAG_REMOVE                 MAG_INSERT
          │                         │
          └────────────┬────────────┘
                       ▼
              Animation Resolver
                       │
        ┌──────────────┼──────────────┐
        ▼              ▼              ▼
     Custom          Family         Generic
        │              │              │
        └──────────────┼──────────────┘
                       ▼
                  MotionProgram
                       │
           ┌───────────┼───────────┐
           ▼           ▼           ▼
       Keyframes   Procedural   Constraints
           │           │           │
           └───────────┼───────────┘
                       ▼
                 Semantic Rigs
              ┌────────┼────────┐
              ▼        ▼        ▼
             Gun      Mag   Attachments
              └────────┼────────┘
                       ▼
                  WeaponPose
                       │
          ADS / deadzone / recoil /
           sway / stance / collision
                       │
                       ▼
                  Hand Targets
                       │
                       ▼
                     IK
                       │
                       ▼
                    Render
```

---

# 58. Implementation direction

Do this incrementally.

## Phase 1 – Semantic role infrastructure

Implement:

```java
enum RigRole
SemanticNode
SemanticRig
```

Support role metadata in GLB.

Provide:

```java
rig.get(role)
rig.require(role)
rig.has(role)
```

Do not change animation behavior yet.

---

## Phase 2 – Strict validation

Derive requirements from existing definitions.

Start rejecting newly canonicalized packs with missing required semantics.

Converters become responsible for fixing them.

---

## Phase 3 – Separate magazine rendering

Remove the assumption that the visible magazine belongs to gun geometry.

Render the actual seated `MagazineDef` model as an independent rig.

Implement:

```text
Magazine.MOUNT → Gun.MAG_SOCKET
```

This is the first major proof that the interface system works.

---

## Phase 4 – Node-based attachments

Replace manual attachment placement with:

```text
Attachment.MOUNT
        →
Gun rail/socket
```

Implement linear rails using start/end frames.

Move optics completely onto their authored mounting/sight geometry.

---

## Phase 5 – Constraint abstraction

Implement:

```text
COPY_TRANSFORM
COPY_POSITION
COPY_ROTATION
AIM
TWO_BONE_IK
```

plus constraint weights.

Refactor the existing grip IK prototype onto this representation.

---

## Phase 6 – Mechanical animation operations

Introduce:

```text
MAG_REMOVE
MAG_INSERT
CHARGE
```

without initially deleting old reload clips.

Allow an existing reload clip to be segmented into those operations where appropriate.

---

## Phase 7 – First canonical reload

Pick one properly authored rifle.

Give:

Gun:

```text
MAG_SOCKET
GRIP_LEFT
GRIP_RIGHT
CHARGING_HANDLE
CHARGING_GRAB
```

Magazine:

```text
MOUNT
GRAB
```

Implement:

```text
MAG_REMOVE
MAG_INSERT
CHARGE
```

with actual magazine constraint transfer.

This becomes the reference implementation.

---

## Phase 8 – Procedural fallback

Implement the minimum procedural primitives:

```text
curves
Bezier paths
timed phases
springs
constraints
```

Build one generic weapon-family reload.

Do not attempt every firearm family.

---

## Phase 9 – Migrate content

Upgrade converters and Blender tools.

Canonical packs must satisfy the new spec.

Gradually remove:

- manual magazine render offsets;
- manual attachment offsets;
- legacy ADS offsets;
- monolithic reload assumptions;
- source-pack-specific node interpretation.

---

# 59. Things specifically not to build yet

Do not build:

- general Blender-style constraint system;
- arbitrary animation scripting language;
- visual animation graph editor;
- general skeletal retargeter;
- physics animation engine;
- universal reload solver;
- automatic mesh understanding;
- hundreds of compatibility aliases.

Add primitives only when a real weapon requires them.

---

# 60. Central architectural rule

The entire system can be summarized as:

> **Models expose physical facts. Gameplay exposes mechanical state. Animation describes operations. Constraints connect independent objects. WeaponPose determines where the assembled weapon is presented to the player.**

For example:

```text
Gun says:
    "This is where a magazine seats."

Magazine says:
    "This is my mounting frame and this is where a hand grabs me."

Optic says:
    "This is how I mount and this is where the eye belongs."

Shotgun says:
    "This node is my pump and this point moves with it."

Gameplay says:
    "The magazine must be removed, another inserted, then the action charged."

Animation says:
    "Here is how those operations move."

Constraints say:
    "These objects are connected right now."

WeaponPose says:
    "Here is where the resulting assembly is relative to the player."
```

That separation should be the foundation of the MineAssault weapon system.

# 61. Concrete Implementation Plan

This section defines the recommended implementation order for the current MineAssault codebase.

MineAssault already has:

- `GunRig`;
- glTF/GemRender animation;
- animation segments;
- interrupted-animation crossfading;
- `WeaponPose`;
- ADS reference-pose alignment;
- first-person arm IK;
- magazine rendering through `MagDraw` / `ammoModel`;
- gameplay-aware reload state;
- attachment mounting infrastructure.

The migration should therefore preserve working systems while replacing their underlying asset assumptions.

There is **no permanent legacy runtime path**.

Foreign packs are converted offline into the canonical MineAssault format before they are considered supported content.

---

## 61.1 Phase 1 — Semantic Rig Foundation

Implement the semantic rig abstraction before changing visible weapon behavior.

Initial types:

```java
public enum RigRole {
    ROOT,

    MUZZLE,
    BREECH,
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
    SLIDE,

    TRIGGER,
    SELECTOR
}
```

and:

```java
public final class SemanticRig {
    private final Map<RigRole, RigNode> roles;

    public @Nullable RigNode get(RigRole role);
    public RigNode require(RigRole role);
    public boolean has(RigRole role);
}
```

`RigNode` wraps the relevant GemRender/glTF node representation:

```java
public final class RigNode {
    private final RigRole role;
    private final String gltfNodeName;
    private final Matrix4f referenceTransform;
}
```

At this stage:

- do not implement generic constraints;
- do not implement reusable external animations;
- do not implement procedural reloads;
- do not change `WeaponPose`.

The purpose is only to establish a stable semantic interface over the existing glTF hierarchy.

---

# 62. Semantic Metadata Loading

Canonical GLB nodes should declare MineAssault semantic roles through metadata:

```json
{
    "extras": {
        "mineassaultRole": "mag_socket"
    }
}
```

The model loader performs:

```text
GLB
 ↓
glTF node hierarchy
 ↓
MineAssault extras
 ↓
role assignment
 ↓
SemanticRig
```

Runtime systems must access:

```java
rig.require(RigRole.MAG_SOCKET);
```

rather than:

```java
findNode("socket_mag");
```

Node names remain available for:

- Blender authoring;
- debugging;
- diagnostics;
- conversion tooling.

They are not the semantic API.

There should be no runtime alias table such as:

```text
socket_mag
mag_socket
magwell
tag_mag
j_mag
weapon_mag
...
```

Foreign naming conventions belong in conversion tooling.

---

# 63. Rig Validation

Implement strict validation immediately after semantic loading.

Example:

```java
public final class RigValidator {

    public ValidationResult validate(
        GunDef gun,
        SemanticRig rig
    ) {
        ...
    }
}
```

Requirements are derived from weapon mechanics.

Example:

```java
require(MUZZLE);
require(BREECH);
require(GRIP_RIGHT);

if (gun.isMagazineFed()) {
    require(MAG_SOCKET);
}

if (gun.ejectsCases()) {
    require(EJECT);
}

if (gun.usesIronSights()) {
    require(SIGHT_REAR);
    require(SIGHT_FRONT);
}
```

Later, animation requirements participate as well:

```java
if (motion.requires(PUMP)) {
    require(PUMP);
    require(PUMP_GRAB);
}
```

Errors must explain both the missing information and why it is required:

```text
ERROR: mineassault:ak74

Missing semantic role:
    MAG_SOCKET

Required because:
    feed.type = DETACHABLE_MAGAZINE

Model:
    models/guns/ak74.glb
```

The validator is part of the canonical content contract.

Runtime code should not compensate for validation failures.

---

# 64. Golden Pack Strategy

Before mass conversion, select one sufficiently complete source pack as the MineAssault **golden pack**.

Prefer a pack containing enough variety to exercise:

- detachable magazines;
- pistols;
- AK-pattern rifles;
- AR-pattern rifles;
- pump shotguns;
- internal-feed weapons;
- bolt-action weapons;
- belt-fed weapons;
- optics;
- multiple sight channels;
- rails;
- muzzle attachments;
- bipods;
- moving bolts/slides/pumps;
- tactical reloads;
- empty reloads;
- charging;
- bolt release;
- high-quality authored animations.

Do not initially optimize for the easiest pack.

The golden pack exists to discover deficiencies in the specification.

During this phase, the semantic vocabulary remains changeable.

Once the golden pack can represent its meaningful weapon mechanics without source-specific runtime behavior, Rig Spec v1 may be frozen.

---

# 65. Canonical Conversion Pipeline

MineAssault does not maintain a legacy runtime format.

The supported content pipeline is:

```text
Foreign Pack
     ↓
Automated Inspection
     ↓
Agentic Conversion
     ├── classify weapon mechanics
     ├── inspect glTF hierarchy
     ├── identify moving components
     ├── assign semantic roles
     ├── author/generate missing frames
     ├── separate magazines
     ├── separate attachments where necessary
     ├── identify animation operations
     ├── normalize transforms
     └── generate/update definitions
     ↓
Static Validator
     ↓
Automated Visual/Behavior Tests
     ↓
Human Review
     ↓
Canonical MineAssault Pack
     ↓
MineAssault Runtime
```

Compatibility knowledge exists in:

- conversion scripts;
- agent instructions;
- pack-specific migration data;
- Blender tooling.

It does not exist in the finished runtime.

---

# 66. Rules for Discovering New Pack Requirements

When converting subsequent packs, every incompatibility must be classified.

### Case A — Existing specification can represent it

Convert the asset.

Example:

```text
Source calls the pump:
    weapon_part_06

MineAssault requires:
    PUMP

Solution:
    assign PUMP semantic role.
```

No runtime change.

---

### Case B — Legitimate weapon mechanic is not representable

Extend the MineAssault specification.

Example:

```text
A revolver requires individually addressable chambers,
but Rig Spec v1 has no representation for chamber indexing.
```

This may justify a new canonical semantic mechanism.

---

### Case C — Source content is underspecified or badly authored

Fix the content.

Example:

```text
Optic has no usable eye frame.
```

Author:

```text
SIGHT_EYE
```

Do not teach runtime to guess it.

Only Case B should normally result in architectural changes to MineAssault.

---

# 67. First Canonical Weapon

Convert one AK-pattern rifle completely before converting the entire golden pack.

Recommended semantic rig:

```text
ROOT

MUZZLE
BREECH
EJECT

BUTT
CHEEK

GRIP_RIGHT
GRIP_LEFT

SIGHT_REAR
SIGHT_FRONT

MAG_SOCKET

CHARGING_HANDLE
CHARGING_GRAB
```

Its magazine should become an independent canonical asset:

```text
ROOT
MOUNT
GRAB
```

This weapon becomes the primary development fixture for the semantic rig and animation systems.

---

# 68. Separate Magazine Rendering

This should be the first major visible architectural change.

The existing special-case magazine rendering system should eventually be replaced by a true `MagazineRig`.

Conceptually:

```java
public final class MagazineRig {
    private final SemanticRig rig;
    private final MagazineDef definition;
    private final ItemStack stack;
}
```

A seated magazine is transformed by:

```text
M_mag =
    M_gun_MAG_SOCKET
    × S(magMetresPerUnit / gunMetresPerUnit)
    × inverse(M_mag_MOUNT)
```

The unit ratio preserves physical dimensions when the independent models use different glTF units. There should be no
gun-specific magazine render offset.

The first milestone is:

> The reference AK looks identical to its previous rendering, but its magazine is a completely separate model positioned solely through `MAG_SOCKET ↔ MOUNT`.

Test multiple compatible magazine geometries.

For example:

```text
20-round magazine
30-round magazine
extended magazine
drum
```

Each should seat correctly based solely on its own `MOUNT`.

This proves that semantic interfaces can replace baked object relationships.

---

# 69. Node-Based Attachments

Once independent magazines work, migrate attachments to the same architecture.

Basic relationship:

```text
Gun mounting frame
        ⇅
Attachment.MOUNT
```

For linear rails:

```text
RAIL_START
      │
      │ usable interval
      │
RAIL_END
```

Attachment placement is derived from:

- rail orientation;
- rail interval;
- selected position/notch;
- attachment `MOUNT`;

The child-to-parent transform converts between independently scaled model units:

```text
M_attachmentToParent =
    M_parentSocket
    × S(attachmentMetresPerUnit / parentMetresPerUnit)
    × inverse(M_attachmentMOUNT)
```
- optional attachment `MOUNT_END`.

Optics additionally expose:

```text
SIGHT_EYE
SIGHT_LENS
```

The gun does not store optic-specific sight offsets.

---

# 70. Extract Constraint Primitives After Real Usage

Do not begin by designing a general-purpose constraint engine.

First implement magazine and attachment alignment directly.

Repeated operations will likely reveal a common primitive:

```java
Matrix4f align(
    Matrix4f parentFrame,
    Matrix4f childReference
);
```

Once actual repetition exists, extract it into canonical constraint types.

Initial constraint vocabulary:

```text
COPY_TRANSFORM
COPY_POSITION
COPY_ROTATION
AIM
TWO_BONE_IK
```

Constraints that blend must expose:

```java
float weight;
```

Do not add constraint types until an actual weapon/attachment requires them.

---

# 71. Introduce Mechanical Animation Operations

Only after the semantic object architecture is functional should the animation-state abstraction change.

Introduce:

```java
public enum WeaponOperation {
    DRAW,
    HOLSTER,

    FIRE,

    MAG_REMOVE,
    MAG_INSERT,

    CHARGE,

    BOLT_OPEN,
    BOLT_CLOSE,
    BOLT_RELEASE,

    PUMP_BACK,
    PUMP_FORWARD,

    ROUND_INSERT,

    BREAK_OPEN,
    BREAK_CLOSE,

    CYLINDER_OPEN,
    CYLINDER_CLOSE,

    MODE_SWITCH,
    INSPECT
}
```

This vocabulary may expand as real weapon mechanisms require it.

Gameplay procedures and animation operations must remain distinct.

---

# 72. Segment Existing High-Quality Animations

Existing high-quality monolithic clips should not be discarded.

Suppose an AK reload contains:

```text
0.00                             3.18
│─────────────────────────────────│
│           │           │         │
MAG_REMOVE  MAG_INSERT  CHARGE
```

Represent the existing timeline as semantic ranges:

```text
MAG_REMOVE
    clip = reload
    range = [0.00, 0.92]

MAG_INSERT
    clip = reload
    range = [0.92, 2.03]

CHARGE
    clip = reload
    range = [2.03, 3.18]
```

The GLB does not initially need to be destructively split into three animations.

MineAssault simply treats portions of the source timeline as independent operations.

This preserves:

- timing;
- weight;
- weapon movement;
- hand trajectories;
- authored character;
- acceleration/deceleration.

while making each mechanical action independently reusable.

---

# 73. Operation Events

Animation operations should contain normalized semantic event markers.

Example:

```json
{
    "operation": "mag_remove",

    "motion": {
        "clip": "reload",
        "start": 0.0,
        "end": 0.92
    },

    "events": {
        "mag_grabbed": 0.25,
        "mag_released": 0.38,
        "mag_detached": 0.46
    }
}
```

`MAG_INSERT`:

```json
{
    "operation": "mag_insert",

    "motion": {
        "clip": "reload",
        "start": 0.92,
        "end": 2.03
    },

    "events": {
        "mag_entered": 0.51,
        "mag_seated": 0.78,
        "mag_released": 0.86
    }
}
```

Normalized `0..1` event positions are preferred over absolute seconds so operation speed can change without rewriting event data.

Events synchronize:

- gameplay prediction;
- sounds;
- magazine ownership;
- constraints;
- mechanical state;
- effects.

---

# 74. Weapon Procedures

Gameplay constructs procedures from mechanical state.

Example tactical reload:

```text
MAG_REMOVE
MAG_INSERT
```

Example empty reload requiring charging:

```text
MAG_REMOVE
MAG_INSERT
CHARGE
```

Example empty reload with locked bolt:

```text
MAG_REMOVE
MAG_INSERT
BOLT_RELEASE
```

Administrative unload might be:

```text
MAG_REMOVE
CHARGE
```

Thus:

```text
RELOAD
```

is a gameplay request/procedure.

It is not necessarily an animation clip.

This eliminates the need for combinatorial animation states such as:

```text
reloadTactical
reloadEmpty
reloadTacticalAds
reloadEmptyAds
...
```

---

# 75. Reusable Motion Assets

After operation sequencing works against animations embedded in the reference gun, extract motion into independent reusable assets.

Recommended structure:

```text
motions/
    ak/
        reload.glb
        reload.json

    ar/
        reload.glb
        reload.json

    pump_shotgun/
        cycle.glb
        reload.glb
```

The gun GLB may contain zero animations and still be a completely valid MineAssault weapon.

Gun assets describe physical structure.

Motion assets describe reusable movement.

---

# 76. MotionRig

Reusable animations require their own semantic animation rig.

Introduce:

```text
MotionRig
```

A MotionRig does not represent another physical object.

It defines the semantic channels contained in a reusable motion asset.

Example:

```text
AK_RELOAD_MOTION
│
├── WEAPON
├── LEFT_HAND
├── MAGAZINE
└── CHARGING_HANDLE
```

The motion asset animates these semantic channels.

At binding time:

```text
MotionRig.WEAPON
        →
GunRig.ROOT

MotionRig.MAGAZINE
        →
Active MagazineRig.ROOT

MotionRig.LEFT_HAND
        →
PlayerRig.LEFT_HAND

MotionRig.CHARGING_HANDLE
        →
GunRig.CHARGING_HANDLE
```

The reusable motion therefore does not depend on arbitrary target GLB node names.

Current GLB contract (`mineassault-v2`, motion-relative to contacts): `docs/PACK_FORMAT.md` "reusable motion assets".
- Normalization: stored delta `D_c = C D_s C⁻¹`, `C` = declared source basis -> canonical; metres; recorded under
  `extras.mineassaultMotionNormalization`. Runtime applies no further axis correction.
- Weapon motion pivots about `grip_right` (the holding hand), never a model origin. Hand goals live in the moving gun
  frame and move with authored contacts (section 77 reference geometry), so hands follow the gun.
The first vertical slice uses this for inspection. Magazine transfer remains owned by operation events and is not
implied by an inspection hand path.

## Animation authority and player arms

The gun animation owns weapon transforms. Player arms are separate from the weapon asset. Target = canonical grip
frame; a `hand_left` / `hand_right` motion channel overrides it without changing the gun pose; no support grip =>
viewmodel rest target. Fade: target = lerp(grip, goal, authoring weight); goal chain from authoring clips only, grip chain from the rest
(rest-filled either => hand + elbow swing mid-fade).

First-person reference arms: `src/main/resources/assets/mineassault/models/arms/player_arms.glb` (`tools/ma.py
player-arms`; sizes, profile, weights in `tools/malib/arms.py`). Import it to author against the drawn arms.

| node | role |
|---|---|
| `arm_{side}_upper` | shoulder joint = vanilla arm pivot vs standing eye (bind in view space: eye origin, `-Z` forward) |
| `arm_{side}_lower` | elbow joint; forearm + fist rigid (no wrist) |
| `arm_{side}_fist` | fist end = hand frame (`GRIP_RIGHT` / `GRIP_LEFT`, hand channels) |

- Bone `+Y` toward the fist; `X` / `Z` = vanilla arm cube axes. Bind = hanging.
- Solve: two-bone shoulder -> fist end; forearm = target frame swung onto it (roll kept); out of reach => shoulder
  slides.

In third person, preserve the player's skin geometry and dimensions. Split each arm and visible sleeve into UV-mapped
upper and lower segments at the elbow, then solve those bones to the held gun's semantic grip frames. Slim and classic
arm widths remain distinct. Resolve the held-gun frame through MineAssault's item-space transform; draw the gun through
its custom renderer. A missing optional support grip leaves that arm in its authored player pose. Operation targets
such as `MAGAZINE.GRAB` and moving-control contacts get weights from the operation procedure, not from the gun mesh.

---

# 77. Motion Asset Reference Geometry

Reusable authored motion must retain knowledge of the geometry against which it was authored.

For example:

```text
AK_REFERENCE
│
├── ROOT
├── GRIP_RIGHT
├── GRIP_LEFT
├── MAG_SOCKET
├── CHARGING_HANDLE
│   └── CHARGING_GRAB
└── BUTT
```

The motion was authored relative to this reference rig.

When applied to another weapon:

```text
Reference Rig
     ↓
Authored Motion
     ↓
Semantic Retargeting
     ↓
Target GunRig
```

Do not assume that identical family membership implies identical geometry.

---

# 78. Preserve Authored Performance

Retargeting must not blindly scale or warp every animation transform.

The goal is:

> authored performance + semantic contact correction

For `MAG_REMOVE`, normally preserve:

```text
weapon body motion
weapon rotation
general arm trajectory
timing
easing
```

Correct:

```text
hand contact → Magazine.GRAB
magazine relation → Gun.MAG_SOCKET
```

For `CHARGE`, preserve:

```text
weapon tilt
general arm trajectory
timing
release character
```

Correct:

```text
hand contact → CHARGING_GRAB
charging component → actual mechanical travel
```

This minimizes destruction of high-quality authored motion.

---

# 79. Motion Resolution

Motion resolution should eventually follow:

```text
Weapon-specific exact motion
            ↓
Family reusable motion
            ↓
Broader mechanism motion
            ↓
Family procedural motion
            ↓
Generic procedural motion
```

Conceptually:

```java
MotionProgram resolve(
    GunDef gun,
    WeaponOperation operation
);
```

A gun may simply declare:

```text
animationFamily = mineassault:ak
```

and inherit:

```text
mineassault:ak/mag_remove
mineassault:ak/mag_insert
mineassault:ak/charge
mineassault:ak/inspect
```

An unusual weapon overrides only the operations that differ.

---

# 80. Validate Reuse Against a Second Weapon

Do not design a large retargeting framework before testing real reuse.

After the reference AK works, bind the same motion assets to a second AK-pattern weapon with different:

- receiver dimensions;
- magazine geometry;
- magwell position;
- charging-handle position;
- barrel length;
- stock dimensions.

First run the animation with minimal correction.

Observe actual failures.

For example:

```text
weapon motion        correct
right hand           correct
left hand            misses magazine by 3 cm
charging hand        misses handle by 2 cm
```

Then implement only the retargeting necessary to correct those failures.

This avoids speculative complexity.

---

# 81. Procedural Animation Comes Later

Procedural fallback should be implemented only after:

- SemanticRig works;
- separate magazines work;
- attachments use semantic mounting;
- operation sequencing works;
- reusable authored motion works on at least two weapons.

Then implement minimal primitives:

```text
interpolation
quaternion interpolation
easing
Bezier paths
springs
timed phases
semantic constraints
```

Use them for:

- missing family operations;
- geometry correction;
- generic fallback;
- unusual weapon configurations.

Do not replace high-quality authored animation with procedural animation merely because procedural animation exists.

---

# 82. Agentic Animation Extraction

The conversion workflow may inspect monolithic foreign animations and propose semantic segmentation.

Example input:

```text
reload_full
duration = 3.18s
```

Agent output:

```text
MAG_REMOVE
    frames 0–27

MAG_INSERT
    frames 27–61

CHARGE
    frames 61–95

Events:
    MAG_GRABBED      14
    MAG_DETACHED     22
    MAG_ENTERED      45
    MAG_SEATED       53
    CHARGE_GRABBED   72
    CHARGE_REAR      84
```

The result is then presented for human review.

The human may:

- move segment boundaries;
- move event markers;
- correct semantic role assignments;
- reject unsuitable source motion;
- adjust reference geometry.

Approved motion becomes a canonical reusable MineAssault asset.

---

# 83. Development Order

For the current project state, implementation should proceed in this order:

```text
1. RigRole
2. SemanticRig
3. glTF mineassaultRole metadata loading
4. RigValidator

5. Convert one reference AK
6. Convert one reference AK magazine

7. Separate MagazineRig rendering
8. MAG_SOCKET ↔ MOUNT placement
9. Test multiple magazine geometries

10. Convert one optic/attachment
11. Implement node-based attachment mounting
12. Implement linear rail placement

13. Extract repeated transform relationships
14. Introduce minimal constraint abstraction

15. Introduce WeaponOperation

16. Segment reference AK reload:
        MAG_REMOVE
        MAG_INSERT
        CHARGE

17. Add semantic operation events

18. Implement WeaponProcedure
19. Sequence operations from actual mechanical state

20. Introduce external MotionAsset loading
21. Introduce MotionRig
22. Extract AK animation into reusable motion asset

23. Bind same AK motions to second AK

24. Observe actual retargeting failures
25. Implement semantic contact correction

26. Implement family motion resolver

27. Add procedural primitives only where demonstrated necessary

28. Complete golden pack conversion

29. Freeze MineAssault Rig/Motion Spec v1

30. Run agentic conversion against next pack
31. Human review
32. Repeat down the content stack
```

---

# 84. What Should Not Be Touched Initially

During the early semantic-rig migration, avoid rewriting systems that already have correct ownership.

In particular, `WeaponPose` should remain responsible for whole-weapon presentation:

```text
ADS
deadzone
sway
recoil
sprint
stance
wall interaction
```

Reusable motion operates underneath WeaponPose in weapon-local space.

Similarly, existing crossfade infrastructure should be reused rather than replaced.

The migration should change:

```text
what animation means
what objects animation targets
how objects are semantically connected
```

not unnecessarily rewrite:

```text
how interpolated poses are rendered
how whole-weapon camera placement works
```

---

# 85. First Major Development Milestones

The implementation can be evaluated through four concrete milestones.

## Milestone A — Semantic Gun

The reference AK renders normally, but all meaningful runtime geometry is accessed through `SemanticRig`.

No new runtime system searches arbitrary source node names.

---

## Milestone B — Semantic Assembly

The reference AK consists of independent:

```text
GunRig
MagazineRig
AttachmentRigs
```

assembled entirely through semantic interfaces.

No weapon-specific magazine or attachment placement offsets are required.

---

## Milestone C — Reusable Authored Motion

The high-quality AK reload has become:

```text
MAG_REMOVE
MAG_INSERT
CHARGE
```

and those operations can be independently composed.

The same reusable motion asset operates on at least two AK-pattern weapons.

---

## Milestone D — Canonical Golden Pack

The golden pack:

- passes strict validation;
- uses semantic rigs;
- uses independent magazines/attachments;
- uses canonical operation-based animation;
- requires no source-pack-specific runtime compatibility code.

At this point the architecture is considered viable for bulk conversion.

---

# 86. Final Migration Principle

MineAssault should never ask:

> How do I support this foreign pack?

It should ask:

> What does this asset need to become a valid MineAssault asset?

The runtime contract remains singular:

```text
Canonical Definitions
        +
Canonical Semantic Rigs
        +
Canonical Motion Assets
        ↓
MineAssault
```

Everything else is an offline conversion problem.
