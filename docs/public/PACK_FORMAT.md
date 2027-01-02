# Pack format

Contract for the MAPack loader. New imports enter through `tools/mw_to_mapack.py` or `tools/ma.py tacz-convert`; both validate an isolated incoming candidate before it can be reviewed.

## Layout
```
<pack>/pack.mcmeta
<pack>/CREDITS.md                                   optional
<pack>/assets/<ns>/models/**.glb                    GemRender GLB (active converted packs)
<pack>/assets/<ns>/models/**.gltf|.bin              separate glTF (authoring)
<pack>/assets/<ns>/textures/**.png
<pack>/assets/<ns>/textures/gun_icons/<gun-path>.png   optional 256px RGBA GUI bake
<pack>/assets/<ns>/sounds.json + sounds/**.ogg
<pack>/assets/<ns>/lang/en_us.json                  item.<ns>.<path, '/' -> '.'>
<pack>/assets/<ns>/animations/<path>.glb            pose set <ns>:<path> (AHF animation GLB)
<pack>/data/<ns>/recipe/**.json                      [crafting recipes](#crafting-recipes)
<pack>/mineassault/<ns>/calibres/<path>.json               WFLib calibre <ns>:<path>
<pack>/mineassault/<ns>/rounds/<path>.json                 WFLib variant <ns>:<path>, or a reference to one
<pack>/mineassault/<ns>/magazines/<path>.json
<pack>/mineassault/<ns>/guns/<path>.json
<pack>/mineassault/<ns>/attachments/<path>.json
<pack>/mineassault/<ns>/motions/<path>.json                 reusable action clip descriptor
<pack>/mineassault/<ns>/grenades/<path>.json                hand grenade
<pack>/mineassault/<ns>/armor/<path>.json                   worn armour piece (WFLib)
<pack>/mineassault/<ns>/backpacks/<path>.json               worn backpack (WFLib)
<pack>/mineassault/<ns>/families/<path>.json                part-sharing gun family (no item; part items derived)
<pack>/mineassault/<ns>/recoils/<path>.json                 recoil character (no item): unit shape / drift a gun references
<pack>/mineassault/<ns>/tags/<path>.json                 {values: (RL | #RL)[]} item def ids / nested tags
```
- Several namespaces per pack allowed; several packs per namespace allowed (lang, sounds.json merge as resource packs).

### Sources
| origin | location | use |
|---|---|---|
| jar (recommended) | `mineassault_packs/<dir>/` in any mod jar under `mods/`; several per jar; mod may carry code | versioned release (CurseForge / Modrinth) |
| archive | `<gamedir>/mineassault/packs/<name>.zip` | shared pack |
| directory | `<gamedir>/mineassault/packs/<dir>/` | authoring, tests |
- Order: jar packs (mod id, then dir name), packs dir (name). Pack id clash => load error.
- `tools/ma.py package <pack>...` => `<id>.zip` each; `--mod-id <id> --license <spdx> [--version]` => one no-code addon jar (`lowcodefml`, requires `mineassault >= mod_version`).

### Reload
- `/reload` rereads every pack; valid => swapped, clients sent the new pack list. Remote client mismatch => rereads its own packs once; still mismatched => disconnected. Singleplayer => client resources reloaded too.
- Refused, old content kept (ops told, log lists all): restart required on item id added / removed, creative tab (pack title, `tab`, items, added rounds, magazine accepted-ness), calibre, round-adding variant, pose set, item model presence, gun default state (slot defaults, first fire mode, disposable load) changes.
- New / removed / updated mod jar => restart. F3+T never rereads defs.

Source of truth: `content/packs/<pack-id>/` (tracked: `ma_defaults_*`, `ma_motions*`, `ma_attachments`, `ma_stock_irons`, `ma_synth`), else local-only `content/T1/<pack-id>/` / `content/T2/<pack-id>/`. Client / GameTest pack folders = symlink views per `content/pack-policy.json`. T1: Warzone 0.1, TACZ Default, Nakara 1.7, Levka 0.3.0; rest T2. Converters write only under `content/incoming/`; Sketchfab generators then copy over `content/packs/<id>`; motion specs write `content/packs/ma_motions_*` directly.

### pack.mcmeta
| field | type | req | rule |
|---|---|---|---|
| `pack.pack_format` | int | y | 34 |
| `pack.description` | string | y | visible creative-tab, tooltip and resource-pack title: `[MA] <Name> <Version if applicable>` |
| `mineassault.id` | string | y | `[a-z0-9_.-]+`; handshake key; unique across installed packs |
| `mineassault.tab` | string | n | shared creative-tab title; packs with equal `tab` => one tab, magazines leave it: accepted by a gun => `[MA] Magazines`, else `[MA] Magazines (unused)`. Absent => own tab titled `pack.description`, magazines inside |
| `mineassault.requires` | string[] | n | pack ids this pack references (defs, sound events, models, pose sets, motions); missing => load error |

## Ids
- Def id = `<ns>:<path>`; `<path>` = file path under the type dir minus `.json`.
- `ns` `[a-z0-9_.-]+`, `path` `[a-z0-9_.-/]+`. Uppercase => load error, never lowercased. `ns` = loaded mod id => load error, except the providing mod's own id in its jar packs.
- Magazine, gun, attachment, grenade, armor, backpack def => one item under its id; calibre, round => WFLib ammo; motion, family => no item and no lang key ([maintenance](#maintenance) part items: generated ids + names). Ids are unique across all types (WFLib ammo: one id space for calibres + variants).
- RL fields (`calibre`, `variant`, `model`, textures, sound `event`, warheads) same charset.
- Unknown field, duplicate key => load error. Absent optional field => default.

## Shared
| type | form |
|---|---|
| `vec3` | `[x, y, z]` |
| `transform` | `{translate: vec3 = 0, rotate: vec3 deg XYZ = 0, scale: vec3 = 1}` |
| `modelRef` | RL to `.glb` (preferred) or `.gltf` under `assets/<ns>/` (`ns:models/.../x.glb`) |
| `skin` | `{name: string, texture: RL .png, glow: RL .png?}` = GemRender variant: glTF base image -> `texture`, emissive image -> `glow` (absent => none); each size == the glTF image it replaces (no emissive => base); `skins[0]` default (gun: the model's own texture saves a second copy of the model); chosen per stack with WFLib's skin key |
| `display` | `{gui, ground, frame, thirdPerson: transform}`, each optional; model units |

Display fields on magazine, gun, attachment defs (all optional; absent `model` => flat item icon `<ns>:item/<path>`, pack texture absent => MineAssault silhouette of the def kind):

A modelled gun may also ship `assets/<ns>/textures/gun_icons/<gun-path>.png`. In the GUI, including the hotbar and creative inventory, MineAssault draws this prebaked RGBA image. Hand, ground and frame contexts retain the glTF. `tools/bake_gun_icons.py` reads canonical T1/T2 sources and records the model, buffer and texture inputs in its manifest. Without it: icon baked at runtime from the glTF, attachments and magazine included; tilted 35 deg, `display.gui` applied, tones lifted, light rim.

| field | type |
|---|---|
| `model` | modelRef |
| `skins` | skin[] |
| `display` | display |

## Calibre
WFLib catalogue (`wflib:<id>`, WFLib guide §31a) or another mod's calibre needs no def; resolved at WFLib item registration (every mod's ammo registered), load error there. Pack calibre = shape + carried data; one WFLib cartridge item `<ns>:cartridge_<path, . / - -> _>`, variant = item component.

| field | type | unit | default | req |
|---|---|---|---|---|
| `name` | string | shown before the variant name | | y |
| `kind` | `pistol` / `rifle` / `shotshell` / `grenade` / `autocannon` / `tank` / `rocket` | | | y |
| `bulletMm` | float > 0 | mm; `< 20` => SMALL_ARMS threat | | y |
| `caseLengthMm`, `caseMm` | float > 0 | mm; case head diameter | | y |
| `neckMm`, `rimMm` | float > 0 | mm; `neckMm <= caseMm` | `caseMm` | n |
| `overallMm` | float >= `caseLengthMm` | mm | | y |
| `projectileLengthMm` | float > 0 | mm, whole projectile | | y |
| `caseMaterial` | `brass` / `steel` / `lacquered_steel` / `copper_washed_steel` / `aluminium` / `polymer` / `combustible` / `none` | cartridge + case model colour | `brass` | n |
| `casing` | `none` / `pistol` / `rifle` / `large` / `shotshell` / `cannon` | not `none` => the fired variant's WFLib case leaves the gun at `eject` | kind + `bulletMm` (`>= 12` large; grenade with `caseMaterial` large; autocannon, tank cased => cannon; caseless / combustible, rocket none) | n |
| `casing.<surface>` | case landing on `concrete` / `dirt` / `grass` / `metal` / `mud` / `water` (sank) / `wood`; wins over the built-in |
| `massKg` | float >= 0 | carried per cartridge | 0 | n |
| `stackSize` | int 1..99 | | pistol/rifle 64, shotshell 32, grenade/autocannon 16, tank/rocket 4 | n |

- No round of the calibre in any pack => load error (WFLib: every calibre has a variant; `[0]` = item default).

## Round
Exactly one form:
- reference `{variant: RL, sounds?}`: sounds for an existing variant (WFLib, or another pack's round: `requires`).
- variant: fields below, registered with WFLib as `<ns>:<path>` (source = pack id).

| field | type | unit | default | req |
|---|---|---|---|---|
| `calibre` | RL | WFLib calibre or pack calibre (`requires`) | | y |
| `name` | string | after the calibre name on the cartridge | | y |
| `speed` | float > 0 | m/s at muzzle, `velocityFactor` 1, reference barrel (rifle 508 mm, pistol 114, shotshell 711) | | y |
| `projectileMassKg` | float > 0 | kg per projectile | | y |
| `drag` | float [0,1) | fraction of v lost per tick | 0 | n |
| `quadraticDrag` | float >= 0 | 1/m; per tick `v -= k v^2`, v blocks/tick | 0 | n |
| `gravity` | float >= 0 | m/s^2 | 9.8 | n |
| `damagePerKJ` | float >= 0 | HP per kJ at impact | | y |
| `pellets` | int 1..256 | projectiles per round | 1 | n |
| `patternDeg` | float [0,90) | pellet cone half-angle about the shot line (shot line = gun cone draw); 0 => each pellet draws the gun cone | 0 | n |
| `tracer` | string `#rrggbb`, not `#000000` (WFLib 0 = none) | | none | n |
| `light` | float [0,256] | point light carried in flight, range blocks (tracer colour, else warm white) | 0 | n |
| `tip` | string `#rrggbb` | cartridge + projectile tip paint | none | n |
| `pierce` | `{dt: float >= 0 HP, dr: float [0,1]}` | armour pierce | none | n |
| `explosive` | `{warhead: RL, size: float blocks}` | `size <= 0` => warhead's own | none | n |
| `motor` | `{accel: float m/s^2, burn: float s}` | rocket => `RocketEntity` | none | n |
| `blockPen` | float >= 0 | mm steel-equivalent defeated at muzzle speed (WFLib `KineticPreset.blockPen`, guide §29b); not with `motor` | 0 | n |
| `armorPenMm` | float >= 0 | vehicle armour (WFLib `armorPenetration`) | 0 | n |
| `core` | `soft` `expanding` `tip` `hard` `tungsten` | penetrating core class; scales armour `rating` through the row's `cores` | `soft` | n |
| `effects` | `effect[]` | WFLib impact effects (guide §29c), in order | none | n |
| `look` | look | projectile in flight (WFLib guide §31b) | calibre defaults | n |
| `heldModel` | RL .gltf/.glb | drawn at a gun `roundNodes` node in place of its children while this round fills it (internal feed, incoming round during a load); node-local frame, gun model units; pack variant only (`variant` reference => unknown key) | none | n |
| `sounds` | map key -> sound (Gun `sounds` form) | [round sounds](#round-sounds); not with `explosive` | {} | n |

look = `{visible: bool, shape: bullet|shell|grenade|dart|finned|rocket, model: RL .gltf|.glb (nose +Z, 1 unit = 1 block), length: mm, diameter: mm, body: #rrggbb, band: #rrggbb, spin: rev/s >= 0, trail: bool, flame: bool, sparks: bool (dense glowing magnesium sparks along the flight + burst at the end)}`, each optional; default visible: calibre kind grenade/autocannon/tank/rocket, `bulletMm >= 20`, or `motor`.

`effect` = `{id: RL, on: hit|block|pierceIn|pierceOut|ricochet|end, chance: float (0,1] = 1, ...params}`; params = the effect's own keys, every one read by it or load error. WFLib built-ins:

| `id` | params | `on` |
|---|---|---|
| `wflib:ignite` | `seconds` float = 5 | `hit`: target burns; else fire on the open side of the block |
| `wflib:damage` | `type` damage type RL, `amount` float > 0 | `hit` |
| `wflib:explode` | `warhead` RL, `size` float = warhead's, `breaksBlocks` bool = true | any |
| `wflib:thermal` | `pen` mm = 0 (vehicle armour), `wear` x >= 1 = 1 (WFLib plate/insert wear) | `hit` |
| `wflib:mob_effect` | `effect` mob effect RL (unregistered => server start refused), `seconds` float = 5, `amplifier` int 0..255 = 0 | `hit` |

- Damage `= 0.5 * projectileMassKg * v^2 / 1000 * damagePerKJ * gun.ballistics.damageFactor`, v m/s at impact, per pellet.
- WFLib units: speed / 20 blocks/tick; gravity / 400 blocks/tick^2; `quadraticDrag` 1 block = 1 m => unchanged.
- WFLib `penetration` (drill, destroys blocks) = 0 always.
- Casing, carried mass: the calibre's.
- `explosive.warhead` unknown after common setup => load error (WFLib falls back to HE silently).
- `motor` requires `explosive`.
- `effects`: `wflib:*` param shape checked at load; other mods' ids at WFLib item registration (load error there); `explode` warhead unknown after common setup => load error; `damage` type unregistered => server start refused (WFLib). `pierceIn`/`pierceOut` need `blockPen > 0` and no `motor`; fire on loaded blocks only. `end` at an unloaded point: none (a stop there fires `block` + `end` once its chunk loads).
- Variant id already registered with WFLib (another mod) => load error naming the def file + both sources.
- Reference / `calibre` to a non-pack id: checked at WFLib item registration (mod order free).

### round sounds
Per variant: every round def naming it (the variant def + references), load order; per key the first pack wins.

| key | when |
|---|---|
| `impact.<surface>` | round stops or pierces at `<surface>` |
| `impact` | surface without own key |
| `flyby` | near miss: closest approach to listener != shooter <= 8 blocks, <= 343 m/s there; once per listener per shot while any of its rounds live at the pass flies (pellets fold); absent => none |
| `crack` | replaces WFLib's built-in crack (`wflib:crack.<small|medium|large>.<near|far>`, `bulletMm` < 6.5 / < 10 / else; miss distance <= 60 blocks), > 343 m/s; never `flyby` |
| `whine` | with the crack, miss distance <= 8 blocks; absent => none |
| `fire`, `fireSuppressed`, `fire3p`, `fireSuppressed3p`, `fireDistant`, `fireTail` | gun key of the same name, loaded round's key first; per key round > gun, gun fallback chain unchanged (`fireSuppressed` > `fire`). Remote `fireTail`, cook-off: gun key only |

- Pass: sound `range` = audibility only. Every round / gun sound of another source starts after its travel time at 343 m/s.
- MW `crack` (played at block hit in MW) => impact layer, not `crack`. Diverges from SOUND_PROPOSAL.

| surface | hit |
|---|---|
| `stone` | block `SoundType` STONE, DEEPSLATE*, TUFF*, BASALT, CALCITE, DRIPSTONE_BLOCK, NETHERRACK, NETHER_BRICKS, MUD_BRICKS |
| `wood` | WOOD, CHERRY_WOOD, BAMBOO_WOOD, NETHER_WOOD, BAMBOO, SCAFFOLDING, LADDER |
| `metal` | METAL, ANVIL, CHAIN, COPPER*, LANTERN, NETHERITE_BLOCK, HEAVY_CORE, VAULT, TRIAL_SPAWNER |
| `glass` | GLASS, AMETHYST* |
| `water` | ray enters water |
| `flesh` | `LivingEntity` |
| `dirt` | any other block |

## Magazine
| field | type | unit | default | req |
|---|---|---|---|---|
| `calibre` | RL | WFLib calibre or pack calibre (`requires`) | | y |
| `capacity` | int >= 1 | rounds per link | | y |
| `feed` | `box` / `belt` | | `box` | n |
| `maxLinks` | int >= 1 | `belt` only | 1 | n |
| `massKg` | float >= 0 | empty; `belt`: per link of `capacity` rounds, carried per loaded round (spent links fall off) | 0 | n |
| `centerOfMass` | vec3 | metres in component-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |
| `hudShape` | vec2[3..32] | closed polygon in [0,1]^2 (box 11:20, y up); filled bottom -> top over its own height; `tools/mag_hud_shapes.py --write` derives it from `model` | from `feed` | n |
| `coupled` | int 1..8 | magazines taped together, `capacity` each; not with `feed: belt` | 1 | n |
| `loadSecondsPerRound` | float > 0 | s per round loaded by hand; unloading half | server `magLoadSecondsPerRound` (0.35) | n |
| `load` | `{at: vec3, up: vec3 = [0,1,0], nose: vec3 = [0,0,-1]}` | where rounds are pressed in by hand, model units: mouth centre, out of the mouth, where the bullets point (`up` square to `nose`) | box `belt_mouth`, else `mount`, +Y / -Z | n |
| `roundNodes` | map node -> int >= 0 | own model; node `n` drawn while its half (`n / capacity`, fed order) holds more than `n % capacity`; uncoupled: while rounds > `n` | {} | n |
| `belt` | `{link: RL, pitch: m, empty: RL, disintegrating: bool = false}` | `feed: belt` only; `empty` = the link alone, same frame, X = away from the gun past the port; `disintegrating` => one loose `empty` thrown with each spent case, else fired links hang joined from `belt_exit` (count = highest seen since the last load - rounds; capped by hang height), leaving with the belt / box; `link` = model of one link + round (origin on the cartridge axis, X along the belt away from the feed, Z = cartridge axis, metres); drawn per loaded round from the gun's `belt_feed` (X = belt leaving, Z = cartridge axis) through its `belt_guide`s (links pinned on the curve; belt has no collision => guides route it clear of the gun; box: guides until the first < half a pitch over the mouth plane) into the seated box (mouth = box `belt_mouth`, else derived: belt's hang from the tray, first link inside the box bounds; `belt_spawn` ignored), no box model => hanging from the last guide, cut at the screen bottom | | n |

- Accepts every variant of `calibre` (WFLib catalogue, packs, other mods); runs of different variants mix.
- Coupled: half `h` (fed order) = bottom-up positions `(capacity (c-1-h), capacity (c-h)]`; seating feeds the top half holding rounds; the fed half dry, rounds left => `reloadQuick` flips to the next (no swap).

## Gun
| field | type | unit | default | req |
|---|---|---|---|---|
| `feed` | feed | | | y |
| `action` | `open` / `closed` / `manual` | | `closed` | n |
| `fireModes` | (mode \| [mode object](#mechanics))[], mode = `semi` / `auto` / `burst` / `top` / `direct` | one entry per mode, non-empty; `[0]` = initial | | y |
| `burst` | int >= 2 | rounds per burst | 3 | n |
| `rpm` | float > 0 | rounds/min | | y |
| `cycle` | [cycle](#cycle) | cyclic-rate shaping around `rpm` | none | n |
| `ballistics` | `{velocityFactor: float > 0 = 1, damageFactor: float >= 0 = 1, barrelLength: float > 0}` | barrelLength mm as quoted (chamber not separated; revolver: barrel only); absent => load's reference barrel | 1 / 1 / absent | n |
| `spread` | `{stand, kneel, prone, move, ads}` float >= 0 each | deg, cone half-angle | | y |
| `recoil` | recoil | | | y |
| `ads` | `{time: float > 0 s, zoom: float >= 1 = 1, zeros: zeros, ladder: RL round?, drum: float deg []?}` | iron sight (`sight_rear` -> `sight_front`); zoom = FOV divisor; `ladder`: see zeros | | y |
| `hide` | string[] | glTF nodes hidden by default | [] | n |
| `rails` | map name -> rail | | {} | n |
| `slots` | map slot -> slotDef | | {} | n |
| `animations` | map action -> segment / segment[] | | {} | n |
| `commit` | map action -> float s > 0 | <= own clip length. `reloadTactical` / `reloadEmpty` / `reloadQuick` / `magInTactical` / `magInEmpty`: swap / flip applied there (one-step reload, or the `magIn*` half; else at the end); cancel after keeps it; fire stays refused to the end. `barrelChange` / `barrelAssist`: barrels exchanged there, else at the end; cancel after keeps it. `magCheck` / `inspect` / `inspectEmpty`: ammo readout shown there (client only); interrupted earlier => not shown | {} | n |
| `operations` | unique mechanical operation key[] | role requirements for canonical models; not animation timing | [] | n |
| `animationFamily` | RL | family key for external action fallback when no exact gun clip exists | none | n |
| `sounds` | map key -> sound | | {} | n |
| `massKg` | float >= 0 | unloaded, no attachments | | y |
| `centerOfMass` | vec3 | metres in gun-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |
| `coopReload` | bool | | `feed.belt` present or every accepted round (all mods' variants, item registration) has `explosive` | n |
| `bipod` | bool | | false | n |
| `flash` | `none` / `pistol` / `rifle` / `shotgun` / `mg` / `sniper` / `launcher` / `suppressed` | muzzle effect preset at the shot exit; `none` => no flash; `suppressor` attachment => `suppressed` | `rifle` | n |
| `crosshair` | `plus` / `circle` / `none` | hip crosshair shape, sized by spread | next round: `pellets > 1` or `explosive` without `motor` => `circle`, else `plus` | n |
| `thirdPerson` | `{animation: string}` | third-person body set: built-in `rifle_default` / `pistol_default` / `rpg` / `minigun` (bare or `mineassault:`), or pack set `<ns>:<path>` ([pose sets](#pose-sets)); 1P pocket from the model (body < 0.4 m without `butt` => pistol pocket, two hands from the clip) or `pose.hold`, not the set | `pose.hold`, else no `butt` => `pistol_default`, else `rifle_default` | n |
| `laser` | as attachment `laser` | built-in laser (TACZ minigun) | none | n |
| `flashlight` | as attachment `flashlight` | built-in weapon light from every `flashlight` interface frame | none | n |
| `camera` | `{node: string, scale: float [0,1] = 0.25}` | node's animated rotation (model space) x `scale` turns the first-person camera; translation ignored | none | n |
| `roundNodes` | map node -> int >= 0 | node drawn while the fed rounds (magazine: fed half; internal, + 1 while `loadStart` / `loadLoop` plays unless the model has `held_round`) exceed its count; TRS node (matrix => never hidden) | {} | n |
| `shellNodes` | map node -> int >= 0 | node drawn while spent (`capacity - rounds`) exceeds its count | {} | n |
| `magazineRender` | map magazine RL -> `{hide: string[], show: string[]}` | gun nodes while that magazine is shown (`show` beats `hide`) | {} | n |
| `jiggle` | map node -> `{hz: (0,40] = 6, damping: > 0 = 0.15, limit: deg (0,180) = 10, axis?: [x,y,z], gravity: >= 0 = 0, open: bool = false, belt: deg >= 0 = 0, feed: bool = false}` | loose part (carry handle, sling swivel) swinging about the node origin, subtree carried; tip = subtree mesh centre, spring toward its animated place (`hz`, `damping` ratio) driven by the drawn gun's world motion (turn, deadzone, recoil, walk, jump, clips), pose input low-passed 40 ms (tick-lerped viewmodel => no chatter); soft constraint from `limit / 2` (progressive spring + outward damping), hard stop at `limit`; `axis` (node-local) => hinge, else cone; `gravity` x g on the tip. `open` (lids): swing 0 up to 15 deg off the reference rotation, full from 45. `belt` (flap over `belt_exit`, needs `axis`): held open this far while a one-piece belt's fired links leave (`feed`: over `belt_feed`, while the loaded belt lies under it), swings only past it / past shut. Palm within 7 cm of the part => rides the pose. Drawn 1P + held 3P only. Mesh centre on the origin / hinge axis => load error at first draw | {} | n |
| `ejectDelay` | float s >= 0 | case leaves `eject` this long after the shot (`manual`, `open` + internal feed: kept, after the next `cycle` / `loadStart` start, launched at 0.6x speed; `cylinder`: every spent case, falling). Kept: ~2/3 into the bolt / pump rearward stroke => case seen leaving during it | 0 | n |
| `ejectSmoke` | bool | puff at `eject` per case | false | n |
| `smoke` | float >= 0 | muzzle smoke puffs x | 1 | n |
| `delivery` | [delivery](#mechanics) | what a shot launches | `round` | n |
| `trigger` | [trigger](#mechanics) | when the press fires | `instant` | n |
| `altFire` | [altFire](#mechanics) | alt-fire key | none | n |
| `oneHand` | bool | one-hand grip toggle allowed ([one hand](#mechanics)) | effective brace `pistol` (`recoil.brace`, else `pose.hold`, else no `butt` role) | n |
| `features` | map feature RL -> config | [features](#features) | {} | n |
| `disposable` | bool | spent after its last round: reload, unload, co-op refused; item default = `feed.internal.capacity` x default variant of `calibres[0]`; needs `feed.internal`; `coopReload: true` => load error | false | n |
| `spent` | RL item | replaces the gun in the hand when spent; unknown after common setup => load error; needs `disposable` | none: consumed | n |
| `pose` | [pose](#pose) | first-person corrections | none | n |
| `barrel` | WFLib `BarrelSpec` ([barrels](../../../WF-Ballistics/docs/barrels.md)) | heat -> spread / jams / cook-off (`closed` / `manual` only) / wear; `perShot` degC per round + `tau` s cooling = the per-gun heating modifier (shipped guns: `tools/malib/barrelheat.py`, steel-tube barrel from calibre + profile class + `barrelLength`; also per-gun `spread` / `wear.spread`); `type` = quick-change family (spare barrel item, self + co-op change); `spareKg` = spare item mass (`tools/malib/barrelheat.py`) | WFLib defaults, fixed barrel | n |
| `maintenance` | [maintenance](#maintenance) | part wear | class defaults | n |

- First-person arms = WFLib's `wflib:models/arms/player_arms.glb` (generated here) ([internal/RIG_ROADMAP](../internal/RIG_ROADMAP.md) 'Animation authority and player arms'), never the gun's; material `extras.textureSlot` in a weapon model => load error.
- Magazine: seated one at `mag_socket` (reload with none seated, or clip driving `magazine_drop`: the incoming one). Modelled => its model seated there; else the gun's own nodes, shown / hidden by `hide` + `magazineRender`.
- `mag_drop` (optional; rest = `mag_socket` frame, same parent): seated modelled magazine drawn here while the clip drives `magazine_drop` and its scale > 0.

### Semantic rig

- Gun, attachment and magazine models: node `extras.mineassaultRole: "<role>"`, e.g. `{"name":"BarrelEnd.007","extras":{"mineassaultRole":"muzzle"}}`. Model without roles => load error. Rigs on both sides via `Content.semanticRigs()`; every pack glTF in the handshake hash.
- Singleton roles once per model. Repeatable interfaces: `extras.mineassaultInterface: "<id>"` per member; optic = `sight_eye` + `sight_lens`, rail = `rail_start` + `rail_end`, fixed slot = one `mount_socket`, belt path point = one `belt_guide` (ID `belt_guide_<n>`, path order n). Role repeated within one ID FORBIDDEN. Node names: authoring / render slot / diagnostics only, never role aliases.
- Interface ID: fixed slot => slot key (`sight`, `barrel`); rail slot => the slot's `rail` value (gun: `rails` entry; attachment: its own model's `rail_start` + `rail_end`, e.g. riser / AK side rail mount).
- Placement: `parent socket x scale(child.metresPerUnit / parent.metresPerUnit) x inverse(child mount)`, every render context. `hostUnits` child => scale 1. Rail attachment needs `mount_end`: footprint `mount -> mount_end`. `Mount.notch` = rail position, 10 mm steps.
- Shot exit: deepest fitted semantic `barrel`-slot part or suppressor with `muzzle`; else the gun's `muzzle`. Drives shot origin, zeroing, muzzle effects.
- Requirements:
  | trigger | roles |
  |---|---|
  | gun | `root`, `muzzle`, `breech`, `grip_right` |
  | magazine feed | `mag_socket` |
  | belt feed | `belt_feed` (oriented when a magazine has `belt`), `belt_box_socket` |
  | one-piece belt accepted | `belt_exit` (origin at the port, X = belt leaving, Z = cartridge axis) |
  | `belt_guide` | belt feed |
  | gun | `sight_rear`, `sight_front` (iron line; eye = cheek point projected on it) |
  | `pose.hold: shoulder` | `butt` (THE shoulder-contact node: rear end of the stock; first person pocket + third person seat) |
  | `bipod: true` | `bipod`, `bipod_left_contact`, `bipod_right_contact` |
  | attachment `slot: bipod` | `mount`, `bipod` (hinge: X = swing axis, Z = splay axis), `bipod_leg_left`, `bipod_leg_right` (moving subtrees, rest = stowed), both contacts under the legs |
  | internal `perRound` | `load_socket` + operation `single_round_load` |
  | accepted calibre has a spent case (link) | `eject` (+X = case exit direction; on the port face: case starts 0.02 m behind it along -X, mouth to `muzzle`) |
  | each fixed / rail slot | matching `mount_socket` / rail pair |
  | rail without `eye` | `cheek` |
  | `cheek_end` | `cheek`, same parent, >= 10 mm apart |
  | `sight_leaf` | `ads.ladder`; `sight_rear` its child |
  | magazine, attachment | `root`, `mount` |
  | optic channel | `sight_eye` (meshless) + `sight_lens` (lens mesh) interface |
  | `magnifier.channel` | `magnifier` + `magnifier_up` |
  | `chamber_seat` (optional) | `muzzle` ahead along its `-Z`; not a child of `bolt` / `slide` / `charging_handle` |
  | `extractor` (optional) | `cylinder` |
  | `rotor` (optional) | a `windup` trigger |
- `operations` (capability only, no timing): `pump` -> `pump`, `pump_grab`; `charging_handle` -> `charging_handle`, `charging_grab`; `bolt` -> `bolt`; `bolt_manipulation` -> `bolt`, `bolt_grab`; `single_round_load` -> `load_socket`; `slide` -> `slide`; `trigger` -> `trigger`; `selector` -> `selector`. Authored role => operation must be declared.
- Frames: every role finite, invertible, uniform scale, orthogonal, non-mirrored (`sight_lens` exempt from uniform / orthogonal). `-Z` follows: `breech -> muzzle`, `sight_rear -> sight_front`, `sight_eye -> sight_lens`, `rail_start -> rail_end`, `mount -> mount_end`, `mount -> muzzle`.
- Posed roles (`grip_right`, `grip_left`, `mag_socket`, `muzzle`, `eject`, `mount_socket`, `rail_start`, `rail_end`) under a hideable node (`hide`, round / shell nodes, `magazineRender` / placement `hide`) => error: scale 0 collapses them onto that node.
- Validated in the rest pose, used in the reference pose (`aim` end, else `idle` start): keep frames that relate to each other (bore, irons, cheek, sockets) on one rigid parent.
- ADS: eye frame (iron: line at the cheek point; optic: `sight_eye` line, depth per Eye relief) at the camera, upright.
- Eye relief (`EyeRelief`): PiP => `eyeRelief` behind `sight_lens`; non-PiP => cheek point, >= 100 mm behind the glass (raised rail magnifier: 80 mm behind its body). Reach: 60 mm behind .. 165 mm ahead of the cheek point (off-rail optic: + 30 mm around its own eye), >= 20 mm behind the sight body. `Mount.relief` x 5 mm back, attachment screen eye dot (tune op `RELIEF`). No `cheek` => `sight_eye`.
- Cheek point: `cheek`; + `cheek_end` => `cheek` + `GunState.cheek` x 10 mm toward `cheek_end`, `floor(length / 10) + 1` notches; per gun item, attachment screen cheek marker (tune op `CHEEK`).
- `laser` (gun or attachment) => >= 1 `laser` interface frame (beam -Z); frames without `laser` => error.
- Bipod attachment (`slot: bipod`, fixed gun slot `bipod`, `hostUnits`): legs swing about `bipod` X by 90 deg, splay 12 deg (left -, right +), smoothstep over 0.5 s (`Bipods`); seated => each leg stretched along itself x[0.75, 1.75] so its contact lands on the seat surface, nearer => swung short of 90 deg; gun with one fitted => BIPOD rest allowed, gun `bipod: true` + clip unchanged.
- `flashlight`: gun => >= 1 `flashlight` interface frame (beam -Z, cookie up +Y); attachment => those frames, none => `mount`. Frames without `flashlight` => error.
- Retired fields are unknown fields (load error): `viewmodel`, `ads.aimNode` / `heightOverBore`, `pose.ads`, `pose.hip.gripNode`, slot `node` / `transform` / `height` / `cant`, placement `node` / `transform` / `aimNode` / `aimOffset` / `aimRotate`, rail `start` / `end` / `length` / `height`, `magazineRender.transforms`, sight `aimNode` / `lensNode` / `height`, attachment `mount`; pack `mineassault.anchors`.
- Magazine: gun `mag_socket` + modelled magazine without `mount` => link error. Seated magazine drawn until the server swaps it.
- Hands: `grip_right` / `grip_left` = hand frames (reusable motion assets), first + third person; absent `grip_left` => viewmodel rest (first person), authored body pose (third person).
- `chamber_seat`: meshless frame at the chambered round's rim centre on the bore, axes = `root` (`-Z` to the muzzle). `closed` / `manual` gun without `roundNodes`: WFLib cartridge, or the fired case, drawn there while `bolt` / `slide` / `charging_handle` sits > 3 mm back of its reference pose (the furthest of them, along the bore); rides back to the `eject` frame's depth (at least a case length), leaves there on `cycle` / `unjam`, and the next round comes up from `mag_socket` on the forward stroke. Not while `held_round` shows. `loadStartEmpty` places its round on this frame (over `held_round` `mineassaultChamberRim`).
- Port presentation (first person; gun with `chamber_seat` and `eject`; no pack fields): around the strokes of a hand-worked action (`charge`, `cycle`, `unjam`, reloads, `unload`, inspects; internal loads: while open) the drawn gun and arms move up to 20 cm and turn up to 50 deg so the port faces the eye, eased in before the stroke and out after it, per the action's own clips. Port side = `eject` off the bore (`slide` gun: upward). A move (or a smaller one) is drawn only where, judged on the clip's own arms over the whole action, it puts no more arm, receiver cover or screen cover in the view than no move and shows the round better; else none (many guns). None while it already faces the eye, while firing, aiming, sprinting or rested on a deployed bipod; never nearer the eye than 8 cm. View only: shots, crosshair, timing, lasers and weapon lights unchanged. Client `portPresentation` (0..1, default 0 = off, `config/mineassault/client.toml`).
- `rotor`: barrel cluster moving node, origin on its axis (local Z); `extras.mineassaultBarrels` (int >= 2, req): turns `rpm / barrels` per min at full `windup` spin, drawn <= 0.4 barrel pitch per frame (faster reads still / backwards). Others' guns: full from the first shot seen, coasts `spinDown` s after the last.
- `extractor`: revolver ejector (rod + star) moving node, child of `cylinder`; `loadStart` / `unload` with something to eject (fired cases; `unload` with no `round` channel: live rounds too): out 23 mm along `cylinder` +Z over the 0.066 s before `ejectDelay`, held 0.067 s, home 0.067 s later; every chamber rides the star (live cartridges drop back with it).
- Elbows (first person, optional): `elbow_right` / `elbow_left` = points, reference pose, clips never move them. Present => elbow toward it, hand axis may lean it <= 30 deg (`ArmViewPose.HINT_CONE`), inconclusive hand axis => onto it; `pose.arms` elbow range unused. Absent => hand axis leads within `pose.arms`. Motion `pole_*` channel wins over both.
- Audit: `python3 tools/verify_baked_assets.py content/client --out build/semantic-rigs.json --gate`; same rules as the Java loader except link-time `eject`.
- Legacy MW / TACZ packs: `tools/ma.py canonicalize` bakes these frames ([internal/CONTENT](../internal/CONTENT.md)).

### Optic channels

Canonical optic frames use the semantic role contract. Put `sight_eye` on a meshless frame node and `sight_lens` on the lens surface mesh node, with the same `mineassaultInterface` string ID on the pair. `sight.channels` in the attachment definition lists channel settings in cycle order, with each `id` matching one interface. Each channel has `zoom` and may set `pip`, `reticle`, `reticleSize`, `reticleColor`, and `misalignment: [yaw, pitch]`; it inherits the attachment sight's zeros, eye relief, mask, and defaults. Each eye's local `-Z` is the view direction and `+Y` is reticle up. The selected eye frame drives ADS orientation and the paired lens frame identifies the physical window. `misalignment` is a persistent angular offset in degrees (right, up), at most ±0.25° per axis. Recoil flex is shared with prediction and server zeroing. Channels on one fitted attachment share its zero index.

- `display` transforms (MW order): hand/ground/frame `T(translate) S(0.1 scale) Ry(-y) Rx(-x) Rz(-z)` in the arm / cell frame; gui = posed bounding sphere fitted to the cell, then `gui`. Frame unit, blocks: arm 0.9375 (player model scale), ground 1, item frame 0.5 => real-size gun: scale = `real / (length * 0.1 * unit)`. First person uses the `thirdPerson` scale (1 = 0.09375 m per model unit).
- Body box (gui fit, dropped gear, parked-part hiding): boxes connected to the largest.

### Round and case models
- Round node (`roundNodes`) without children: WFLib cartridge of the round filling it, fired chamber: its case. WFLib models are metres, base at the origin, nose +Z => the node carries rotation 180 deg about Y and scale `1 / metresPerUnit`. Node with children: its own meshes, live and fired alike. Internal feed: GUI, ground, frame and other idle item renders draw the childless nodes' rounds and cases too.
- `held_round` draws a variant when it can place one (loading: the incoming; inspect: the chambered, else the top fed; `unload`: the top fed): with `mineassaultRoundBase` / `Nose` (rim -> tip; children hidden), or without children (origin = rim, nose `-Z`, model units; the node's own rotation / scale unused, motions overwrite them). Exception: non-cylinder gun with a childless round node => that node's pose carried by `held_round`'s motion.

### feed (exactly one key)
| key | value |
|---|---|
| `magazine` | `{accepts: "#<ns>:<tag>" \| RL[]}`; magazines with `feed: box` |
| `belt` | `{accepts: "#<ns>:<tag>" \| RL[]}`; magazines with `feed: belt` |
| `energy` | `{accepts: "#<ns>:<tag>" \| RL[] items, perShot: int >= 0, perSecond: int >= 0, round: RL?}`; one swappable cell, units read / drained through `EnergySources` (built in: NeoForge item energy). `perShot` per round launched, `perSecond` while a held delivery emits; `round` = what a shot delivery launches (needs `perShot`). `action` `open` only (default) |
| `fluid` | as `energy` + `fluids: "#<ns>:<tag>"?` (vanilla fluid tag; absent = any); mB through `FluidSources` (built in: NeoForge item fluid handler that drains per mB; buckets refused); `spray` sprays the canister's fluid |
| `internal` | `{capacity: int >= 1, calibres: RL[] non-empty, perRound: bool = true, cylinder: bool = false}`; tube / cylinder / launcher (`capacity: 1`). `cylinder`: fired cases stay chambered (round nodes past the live count drawn as cases), dumped from `eject` at `loadStart` + `ejectDelay` / `unload` + `ejectDelay` (state cleared then, not before 8 ticks; `unload` allowed with only cases left) |

- `#<ns>:<tag>` = `mineassault/<ns>/tags/<tag>.json` in some pack, read with the defs (never a vanilla item tag). Missing tag, cycle, or member not an item def => load error. Feed: every member (tag or RL[]) a magazine def.
- `action: closed` => +1 chamber.
- Cell feeds: `perShot` / `perSecond` both 0 => load error. Reload = swap for the inventory cell with the most units (more than the seated one), `reloadEmpty` / `reloadTactical` timing; unload = cell out. `accepts` members are any items (not magazine defs). Cell not drawn yet.

### recoil
Physics, built at link (`aim.RecoilPhysics`; calibration + sources: memory `ma-recoil-physics`): impulse `J = (m_p + k C) v` of the gun's reference round (default variant of its first calibre; `v` after barrel length), device on the post-exit gas, mechanism force-time pulse, torque about the contact (butt / grip / mount) through a human spring => muzzle rise curve. Weapon share (shoulder 0.75, pistol 0.8, mounted 0.2) = weapon-only flip, drawn about the butt (hip; ADS view locked to the sights) or the wrist (`pistol`: no view lock); rest + residual climb = camera. Per shot x `J(round fired, fitted suppressor) / J_ref x sqrt(M_ref / loaded mass)`; then ads / posture / rest / fatigue / exo / grip factors (moving; `pistol` with the off hand busy = one-handed: more flip, slower return). Server recomputes.

| field | type | unit | default |
|---|---|---|---|
| `mechanism` | `manual revolver long_stroke short_stroke direct_gas delayed blowback short_recoil gas_pistol long_recoil balanced shifted_pulse recoilless` | force-time pulse | req |
| `device` | `bare flash_hider booster slant_comp ak74_brake brake big_brake suppressor` | built-in muzzle device; fitted attachment `device` / suppressor replaces | `bare` |
| `brace` | `shoulder pistol mounted` | human spring + contact | `pose.hold`, else rig `butt` => shoulder, else pistol; attachment `weapon` => shoulder, host mass 3.5 kg + attachment `massKg` |
| `character` | RL | `recoils` def: personality | none (physics only) |
| `feel` | float > 0 | factor on the built climb; escape hatch, prefer facts | 1 |
| `ads` | float >= 0 | factor while ADS | 1 |
| `kneel` | float >= 0 | factor | 0.75 |
| `prone` | `{pitch, yaw}` float >= 0 | factor; applied x1.3, <= 1; climb it + kneel / rest take off => camera punch (0.6 of it, render only) | 1 / 1 |
| `wander` | float >= 1 | yaw draws smooth-interpolated over this many shots; 1 = independent. Mid-knot spread narrows | 1 |
| `fatigue` | float >= 0 | factor `1 + fatigue * f` unbraced, `f` = WFWeight fatigue [0,1] (0 without WFWeight); server-checked | 1 |
| `firstShot` | `{extra: float >= -1, settle: float s > 0 = 0.6}` | factor `1 + extra * smoothstep(gap / settle)`, gap = s since previous shot (infinite after equip) | extra 0 |
| `rested` | float >= 0 | factor while RESTED (camera, lead, drift; server-checked) | 0.7 |
| `bipod` | float >= 0 | factor while BIPOD (as `rested`) | 0.4 |
| `visual` | visual | client viewmodel override; never reaches the shot | built from recoil velocity |

### recoils (character)
| field | type | unit | default |
|---|---|---|---|
| `shape` | `[[s, gain], ..]`, s strictly ascending | weapon transient over time, normalized to peak 1 (magnitude stays physics) | simulated |
| `drift` | `[[shot, x], ..]`, shot strictly ascending | settled yaw per shot index since the ring reset, x residual climb (+ = right); camera eases in, weapon leads | none |

- Shipped: pack `ma_recoil`: `ak ak_slant ak_balanced ar battle smg belt` (drift), `shotgun` (shape), `bolt pistol revolver amr launcher` (physics only). Converted packs: own `recoils/<gun>` = source pitch curve as `shape` (`tools/malib/recoilfacts.py`).

### recoil.visual
| field | type | unit | default |
|---|---|---|---|
| `kick` | `{gain, attack, decay, rise, max, tilt}` | gain m back per deg of standing unrested peak climb (posture / rest never shrink it; prone x1.25) >= 0; pulse `e^(-t/decay) - e^(-t/attack)` s, attack < decay (no overshoot => bursts hold back); rise = vertical share >= 0; max m >= 0; tilt = drawn muzzle-up deg per m back (aim unchanged). ADS keeps 0.3 back, 0.1 tilt | 0.02 / 0.006 / 0.08 / 0.25 / 0.08 / 50 |
| `roll` | `{gain, omega, zeta, jitter, max}` | gain deg per deg of peak climb >= 0; omega rad/s > 0; zeta (0,1); jitter [0,1]: per-shot weight `1 +- jitter`; max deg >= 0 | 1.44 / 22 / 0.35 / 0.4 / 4.8 |
| `shake` | `{gain, omega, zeta, max}` | camera roll, render only; gain deg per deg of peak climb >= 0; spring as `roll`; ADS keeps 0.1 | 0.8 / 125 / 0.12 / 2 |

- Missing key => default; unknown key => error.

- curve = `[{time: float s >= 0, value: [min, max] deg}]`, >= 1 key, time strictly ascending; per shot one uniform draw `u` per axis, offset(t) = piecewise-linear over `lerp(min, max, u)`; hold last key.

### zeros
float[] m (= blocks) >= 0, strictly ascending, non-empty; first step initial; default `[100, 200, ..., 800]`; `0` = no zero (launch along the sight line). Zero: shot direction solved so the WFLib path (drag, gravity, `motor` thrust) from the bore crosses the sight line at the range; bore = `breech` -> `muzzle` (fitted shot exit) seen from the active eye frame. Unreachable step => no correction.
- `ads.ladder` = calibration round (pack round or WFLib variant; preset speed x the weapon's `velocityFactor` x barrel-length factor, attachments / stats ignored). Gun irons only: step angle solved once on a level line for that round, fixed in the sight frame (no slope compensation; other rounds miss by their own drop); line turned about `sight_front` until muzzle `-z` = launch direction, `sight_rear` slid along its parent's +Y onto it (first person; leaf slider = its child). `sight_leaf` (tangent leaf; origin = hinge, X = hinge axis): leaf turned about its X instead, notch (`sight_rear`) on the line (exact circle / line intersection nearest rest).
- `ads.drum` (aperture star / drum; requires `ladder`, one turn per zero): `sight_leaf` turned that many deg about its X per step (origin = hub, X = turn axis); `sight_rear` NOT its child (fixed beside it, slid onto the line as above). Aperture holes = model geometry; step's line should fall inside its hole.

### rail
`{eye: float mm?, seat: float mm >= 0?}`; geometry = the rail interface (`rail_start` -> `rail_end`); notch k at `10 k` mm from `rail_start`, `floor(length / 10) + 1` notches.

Section REQUIRED (not validated): MIL-STD-1913, dovetail depth 5.6 mm, crest width 21.2 mm; `rail_start` / `rail_end` at mid depth (2.8 mm below crest). Rail attachment: clamp channel depth 5.6 mm, `mount` at its mid depth, x = channel centre (between the jaws' inner faces; levers / nuts on one side don't count). Other depths => fitted part floats / sinks by half the difference. Gap: shipped Sketchfab rails 6.25-7.0 mm, clamps 5.8-8.6 mm.

Non-1913 mounts (AK side dovetail, HK claw, proprietary) = same rail contract: line at the attachment `mount` seat; off-axis clamp offset (PSO-1 bracket) = in the attachment model, rail line shifted by it.

Gun-level only:
- `eye`: ADS eye plane along the rail from `start` (behind => < 0); replaces the cheek point for sights on the rail. Absent => cheek point (`cheek` required). Face limit: sight body rear `>= eye + 30` mm (`RAIL_FACE`); `eye` absent => frontmost of `cheek` / `cheek_end` on the rail axis.
- `seat`: default fit position (nearest fitting notch); absent => first fitting notch.

### slotDef
| field | type | default | req |
|---|---|---|---|
| `accepts` | RL[] attachment defs, non-empty | | y |
| `default` | RL in `accepts`, fitted when crafted (rail: first free notch) | none | n |
| `placement` | map attachment RL -> placement | {} | n |
| `rail` | rail name (gun: `rails` key; attachment: own model rail interface) | none | n |
| `excludes` | sibling slot key[]: those stay empty while this one is filled (either side declaring suffices; shared space, e.g. bottom rail vs underbarrel socket) | [] | n |
| `hide` | string[]: gun nodes hidden while anything is fitted (factory muzzle device) | [] | n |

placement: `{hide: string[], show: string[]}` = gun nodes while fitted (`show` beats gun `hide`; every context).
- Frame: parent `mount_socket` (rail: rail frame at the notch) x `S(child / parent metres-per-unit)` x `inverse(mount)`; slot cant = socket roll. Socket / rail nodes posed: nested under a moving part (`feed_cover`, `chamber`) => attachment rides it (`gun-edit reparent`).
- Rail slots: footprint `[notch * 10, + mount_end distance)` within the rail; attachments on one rail never overlap. Server-checked.
- Slot key `[a-z0-9_]{1,32}`. Kind keys `sight`, `barrel`, `grip`, `stock`, `laser`, `flashlight`, `slide`, `charm`, `skin`, `magnifier`, `mount`: attachment `slot` (its kind) must equal the key, or be `mount` (adapter). Any other key = extra mount point (default packs: `rail_<rail>`), accepts any kind. Kind behaviour follows the fitted attachment's kind, not the key: top-level `sight` kind, or uncanted `sight` kind reached only through `mount` kinds => no iron sight; `magnifier` kind (top-level or on `mount` kinds) magnifies those sights; `barrel` kind / suppressor = shot exit. Nesting depth <= 4.
- Rail frame `+Y` = out of the gun (attachment body side); bottom / side rails rolled about the rail axis.
- Fitted attachment with `grip_left` (vertical grip, launcher; first in slot order) replaces the gun's `grip_left`: rest hold + family motions retargeted onto it.

### animations
segment = `{clip: string, start: float s >= 0, end: float s >= start, speed: float > 0 = 1, reverse: bool = false}`.
- `clip` = glTF animation name in the gun `model`; `"*"` = every animation of the model on one timeline.
- Canonical (T1 reference packs): one glTF animation per action, named by its key (layer: `<layer>.<part>`); segment[] = consecutive windows of it, `0.05` s apart unless contiguous in the source; identical segment[] share a clip. `"*"` / clip played by actions with different windows: legacy imports only; load warns (`unclipped`), `ma.py canonicalize` splits.
- `start`/`end` = ascending clip-time bounds; `speed` = playback rate, 1 = real time. `reverse: true` plays from `end` to `start`; duration remains `(end - start) / speed`. `start == end` => static pose held `1 / speed` s. Time past the clip's last key holds the final playback frame.
- segment[] = played in order.
- `sprint` single segment only: `nodes: string[]` (non-empty, unique, in model) => override layer over the base on exactly these nodes, lerped in by eased sprint, faded out over 0.15 s while an action runs (MW enhanced sprint blend); absent => clip unused in first person (`WeaponPose` sprint turn). `phase: time | move = time`; `move` => clip clock = horizontal blocks moved sprinting on ground x 0.2 s (MW `SPRINT_LOOP`), wraps.
- Family motion `sprint` (`ma_motions_*`, motion channels `weapon` + hands; `tools/ma.py stalker-sprint`): fills a gun without its own `sprint` clip => `move` phase, mask = nodes the bound clip drives, hands follow its channels, `WeaponPose` sprint turn replaced by the clip. No family `sprint` (pistol, revolver) => turn only.

| action | when |
|---|---|
| `draw` | equip; first half: gun dropped below the screen's bottom edge at the current FOV (bounds incl. magazine + attachments), easing out; takedown mirrored => clip start needn't be off screen |
| `drawEmpty` | equip, nothing chambered; fallback `draw` |
| `idle` | loop / pose |
| `idleEmpty` | nothing chambered; fallback `idle` |
| `fire` | shot: mechanism cycle only (bolt, rounds, belt); overlays the base on the nodes it drives; kick = procedural |
| `fireLast` | shot emptying the gun; fallback `fire` |
| `reloadTactical` | magazine swap, round chambered |
| `reloadEmpty` | magazine swap, nothing chambered; absent + `charge` => `reloadTactical` then `charge`; else fallback `reloadTactical` |
| `loadStart`, `loadLoop`, `loadEnd` | internal: per round (`loadLoop` x n; absent => every round at end of `loadStart`; reload key again => `loadEnd` after the round in hand); magazine feed: insert into empty gun, then `charge` if the chamber is empty |
| `loadStartEmpty` | internal per-round load, chamber empty: replaces `loadStart`; its round chambered at its end (action opened, round in, closed by hand), the rest `loadLoop` (none left => `loadEnd`) |
| `beltFeed` | magazine feed: after the load / swap (before `charge`) when the incoming magazine holds rounds; swap / load clips then stop short of the belt (cover shut) |
| `beltFeedOpen` | `beltFeed` after `reloadTactical`, which leaves the cover open; fallback `beltFeed` |
| `charge` | charging handle after a load / swap leaving the chamber empty (`action` != open); reload timer = sum of the steps, state at the end; cycle key (`action` != manual): alone, chambered round thrown out + back to the inventory |
| `unload` | remove magazine / rounds |
| `unloadEmpty` | `unload`, boxed belt magazine seated with no rounds left; fallback `unload` |
| `cycle` | bolt / pump after shot (`action: manual`) |
| `modeSwitch` | fire mode change |
| `inspect` | inspect |
| `inspectEmpty` | fallback `inspect` |
| `inspectUnloaded` | inspect, magazine feed with none seated; fallback `inspectEmpty` > `inspect` |
| `inspectUnloadedEmpty` | `inspectUnloaded`, chamber empty; fallback `inspectUnloaded` |
| `magCheck` | mag-check key, idle, magazine feed with one seated, underbarrel not selected; readout at `commit` (none => end); else / no clip => readout at once |
| `aim` | ADS in; reversed out |
| `sprint` | sprint loop; layer with `nodes` |
| `beltLink` | co-op link, gunner side |
| `bipod` | additive over base + actions (delta from its first frame), scrubbed by deploy progress, stow reversed; one clip |
| `takedown` | unequip: plays before the next item draws; last frame held to the swap (no end fade); new item inert until it ends (both sides); TACZ conversion reverses `draw` |
| `takedownEmpty` | nothing chambered; fallback `takedown` |
| `reloadQuick` | coupled magazine flip; fallback `reloadEmpty` > `reloadTactical`; needs an accepted `coupled` magazine |
| `fireAds` | shot at ADS > 0.5; fallback `fire` |
| `fireLastAds` | last shot at ADS > 0.5; fallback `fireLast` > `fireAds` > `fire` |
| `unjam` | clear a stoppage (reload key while jammed); fallback `charge`, else 1.5 s base pose; closed / manual: chambered round lost, open: top feed round lost. First frame = jammed rest: `bolt` / `slide` / `charging_handle` held at least that far open while jammed |
| `barrelChange` | own quick-change barrel swap (barrel key; `maintenance.modularBarrel` only); none => base pose for `barrel.swap.self` |
| `service` | field part swap (service key); none => base pose for the part's `swap` |
| `stab` | bayonet thrust, played by a feature that provides melee behavior |
| `barrelAssist` | gunner side of a co-op barrel change; none => base pose for `barrel.swap.coop`; fire refused meanwhile |
| `selector` | fire-mode lever: additive like `bipod`, `fireModes[i]` at `i / (n-1)` of its length, moves 1 mode per `modeSwitch` length; one clip, needs 2+ `fireModes`. Rig selector data (below) wins: no clip |
| `switchIn` | underbarrel `weapon` only: host -> it armed; trigger, ADS, reload refused while it plays (client) |
| `switchOut` | underbarrel `weapon` only: it -> host armed |

### persistent animation layers

`layers` is a map of named state layers. A motion is one `{clip, start, end, speed}` segment. `enter` and `exit` play once; `loop` repeats for as long as the activation remains active. A layer may define any combination of these motions, but needs `enter` or `loop`.

| field | meaning |
|---|---|
| `activation` | `trigger_held` or `alt_trigger_held` (lifecycle above; alternate trigger is first person); `trigger_progress`: `loop` only, scrubbed by the owner's trigger readiness 0..1 (`pull` / `charge` fraction, `windup` spin; first person; `pull` also drives the `trigger` blade) |
| `blend` | `additive` applies pose delta relative to the loop motion's first frame (or enter/exit if no loop); `override` overlays the current pose |
| `fadeIn`, `fadeOut` | Optional seconds for layer weight transitions; default 0 |

The activation transition plays `enter`, then `loop`; release plays `exit`, then removes the layer. With no `exit`, a configured `fadeOut` fades the loop layer out before removal. Layers run independently from one-shot `animations` such as `fire`, `mag_remove`, and `charge`. At most eight layers may be declared per gun.

### reusable motion assets

- Gun segment `clip: "@motion/<motion id>"`: that motion bound on this gun (any family; window inside its `start .. end + tail`; last segment ending at its `end` => its `tail`); part channels whose role the gun lacks skipped (pistol `slide` on a rifle). Mixes families per action / segment: SR-2 `reloadEmpty` = pistol mag swap + AK `charge`.
- Def `motions/<path>.json`: `{family: RL, action, model: RL, clip, start >= 0, end > start, speed > 0, cuts: float[]?, commit: s?, tail: s >= 0?, lever: [from, to]?, stock: [from, to]?, reverse: bool?, framed: bool?, swap: s?, belt: {held: [from, to], drawn: [from, to]?}?}`; `swap` (clip s): one-piece reload's old magazine out of view, the incoming one and its rounds shown from here (absent: from `commit`); `belt.drawn` (`to <= held.from`): old belt lifted off the tray and back to its box, on the tray before, then `held` lays the new one; `framed`: clip places the gun for the viewer => no automatic port presentation; `belt.held` (clip s, `start <= from < to <= end`): belt lead hangs from the box (no box: not drawn) before `from`, rides the off hand, lies in the tray from `to`; clip time => `reverse` runs it tray -> hand -> box (`beltRemove`); `unload` / `reloadTactical` without `belt.drawn`: in the tray before `from`, dragged tray -> box mouth to `to`, then hangs from the box, hidden with a stowed (scale 0) box; right-fed gun (`belt_feed` X toward +X) on `beltFeed` / `beltFeedOpen` / `beltRemove`: off hand mirrored across the bore plane over `held` +- 0.3 s, over the receiver, gun rolled 22 deg (motions authored left-fed) (spec `source.belt {lead, actions, lift}`: measured from the source clip's own belt; `lift` = unload actions); `cuts` strictly ascending in `(start, end)` => segment[] `start -> cuts -> end` (`<action>.<i>` sounds); `reverse` => last segment first, each backward; excludes `commit`/`tail`. `commit` (gun `commit` actions only, `0 < commit <= duration`) => gun `commit` for that action unless the gun authors one. `tail`: clip keyed to `end + tail * speed`; action ends at `end`, then the clip plays on while the base fades in over `tail` s (default fade 0.15 s) => a window cut before the source settles ends without a snap. `lever` (clip s; `draw` / `takedown` / `modeSwitch`, there centred): selector lever turns in it: `draw` safe -> mode, `takedown` mode -> safe (`mineassaultSafe`), `modeSwitch` detent -> detent. `stock` (clip s; `draw` / `takedown`): every `mineassaultStow` node folded -> open over it in `draw`, open -> folded in `takedown`; off hand on `stock_grab` meanwhile (role absent => as keyed). Gun `animationFamily` -> family fallback, merged into the gun's animations at link (server timing included); exact gun clip wins. Generated with the asset: `tools/ma.py motion-extract <spec>`; spec `reversed: {action: source}` => def on the source's GLB with `reverse` (takedown = draw backward, as TACZ conversion).
- Motion GLB (`canonicalFrame: "mineassault-v2"`; `extras.mineassaultMotionNormalization` = source forward/up + row-major `sourceToCanonicalMatrix`; translations metres):
  | node | contract |
  |---|---|
  | `mineassaultMotionChannel: weapon` | top-level identity; posed = pivot (`grip_right`) frame relative to the reference pose (source idle; default first frame) => a window starting mid-action starts offset; unkeyed => parts-only motion (hands optional): gun + hands left to the base (fire overlays the parts only) |
  | `mineassaultMotionChannel: hand_right` / `hand_left` | identity weapon children; posed = hand goal in the moving pivot frame |
  | `mineassaultMotionChannel: <part>` | identity weapon child; posed = source part offset from its rest (translation m in weapon axes = rest-origin displacement, rotation about it; scale absolute, 0 = hidden) => target node with the part role, rest = origin role frame; `extras.mineassaultMotionOrigin` `[x, y, z]` = source rotation centre (pivot frame, m), required when the motion has the part's grab contact |
  | `mineassaultMotionContact: <role>` | weapon children at rest = contact at the reference pose relative to its pivot; `grip_right` at origin |

  | part channel | target role | origin role | grab contact |
  |---|---|---|---|
  | `charging_handle` | `charging_handle` | `charging_handle` | `charging_grab` |
  | `bolt` | `bolt` | `bolt` | `bolt_grab` |
  | `trigger` | `trigger` | `trigger` | |
  | `pump` | `pump` | `pump` | `pump_grab` |
  | `chamber` | `chamber` (origin at its hinge) | `chamber` | `chamber_grab` (rest = `grip_left`'s frame; a fitted grip's hold moves both) |
  | `cover` | `feed_cover` (origin at its hinge) | `feed_cover` | `cover_grab` |
  | `cylinder` | `cylinder` (origin on its axis) | `cylinder` | |
  | `hammer` | `hammer` (origin at its pin) | `hammer` | |
  | `slide` | `slide` | `slide` | |
  | `stock` | `stock` (rest = extended; absent => skipped) | `stock` | |
  | `barrel` | `barrel` (rest = seated; absent => skipped) | `barrel` | `barrel_grab` |
  | `sight` | `sight_fold` (origin at its hinge, rest = raised) | `sight_fold` | |
  | `round` | `held_round` (hidden unless a sampled clip keys `round`) | `load_socket` | `load_socket` (carried) |
  | `magazine` | `mag_socket` | `mag_socket` | |
  | `magazine_drop` | `mag_drop` | `mag_socket` | |
  | `mag_release` | `mag_release` | `mag_release` | `mag_release_grab` |
  | `forward_assist` | `forward_assist` | `forward_assist` | `forward_assist_grab` |
- `under:`-prefixed contact / part channel (underbarrel `weapon.animationFamily` motions): role of the armed underbarrel's model, resolved at its mount (rest frames); weapon + hands bind on the host, parts on the underbarrel's model. Host contacts unprefixed (`grip_right` = pivot).
- Part target node: TRS, never `matrix` (GemRender: matrix node = fixed => bind error).
- Part target role node `extras.mineassaultTravel` > 0: target translation x factor (short receiver: source bolt stroke exits the cover); riding hand follows; hold detection on the source stroke.
- Part target role node `extras.mineassaultStop` > 0, m: target translation length <= it, after `mineassaultTravel` (forend meets the receiver: source pump overshoot clipped).
- `cylinder` node `extras.mineassaultIndex` (deg, != 0): drum turned `index x` fed rounds about its +Z (critically damped, settles ~0.25 s, no overshoot; `loadLoop`: last fed round turned off the gate over the first 0.3 s, minimum jerk), on top of any `cylinder` channel. Round node count k rests at `-(k + 1) x index` => next shot at the bore, next load (`load_socket`) one step past it. `+ mineassaultUnloadTurn` (s >= 0): `unload` turns the drum back one step over 0.3 s from then (last fed round to the gate); its round node hidden once the `round` channel shows, the rest at the count commit.
- `load_socket` node `extras.mineassaultInsertDepth` (m > 0; needs `breech`): front-loaded tube, seated round base this far behind the socket toward the breech. Bound `round` keys, base within 0.06 m of the bore line (none at 0.12): base eased onto it + swing off the bore removed (roll kept) over the last 0.12 m before the socket, locked inside; hand within 0.1 m of the round's axis takes the same correction.
- Tube port gate: `load_gate` node (moving; origin on its rear hinge, local X = hinge axis) `extras.mineassaultLift` (rad, != 0) + `mineassaultMouth` (front edge, local units); `load_socket` = seated round just inside the mouth on the tube axis; `held_round` `extras.mineassaultRoundBase` / `mineassaultRoundNose` (rim / tip centres, local units), `mineassaultChamberRim` (chambered rim = closed bolt face on the bore, local units; `loadStartEmpty` requires it; `breech` = bore line end, not the chamber). Gate turned `lift x push` about X: push = shown held round's overlap with the port (one round length behind the mouth along the tube, full at 0.004 m), axis midpoint <= 0.02 m off the tube axis (none at 0.04); 0 once the rim passes the mouth; drawn push falls <= 1 / 0.08 s. `gun-edit gate` writes all. Bound motions of a gated gun:
  - `round` run slid along the tube: deepest rim = seated rim, held there after it (no spring back); run shown through the last key (loop tail, next round) takes the key-0 run's slide. `loadStartEmpty`: run eased to 0.05 m off the ejection port (`eject` +X), seated alignment, by its last 0.15 s, then pushed in onto the open `bolt` face (rim = chamber rim + bolt travel); after the hand lets go it rides the bolt face home, hidden once travel <= 0.002 m; carrying fist 0.045 m out of the port, 0.01 m sideways, stopped 0.015 m off the port wall, forearm tipped >= 80 deg, release >= 0.25 s backing 0.08 m out of the port at mid ease; gate not pushed.
  - Hand carrying the round (source mean < 0.15 m): fist end = rim + 0.012 m toward the tip + 0.02 m out of the port (bore -> socket) + 0.03 m sideways away from the hip eye; thumb onto the rim over the last 0.03 m before the mouth, then held at the mouth plane; forearm tipped out of the gun (below); onto it ending as it appears (shown at key 0: held from key 0), off it from its last key; ease max(0.1 s, offset / 0.6 m/s), clip time.
  - `loadStart` / `loadStartEmpty` / `loadLoop` / `loadEnd`: gun + hands moved (-0.03, 0.02, 0.1) m (gun axes, toward the eye along the line to the port), in over `loadStart`, out over `loadEnd`.
  - Left fist within 0.06 m of `grip_left` / `pump_grab` (none at 0.12): gun roll about the bore `phi` kept as `20 deg tanh(phi / 20 deg)`, rest turns the fist back round the bore; forearm (fist -> elbow) tipped to leave the gun's radial plane >= 60 deg as that turn grows (full at 10 deg) and through `loadStart` / `loadStartEmpty` / `loadLoop` / `loadEnd` (0.15 s in / out).
  - First person: arm twist x (1 - release), release in over 0.3 s of `loadStart` / `loadStartEmpty`, 1 through `loadLoop`, out over 0.35 s of `loadEnd`: fists roll with the forearm (no wrist; source wrist roll crossing a half turn wound a whole-arm turn).
- Selector data: `selector` node `extras.mineassaultDetents` (deg per `fireModes` entry, count must match; single mode only with `mineassaultSafe`) + `mineassaultSelectorAxis` (local unit) + `mineassaultPaddles` (lever tips a hand works, local units; empty => lever turns, no hand) => procedural lever + mode switch, no clips; family `modeSwitch` without `lever` skipped at link; `mineassaultSafe` (deg, detent scale): safe position, only with a `lever` motion; operation `selector` => `modeSwitch` 0.4 s when unanimated. Lever: detent by fractional mode, still for the first 0.35 of a step, turns over the next 0.3. Hand: paddle right of the bore => right hand, left => left hand, left paddle <= 0.08 m from the trigger fist => trigger thumb tap (0.015 m); side hand > 0.15 m away => other hand if <= 0.15 m, else no hand; nearest wins (ambidextrous); in over 0.35, rides the paddle through the drag, out; fist end 0.03 m short. Left shoulder: worked unmirrored by that arm (`rightWork` / `leftWork`).
- Magazine well: target `mag_socket` `extras.mineassaultWellDepth` (m, lips -> well bottom) => while hinge travel (no hinge: whole displacement; hinge: along socket `-Y`) <= depth and the key joins a seated one without clearing the well, `magazine` / `magazine_drop` keep that travel only along `-Y` (no roll / yaw / side drift; a magazine stowed back near the well stays free); source pose back over the next 0.02 m, blend rate <= 1 / 0.1 s. `+ mineassaultWellHinge` (socket axes, m; magazine front lug, AK rock-in) => also the source turn about socket `X` through it, hinge travel smoothstepped in over the first 0.15 rad of that turn (lug never driven through its ledge); absent => straight slide. Absent depth => source pose. `gun-edit well` measures both.
- `mag_socket` `extras.mineassaultMagTurnRate` (deg/s, > 0): `magazine` / `magazine_drop` turn capped at it, forward then backward pass over shown keys (seated / hidden keys exact). Long magazine carried by the hand (Bizon helical: source AK 530 deg/s flick).
- Folding stock: node `extras.mineassaultStow` = `{move: [x, y, z]?, turn: deg?, axis: [x, y, z]?, span: [from, to]?}`; model rests open; folded = local TRS `* T(move) * R(axis, turn)` (node-local units); `span` = share of the fold it moves in (default `[0, 1]`); nestable (butt plate on arm). `stock_grab` frame under it. `draw` / `takedown` with a `stock` window: `ma_motions_stock` `stock_tactical` (thumb safety), `stock_lever_tactical` (AK lever), `stock_plain_tactical` (none), borrowed per gun via `animations` `@motion/` clips. Authoring: gun-edit `stow` / `stow-open` / `butt-plate`.
- Part grab contacts (`bolt_grab`, `cover_grab`, `charging_grab`, `pump_grab`, `chamber_grab`, `barrel_grab`, `mag_release_grab`, `forward_assist_grab`) optional on the target: missing role => that contact skipped, no pin.
- Magazine hold: target `mag_socket` `extras.mineassaultMagBase` (seated floor plate centre, socket axes, m; `gun-edit mag-base`) + source `magazine` / `magazine_drop` channel `extras.mineassaultMotionMagBase` (same, pivot axes; `motion extract`) => hand within 0.10 m (full at 0.04) of the source lips -> base segment rides the target mag once the source mag is off its socket (5 -> 30 mm); seated => contact retarget; hold point past half the segment moves by `target - source` base (curved / short magazines). Either absent => off.
- Safety apart from the selector: role `safety`, rest = fire, `extras.mineassaultPress` = on safe; share = `lever` of `draw` / `takedown`.
- Magazine release: `mag_release` node `extras.mineassaultPress` `{move: [x, y, z]}` (button) and / or `{turn: deg, axis: [x, y, z]}` (lever), local units / axes => generated release track, authored `mag_release` channel ignored: pressed over 0.15 s before each seated host magazine leaves, held until it is 0.012 m out, let go over 0.1 s; hand nearest `mag_release_grab` (else the node) within 0.12 m nudged <= 0.015 m (<= 0.4 of the gap) onto it.
- Charge (`charge` action) pull: handle rider's peak = end of its run within 0.98 of max travel (held back; release-only clip: its back plateau); contact = first key up to it with a source hand within 0.05 m of the handle, else its closest within 0.12 m, >= 0.1 s before the peak. Hand locked to the target grab from contact through the peak (source offset clamped to 0.07 m). Clip starting with the handle back (bolt release, G36 / M14 / SMG) => `charging_handle` + `bolt` at rest until contact, eased to the peak pose.
- Trigger-hand pull: source pulling hand = left, target `charging_grab` right of the weapon origin (> 0.01 m) and <= 0.015 m ahead of `grip_right` (bullpup, L85) => right hand reaches it over 0.25 s, locked contact -> peak, back over 0.25 s; contact >= 0.25 s into the clip (handle + bolt at rest until then); left hand held at its key-0 pose for the clip. `charging_handle` / `bolt` `extras.mineassaultTriggerPull: true` => same, right handle ahead of the trigger (SCAR right knob); left handle => support hand (user 2026-12-06). No `charging_handle` rider => `bolt` rider (`bolt_grab`) pulled. `bolt` / `charging_handle` `extras.mineassaultSupportPull: true` => every window the source's right hand works that handle (keys it moves, +-0.25 s reach): left hand rides the grab, right hand held at its key-0 pose for the clip (left-side bolt: BA50).
- Target: `mineassaultMotionTarget: weapon` (node the motion poses) + `hand_right` / `hand_left` as its direct children; contacts = semantic roles (`mineassaultMotionContact` only in motion assets). Every source contact needed. Canonical model basis.
- Bind (`MotionBinding`, source keys, no resampling): gun = `P' W P'^-1 base`, `P'` = target pivot at the idle pose. Hand position = source goal + `sum w_k (K'_k - K_k)`, `w_k ~ 1/d_k^4` over source contacts => a hand on a contact stays on the target's contact; hands follow the gun. Hand rotation = `q_src * nlerp_k(w_k, q_k^-1 q'_k)`, grip contacts (hand frames) else identity: hand-local offset => same turn in the gun frame, starting on the target grip's orientation; a hand on a bolt keeps its authored turn. Grab contacts ride their part's offset on both sides (part hidden => rest). Pin: part moving (+-1 key; still gaps <= 0.25 s merged) => nearest hand (mean < 0.12 m) keeps its nearest-key offset to the target grab contact, held (TACZ kar98 hand trails its bolt up to 86 mm) until 0.12 m or, part not turned > 0.2 rad in the run (spring-return handle), offset change > 0.6 m/s; carried part (grab == origin) rides that hand before the pin.
- Hand frame (hand channels, `grip_right` / `grip_left` roles and contacts): origin = player-arm wrist goal = fist end (`arm_{side}_fist`); `+Y` forearm -> fist; `X` / `Z` = vanilla arm cube axes. From MW / TACZ arm models: `ArmModel x rot(ARM_MAP)` at arm-model local `(10, 0, 0)` px, orthonormalized `+Y` exact (TACZ arm nodes sheared 4.7 deg). MW / CoD `j_wrist` sits ~10 cm behind: never a hand channel. First-person forearm takes the frame's roll (axis swung onto the solved forearm). Grip node, else arm models' hand frames (pack clips move them; motion contacts only bind motions), else motion contacts, else viewmodel rest. Active channel overrides the grip goal by clip weight (slerped); gun pose untouched. Magazine ownership: operation events.

### A3 launcher motions
`python3 tools/ma.py a3-hud a3_launchers [rpg|gl]` = `tools/a3_dump` (untracked, `tools/a3` `dump`) -> `malib/a3_hud.py` -> `build/a3_launchers/<family>.glb` + def -> `motion.write` => `ma_motions_{rpg,gl}`. Spec `malib/specs/a3_launchers.json`: `map` (action -> clip), `families.<f>.a3` (`animations`, `actions`, `contacts`, `parts`). Overrides `stalker-sprint` output for `rpg` / `break` => run `a3-hud` last.
`python3 tools/ma.py keyed <spec>` (`malib/keyed.py`): no donor clip; spec `keyed` = hand / part / weapon keys on the target gun's own geometry (metres) -> `build/keyed/<f>.glb` -> `motion.write`; `reuse` = donor family defs re-familied. `keyed.under` `{model, def, socket}` = reference launcher, its roles as points / contacts / orients `under:<role>`. Key 3rd element `stop` = no velocity through the key: needed where a hand starts carrying a part (else hand leads, bound part follows it off path). Hand key `on` + `swivel: true`: position rides the part, rotation does not. Spec `belts.<action>: [from, to]` (clip s) = `belt.held`; `splits.<new action>: [source action, at]` = one clip cut into two defs (`reloadTactical` + `magInTactical`). `ma_motions_lmg:lahti` (`lahti_family`): top magazine, crank = `charging_handle` turned about its axle (facts `spec.partPivots`), rod + bolt = `bolt`. Literal gun sounds (no foley pack): spec `sounds.<key>` = sound object.
`python3 tools/ma.py sound-atoms`: referenced family-pack handling sounds split at dead silence (< -90 dB >= 50 ms, atoms < 80 ms merged; shot sounds never); `DIP` sequences (no silence) at the trough before each onset; `ma_sounds_stalker` at its hiss floor (+6 dB), lead dropped, onsets compressed to end by the next key / action end (>= 0.1 s apart), multi-variant events -> takes -> sample-exact `<rel>.a<k>.ogg` + pack `atoms.json` spans; gun / attachment `weapon` keys `<action>` / `<action>.<i>` -> `<action>.<i>.<k>` by action time; unreferenced monolith dropped. Reversed / clipless actions keep the monolith. Rerun after any foley / def regen (`wfap ma add` does).
- FK: non-root stored translation ignored; root bones (`weapon` / `launcher` / `camera`) `y += pelvis_y - stand pelvis` (kneel gesture bodies); view = eye midpoint x head; hand = wrist + 0.085 m along the forearm, roll constant (cancels in the binding).
- `align` {fade}: gesture start / end hand holds re-seated on the family reference hold (off it by 0.04-0.2 m).
- A3 clips carry no part motion: `carry` (round rides a hand `pick` -> `insert`, hidden before), `hinge` (`chamber` 52 deg) = donor TACZ / STALKER amplitude on A3 hand events (`animations.<a>.events`).

| family | A3 source | kept |
|---|---|---|
| `rpg` | draw / takedown = launcher raise / lower x2; sprint = `AmovPercMevaSlowWlnrDf`; loadStart = `LauncherMagazineReloadStand` (== Kneel); inspect / inspectEmpty = idle `G01` / `G02` sway (`AinvPerc*` rejected: left hand leaves the tube, 148-179 deg roll) | no idle / aim / fire clip in A3 (none before) |
| `gl` | rifle raise / lower x2, `AmovPercMevaSlowWrflDf`, `GestureReloadMXUGL`, `AidlPercMstpSrasWrflDnon_G01` [0, 3] s (`G04` weapon check rejected: gun out of view 4 s) | no per-round loadStart (single shell) |

### sounds
sound = `{event: RL, volume: float = 1, pitch: float = 1, pitchRandom: float >= 0 = 0, range: float blocks > 0 = 16, delay: float s >= 0 = 0}`; WFLib gain curve over `range` (WFLib `docs/audio.md`); `event` in some pack's `sounds.json`. Pitch per play `pitch + u * pitchRandom`, `u` uniform [0,1).

| key | when |
|---|---|
| `fire` | shot; start fades this shooter's oldest `fire` chain sound past 1 live (gun has `fireTail`) / 3 |
| `fireSuppressed` | shot, suppressed (`suppressor` fitted or `flash` `suppressed`); fallback `fire` |
| `fireDistant` | shot, listener beyond `fire.range`; suppressed => none. Every unsuppressed shot also plays WFLib's `Report` of its calibre (thump, far report, echo; 300-2000 blocks) |
| `fireLast` | last shot; fallback `fire` |
| `fire3p` | shot, listener != shooter within `fire.range` (`fire` chain's); fallback `fire` chain |
| `fireSuppressed3p` | same, suppressed; fallback `fireSuppressed` > `fire3p` > `fire` |
| `fireTail` | in place of the `Report`'s echo; each shot, not suppressed; start stops this gun's previous tail |
| `casing` | spent case's first contact (shot for `action` open/closed, `cycle` start for `manual`); case not drawn => shooter feet after `delay` |
| `holster` | unequip (own gun only) |
| `hit`, `hitHead`, `kill` | shooter only: server-confirmed hit / headshot / kill, strongest per tick; `hitHead` fallback `hit`; `kill` absent => hit chain |
| `dryFire` | trigger, empty |
| `jam` | trigger, jammed; fallback `dryFire` |
| `lockSeeking` | shooter only: every 6 ticks while a `guided` lock seeks; absent => built-in `mineassault:lock.seeking` |
| `lockLocked` | shooter only: every 3 ticks while LOCKED; absent => built-in `mineassault:lock.locked` |
| `sprintLoop` | looped while sprinting grounded, not aiming (others' too); stops ~0.15 s after |
| `gearDraw` | gun drawn (heavy rustle; draw only) |
| `gearWalk` | per 2.2 blocks walked grounded, not sprinting / sneaking |
| `heldLoop` | every 10 ticks a held delivery emits (everyone in range, shooter too) |
| `spinUp`, `spinDown` | `windup` trigger pressed / released (others' too) |
| `aimIn`, `aimOut` | ADS entered / left (others' too) |
| `magSeated` | magazine seated: `commit` point of `reloadTactical` / `reloadQuick` / `magInTactical`, else the clip's end; `reloadTactical` with a `magInTactical` clip and no `commit` => that step's |
| `magSeatedEmpty` | same for `reloadEmpty` / `magInEmpty` (chamber still empty) |
| `<action>` | start of action `<action>`, clip or not |
| `<action>.<i>` | start of segment `i` (0-based) of a segment[] action; `fireLast` too (Garand clip ping) |
| `<action>.<i>.<k>` | atom `k` (0.., contiguous) of segment `i`, `delay` from the segment start; `ma.py sound-atoms` writes them |
| `<action>.<i>.t<j>.<k>` | atom `k` of take `j` (both 0.., contiguous); one random take per play, all its atoms; `delay` from segment `i` start (may pass the segment end) |

Event keys (`sprintLoop`, `gearDraw`, `gearWalk`, `aimIn`, `aimOut`, `magSeated`, `magSeatedEmpty`, `modeSwitch` = action key, built-in only while absent) absent => built-in `mineassault:gun.*` by class from the def id namespace (`ma_pistols`/`ma_revolvers` pistol, `ma_smgs` smg, `ma_snipers`/`ma_bolt` sniper, `ma_shotguns` shotgun, `ma_lmgs`/`ma_gpmg` mg, belt feed => belt, `ma_launch` none, else rifle; `gun.mode.*` variant by gun path prefix first: ak, galil, mp5, g36, ppsh, m14, vss, mp7, aug, ump, scar, mac; then class pistol/smg/ar(rifle)/m14(sniper)/generic; `poly`, `uzi` unassigned). Mute: `volume` 0.

Case landing: `casing.<surface>` > built-in `mineassault:gun.casing.<set>.<surface>` (set from the gun's first calibre: pistol kind 9mm; rifle kind: bullet >= 12 mm 127mm, case >= 64 mm 338, bullet < 6.5 mm 556mm, else 762mm; autocannon / tank 127mm; shotshell shotgun; grenade `gun.casing.m209`, `_quiet` on dirt / grass / mud / water) > plain `casing` (no built-in set, e.g. rocket calibre). Plain `casing` of a gun with a built-in set is ignored.

### mechanics

delivery (`type` first):

| `type` | fields | behaviour |
|---|---|---|
| `round` | | WFLib round / rocket per shot |
| `guided` | [guided](#guided) | lock-on launcher; gun-level only; needs `feed.internal` |
| `beam` | `dps: float > 0` (req), `range: float > 0 = 64` blocks, `color: "#rrggbb" = #ff3020` | held: hitscan from the muzzle each tick, `dps / 20` laser damage to the first entity |
| `spray` | `cone: deg (0, 90) = 6`, `count: int >= 1 = 1`, `dps: float >= 0 = 0`, `ignite: normal / phosphorus / thermite?` | held: `count` WFLib spray parcels/tick of the canister fluid (physics + contact effects = the fluid's spray payload), heading scattered by `cone`; each entity reached takes `dps / 20` once per tick (`ignite`: fire damage + set burning, lingering fire where it lands, parcels burning; else acid) |

Held deliveries (`beam`, `spray`): need `feed.energy` / `feed.fluid` (`spray`: fluid) with `perSecond` > 0, trigger `instant` / `windup`, no volley; drain `perSecond / 20` per tick, stop dry; sound `heldLoop` from the shooter every 10 ticks emitting (author >= 0.5 s).

trigger (`type` first):

| `type` | fields | behaviour |
|---|---|---|
| `instant` | | fires on the press |
| `pull` | `time: s > 0` (req) | double-action pull: held `time` s, then fires; released earlier => no shot; each shot needs a new pull |
| `charge` | `time: s > 0` (req), `min: [0, 1) = 0`, `overcharge: s >= time, 0 = never`, `damageMin: [0, 1] = 1`, `velocityMin: [0, 1] = 1` | release fires at charge `min(held / time, 1)`; under `min` => none; held `overcharge` s => fires; damage / muzzle speed `xMin -> 1` over `min -> 1` |
| `windup` | `spinUp: s > 0` (req), `spinDown: s > 0 = spinUp` | spin 0..1 rises held, falls released; fires only at 1 |

- Server times every trigger from the owner's press (`TriggerInput`, clock-checked like shots): a shot before `time` / full spin => `TRIGGER` refusal.
- Mode object: `{mode (req), volley: int [1, 16] = 1, delivery?, trigger?}`; `volley` = rounds one shot launches together (one per round of feed, same instant: double barrel); absent fields = the gun's. `burst` mode: `burst` shots, each a volley.
- `altFire`: `{feature: RL}` (must be in `features`; `GunFeature.alt`) or `{volley: int [1, 16] = 1, delivery?, trigger?}` (one shot per press, no burst / auto; absent fields = the current mode's), without switching. Alt-fire key (default mouse 5).
- One hand (`oneHand`, default: pistol brace): grip key (default unbound) toggles it; support hand off the gun (first + third person). Cone x 1.6 (`brace: pistol`) / x 2.5; recoil scale x 1.6 / x 2.5, flip return x 1.8 / x 3, yaw x 1.3 / x 1.8; sway x 1.3 / x 1.8; ADS refused unless `brace: pistol`. Off hand busy + `brace: pistol` = one-handed too, toggle or not; the off-hand item stays in the hand.
- Two-handed gun: off-hand item slung (kept in its slot, not drawn, not usable); swapping such a gun into the off hand refused.
- Shield (`wflib:riot_shield`) in the off hand + one-handed gun: hold right click = raised, tap = ADS; lowered while the support hand works.

### features
`"features": {"<ns>:<id>": <config>}` on guns and armour: code extensions registered by mods in `mineassault:features` (`PackFeature`: `codec`, `targets` gun / armor) before packs load. Unknown id, wrong target, config not decoding => load error. Hooks (server): gun `launch` (replaces the delivery's launch), `shot`, `held` (replaces held emission), `alt`; armour `tick` (worn), `hurt` (incoming damage before armour).

### guided
| field | type | unit | default | req |
|---|---|---|---|---|
| `seeker` | `infrared` / `optical` / `active_radar` | WFLib `SeekerMode`; lock band: THERMAL (infrared, optical), RADAR (active_radar) | | y |
| `missile` | RL / inline | WFLib `MissilePresets` id (flies the preset's own stages), or inline airframe | | y |
| `lockTime` | float > 0 | s of valid ticks on one target => LOCKED | 2.5 | n |
| `lockCone` | float (0, 90] | deg half-angle about the sight line | 4 | n |
| `lockRange` | float > 0 | blocks; also unguided aim distance, active radar range | 512 | n |
| `lockGrace` | float >= 0 | s out of the gate tolerated: progress frozen, then reset | 0.5 | n |
| `requireLock` | bool | false => unlocked shot flies unguided (to `lockRange` along the sight line) | true | n |
| `minSignature` | float >= 0 | WFLib `SignatureProviders` value in the lock band; player 0.05, drone 0.3, running CombinedAssault engine ~1 | 0.1 | n |
| `targets` | `any` / `vehicles` / `air` | vehicles = non-living; air = airborne, >= 3 blocks over the motion-blocking heightmap | `any` | n |
| `decoyChance` | float [0, 1] | seduction per flare salvo | 0.9 | n |
| `seekerFov` | float (0, 180] | deg missile seeker half-angle after launch | 30 | n |
| `launchSpeed` | float >= 0 | m/s off the tube along the sight line, + carrier velocity | 25 | n |

inline = `{model: RL = wflib:guided_rocket, warhead: RL = wflib:standard, speed: m/s > 0 (req), accel: m/s^2 = 200, burn: s = 3, drag: 1/m = 0, maxG: g = 20, gSpeed: m/s = 50, proximity: blocks = 0, impactDamage: HP = 0, blast: {size: blocks = 0 (warhead's own), breaksBlocks: bool = true}, health: HP = 10}`. Flight: `air_launch` (unpowered drop) -> `direct`; burnt out => guided glide, `v -= drag v^2` per tick (v blocks/tick); full `maxG` from `gSpeed`, `(v / gSpeed)^2` below.
- Preset / inline `warhead` / `model` unknown after common setup => load error.
- Lock (server): ADS, hands free. Candidate: in the gate, not riding, not the shooter's vehicle, band signature >= `minSignature`, `targets`, line of sight (occluding block, WFLib `SightBlocker`; unloaded chunk on the path: never loaded, ray below its worldgen surface => blocked). Held target kept, else smallest off-axis angle. Item / slot change, ADS off, shot => reset.
- Fire: `requireLock` && !LOCKED => refused, round kept. Else WFLib missile from the eye along the sight line, designated on the lock (none unlocked); round def = the tube's ammunition only (flight from `missile`).
- `decoyChance`: flares come in salvos; per-flare rolls compound (`1 - (1 - p)^n`: 3 flares at 0.9 => 0.999) and WFLib's per-flare race depends on the target's signature. One roll per salvo keeps p per countermeasure use; salvo = decoys first seen by that missile within 1 s of the salvo's first.

### maintenance
Gun `maintenance` / family def `maintenance`; precedence gun > family > class. Server config `durability` (default on, synced) off => no wear (shots, rain, swim, barrel heat wear), worn parts and suppressors act new; parts and swaps unchanged.

| field | type | unit | default | req |
|---|---|---|---|---|
| `class` | class key | roles + default `wear` | derived (below) | n |
| `wear` | float >= 0 | dp points per shot | class x `fragility` | n |
| `fragility` | float > 0 | manufacturing tolerance: x default `wear`, `rainRate`, `swimRate`, cleanliness loss; < 1 tolerant (Soviet / Warsaw-bloc 0.7), > 1 fragile (9x39 SP-5/SP-6 line 1.5) | 1 | n |
| `rainRate`, `swimRate` | float >= 0 | points per s: hotbar / off-hand gun in rain at the eye / in water; applied once per s | 0.004 / 0.05 | n |
| `barrelType` | string | extra barrel group suffix (integral-suppressor barrel: `suppressed`); absent => `barrel.type` => `quick_<type path>`, else none | none | n |
| `modularBarrel` | bool | barrel field-replaceable (spare-barrel change, needs `barrel.type`) | `barrel.type` present | n |
| `parts` | map role -> `{dp: float > 0 = 100, weight: float >= 0, swap: float s >= 0, curve: {ok: (0,1] = 0.6, max: [0,1] = 0.5, k: > 0 = 2}}` | role must be in the class; gun level only outside a multi-member family; one level per family | role defaults | n |

| role | weight | swap s | low condition |
|---|---:|---:|---|
| `barrel` | 1 | `barrel.swap.self` | condition `= 1 - BarrelState.wear`; point => `wear += 1/dp`; `barrel.wear.spread` / `.jam` |
| `bolt_group` | 3 | 5 | jam |
| `gas_system` | 2 | 6 | jam |
| `spring` | 2 | 3 | jam |
| `trigger_group` | 1 | 6 | misfire |

| class | roles (B Bg Tg Sp Gs) | wear | barrel ref mm | derived when (first match) |
|---|---|---:|---:|---|
| `none` | | 0 | | `disposable` or `guided` |
| `launcher` | B Tg | 0.05 | 1000 | `flash: launcher` |
| `revolver` | B Bg Tg | 0.012 | 114 | `feed.internal` + `action: open` + `flash: pistol` |
| `pistol` | B Bg Tg Sp | 0.024 | 114 | operation `slide` |
| `pump_shotgun` | B Bg Tg | 0.02 | 500 | `manual` + operation `pump` |
| `bolt_action` | B Bg Tg | 0.02 | 610 | `manual`, internal feed |
| `bolt_action_am` | B Bg Tg Sp | 0.04 | 610 | `manual`, magazine feed |
| `auto_shotgun` | all | 0.03 | 500 | `flash: shotgun` |
| `belt_mg` | all | 0.012 | 508 | `flash: mg` + `feed.belt` |
| `lmg` | all | 0.016 | 508 | `flash: mg` |
| `smg` | B Bg Tg Sp | 0.018 | 250 | `flash: pistol` |
| `semi_am` | all | 0.04 | 610 | `flash: sniper` |
| `rifle_gas` | all | 0.024 | 508 | else |
| `pistol_gas`, `rifle_blowback` | all / B Bg Tg Sp | 0.024 | 114 / 508 | authored only |
| `semi_am_recoil` | B Bg Tg Sp | 0.04 | 610 | authored only |
| `belt_mg_recoil`, `belt_mg_blowback` | B Bg Tg Sp | 0.012 | 508 | authored only |

- Per shot: `acc += wear`; each whole point -> role `pick(serial, points)` (seeded, weights) => client + server agree; `serial` assigned by the server on the gun's first inventory tick.
- Shot: misfire roll (`trigger_group` curve) first => click, nothing consumed, ack `MISFIRE`, burst / auto stops until the trigger is pressed again. Jam = `1 - (1 - heat jam)(1 - prod(1 - curve(c)))` over `bolt_group` / `gas_system` / `spring`; `action: manual` never.
- Rifle gas tuning: bolt group below `ok` after ~5000 rounds (`0.4 * 100 * 9 / 3 / 0.024`).
- Field swap (key `service`, default `;`): host weapon, off hand empty, lowest-condition non-barrel part with a better part item of its key in the inventory; `swap` s (authored `service` clip wins), cancelled like a reload; exchange: spare item takes the fitted dp. Barrel: `modularBarrel` => spare-barrel change, else workshop only. Receiver: no part, no wear. Underbarrel weapons: no wear.
- Cleanliness: second counter per non-barrel part (`PartWear.dirt`, 0 clean .. 1 dirty) and per suppressor (`Mount.dirt`), absent = clean. Loss: shot `0.0013` x role share, rain `0.001` / s, swimming `0.05` / s (only while the gun is in a wet hotbar / off-hand slot), x `fragility`. Role shot / wet share: bolt_group 1 / 0.7, gas_system 1.5 / 0.4, trigger_group 0.4 / 1.2, spring 0.3 / 0.5; barrel none. Suppressor: 2x a part's shot loss.
- Failure: part chance `1 - (1 - dpCurve(condition)) * (1 - CLEAN(clean))`, `CLEAN` = `{ok 0.5, max 0.35, k 2}`; same outcome per role as wear (jam roles stop, `trigger_group` clicks). Suppressor effective condition `dpCondition * (1 - 0.5 * dirt)`.
- Clean (key `clean`, default `'`): host weapon, off hand empty, a `mineassault:cleaning_kit` in the inventory (24 uses, 1 per cleaning), something cleaner-able; 8 s, cancelled like a reload; plays the `service` clip. Every part and suppressor cleaned down to its wear: `dirt = min(dirt, 1 - dpCondition)`. Part / suppressor items keep `mineassault:dirt` through swaps and removal. Server `durability` off => no fouling or fouling failures.
- Part item ids: `<family ns>:part/<family path>/<role>`; barrel `mineassault:part/<barrel group>/barrel/<calibre path>_<length>` (family-independent), calibre = `feed.internal.calibres[0]` / first accepted magazine's, length = `barrelLength / class ref`: `< 0.75` short, `> 1.15` long, else standard. `mineassault:dp` component = dp left (absent => full). Icons: non-barrel `mineassault:item/part/<role>/<family path>.png` (32x32, GAMMA art + source pill label, `tools/part_icons.py`), else `<role>/_generic`. Barrel items: the gun's extracted barrel glTF `<gun model stem>_barrel.glb` beside its model (`tools/barrel_models.py`; entity model, part = first member with a file, `wflib:spare_barrel` = first gun of its `barrel.type`), else flat `item/part/barrel`.

## Family
| field | type | unit | default | req |
|---|---|---|---|---|
| `name` | string | part item name prefix | | y |
| `members` | gun RL[] | non-empty, unique; each gun in <= 1 family; other pack => `requires` | | y |
| `maintenance` | [maintenance](#maintenance) | members' defaults | none | n |

- Gun in no family => own family (id = gun id, name = gun item name).
- Family id shares the def id space. Shipped: pack `ma_families` (namespace `ma_parts`), generated by `tools/gun_families.py` (table there; `--count` = part item census).
- Barrel group = interface by class + suffix: pistol (`pistol`, `pistol_gas`), `revolver`, `smg`, `rifle` (gas, blowback), `bolt` (+ AM), `semi_am` (+ recoil), `pump`, `shotgun`, `mg` (belt, LMG), `launcher_<gun>` (own tube); `_<barrelType>` or `_quick_<barrel.type>` appended. Equal group + calibre + length => one item across families.
- `/reload` changing the part item id set => restart required.

### cycle
| field | type | unit | default | req |
|---|---|---|---|---|
| `rpm` | `{semi?, auto?, burst?: float > 0}` | rounds/min per fire mode; key must be in `fireModes` | `rpm` | n |
| `heat` | float in (-0.75, 3] | rate fraction gained at `barrel.max` temperature, linear from ambient | 0 | n |
| `load` | float >= 0 | rate fraction lost per 100 rounds on the feed (belt weight) | 0 | n |
| `jitter` | float in [0, 1) | per-shot uniform +- rate fraction, drawn on the shot seed | 0 | n |
| `lead` | `{rpm: float > 0, shots: int >= 2 = 2}` | `auto` string's first `shots` at `rpm` (AN-94); needs `auto` in `fireModes` | none | n |

- Rate of the gap after a shot = `mode rpm * attachments * clamp(1 + heat*hot - load*rounds/100, 0.25, 4) * (1 + jitter*u)`, `u` in [-1, 1) from the shot seed => client + server agree; server gates cadence on the previous shot's gap (shortest gap while just equipped) and the rate budget on the shortest possible gap.
- String (`lead`): gap > 1.2 plain intervals since the last shot => new string; both sides from shot times (no pull state sent).
- Heat reads the stored temperature (no cooling) => client / server differ by cooling over the latency (cadence tolerance 1e-3).
- Fire clip plays faster when its bolt cycle (0.066 s) exceeds the gap (<= 3x); else real speed.

### pose
| field | type | unit | default | req |
|---|---|---|---|---|
| `hip.offset` | vec3, each axis [-0.1, 0.1] | view m (+x right, +y up, +z back) added to the hip pocket; nothing at full ADS | [0, 0, 0] | n |
| `hold` | `pistol` / `shoulder` / `hip` | hip pocket; `hip`: grip at the hip in both persons, no ADS without an optic | body < 0.4 m and no `butt` => `pistol` | n |
| `arms` | `{elbowIn, elbowOut, twist: float > 0}` | first-person arm limits, deg: elbow bend direction toward / away from the body about the arm line (`elbowIn + elbowOut < 360`), forearm corkscrew either way (`< 180`; past it the whole arm rolls) | 60 / 150 / 120 | n |

- Client override `config/mineassault/pose_overrides.json`: `{"<gun id>": {"hip": {"offset": [x, y, z]}}}`, each present field over the pack's; out of bounds => clamped + warned; read at startup + resource reload. Written by the tuner: `/ma pose [on|off]`, `hip <x> <y> <z>`, `relief <m>|clear`, `nudge <x|y|z|relief> <d>`, `step <m>`, `reset`, `print` (click copies the gun's `"pose"` snippet); keys `pose_axis` / `pose_plus` / `pose_minus` (unbound). Dev environment or permission 2.
- Hip placement: a shouldered gun seats its rear body behind and right of the eye; a pistol places `grip_right` at the forward hand pocket, then turns about the right shoulder. `pose.hip.offset` corrects an individual gun.
- Left shoulder: none on the `rpg` set (any view; right shoulder only).
- First-person left shoulder (left step, AHF `StanceState.shoulder` w): gun moved rigidly to the mirror of its rest pose about the bore plane (hip; through `breech`, model X normal) -> active sight's eye frame (ADS, by ADS weight; full ADS = right-shoulder sight picture), never reflected (sights, PiP, decals intact), dipped 0.35 m at w 0.5; input motion (sway, aim lag, recoil, inertia) carried, not mirrored. w > 0.5: arms = exact mirror of the right-shoulder solve about the same plane (hand on contact h -> drawn gun's mirror of h); weapon-frame motion mirrored, mechanisms carried rigidly (bolt / charging handle travel unmirrored), magazine / dropped magazine / held round mirrored about their rest, blended to rigid by the right arm's work share below (en-bloc clip, held round ride its hand); grip_right hand on a bolt / charging handle not left of the bore => right arm works it unmirrored, left hand holds the grip, gun motion pinned about the grip (any view); never in a gated tube load (`load_gate`: loadStart / loadStartEmpty / loadLoop / loadEnd = plain mirror; loadStartEmpty round hidden from port push to bolt face: mirrored port = solid side); grip_left hand working a bolt / charging handle grab > 1 cm left of the bore (source hand < 0.12 m of the grab, span touching a part run) off its grip => left arm works it unmirrored, right arm holds its goal (any view; 0.25 s ease, hold leads 0.4 s); a keyed hand within 4 cm of a part (part channel grab / part, `belt_guide`) carried onto the drawn part (side parts: else 2|x| off). Gap: hand rotation stays mirrored on side parts.
- Client debug: set `debugNodes = true` in `config/mineassault/client.toml`, or toggle `/ma pose nodes [on|off]` in a dev world / with permission 2. Every gun, attachment, and separate magazine node is drawn as a screen-space cross; sight, socket, grip, hip pivot, and butt points are labelled. The overlay reports visible node count, pocket/pivot/butt coordinates in metres, and the node closest to the screen centre.

### pose sets
`assets/<ns>/animations/<path>.glb`, id `<ns>:<path>`; AHF animation GLB (AHF `docs/DESIGN.md` "Animation files"; Bedrock / TACZ player-animation JSON: bake with AHF `tools/bedrock2glb`). Loaded both sides from pack files at construction: server rig == client render.
- Required clips: `hold_upper`, `hold_lower`. Optional: AHF `GunPoses.select` / `fallback` / `onceClip` names (absent => fallback chain; no `lie*` => procedural prone; no fire/reload clip => none).
- Added over every clip (AHF `GunPoses.adjust`): body turned to the head yaw, legs turned back to the body yaw (planted; step on turn), 35 % of the pitch on the waist bend, the rest on head + arms; lying: pitch down drawn <= 20 deg. Author clips facing forward, level.
- Hands: grip IK onto `grip_right` / `grip_left` (elbow hinge, no forearm twist); faded out over 8 ticks into a `*reload*` one-shot, back in at its end => reload clips own the hands.
- Left shoulder: left step only, never lean (AHF `StanceState.shoulder`: 0 right .. 1 left, eased 8 ticks, mirror above 0.5; not strafing, not sprinting) selects `<upper>_mirror` where present (same pose, gun on the left shoulder, hands swapped: fade 8 ticks; fire one-shots `*_fire_upper_mirror`); absent => the unmirrored clip. Clip key `stride_rate` (default 1): loop turns per vanilla limb cycle (strafe / back / crouch loops cover more ground per cycle than the MC stride). Gun motions (draw, reload, cycle, ...) on the left shoulder: weapon-frame motion mirrored, hands swapped as above. Lying: `lie_move_back` / `_left` / `_right` by walk direction, fallback `lie_move`.
- Third-person seat (client; soft lag 0.35 s hip / 0.15 s ADS; motion other than idle / fire => clip pose; server rig = clip pose):
  - hip: `butt` -> shoulder pocket of the gun's shoulder (<= 0.12 m); no `butt` => clip pose; `hold: hip` => `grip_right` at the hip, `butt` ignored.
  - ADS: gun moved across the active sight's line onto the head's gun-side eye (butt depth kept, <= 0.4 m); head pitched 14 deg down, rolled 12 deg to the gun side (`butt` only).
- Clip `extras.ahf.fade_in` (ticks): one-shot fade-in, else 8; clip changes crossfade 8 ticks (AHF `RenderPose`).
- Load error: not a GLB; no `animations`; required clip missing; names colliding ignoring case; node outside AHF's bone / bend nodes; non-LINEAR interpolation; missing `extras.ahf`.
- `ns` = mod id => load error: built-ins (`mineassault:*`) never overridden; a gun opts into a pack set by id.
- One id per install (two packs => load error). Gun in another pack => `requires`.
- In pack `sha256` (handshake): pose drift => refused.

## Attachment
| field | type | unit | default | req |
|---|---|---|---|---|
| `slot` | slot name | | | y |
| `modifiers` | map stat -> `{addend: float = 0, percent: float = 0, multiplier: float = 1}` | | {} | n |
| `sight` | `{zoom: float >= 1 [] non-empty, pip: bool = false, reticle: RL .png?, reticleSize: float MOA > 0 = 60 (PiP: fill), reticleZoom: float >= 1?, reticleColor: #rrggbb = #ffffff, collimated: bool = true (non-PiP), zeros: zeros, eyeRelief: float > 0?, mask: RL .png?, sensors: (nvg \| thermal) [] unique = [], daylight: bool = true, nvgCompatible: bool = false, fullscreen: bool = false (pip), rangefinder: {mode: passive \| active, maxRange: m > 0 = 1500, screen: {at: [x, y, z], height: > 0, color: #rrggbb}?}?, channels: [{id, zoom, pip?, reticle?, reticleSize?, reticleZoom?, reticleColor?, collimated?, misalignment?}] non-empty}` | `channels`: one per model optic interface (`id`); per-channel settings override these defaults. PiP `zoom`: vs the surrounding view (world ADS / hold zoom included; 1 => seamless); key `O` steps the list, Ctrl + wheel adjusts continuously within its min..max. PiP field stop = lens radius / `eyeRelief` (absent: eye -> lens): eye nearer => same image + black ring, farther => lens rim cuts it. PiP: `reticle` fills the picture square unless `reticleSize` (MOA, image width in the world: first focal plane; + `reticleZoom` => second focal plane, true at that magnification; narrower than the picture => fills it, outside the image transparent); `reticleColor` = load error; `mask` (`pip` only) fills the picture square over the reticle, under the eye-box shadow. `sensors` (`pip` only): PiP picture modes cycled off -> listed (key `sight_sensor`); `daylight` false: no off, first listed by default, per fitted mount (`Mount.sensor`), WFLib sight chains. `nvg` = WFLib intensifier. `fullscreen`: active sight draws its picture over the whole screen (black frame, status labels); fire mode / sensor / zoom keys unchanged. Worn night vision down (WFLib NVG) => PiP refuses ADS (client + server) unless `nvgCompatible`; non-PiP unaffected. `rangefinder`: key `rangefind` => camera ray along the aim (first block / pickable entity) shown 5 s in the sight (PiP picture; non-PiP: window plane, needs `reticle`); `screen` (model units, faces +Z) shows the last reading instead; `active` => mount zero := reading (whole m) until a zero step key (=> step 0) | none | n |
| `magnifier` | `{zoom: float >= 1, folded: transform}` \| `{channel: id}` | `magnifier` slot: flipped up => x `zoom` on an upright gun-level non-PiP `sight`; down => `folded` after the placement (role `magnifier` present, rest = raised: that node only, clamp stays). `channel` (sight attachment, integrated): that channel listed only while up, the others only while down; roles `magnifier` (moving node, rest = folded) + `magnifier_up` (its raised pose, same parent); channel `sight_eye` / `sight_lens` children of `magnifier`. Flip = hinge `identity -> folded` / `rest -> magnifier_up` (screw about its own axis) under the left hand | none | n |
| `rear` | float | body reach behind `mount` (rail face limit); mm, `hostUnits` => model units | 0 | n |
| `hostUnits` | bool | model authored in the parent's model space (TACZ): model unit = parent's | false | n |
| `laser` | `{color: #rrggbb, range: float m > 0 = 128}` | visible laser from every `laser` interface frame along its -Z: beam to the first block / entity hit, dot on it; 1P + held 3P | none | n |
| `flashlight` | `{color: #rrggbb = #fff4e6, range: m > 0 = 48, intensity: > 0 = 500, inner: deg (0,89) = min(6, outer), outer: deg (0,89) = 22, cookie: RL .png = gemrender:textures/light/flashlight.png, ir: bool = false}` | weapon light: GemRender shadowed spot along each `flashlight` frame's -Z (none => `mount`) while the gun's light is on (key `light`, default `\`, server-checked, on the gun stack => others see it); `intensity` ~ E 1 at `sqrt(intensity)` m; `inner > outer` => load error; every non-`ir` weapon light also throws a dim, wide, shadowed spill around its beam (68 deg half angle, 30% of `intensity`, near-field softened, <= 24 m; client option `flashlightSpill`); `ir` => GemRender IR light: only night vision / IR sensors see it; an attachment (or gun) with both `laser` and `flashlight` is a combined unit: the `light` key steps laser -> flashlight -> both (other lasers stay always-on, other lights on / off) | slot `flashlight` => all defaults, else none | n |
| `slots` | map slot -> slotDef (no `rail`) | nested (piggyback, offset mount) | {} | n |
| `suppressor` | bool | | false | n |
| `durability` | `{dp: float > 0 = 1000, wear: float >= 0 = 0.25}` | suppressor only (else load error): `wear` dp per shot through it; condition `c = 1 - used / dp`: `c < 0.6` => `fireDistant` heard to `range * (0.6 - c) / 0.6`, `c < 0.3` => muzzle flash, `c = 0` => unsuppressed (stays fitted). dp on the mount, `mineassault:dp` on the item when removed | suppressor => defaults | n |
| `hideFlash` | bool | | false | n |
| `device` | gun `recoil.device` key | recoil behaviour while fitted | `suppressor: true` => `suppressor`, else none | n |
| `weapon` | [weapon](#weapon) | underbarrel weapon fired from this attachment's `muzzle` | none | n |
| `massKg` | float >= 0 | | 0 | n |
| `centerOfMass` | vec3 | metres in attachment-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |

- Stats: `rpm`, `damage`, `velocity`, `spread`, `pattern` (round pellet pattern in degrees), `recoilPitch`, `recoilYaw`, `adsTime`, `durability` (part wear per shot / value, value floored 0.01); over the whole mounted tree.
- Sight list (ADS cycle order): iron (no gun-level `sight` fitted, or no mounted `sight` at all) first, then every mounted `sight` depth first, slots in the table order above. Never empty. Eye = channel `sight_eye` through the mount chain.
- Non-PiP reticle: collimated (image centre = sight axis at infinity), `reticleSize` = image width, object space (world zoom scales it on screen); `collimated: false` (prism, ACOG, any etched reticle) => image on the window plane, centred where the full-ADS sight axis meets it, `reticleSize` = width seen from that eye, fixed in the optic => parallax with eye offset, grows / shrinks with eye-to-window distance (`collimated` with `pip` = load error); drawn >= 16 px per 1080 px of window height; rgb x `reticleColor`, unlit; fades in over eased ADS 0.5..0.9. Window = `sight_lens` mesh bounds (mesh never drawn). No `reticle` => none.
- Built-in reticles `mineassault:textures/reticle/<name>.png` (MOA): `red_dot` / `green_dot` / `dot` (white) 8 (2 MOA dot), `holo` 80 (65 MOA ring), `acog` 400 (chevron = aim point, BDC stadia). Scope (black; strokes thickened for screens, mil-dot dots 0.36 mrad vs real 0.22): `mildot` / `mil_hash` / `mil_tree` / `german4` / `fine_cross` 412.5 (120 mrad), `pso1` 180.0 (50 Soviet thousandths).
- Eval `(base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)` over fitted attachments.

### weapon
Gun fields `feed` (`internal` only), `action` (default `open`), `rpm`, `burst`, `ballistics`, `spread`, `recoil`, `sounds`, `flash` (default `launcher`), `crosshair`, `smoke`, `ejectDelay`, `animations` (clips of the attachment's model), `ads.zeros` / `ads.ladder`; plus `fireMode` (one of `semi` / `auto` / `burst`, default `semi`). Model roles: `muzzle` required; optional `grab` (support hand during its actions), `pump_grab` (during `cycle`), `eject` (case exit), absent => `mount`; `grip_right` / `grip_left` (hands while armed, position; 0.3 s blend; no `grip_left` = launcher: left on the host's magazine, 55 mm below `mag_socket`, right through load / unload: `grab` + `eject` => barrel grab -> pouch -> breech, else pouch -> `muzzle`); `sight_rear` (aperture, child of its travel: parent +Y) + `sight_front` (requires `ads.ladder`). `grip_right` / sight roles without `weapon` => error; `grip_left` alone = host hold (vertical grip).
- Key `underbarrel` (default `,`) arms the first fitted attachment with a `weapon` (depth first, slot order) <-> the gun; on the gun stack => others see it. Armed: trigger, reload, unload, cycle act on its own rounds + chamber + bolt (stored on the mount); shot exit, flash, zeroing round = its; sight line (none of its own), ADS, stats of the gun's other attachments = the gun's.
- Zero: zero keys step `ads.zeros` (mount `zero`); `ads.ladder` as Gun (drawn gun turned about the eye), on the gun's selected sight line. `weapon` + `sight` on one attachment => load error.
- `sight_rear` + `sight_front`: armed => sight list = this line only. Line turned about `sight_front` until muzzle `-z` = ladder launch; aperture slid along its travel onto it (first person); eye at the gun's `cheek` depth.
- Actions: its clips on its model (first person; third person rest), timing as Gun; gun base pose held meanwhile.
- `animationFamily`: family motions fill actions it has no clip for (server timing too). Armed => host base = its `idle` / `aim` (ADS end = host reference pose: sight alignment), its actions play gun + hands on the host and `under:` parts on its model, `switchIn` / `switchOut` on (dis)arming, `draw` / `takedown` while armed; its own model's clips => host base held as long (`grab` touch as without); grip holds / launcher path off. Every gun accepting it needs the motions' host contacts + motion targets.
- `sight_fold` + `sight_stowed` (same parent; `sight_rear` / `sight_front` below `sight_fold`): unarmed and unkeyed by motion channel `sight` => `sight_stowed`.
- `held_round` (with `load_socket`, same parent): hidden unless a sampled motion keys `round`; drawn = round being loaded (`loadStart`), else its top round; WFLib cartridge base on the node, nose along its -Z.
- Underbarrel rounds: live cartridge only (no case model, no `chamber_seat`).
- Removing it returns its rounds; nothing armed then => the gun.

## Grenade
| field | type | unit | default | req |
|---|---|---|---|---|
| `model` | RL .glb | semantic rig: `root`, `grip_right` (fist end, +Y forearm -> fist), `pin` (ring; hidden once pulled), optional `spoon` (moving node at the hinge) + `spoon_released` (its released pose, same parent) | | y |
| `weight` | float > 0 | kg; throw speed `clamp(0.569 / sqrt(weight), 0.45, 1.1)` blocks/tick (0.4 kg => 18 m/s) | | y |
| `warhead` | RL | WFLib warhead (`wflib:frag_grenade`, `wflib:flashbang`, `mineassault:flashbang` (that + a stun on every mob that sees it; server config `flashbangStunSeconds`, default 5), `wflib:thermite`, `wflib:smoke/<dye>`, any registered) | | y |
| `fuse` | `"<n>s"` \| `"<n>t"` | from spoon release; seconds or ticks | | y |
| `sticky` | bool | first contact attaches (block, body; vehicles carry it) | false | n |
| `bounce` | float [0, 1] | normal restitution | 0.3 | n |
| `impactDetonation` | bool | first hard contact detonates | false | n |
| `size` | float >= 0 | warhead blast size; 0 = warhead default | 0 | n |
| `fragments` | int >= 0 | frag rays; 0 = warhead default (1500) | 0 | n |
| `stack` | int 1..64 | stack size | 4 | n |

- Hand (LMB = attack, RMB = use): LMB down = pin out, held = cocked, up = throw (spoon flies, fuse starts). RMB = pin out with the spoon held; RMB again = pin back; LMB = spoon off (fuse running in hand); next LMB = throw. Fuse out in hand => goes off there. Pin out => hotbar locked; switching anyway: spoon held => pin back, spoon off => dropped live; death => dropped live.
- Third-person body: built-in set `mineassault:grenade`: `aim_*` = cocked (LMB held), `reload_upper` / `lie_reload` = pin pull, `normal_fire_upper` / `aim_fire_upper` / `lie_*_fire` = throw from held / cocked.
- Thrown / dropped grenades draw the item model with `pin` and `spoon` hidden; a released spoon falls as the model's `spoon` subtree alone.
- Warhead behaviour: WFLib `docs/grenades.md`.
- Drone bomber racks take item tag `mineassault:drone_droppable` (static, `required: false`): shipped `ma_grenades` m67 / rgd5 / m84 / an_m14 / m18_*. Pack grenades join via a datapack tag. `weight` = payload mass.

## Armor
| field | type | unit | default | req |
|---|---|---|---|---|
| `slot` | `head` \| `chest` \| `legs` \| `feet` \| `insert` \| `carrier` \| `mask` \| `filter` | equipment slot; `insert` = plate / liner fitted into a garment's `inserts` pockets or a carrier's `armor` pouch: flat icon, no `model` / `skins` / `nvgMount` / `occupies` / `exo` / `inserts`; `carrier` / `mask` = WFLib worn gear, see [Carrier](#carrier) / [Mask](#mask); `filter` = see [Filter](#filter) | | y |
| `model` | modelRef | worn model, [armour frame](#armour-frame); also the GUI / ground / frame icon (`display` applies) | | y |
| `durability` | int >= 1 | WFLib durability; condition = x100 | | y |
| `protection` | map type -> `{dt: >= 0 = 0, dr: [0, 0.95] (`chemical` / `radiation`: [0, `exposureCap`]) = 0, hardness: >= 0 = 0, tier: >= 0 = 0, blunt: [0, 0.35] = 0, rating: >= 0 = 0, cores: {tip, hard, tungsten: (0, 2] = 1}}` | WFLib DT/DR row per type: built-ins `kinetic` `sharp` `impact` `blast` `electric` `thermal` `chemical` `radiation` (WFLib `WF-ARMOR-DESIGN.md`), or a registered type `ns:path` (mod `wflib_protection_types.json`); no row => parent type's | {} | n |
| `wornFloor` | float [0, 1] | rating share left at condition 0 | 0 | n |
| `weight` | float >= 0 | kg, unit mass; 0 = unweighed | 0 | n |
| `inserts` | `{slots: int >= 1, accepts: type[] = any}` | plate pockets; insert = WFLib insert item defending one of `accepts` | none | n |
| `nvgMount` | bool | takes a WFLib goggle, drawn at `socket_nvg`; `head` only | false | n |
| `occupies` | slot[] != `slot`, unique | suit: listed slots kept empty while worn (equip refused / ejected), hits there resolve against this piece; not with `nvgMount` | [] | n |
| `nvg` | RL | built-in goggle: helmet is the NVG (flip / IR / gain keys), optics of WFLib goggle id (`wflib:nvg_pvs14` ...); `head` only, not with `nvgMount` | none | n |
| `exposureCap` | float [0.95, 1] | summed-DR cap of the worn set for `chemical` / `radiation`; set max wins | 0.95 | n |
| `unbreakable` | bool | no condition loss, no durability bar; not `filter` | false | n |
| `attributes` | `{attribute: RL, amount: float, operation: add_value \| add_multiplied_base \| add_multiplied_total = add_value}[]` | transient modifiers while worn | [] | n |
| `effects` | `{effect: RL, amplifier: int [0, 255] = 0}[]` | ambient, particle-free effect kept up while worn | [] | n |
| `set` | `{id: RL, pieces: int >= 2, attributes, effects, features}` | full-set bonus, [Sets](#sets) | none | n |
| `features` | map feature RL -> config | [features](#features); not `insert` | {} | n |
| `modules` | `{slots: {kind: RL, count: int >= 1 = 1}[] non-empty}` | WFLib module slots (garment popup, key X): what fits a kind = WFLib `ModuleSlots.FITS` (`wflib:artifact` = artefacts); worn modules apply (WFLib `Modules`); worn slots only, <= 18 in total | none | n |
| `exo` | object, see [Exoskeleton](#exoskeleton) | powered-armour capabilities | none | n |
| `gear` | `{carrier, backpack, mask: "blocked" \| built-in}` | [Gear rules](#gear-rules) | {} | n |
| `overlay` | texture RL \| `[{texture: RL, minCondition: [0, 1] = 0}]` non-empty, `minCondition` unique | first-person screen texture (stretched, alpha), `head` / `mask` only; stage = highest `minCondition` <= condition (armour condition, else durability left); none matched => nothing | none | n |
| `selfDress` | bool | wearer may equip / remove unaided; false => only another player or an armour stand, via the probe (WFLib `wflib/armor.toml`: `assistTicks`, `standTicks`; its `selfDress = false` covers every piece) | true | n |
| `sounds` | map cue -> sound | cues `walk` `jump` `land` `hitAbsorbed` `hitPenetrated`; sound = `{event, volume = 1, pitch = 1, pitchRandom = 0, range = 16, delay = 0}`, `event` = any id in a loaded `sounds.json`. Server-side, layered over vanilla step / jump / fall. Movement cues: outermost of feet, legs, chest, head defining it. Hit cues: `hitAbsorbed` = stopped, `hitPenetrated` = reduced or through; silent when nothing absorbed. Landing needs fall > 1 block. Slider: Options > Music & Sounds > Armour | {} | n |

- `blunt`: share of absorbed non-impact damage reaching the wearer as `impact`, then reduced by the worn set's `impact` rows; cap 0.35.
- `cores`: `rating` multiplier per round `core`; `soft` always 1; effective rating = `rating x cores[core] x condition`.
- `rating`: kinetic only; mm RHA the layer fully resists (x condition); round `Threat.penetrationMm` above it fades DT/DR to 0 at 1.15x. 0 = ungated.
- Default plates: pack `ma_defaults_plates`, tiers `hg1` `hg2` `rf1` `rf2` `rf3` (NIJ 0101.07 / 0123.00 reference rounds); rating = game mm RHA of the tier's hardest round at test velocity.
- `skins` => load error (no variants on worn pieces). Protection, wear, inserts, NVG mount/dismount: WFLib.
- Overlay shown: mask (worn, or helmet with built-in `gear.mask`) with an `overlay`, else helmet's; one at a time. First person only.
- `/reload`: protection rows, `wornFloor`, `inserts`, `exo` stats / parts / cell, `overlay`, `nvg`, `exposureCap`, `attributes`, `effects`, `set`, `features` live; `slot` / `durability` / `model` / `nvgMount` / `occupies` / `selfDress` / `sounds` / `exo.battery` / `exo.belt` / `unbreakable` => restart.
- Exo piece with empty battery / cell: its `attributes`, `effects`, `features`, set membership off.
- `insert` / `filter`: no `attributes`, `effects`, `set`.

### Sets
- Pieces naming one `set.id`; exactly one declares `pieces` + bonus, the rest `{id}` only. `pieces` <= members.
- Bonus on while >= `pieces` live members worn (armour slots + carrier + mask). Set `features` hooks get the declaring piece.
- Modifier ids `mineassault:armor/<def>/<i>`, `mineassault:set/<set>/<i>`. Effects refreshed every 10 ticks at 300 ticks; removed on loss unless another source raised them.
- Third person: drawn through vanilla `HumanoidArmorLayer` => follows AHF jointed body (stances, ladder, lie tilt, bends).

### Carrier
`slot: carrier`: chest rig / plate carrier worn over the `chest` garment (WFLib attachment, not an equipment slot); key `key.wflib.backpack` (B) tap wears the held rig / backpack, hold = wheel to take either off; panel left of the survival inventory above the backpack's, probe-open + lock as [Backpack](#backpack). Armour stand: right-click with it, empty hand takes it back (before vanilla's slots).

| field | type | unit | default | req |
|---|---|---|---|---|
| `pouches` | [pouch](#pouches)[] | leading slots | [] | n |
| `slots` | int, pouch total..64 | storage slots | pouch total | n |

- Torso hits only (arms, head, legs not behind it): carrier layer, then each `armor` pouch item with armour protection, then the `chest` garment. Whole-body hits: carrier = 0.25 of the body.
- No `inserts` (use `armor` pouches), `nvgMount`, `occupies`, `exo`, `skins`; `selfDress` true. `weight` = empty mass.
- No pouches => no panel, no probe open.
- `gear.carrier` refused ([Gear rules](#gear-rules)).
- `/reload`: protection, `pouches`, `slots` live.

### Mask
`slot: mask`: gas mask / respirator / face cover (WFLib attachment, not an equipment slot); B tap wears, hold B = wheel; armour stand as [Carrier](#carrier).

| field | type | unit | default | req |
|---|---|---|---|---|
| `filters` | int >= 0 | leading slots taking any [filter](#filter) | 0 | n |
| `pouches` | [pouch](#pouches)[], no `armor` | slots after the filters | [] | n |
| `slots` | int, filters + pouch total..4 | | filters + pouch total | n |

- `model`: scene root bone `head` (drawn as a head piece, with any helmet).
- No `inserts`, `nvgMount`, `occupies`, `exo`, `skins`; `selfDress` true. `weight` = mass.
- Gap: `protection` parsed, not applied.
- `gear.mask` refused. `overlay`: as [Armor](#armor), over the helmet's.

### Filter
`slot: filter`: respirator filter / cartridge, fitted into a mask's `filters` slots (worn or built-in mask). Flat icon (`textures/item/<path>.png`), no `model` / `skins` / `protection` / `inserts` / `nvgMount` / `occupies` / `exo` / `gear`.

| field | type | unit | default | req |
|---|---|---|---|---|
| `rating` | map threat -> [0, 1], non-empty | share stopped; threat = `particle` \| `gas` \| `battle_gas` \| `nerve` \| `radiation` (WFLib built-ins) or a namespaced id (pack / mod threat, lang `threat.<ns>.<path>`) | | y |
| `durability` | int >= 1 | s of life at full concentration | | y |

- Pass-through = mean over the mask's filters of `1 - rating` (spent = 1); no filter => 1. Wear = what a filter stops: concentration x rating per tick, split over the filters. Spent (durability 0) => kept, no protection.
- Threats: smoke / dust / asbestos / coal = `particle`; tear gas = `gas`; phosgene, mustard (inhaled half; skin half unaffected) = `battle_gas`; sarin (`wflib:sarin` warhead, missile preset `wflib:nerve`) = `nerve`; `radiation` = WFLib `inhaledShare` of the dose (armour does not cut it).
- `/reload`: `rating` live; `durability` => restart.

### Gear rules
`gear: {carrier?, backpack?, mask?}` on armour (not inserts) and backpacks; a piece never names its own kind.
- `"blocked"`: that gear cannot be worn with this piece (either order refused; armour equipped over it ejected).
- `{slots, pouches, maxLoadKg = 0, contentWeight = 1}`: built in. Slots on the piece itself (contents travel with it), panel + probe as the real gear; separate gear of that kind refused. `slots` default + min = pouch total, >= 1 (`mask`: >= 0, a face cover built into a helmet / suit; `filters` as [Mask](#mask)); built-in `carrier` may have `armor` pouches (layers behind the piece on torso hits).
- Two built-ins of one kind => refused like `blocked`.

### Pouches
`{count: int >= 1, accepts: (RL | #RL)[] non-empty, armor: bool = false, name: lang key}`; carrier, backpack, mask.
- First pouch = first `count` slots, and so on; later slots take anything.
- `accepts`: item id, or `#tag` = pack tag (expanded; `requires` applies), else item tag (data-driven, any mod).
- `armor`: carrier only; contents with armour protection resolve as layers behind the carrier and take its wear.
- `name` absent => `accepts` listed. Shown on empty pouch slots; wells tinted per pouch.

### Exoskeleton
| field | type | unit | default |
|---|---|---|---|
| `drawPerSecond` | float >= 0 | energy/s in WFLib `energyUnit` (EU default) while worn | 0 |
| `battery` / `belt` | bool | popup slot offered (battery tag `wflib:armor_battery`, belt tag `wflib:artifact_belt`); `battery` false and no `cell` => always powered | true / false |
| `cell` | `{capacity: FE > 0, chargeRate: FE/t >= 0 = 0, perDamage: FE >= 0 = 0}` | charge stored on the piece (fresh = full) instead of a battery slot; FE item capability, receive only; `perDamage` x damage taken drained per hit; not with `battery: true` | none |
| `repairTags` | tag id[] | item tags that repair parts | `wflib:exoskeleton`, `wflib:armor/heavy` |
| `powered` / `unpowered` | stats | stats by power state; `unpowered` ignored with `energyEnabled` off | `{}` / `{canSprint: false}` |
| `parts` | `{id, hp >= 1, binds[], limbs[]}[]` | damageable parts | [] |

- stats: `canSprint` bool = true, `carryBonusKg` float, `groupLimits` map wfweight group -> int, `recoilComp` / `swayComp` [0, 0.95] = 0, `lifeSupport` bool, `shoulder` bool.
- `binds`: `sprint carry recoil sway trigger life_support shoulder reactor`. `limbs`: `head torso left_arm right_arm left_leg right_leg`; a hit feeds the parts listing its limb.
- Part state by hp: < 60% damaged (comp halved, carry x0.75), < 25% critical (comp -> penalty x1.5; `trigger` locks fire; `sprint` / `life_support` / `shoulder` off; `reactor` doubles draw), 0 destroyed (`reactor` => unpowered stats).
- Compensation never reaches 0: product over worn pieces floored by WFLib `recoilFloor` / `swayFloor`.
- Item tag `mineassault:shoulder_only` (crew weapons): in `wflib:carry_only`, self-shouldered; fire / ADS / actions locked without a `shoulder` rig, creative exempt.
- Popup: key `key.wflib.exo_popup` (X) over the piece in the survival inventory.

### Armour frame
glTF, units = blocks; `S = diag(-1, -1, 1)` of vanilla model space: +Y up, -Z = facing, -X = wearer's left.

| node | translation (vanilla pivot) | drives |
|---|---|---|
| `head` | `(0, 0, 0)` | head |
| `body` | `(0, 0, 0)` | body |
| `right_arm` / `left_arm` | `(+-0.3125, -0.125, 0)` | arms |
| `right_leg` / `left_leg` | `(+-0.11875, -0.75, 0)` | legs |

- Bones = scene roots, meshes on the bone node itself, unskinned (AHF cuts / bends each at its joint +-2 px). Nested bone => load error. Absent bones fine; >= 1 required.
- Origin = neck (vanilla model origin); head cube `y 0..0.5`, face `z -0.25`.
- Rest pose = vanilla standing; part rotations composed onto each bone's rest rotation.
- `socket_nvg`: child of `head`, head-local; goggle `pivot` lands here, hangs `0.2` down => eyes at `y 0.22` need `y 0.42`; `z` = shell front at the brow. Flip-up = goggle model's own hinge (WFLib `docs/nvg.md`).
- One model per slot: a suit split across slots ships one model per piece (each drawn whole when worn).

## Backpack
| field | type | unit | default | req |
|---|---|---|---|---|
| `model` | modelRef | worn model, [armour frame](#armour-frame) bone `body` only; also the icon (`display` applies) | | y |
| `slots` | int 1..64 | storage slots | | y |
| `pouches` | [pouch](#pouches)[], total <= `slots`, no `armor` | leading slots | [] | n |
| `gear` | `{carrier, mask: "blocked" \| built-in}` | [Gear rules](#gear-rules) | {} | n |
| `massKg` | float >= 0 | empty mass (wfweight) | 0 | n |
| `maxLoadKg` | float >= 0 | contents cap, wfweight kg; 0 = none | 0 | n |
| `contentWeight` | float [0, 1] | share of contents mass the wearer carries | 1 | n |
| `maxWeapons` | int >= 0 | gun stacks held | no limit | n |

- Worn = WFLib player attachment, not an equipment slot; key `key.wflib.backpack` (B) puts the held backpack on, hold B = wheel to take it off. Panel left of the survival inventory, lock button; unlocked => other players open it through the probe. No nested backpacks.
- `/reload`: all fields but `model` presence live.

## Crafting recipes
`data/<ns>/recipe/**.json` in the pack: vanilla datapack recipes, station = `type`.

| type | block |
|---|---|
| `mineassault:gunsmith_table` | guns, attachments, magazines |
| `mineassault:ammo_press` | rounds, grenades |
| `mineassault:armor_smithing_table` | armour, plates, exoskeletons, clothing, backpacks |

```json
{
  "type": "mineassault:gunsmith_table",
  "group": "guns/rifles",
  "ingredients": [
    { "item": "minecraft:iron_ingot", "count": 10 },
    { "tag": "minecraft:planks", "count": 3 }
  ],
  "result": { "id": "ma_rifles:akm", "count": 1 }
}
```
- `ingredients`: 1-6, claimed in order: item before a tag containing it.
- `group`: `<tab>/<list>`; lang `mineassault.craft.<tab>`, `mineassault.craft.<tab>.<list>`, else the id prettified.
- Round: `"result": { "id": "wflib:cartridge_5_56x45", "count": 20, "components": { "wflib:ammo_variant": "wflib:5.56x45/ap" } }`.
- Pack data lies under every other datapack: same path in a world datapack replaces a recipe, `{ "neoforge:conditions": [ { "type": "neoforge:false" } ] }` there removes it.
- Shipped costs: `python3 tools/craft/recipes.py`. System `craft` off in `mineassault/systems.toml` => no blocks, no recipes.

## Component mass properties

Guns, attachments, and magazines use their existing `massKg` value together with the optional pair `centerOfMass` and
`inertia`. `centerOfMass` is a component-local point in metres. `inertia` contains the principal diagonal moments
`[Ix, Iy, Iz]` in kg m^2 about that point, with axes matching the component's local X/Y/Z axes. The parser rejects a
partial pair, negative moments, non-finite values, and principal moments that violate the rigid-body triangle
inequalities.

The conversion pipeline can derive a default center from the component mesh bounds, or from the origin of a meshless
glTF node named `mass_center`. It estimates the diagonal moments using a uniform box with those bounds and the
component mass. Explicit `centerOfMass` and `inertia` values take precedence and are preserved by the baker. These
defaults are estimates; use authored values when model bounds do not represent the component's mass distribution.

During assembly, the runtime rotates each component tensor into gun space and applies the parallel-axis theorem from
its component center to the stance handling pivot. It does not use `ROOT` or center of mass as the handling pivot.
The TACZ handling pass currently excludes magazine mass: those inventory definitions have no models or consistent
per-gun magazine frames, so changing magazines does not change TACZ turning inertia. Add that contribution after the
magazine component has an authored placement and mass properties.
