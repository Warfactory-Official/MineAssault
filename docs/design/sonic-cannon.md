# Sonic cannon ("Resonance Cannon") — design draft

Status: **draft, nothing built.** Working name only. Written 2026-12-12 from the user's reference image, a read of the
MineAssault / CombinedAssault / WFLib sources, and web research. Where a figure is my own arithmetic or unverified, it says so.

## 1. Pitch

A shoulder-fired, power-pack-fed emitter that releases a **pressure pulse** in a forward cone. It is closer to the Call of
Duty Thundergun than to a damage gun: the point is **force**, not hit points.

- Living things are thrown, staggered or knocked down, and pay for the landing (walls, falls, other bodies).
- Vehicles are shoved, spun and, at the top end, **rolled over**.
- Walls crack, then break. Some of the pulse **passes through** and still hurts what stands behind (the reference image: the
  bunker cracks, the personnel behind it go down, the blue target is dented).
- Much heavier than the Thundergun: slow, expensive, a siege tool and a vehicle-flipper rather than a crowd mop.

### The reference image

A trooper carries a rotary-barrel emitter (a ring of small barrels in front of a large drum) on the shoulder. A hose runs to a
belt or backpack unit. Concentric oval wave fronts leave the muzzle. They crack a "hardened bunker" wall, dent the "target"
(a big blue slab, i.e. a vehicle or structure), and flatten "enemy personnel" behind the wall. That gives us the design
beats: **rotary emitter, tethered power unit, cone of rings, wall damage with partial transmission, mass-dependent effect.**

## 2. Prior art

| Source | What to take | What not to take |
|---|---|---|
| CoD Thundergun (Black Ops zombies) | Area cone; "kills everything in range" (fandom wiki, via search); no self-damage. In BO1 its kills stopped power-up drops, BO3 reverses that. | Instant kills. Ours is force, with outcomes that depend on mass. Exact cone size and ammo counts are **not verified**, so don't copy numbers. |
| Real LRAD / acoustic hailers | One source gives a ~30° cone of audible sound. Directional loudspeaker, a crowd-control tool, not a pusher. | Any claim it injures at range. |
| Parametric arrays ("audio spotlight") | Ultrasonic carriers (~60 kHz) demodulate in air into a narrow audible beam. Real basis for "a beam of sound". | It is low power; it does not shove people. |
| Shock-tube / Mach-disk acoustic cannon (patent US 5,973,999 per search), Sandia/NIJ less-lethal work | A gas-dynamic pulse intended to knock a man down. Closest real thing to what we want. | Measured results; none were found. |
| Vortex-ring guns, shock-wave "agricultural" cannons | Visual lineage: a travelling ring. A vendor quote says "30 to 50 m ... like a firing squad", **unverified marketing**. | Range figures. |

Other lore worth stealing for flavour (not researched here): Halo Gravity Hammer (radial shove), Gears' and Titanfall's
knockback tools, Red Alert's sonic emitters.

## 3. Physics reality check

What is sourced (via search results, secondary sources, so treat as reference only):

- Air cannot carry a sound louder than ~**194 dB peak = 1 atm (101 kPa) swing**; louder is a shock wave, not sound.
- Overpressure damage thresholds (Wikipedia "Overpressure"): ~**1 psi / 6.9 kPa** shatters window glass; ~**2 psi / 14 kPa**
  moderate house damage; ~**3 psi / 21 kPa** residential collapse; ~**15 psi** lung injury threshold. NOAA ALOHA uses
  **8 psi** as its building-destruction default and ~0.15 psi for first glass failure.
- Health effects of acoustic weapons are poorly evidenced (ACLU "Acoustic Weapons"); sonic "death rays" are largely myth.

My own arithmetic (not sourced; check before relying on it). Impulse `J = p · A · t`; tipping needs the hull to rise over its
roll edge, `½·I·ω² = m·g·Δh`:

| Target | Mass | Impulse to tip | As pressure (50 ms pulse) |
|---|---|---|---|
| Light truck (h 0.9 m, half-track 0.8 m, side 6 m²) | 2.5 t | **≈ 9 kN·s** | ≈ 31 kPa (4.5 psi), plausible as a real blast |
| Main battle tank (h 1.2 m, half-track 1.7 m, side 17 m²) | 60 t | **≈ 0.5 MN·s** | ≈ 590 kPa (85 psi), far beyond what air sound can carry |
| Stone block face (WFLib toughness 360 kg·m/s) | n/a | 0.36 kN·s | ≈ 7 kPa on a 1 m² face; matches the real "brick wall cracks at a few psi" |

Conclusions:
1. **Walls and light vehicles are "physically honest".** Tuning them to real overpressure numbers just works.
2. **Flipping a tank is fantasy** and is the wonder-weapon licence. The design should say so openly: the top tier is a
   "pressure ram", sold as exotic hardware, not as sound. Never promise real-world accuracy in docs or tooltips.
3. The natural game unit is **impulse in N·s (= kg·m/s)**. WFLib's block toughness and CA's physics both already speak it.

## 4. What the engine gives us today

Read from the repos; all paths are under `~/Codebases`.

| Need | Existing piece | Gap |
|---|---|---|
| New fire behaviour | MineAssault `GunFeature` (`launch`, `held`, `launchesShots`, `drawsHeld`, alt-fire with `altFire.aim`). wfntm's tau cannon is the worked example of a feature that fires its own thing and skips the bullet pipeline. | A pack-neutral pulse would be a new `Mechanics.Delivery` (alongside `shot`, `beam`, `spray`), or a feature. See §6. |
| Ammo | `feed.energy {accepts, perShot, perSecond}`: one swappable cell, drained per shot. wfntm already did capacitor-style cells (three loads). | None for a first version. |
| Trigger spin-up | `trigger.type = windup` (spinUp / spinDown; fires only at 1) and `charge` (time, min, overcharge). | Check how a rotary barrel part is driven in the rig standard (not checked). |
| Lag compensation | `viewTick` passed to features; AHF `EntityHistory` rewinds mobs (see wfntm `NtmLagComp`). | A wide cone forgives most, but rewind anyway for consistency. |
| Wall damage | WFLib `BlockDamage.hit(level, pos, state, impulse, ...)` and `BlockDamage.blast(level, pos, fraction, source)`; cumulative with hold and fade (so cracking over repeated pulses is built in); `PenTable.toughness`; `BlockDamage.isProtected` (claims); `RoundConfig.blockDamage()` and `blockToughnessScale()`. | Ray-marching an impulse budget through blocks and applying it as `hit` calls. |
| Flying rubble | WFLib `BlastDebris` / `Removals`: client debris from removed blocks, 3-tick resolve. | Should work for our broken blocks, untested. |
| Living knock-back | WFLib ragdoll (`/wflib ragdoll <p> blast <m/s>`), `BlastCorpses.launch(corpse, push)`, WFMedical downed state. | Find the Java entry for "launch this living thing as a ragdoll"; the command proves the capability, I did not trace the call. |
| Stagger / disorient | MineAssault `grenade/Stun` (flashbang stun). | Reuse as the "deafened / stunned" state. |
| Vehicle push | CombinedAssault `PhysicsEngine.addImpulse(Vector3f dw)` (angular velocity, world rad/tick); `AbstractVehicle.blast(...)` is the explosion route but `pushedByBlast() == false` (rigid body, "a blast never set a vehicle's deltaMovement"). `PhysicsInfo.mass`. | **No linear-impulse-at-a-point API.** Tipping behaviour exists: `TumbleGameTest` says sprung hulls "tip past their support polygon, stay over, and cannot drive on their side". But `yawRotOnly` ("contacts spin the hull about world y only; pitch / roll stay the controller's") may fight an externally imposed roll. **Biggest unknown.** |
| Vehicle damage and armour | `VehicleAttackEvent`, `WFDamageTypes.LASER` (no armour threshold) — wfntm routes beams through these. | A "concussive" damage type or none at all. Hull HP damage should be small. |

## 5. Design

### 5.1 Pillars

1. **Force, not HP.** Outcomes come from mass vs impulse, so the same shot kills a husk, floors a player, spins a jeep and merely
   shudders a tank at range.
2. **Terrain and vehicles are targets**, not only mobs.
3. **Slow and heavy.** It should be a decision to fire.
4. **Readable.** You must see the pulse (rings in air, dust sweep) and be able to predict what it will do.

### 5.2 Fire model

Core: an instantaneous **pulse**: a cone of half-angle `θ` and range `R`, carrying an impulse budget per unit area
`q(r)` that falls with distance. Draft: `q(r) = q0 · (r0 / r)^1.5` (between 1/r amplitude spreading and 1/r² energy spreading;
tunable).

| Mode | Trigger | Cone | Range | Role |
|---|---|---|---|---|
| **Pulse** (primary) | `windup` (barrels spin up ~0.8 s, fires at full speed) | 25° half-angle | 18 m | Crowd shove, clear a doorway, spin a light vehicle |
| **Lance** (alt, `altFire.aim`) | `charge` (hold 1.5 s, 3 s overcharge) | 6° half-angle | 45 m | Narrow high-impulse "ram": wall breach, tank push. Longer cooldown |
| **Overpressure** (optional third) | release at max charge, burns the cell | 55° half-angle | 8 m | Point-blank cone blast; heavy self-kick. Stretch goal |

Cooldown 1.5–2.5 s after any shot (a "cycle" animation with a short lockout). No hold-to-fire in v1.

### 5.3 Effects by target

For each target in the cone: line-of-sight march from the muzzle, dropping the budget across blocks (§5.4), then
`J = q_at_target · projected_area_of_target`. Then:

- **Living things** (mass from a size table, player ≈ 80 kg, husk ≈ 70 kg, big mobs by hitbox volume):
  `Δv = J / m`, capped.
  - Δv under ~3 m/s: stagger, short stun (reuse `Stun`), camera shake.
  - 3–8 m/s: knocked prone / ragdoll (WFLib ragdoll), no damage on a clean landing.
  - Above ~8 m/s: launched; **impact damage** when stopped by a block or another body, which is where the real damage comes
    from. Falling damage normal.
  - Players already prone, crouched, or braced behind cover take less (a multiplier) so there is counterplay.
  - No direct hit-point damage except from impacts, plus a mild "concussion" (short blur, ringing).
- **Vehicles** (mass from `PhysicsInfo.mass`, hull area from hit mesh): apply a linear impulse and a torque at the hit
  point (`r × J`). Light vehicles slide and yaw; if the roll impulse exceeds their tip threshold they roll and stay over
  (CA already models staying over and tumbling). Heavy tanks get a shove and a crew stun but only roll on a Lance at point-blank
  (≥ 0.5 MN·s). Occupants of a flipped vehicle take impact damage. Hull HP damage minor.
- **Blocks** (§5.4): crack, then break; debris flies.
- **Props and loose things** (items, armour stands, boats, minecarts, falling blocks, thrown grenades): pushed by `Δv = J/m`.
  Stretch: deflect incoming slow projectiles (grenades, rockets).
- **Aircraft**: leave unaffected in v1; revisit when we know how CA flight physics reacts to a shove.
- **Friendly fire / teams**: the cone does not respect teams (force is force), but **never damages the shooter**, matching
  the Thundergun. The shooter takes recoil (a backwards kick scaled by mode, and the Lance has a prone/brace bonus).

### 5.4 Walls (the image's key idea)

Treat the pulse as an **impulse budget marched through the world**. Cast a small fan of rays (a 7×7 grid inside the cone,
capped at ~150 block hits per pulse for server cost), and for each ray:

1. Start with `q(r)` per ray cell area (1 m² face).
2. At each solid block face: `hit(level, pos, state, impulse = q · coupling, source)`; subtract the block's `toughness`
   from the budget (WFLib values: glass 0, soft 9, wood 36, earth 150, stone 360, metal 1500, armour 6000 N·s per block).
3. Surviving budget continues past a broken or cracked block at a reduced rate, so **soft walls break and the hurt carries behind
   them; hard walls crack and hold, but still pass a small fraction** (as in the image).
4. `coupling` ≈ 0.1–0.3 reflects that most airborne energy reflects off a solid wall (an impedance mismatch; sound barely
   enters solids). It is the main tuning knob for "how fast do walls fall".

Because `BlockDamage` accumulates and then fades, three pulses at a wall crack it, then break it, then the fourth passes
through. Needs: `RoundConfig.blockDamage()` honoured, `isProtected` (claims) honoured, a per-world config toggle, and
a **whitelist/blacklist data map** so bedrock-class blocks (the `IMPENETRABLE` class) are never touched.

Open problem: when a wall breaks, **unsupported blocks above it**. Vanilla has no structural collapse; a block-physics pass
(falling chunks) is a separate project. Not in v1.

### 5.5 Ammo and power

The image's hose to a belt unit is the visual: the gun is tethered to a power pack worn on the body.

Recommended: **reuse `feed.energy`** with a new item, the **Resonance Cell**, carried in the inventory and swapped
by reload (existing cell feed behaviour: reload swaps for the most-charged cell). Three loads, mirroring wfntm's capacitor
ammos:

| Cell | Effect | Shots |
|---|---|---|
| Standard | Pulse and Lance as above | 12 pulses (Lance costs 3) |
| Focus | Lance range and impulse +40 %, Pulse cone narrower | 8 |
| Overpressure | Pulse impulse +60 %, cone wider, overheats the gun (forced long cooldown) | 5 |

The alternatives I rejected:
- *Fluid / compressed-gas canister* (`feed.fluid`): fits the hose picture but adds a fluid and recipe chain for no gain.
- *Real ammo-less power-pack feed*: not supported yet (the same gap blocks wfntm's N.I.4.N.I.); would be a general
  `feed.none` / tethered feed, a good generic addition later.
- Sharing wfntm's capacitors: possible via alias if we want the NTM crossover; not core.

Heat: reuse the barrel/heat model (`barrel` on the gun, "perShot degC") for cooldown flavour rather than a new system.

### 5.6 Safety, griefing and balance

- Block damage off-by-default per server rule (`blockDamage`), claims respected, per-block blacklist.
- Hard cap on rays, block hits, and pushed entities per pulse; cooldown prevents spam.
- It will remove cover from soldier AI fights; test with soldiers (they use BotTactics ray checks) so they don't path into dead
  ends after walls vanish.
- Self-knock is high enough to make a Lance fired from the hip a mistake and a prone shot safe.
- No hit-point damage means it cannot replace guns; it makes other guns' targets vulnerable (a flipped tank is a sitting
  duck for a launcher).

## 6. Where the code goes

Options:

1. **Pack feature in MineAssault** (like `wfntm:tau`): contained, quick, but every pack author who wants a pulse has to code.
2. **Generic `Mechanics.Delivery.Pulse` in MineAssault** (recommended): parsed from the pack like `beam` / `spray`
   (`pulse: {halfAngle, range, impulse, falloff, coupling, ...}`), so packs and wfntm can build variants as data. Needs the
   pack parser, the docs table, a client prediction rule (no round), and a gametest harness.
3. Put the force application in **WFLib** (a `ForceBlast` API: cone + impulse budget, calls `BlockDamage`, ragdoll, and a
   new **`ImpulseTarget`** interface that CA's `AbstractVehicle` implements). This keeps MineAssault free of a CA
   dependency and lets other mods (grenades, wfntm) reuse it. **Recommended split:** WFLib owns the physics, MineAssault owns
   the weapon.

Vehicle side needs a CA change: expose `applyImpulse(worldPoint, impulseNs)` on `PhysicsEngine` (linear + torque via the hull's
inertia), and decide how it interacts with `yawRotOnly` and the controllers. That is the work item most likely to bite.

## 7. Model, animation, effects

**Model** (Blender MCP is available; MA models are GLB with the shared animation rig, see
`docs/public/ANIMATION_RIG_STANDARD.md`):

- Receiver on the shoulder like the launcher family (`rpg` motions can seed the rig), a thick forward **resonator drum**, and a
  **ring of 6 small barrels** around the muzzle that spins on `windup`.
- Three concentric **emitter rings** inside the drum that pulse in sequence at the shot (they drive the effect).
- Cell bay on the left; a **hose** to a belt unit. First-person needs only the hose stub and the belt box in third person
  (the NTM gluon backpack layer is a precedent for body-worn parts).
- Palette: matte olive/grey, brass collector, a dull amber glow on the rings charge. Avoid sci-fi blue, which the laser
  and tau guns own.

**Animations:** draw, idle, `windup` loop (barrels), fire (recoil heavy: kick, ring flash, brief pull-back), cycle, cell
reload, inspect. Third person: braced two-handed with a lean-back on fire.

**FX:** expanding oval **shock rings** in the cone (the image's wave fronts; spawn as camera-facing ring particles and
shorten with distance), a **dust and leaf sweep** along the ground, **air refraction ripple** if a post pass is cheap, camera shake and a brief high-pitched ring/
muffle on the shooter and anyone caught in the cone. Cracking blocks use the existing break visuals.

**Audio:** low sub-bass thump with a sharp crack on top, tail with a ringing whistle; wind-up whine; vehicle metal creak when a
hull rolls; per-mode variants (Lance is a single hard "bang"). Use `sound` slots `fire`, `windup`, `cycle`, `reload`, per the pack
format; the held-loop slot is for beams, so a charge hum needs a spare slot (the same limitation as the tau charge).

## 8. Test plan

Mirror the existing GameTest style (`TumbleGameTest`, wfntm `EnergyBeamGameTests`):

1. **Vehicles:** apply the impulse to a Centauro (light) and M1A2 (heavy); assert light flips at ≥ 9 kN·s and a tank does not
   at 1 kN·s; assert it stays over (existing tumble behaviour).
2. **Walls:** one wall per material class; assert crack counts and breakage after N pulses, that budget decays across layers,
   and that protected regions are untouched.
3. **Living:** mass table → Δv; ragdoll triggered over the threshold; no damage on a clean landing; shooter immunity.
4. **Cone geometry:** angles, edges, rewound targets (lag comp) sweep, like the beam angle sweep.
5. **Budget caps:** worst-case pulse (open field full of blocks and mobs) stays under a time budget.
6. **Integration:** soldier AI around a breached wall; replay and sync (the client must see debris and ragdolls).

## 9. Roadmap

- **P0 spikes (1 to 2 days of work each):** a linear + torque impulse on a CA vehicle that really flips a truck; an impulse-budget
  ray march that breaks a wall through `BlockDamage`; a ragdoll launch call. These three decide everything.
- **P1 core weapon:** pulse delivery, Pulse and Lance, the Resonance Cell, placeholder model, sound stubs, GameTests.
- **P2 art:** Blender model, rig, animations, FX, sounds.
- **P3 balance and extras:** three cells, Overpressure mode, projectile deflection, tooltips, docs in `PACK_FORMAT.md`.
- **Stretch:** structural collapse, aircraft interaction, a no-ammo tethered feed type shared with wfntm's N.I.4.N.I.

## 10. Open questions for the user

1. **Where should the code live** (WFLib physics + MineAssault weapon as recommended, or MineAssault only)?
2. **Vehicle flipping scope:** how far do you want it at the top end (every tank, or only light and medium vehicles)? This sets the
   P0 work in CombinedAssault.
3. **Wall breaking default:** on, or off behind the existing block damage rule? Allow every block or a whitelist?
4. **Lethality:** pure force (impact damage only, recommended) or direct damage?
5. **Name and flavour:** military siege tool ("Resonance Cannon"), alien relic, or a wfntm/NTM-style crossover?
6. **Ammo:** the cell (recommended), the image's tethered pack, or NTM's capacitors?

## 11. Sources (search results only; nothing downloaded)

- Wikipedia: Overpressure; Sonic weapon; Long-range acoustic device; Parametric array; Sound from ultrasound; Sound pressure
- NOAA ALOHA overpressure guidance (response.restoration.noaa.gov/node/371)
- ACLU, "Acoustic Weapons" (assets.aclu.org/live/uploads/document/Acoustic_Weapons.pdf)
- Guinness World Records, "Loudest possible sustained sound in air" (194 dB limit)
- US patent 5,973,999 (shock-tube acoustic cannon, as listed by search); Sandia/NIJ less-lethal grant (ojp.gov nij 199046)
- Vortex ring gun (Wikipedia mirror); Call of Duty fandom wiki, Thundergun / Wonder Weapons pages
- Code read: `CombinedAssault` `PhysicsEngine`, `AbstractVehicle`, `TumbleGameTest`; `WFLib` `BlockDamage`, `PenMaterial`, `explosion.api`,
  `docs/ragdoll.md`; `MineAssault` `PACK_FORMAT.md`, `GunFeature`, `HeldFire`, `grenade/Stun`; `wfntm` `NtmTau`, `NtmLagComp`.

### Verification status

- Search-derived: overpressure thresholds, 194 dB limit, LRAD cone (one source), Thundergun "kills all zombies in range" and
  no self-damage. Secondary sources only.
- My arithmetic: all tip-impulse numbers, `q(r)`, coupling, and the tuning tables. **Unvalidated draft numbers.**
- Not checked: Thundergun cone size and ammo, how MineAssault drives rotating barrels, whether CA roll survives `yawRotOnly`,
  the Java entry point for a ragdoll launch, whether `BlastDebris` handles our removals.
