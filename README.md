# MineAssault

Realistic firearms for Minecraft (NeoForge 1.21.1). Guns, magazines, attachments, armour and animations are data: every
weapon comes from a content pack, so servers pick what they run and anyone can add their own.

## Features

### Shooting
- Real ballistics (WFLib): every round flies with drag and drop, penetrates and ricochets, damage from bullet energy.
  Muzzle velocity follows barrel length.
- Hit parts: head, torso, limbs from a jointed body; armour resolves per hit location.
- Server-authoritative netcode with lag compensation: shots are checked against where targets were on the shooter's
  screen. Long-range shots up to 1000 blocks (with Voxy + Boxy for far players).
- Fire modes, double-action triggers, manual cycling (bolt, pump), belt-fed MGs, tube-fed shotguns, revolvers, underbarrel launchers and shotguns, guided launchers with lock-on and flares.
- Physical recoil per gun, sway from breathing, stamina and pain; breath hold; rested and bipod-deployed shooting.
- Heat, jams, misfires, cook-offs, part wear and field servicing; swappable barrels; co-op reload (a teammate feeds the
  belt or loads the launcher).

### Sights
- Picture-in-picture scopes: the scope shows a real magnified render through the lens, while the world around it
  stays at normal zoom. Eye relief, exit pupil and scope shadow included.
- First and second focal plane reticles, variable zoom, zeroing, rangefinders, night-vision and thermal scope modes.
- Red dots and holographic sights with collimated reticles; magnifiers that flip in and out; canted offset sights;
  iron sights with ladder / tangent ranging, aligned per gun.

### Attachments
- Rail system with real dimensions (MIL-STD-1913 Picatinny, AK side dovetail): attachments slide notch by notch and
  cannot overlap.
- Adapters carry their own rails (e.g. AK side mount -> western optics).
- Attachment screen: anchored tiles around the gun, rotate and zoom the preview, drag sights along the rail.
- Lasers, weapon lights, grips, bipods, suppressors, magnifiers, underbarrel weapons.

### Armour and gear
- 3D armour pieces (helmets, jackets, trousers, boots) drawn on the jointed body: they bend with elbows and knees,
  follow stances, and show on your first-person arms. Full suits occupy several slots.
- Ballistic protection by threat: plates rated against real test rounds (NIJ and GOST classes), armour-piercing cores,
  blunt trauma through the plate, separate kinetic / blast / thermal / chemical / radiation protection.
- Wear: each hit costs condition, protection fades with it.
- Plate pockets in vests, plate carriers and chest rigs with pouches for magazines and kit, backpacks with their own
  storage; teammates can open an unlocked pack on your back. Gear can be put on armour stands.
- Helmet NVG mounts, gas masks with replaceable filters against tear gas, phosgene, mustard, sarin and fallout;
  mask and visor screen overlays that change as they wear.
- Powered exoskeletons.
- Pieces can be set to need a teammate (or an armour stand) to put on and take off.
- Default packs: modern plates and carriers, Russian GOST gear, WW1 gear, exoskeletons.

### Animation and rendering
- Proper skeleton rig: guns are glTF models with a semantic rig (bolt, trigger, magazine, selector, sights...),
  animated by keyframed clips plus procedural motion (trigger pull, bolt travel, selector, charging handle).
- Real arms: skinned first-person arms with IK hands on the gun, using your skin; full third-person body poses
  (stand, kneel, prone, lean, aim) with the gun seated on the shoulder.
- Weapon lights are real shadow-casting spotlights (GemRender dynamic lights), not a brightness overlay.
- Muzzle flash, smoke, ejected cases with physics, impact effects, distance-delayed gunshot sound, supersonic cracks.

### Movement
- Stances: lean, kneel, prone, slide, stance height adjust; bipod deploy on any surface.
- Free look, ADS hold-zoom, wall collision pulls the gun back.

### Also
- Friendly / enemy soldiers (spawn eggs) that use the installed guns.
- `/reload` swaps pack content live on a running server.
- Optional integrations: WFMedical (injuries, pain), WFWeight (load and stamina).

All keys: Controls > MineAssault.

## Install

Requires NeoForge 21.1 and these mods: **WFLib**, **AHF**, **GemRender**. Server and every client run the same mods
and packs; a client with different packs is refused with the list of mismatches.

### Build types
| jar | default packs | WFLib |
|---|---|---|
| `mineassault-<ver>.jar` | included | install separately |
| `mineassault-<ver>-standalone.jar` | included | bundled |
| `mineassault-<ver>-slim.jar` | none | install separately |
| `mineassault-<ver>-slim-standalone.jar` | none | bundled |

- **Default packs**: ~200 guns (pistols to anti-materiel rifles, WW2, crew-served MGs, launchers), attachments, optics,
  ~70 armour pieces, motions and sounds.
- **Slim**: no content; you supply packs (see below). Use for curated servers or modpacks with their own guns.
- **Standalone**: bundles a reduced WFLib (no anomaly zones, doors, artifacts) and enables only the WFLib parts
  MineAssault uses. A full WFLib jar in `mods/` with a higher version replaces it. AHF and GemRender are always
  separate jars.

Build from source: `./gradlew jar standaloneJar slimJar slimStandaloneJar` -> `versions/1.21.1-neoforge/build/libs/`.

## Content packs

### Installing
Put the pack in one of:
| where | form |
|---|---|
| `<game dir>/mineassault/packs/` | pack folder or `.zip` |
| `mods/` | mod jar carrying packs (addon mods) |

- Same packs on the server and every client.
- A pack lists the packs it needs (`requires` in `pack.mcmeta`); a missing one stops loading with a message naming it.
- Pack ids must be unique: do not install a default pack again next to a non-slim jar.
- Pack changes take effect on restart, or `/reload` for most edits.

### Making one
- [Pack format](docs/public/PACK_FORMAT.md): layout, every definition field (guns, magazines, rounds, attachments,
  armour, motions).
- [Authoring](docs/public/AUTHORING.md): checker, Blender add-on, Blockbench plugin, packaging (`tools/ma.py package`
  -> `.zip` or addon jar).
- [Rig standard](docs/public/ANIMATION_RIG_STANDARD.md): what a gun model must contain to be rigged and animated.
- [Soldiers](docs/public/SOLDIERS.md): how soldiers pick their loadout from installed packs.
- `content/packs/` in this repository: the default packs, as working examples.

## License
GPL-3.0 (code). Pack assets carry their own credits and licenses (`CREDITS.md` in each pack).
