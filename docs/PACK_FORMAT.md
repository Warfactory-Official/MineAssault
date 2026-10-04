# Pack format

Contract for the MAPack loader. New imports enter through `tools/mw_to_mapack.py` or `tools/tacz_to_mapack.py`; both validate an isolated incoming candidate before it can be reviewed.

## Layout
```
<pack>/pack.mcmeta
<pack>/CREDITS.md                                   optional
<pack>/assets/<ns>/models/**.glb                    GemRender GLB (active converted packs)
<pack>/assets/<ns>/models/**.gltf|.bin              separate glTF (authoring / legacy)
<pack>/assets/<ns>/textures/**.png
<pack>/assets/<ns>/textures/gun_icons/<gun-path>.png   optional 256px RGBA GUI bake
<pack>/assets/<ns>/sounds.json + sounds/**.ogg
<pack>/assets/<ns>/lang/en_us.json                  item.<ns>.<path, '/' -> '.'>
<pack>/assets/<ns>/player_animator/<path>.json      pose set <ns>:<path> (PlayerAnimator / TACZ JSON)
<pack>/mineassault/<ns>/calibres/<path>.json               WFLib calibre <ns>:<path>
<pack>/mineassault/<ns>/rounds/<path>.json                 WFLib variant <ns>:<path>, or a reference to one
<pack>/mineassault/<ns>/magazines/<path>.json
<pack>/mineassault/<ns>/guns/<path>.json
<pack>/mineassault/<ns>/attachments/<path>.json
<pack>/mineassault/<ns>/motions/<path>.json                 reusable action clip descriptor
<pack>/mineassault/<ns>/tags/<path>.json                 {values: (RL | #RL)[]} magazine ids / nested tags
```
- Pack = dir or zip under `<gamedir>/mineassault/packs/`, or built-in dir `mineassault_packs/<dir>/` in the mod jar (id clash between them => load error). The loader supports built-ins, but the current jar ships no content packs; built-in test fixtures are in the GameTest-only source set.
- Several namespaces per pack allowed; several packs per namespace allowed (lang, sounds.json merge as resource packs).

The local source of truth is `content/T1/<pack-id>/` or `content/T2/<pack-id>/`. Current client and GameTest pack folders are symlink views configured by `content/pack-policy.json`; they are not pack copies. T1 contains Warzone 0.1, TACZ Default, Nakara 1.7, and Levka 0.3.0. All other current packs default to T2. Converters write only under `content/incoming/` and never replace either tier.

### pack.mcmeta
| field | type | req | rule |
|---|---|---|---|
| `pack.pack_format` | int | y | 34 |
| `pack.description` | string | y | visible creative-tab, tooltip and resource-pack title: `[MA] <Name> <Version if applicable>` |
| `mineassault.id` | string | y | `[a-z0-9_.-]+`; handshake key; unique across installed packs |
| `mineassault.requires` | string[] | n | pack ids this pack references (defs, sound events, models, pose sets, motions); missing => load error |
| `mineassault.anchors` | bool | n | enable model-authored frames and semantic `extras.mineassaultRole` / `extras.mineassaultInterface`; defaults to `false`. Anchor-enabled, motion-defining, and motion-family-target packs include model bytes in the handshake hash. Models may adopt frames incrementally; a role-annotated model receives strict capability validation. |

## Ids
- Def id = `<ns>:<path>`; `<path>` = file path under the type dir minus `.json`.
- `ns` `[a-z0-9_.-]+`, `path` `[a-z0-9_.-/]+`. Uppercase => load error, never lowercased. `ns` = loaded mod id => load error.
- Magazine, gun, attachment def => one item under its id; calibre, round => WFLib ammo; motion => no item and no lang key. Ids are unique across all types (WFLib ammo: one id space for calibres + variants).
- RL fields (`calibre`, `variant`, `model`, textures, sound `event`, warheads) same charset.
- Unknown field, duplicate key => load error. Absent optional field => default.

## Shared
| type | form |
|---|---|
| `vec3` | `[x, y, z]` |
| `transform` | `{translate: vec3 = 0, rotate: vec3 deg XYZ = 0, scale: vec3 = 1}` |
| `modelRef` | RL to `.glb` (preferred) or `.gltf` under `assets/<ns>/` (`ns:models/.../x.glb`) |
| `skin` | `{name: string, texture: RL .png, glow: RL .png?}` = GemRender variant: glTF base image -> `texture`, emissive image -> `glow` (absent => none); each size == the glTF image it replaces (no emissive => base); `skins[0]` default |
| `display` | `{gui, ground, frame, thirdPerson: transform}`, each optional; model units |

Display fields on magazine, gun, attachment defs (all optional; absent `model` => flat item icon `<ns>:item/<path>`, pack texture absent => MineAssault silhouette of the def kind):

A modelled gun may also ship `assets/<ns>/textures/gun_icons/<gun-path>.png`. In the GUI, including the hotbar and creative inventory, MineAssault draws this prebaked RGBA image. Hand, ground and frame contexts retain the glTF. `tools/bake_gun_icons.py` reads canonical T1/T2 sources and records the model, buffer and texture inputs in its manifest. A gun without this image keeps its live 3D GUI preview.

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
| `caseMaterial` | `brass` / `steel` / `aluminium` / `polymer` / `combustible` / `none` | cartridge model | `brass` | n |
| `casing` | `none` / `pistol` / `rifle` / `large` / `shotshell` | spent case at gun `socket_eject` | kind + `bulletMm` (`>= 12` large; grenade, autocannon, tank, rocket none) | n |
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
| `speed` | float > 0 | m/s at muzzle, `velocityFactor` 1 | | y |
| `projectileMassKg` | float > 0 | kg per projectile | | y |
| `drag` | float [0,1) | fraction of v lost per tick | 0 | n |
| `quadraticDrag` | float >= 0 | 1/m; per tick `v -= k v^2`, v blocks/tick | 0 | n |
| `gravity` | float >= 0 | m/s^2 | 9.8 | n |
| `damagePerKJ` | float >= 0 | HP per kJ at impact | | y |
| `pellets` | int 1..256 | projectiles per round | 1 | n |
| `tracer` | string `#rrggbb`, not `#000000` (WFLib 0 = none) | | none | n |
| `tip` | string `#rrggbb` | cartridge + projectile tip paint | none | n |
| `pierce` | `{dt: float >= 0 HP, dr: float [0,1]}` | armour pierce | none | n |
| `explosive` | `{warhead: RL, size: float blocks}` | `size <= 0` => warhead's own | none | n |
| `motor` | `{accel: float m/s^2, burn: float s}` | rocket => `RocketEntity` | none | n |
| `blockPen` | float >= 0 | mm steel-equivalent defeated at muzzle speed (WFLib `KineticPreset.blockPen`, guide §29b); not with `motor` | 0 | n |
| `armorPenMm` | float >= 0 | vehicle armour (WFLib `armorPenetration`) | 0 | n |
| `effects` | `effect[]` | WFLib impact effects (guide §29c), in order | none | n |
| `look` | look | projectile in flight (WFLib guide §31b) | calibre defaults | n |
| `sounds` | map key -> sound (Gun `sounds` form) | [round sounds](#round-sounds); not with `explosive` | {} | n |

look = `{visible: bool, shape: bullet|shell|grenade|dart|finned|rocket, model: RL .gltf|.glb (nose +Z, 1 unit = 1 block), length: mm, diameter: mm, body: #rrggbb, band: #rrggbb, spin: rev/s >= 0, trail: bool, flame: bool}`, each optional; default visible: calibre kind grenade/autocannon/tank/rocket, `bulletMm >= 20`, or `motor`.

`effect` = `{id: RL, on: hit|block|pierceIn|pierceOut|end, chance: float (0,1] = 1, ...params}`; params = the effect's own keys, every one read by it or load error. WFLib built-ins:

| `id` | params | `on` |
|---|---|---|
| `wflib:ignite` | `seconds` float = 5 | `hit`: target burns; else fire on the open side of the block |
| `wflib:damage` | `type` damage type RL, `amount` float > 0 | `hit` |
| `wflib:explode` | `warhead` RL, `size` float = warhead's, `breaksBlocks` bool = true | any |
| `wflib:thermal` | `pen` mm = 0 (vehicle armour), `wear` x >= 1 = 1 (WFLib plate/insert wear) | `hit` |
| `mineassault:potion` | `effect` mob effect RL (unregistered => server start refused), `seconds` float = 5, `amplifier` int 0..255 = 0 | `hit` |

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
| `crack` | same, > 343 m/s; absent => built-in `mineassault:crack.<small|medium|large>` (calibre `bulletMm` < 6.5 / < 10 / else); never `flyby` |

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
| `massKg` | float >= 0 | empty | 0 | n |
| `centerOfMass` | vec3 | metres in component-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |
| `hudShape` | vec2[3..32] | closed polygon in [0,1]^2, y up; filled bottom -> top | from `feed` | n |
| `coupled` | int 1..8 | magazines taped together, `capacity` each; not with `feed: belt` | 1 | n |
| `roundNodes` | map node -> int >= 0 | own model; node `n` drawn while its half (`n / capacity`, fed order) holds more than `n % capacity`; uncoupled: while rounds > `n` | {} | n |

- Accepts every variant of `calibre` (WFLib catalogue, packs, other mods); runs of different variants mix.
- Coupled: half `h` (fed order) = bottom-up positions `(capacity (c-1-h), capacity (c-h)]`; seating feeds the top half holding rounds; the fed half dry, rounds left => `reloadQuick` flips to the next (no swap).

## Gun
| field | type | unit | default | req |
|---|---|---|---|---|
| `feed` | feed | | | y |
| `action` | `open` / `closed` / `manual` | | `closed` | n |
| `fireModes` | (`semi` / `auto` / `burst`)[] | unique, non-empty; `[0]` = initial | | y |
| `burst` | int >= 2 | rounds per burst | 3 | n |
| `rpm` | float > 0 | rounds/min | | y |
| `ballistics` | `{velocityFactor: float > 0 = 1, damageFactor: float >= 0 = 1}` | | 1 / 1 | n |
| `spread` | `{stand, kneel, prone, move, ads}` float >= 0 each | deg, cone half-angle | | y |
| `recoil` | recoil | | | y |
| `ads` | `{time: float > 0 s, zoom: float >= 1 = 1, aimNode: string?, heightOverBore: float mm >= 0 = 65, zeros: zeros}` | iron sight; zoom = FOV divisor | | y |
| `viewmodel` | `{base, hip, aim, sprint: transform}` | model units, MW enhanced order: `Ry90 S(0.5) Ry90 T(base) S(base) Ry-90 R(base; Y,X,Z)`, then `R(aim; X,Y,Z) T(aim)`: full-ADS view only (orientation + sight position without an aim node); first person = shoulder pose at `display.thirdPerson` size; `hip`, `sprint`, `scale` unused | identity | n |
| `hide` | string[] | glTF nodes hidden by default | [] | n |
| `rails` | map name -> rail | | {} | n |
| `slots` | map slot -> slotDef | | {} | n |
| `animations` | map action -> segment / segment[] | | {} | n |
| `operations` | unique mechanical operation key[] | role requirements for canonical models; not animation timing | [] | n |
| `animationFamily` | RL | family key for external action fallback when no exact gun clip exists | none | n |
| `sounds` | map key -> sound | | {} | n |
| `massKg` | float >= 0 | unloaded, no attachments | | y |
| `centerOfMass` | vec3 | metres in gun-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |
| `coopReload` | bool | | `feed.belt` present or every accepted round (all mods' variants, item registration) has `explosive` | n |
| `bipod` | bool | | false | n |
| `flash` | `none` / `pistol` / `rifle` / `shotgun` / `mg` / `sniper` / `launcher` / `suppressed` | muzzle effect preset at `socket_muzzle`; `none` => no flash; `suppressor` attachment => `suppressed` | `rifle` | n |
| `crosshair` | `plus` / `circle` / `none` | hip crosshair shape, sized by spread | next round: `pellets > 1` or `explosive` without `motor` => `circle`, else `plus` | n |
| `thirdPerson` | `{animation: string}` | third-person body set: built-in `rifle_default` / `pistol_default` / `minigun` (bare or `mineassault:`), or pack set `<ns>:<path>` ([pose sets](#pose-sets)); 1P pocket from the model (body < 0.4 m without `socket_butt` => pistol pocket, two hands from the clip) or `pose.hold`, not the set | `rifle_default` | n |
| `camera` | `{node: string, scale: float [0,1] = 0.25}` | node's animated rotation (model space) x `scale` turns the first-person camera; translation ignored | none | n |
| `roundNodes` | map node -> int >= 0 | node drawn while the fed rounds (magazine: fed half; internal) exceed its count | {} | n |
| `shellNodes` | map node -> int >= 0 | node drawn while spent (`capacity - rounds`) exceeds its count | {} | n |
| `magazineRender` | map magazine RL -> `{transforms: transform[], hide: string[], show: string[]}` | optional extras while that magazine is shown: `hide` / `show` gun nodes (`show` overrides `hide`); its model x `transforms[fed half]`, one per `coupled` half (`transforms` without magazine `model` or gun `ammoModel` => load error) | {} | n |
| `ejectDelay` | float s >= 0 | case leaves `socket_eject` this long after the shot (`manual`: after `cycle` start) | 0 | n |
| `ejectSmoke` | bool | puff at `socket_eject` per case | false | n |
| `smoke` | float >= 0 | muzzle smoke puffs x | 1 | n |
| `guided` | [guided](#guided) | lock-on launcher; needs `feed.internal` | none | n |
| `disposable` | bool | spent after its last round: reload, unload, co-op refused; item default = `feed.internal.capacity` x default variant of `calibres[0]`; needs `feed.internal`; `coopReload: true` => load error | false | n |
| `spent` | RL item | replaces the gun in the hand when spent; unknown after common setup => load error; needs `disposable` | none: consumed | n |
| `pose` | [pose](#pose) | first-person corrections | none | n |

- First-person arms: model with texture slots (glTF material `extras.textureSlot`: `player_arm`, `player_arm_slim`, `player_sleeve_left`, `player_sleeve_right`, `player_sleeve_left_slim`, `player_sleeve_right_slim`) => those meshes wear the local player's skin (slim model => `_slim` slots when present; each sleeve while its layer is shown), vanilla arm cubes not drawn; other slot names => load error; drawn in first person only. Else vanilla arm at gun node `leftArmModel` / `rightArmModel` (slim skin: `leftArmSlimModel` / `rightArmSlimModel`, fallback wide); absent => arm not drawn.
- Magazine shown at `ammoModel`: seated one; during a reload the incoming one (client's pick) from the clip's first frame with `ammoModel` scale 0, from the start when none is seated. Magazine with a `model` => that model drawn there (every context), gun's `ammoModel` subtree hidden, gun `roundNodes` not drawn; without => gun's own `ammoModel` mesh. Gun model without `ammoModel` => magazine models not drawn.
- Node conventions: `flashModel` never drawn; `ammoModel` hidden while no magazine seated and no action plays; `socket_muzzle` = bore exit (shot origin), `socket_eject` = ejection port, `socket_butt` = butt on the shoulder (absent: rear of the body along the line of sight) (positions; orientation unread). Skinned arm joints `Arm:{Right,Left}:{Upper,Lower,Hand}` => first person re-solves upper / lower from the body shoulders to the animated hand. Sockets meshless. `flash` != `none` without `socket_muzzle` => load error; no `socket_eject` => no spent cases. `ads.aimNode` => aim frame (-Z line of sight, +Y up) on the view axis, upright, at full ADS; pose = `aim` end, else `idle` (empty: `idleEmpty`) start; mounted sights keep its axes (rolled by their cant) through their own aim point. Absent: `viewmodel.aim` alone.

### Anchors

Blender placement, export, and validation walkthrough: [ANCHOR_AUTHORING.md](ANCHOR_AUTHORING.md).

For full gun placement, author meshless `socket_muzzle`, `socket_breech`, `sight_rear`, `sight_front`, `socket_butt`, `socket_cheek`, `grip_r`, `grip_l`, and `socket_eject`. The last is optional for an internal-feed `wflib:rpg7` launcher. Magazine and belt guns also need `socket_mag`. The muzzle's `-Z` points from breech to muzzle; the rear sight's `-Z` points at the front sight. A full sight attachment uses meshless `mount_base`, `sight_eye` (exit pupil), and `sight_lens`. Frames include parent transforms, position, and orientation. A model without a complete frame set keeps legacy placement; a complete set is validated at load.

The common sight list projects the bore line into the active sight frame and derives the horizontal and vertical offset in millimetres. The renderer aligns the iron line at the cheek anchor's depth, or aligns a mounted `sight_eye` frame; skinned hand chains target `grip_r` and `grip_l`. For a complete frame set, `ads.aimNode`, `ads.heightOverBore`, `viewmodel.aim`, `pose.ads.eyeRelief`, sight `aimNode` / `height` / `eyeRelief`, rail / slot `height`, and placement `aimNode` / `aimOffset` / `aimRotate` are invalid. The ballistic solver takes the launch origin, ammunition speed/drag/gravity and selected zero range, then returns the launch ray plus an axis-angle correction whose matrix rotates the sight ray onto that ray. An authored butt anchors recoil rotation with no more than 3 cm of added receiver travel; skinned hands follow their grips.

`grip_r` and `grip_l` can be adopted before a gun has its full frame set: if a gun model has skinned `Arm:Right/Left:{Upper,Lower,Hand}` chains, held poses target these nodes after the weapon's recoil pose. Reload, inspect, and other manipulation actions fade back to their authored hand animation. This hand-only adoption does not turn on full sight or bore calculations.

### Semantic rig metadata (canonical assets)

Set `mineassault.anchors: true` in the owning pack and put `"mineassaultRole": "<role>"` in a glTF node's `extras`, for example `{"name":"BarrelEnd.007","extras":{"mineassaultRole":"muzzle"}}`. Singleton roles occur once per model. Repeatable interfaces use `"mineassaultInterface":"<id>"` on each member: optic channels pair `sight_eye` with `sight_lens`; rails pair `rail_start` with `rail_end`; fixed attachment slots use one `mount_socket` frame. The same interface ID cannot repeat a role. The node's original name and numeric node slot remain available for authoring, rendering, and diagnostics, but names are not role aliases. Frames retain parent slot, local transform, and resolved reference transform. Any model with role metadata enters strict semantic validation. Parsed rigs are available on both sides through `Content.semanticRigs()`.

For a fixed gun slot, the `mount_socket` interface ID is the slot key, such as `sight` or `barrel`. For a rail slot, the interface ID is the value of the slot's `rail` field, and its `rail_start` / `rail_end` frames define the physical interval and direction. The attachment supplies a singleton `mount` frame; the runtime places it with `parent socket × inverse(attachment MOUNT)`. The optional `mount_end` frame defines a rail footprint from `mount` to `mount_end`; without it, the definition's mount length supplies the footprint measurement. A canonical suppressor authors a `muzzle` exit frame, which becomes the effective shot origin and muzzle-effect frame while fitted. A canonical parent cannot also specify a slot node, slot/placement transform, or named rail endpoints/length/height. `Mount.notch` remains the adjustable rail position in 10 mm increments.

Requirements follow declared mechanics: a gun needs `root`, `muzzle`, `breech`, and `grip_right`; a detachable-magazine feed adds `mag_socket`; a belt feed adds `belt_feed` and `belt_box_socket`; declared iron sights need `sight_rear` and `sight_front`; explicit `pose.hold: shoulder` adds `butt`; `bipod: true` adds `bipod`, `bipod_left_contact`, and `bipod_right_contact`. A per-round internal feed adds `load_socket` and the `single_round_load` operation. `operations` is a unique list of mechanical capabilities: `pump` requires `pump` / `pump_grab`; `charging_handle` requires `charging_handle` / `charging_grab`; `bolt` requires `bolt`; `bolt_manipulation` requires `bolt` / `bolt_grab`; `single_round_load` requires `load_socket`; `slide` requires `slide`; `trigger` requires `trigger`; and `selector` requires `selector`. If any such role is authored, its operation must also be declared. This list declares capability and role requirements only; it does not define clip timing or procedure sequencing. Every declared fixed slot needs a matching `mount_socket` interface, and every rail slot needs a matching rail pair. After WFLib ammunition registration, any accepted calibre with a spent casing adds `eject`. A separate magazine needs `root` and `mount`. An attachment needs `root` and `mount`; each declared optic channel needs a matching `sight_eye` / `sight_lens` interface. The eye is a meshless frame; `sight_lens` identifies the lens surface mesh. Required frames are finite and invertible, and use uniform scale where the interface relies on a rigid coordinate frame; breech, rear-sight, optic-eye, and rail-start `-Z` must follow their authored forward frames.

Use `python3 tools/verify_baked_assets.py content/T1 content/T2 --semantic --out /tmp/semantic-rigs.json --gate` for the structural audit of annotated assets. The Java loader also checks ammunition-dependent ejection after content linking. The tool's default mode remains the historical universal full-anchor inventory during migration.

When both a gun and a modeled magazine carry roles, first-person and item/third-person rendering seat the magazine at `Gun.MAG_SOCKET × inverse(Magazine.MOUNT)`. Author the two frames in compatible model units; any needed scale belongs in the authored interface frame rather than a per-gun magazine offset. The canonical pair ignores `magazineRender.transforms`, which are rejected at load time; the gun's `ammoModel` mesh is hidden if present. Keep `MAG_SOCKET` on the gun's rigid body, outside any legacy `ammoModel` subtree that is hidden during rendering. Unannotated pairs keep their existing rendering path while content migrates. Reloads still switch the visible magazine at the authored clip's hidden point; independent magazine travel and hand transfer belong to the later operation/event phase.

### Optic channels

Canonical optic frames use the semantic role contract. Put `sight_eye` on a meshless frame node and `sight_lens` on the lens surface mesh node, with the same `mineassaultInterface` string ID on the pair. `sight.channels` in the attachment definition lists channel settings in cycle order, with each `id` matching one interface. Each channel has `zoom` and may set `pip`, `reticle`, `reticleSize`, `reticleColor`, and `misalignment: [yaw, pitch]`; it inherits the attachment sight's zeros, eye relief, mask, and defaults. Each eye's local `-Z` is the view direction and `+Y` is reticle up. The selected eye frame drives ADS orientation and the paired lens frame identifies the physical window. `misalignment` is a persistent angular offset in degrees (right, up), at most ±0.25° per axis. Recoil flex is shared with prediction and server zeroing. Channels on one fitted attachment share its zero index.

Legacy, unannotated assets may still use `extras.mineassaultSight` during migration. A model cannot declare both legacy sight hints and canonical semantic roles. New canonical packs use role frames plus `sight.channels`; node extras do not carry gameplay or rendering settings.
- `display` transforms (MW order): hand/ground/frame `T(translate) S(0.1 scale) Ry(-y) Rx(-x) Rz(-z)` in the arm / cell frame; gui = posed bounding sphere fitted to the cell, then `gui`. Frame unit, blocks: arm 0.9375 (player model scale), ground 1, item frame 0.5 => real-size gun: scale = `real / (length * 0.1 * unit)`. First person uses the `thirdPerson` scale (1 = 0.09375 m per model unit).
- Body box (gui fit, dropped gear, parked-part hiding): `socket_*` node meshes left out.
- `placement.aimOffset` / `aimRotate`: `T(aimOffset*a) R(aimRotate*a; Y,X,Z)` after the viewmodel transform.

### feed (exactly one key)
| key | value |
|---|---|
| `magazine` | `{accepts: "#<ns>:<tag>" \| RL[]}`; magazines with `feed: box` |
| `belt` | `{accepts: "#<ns>:<tag>" \| RL[]}`; magazines with `feed: belt` |
| `internal` | `{capacity: int >= 1, calibres: RL[] non-empty, perRound: bool = true}`; tube / cylinder / launcher (`capacity: 1`) |

- `#<ns>:<tag>` = `mineassault/<ns>/tags/<tag>.json` in some pack, read with the defs (never a vanilla item tag: packs load as resource packs, `/reload` must not change defs). Missing tag, cycle, or non-magazine member => load error. RL[] entries must name magazine defs.
- `action: closed` => +1 chamber.

### recoil
| field | type | unit | default |
|---|---|---|---|
| `pitch`, `yaw` | curve | deg camera offset after one shot | req |
| `ads` | float >= 0 | factor while ADS | 1 |
| `kneel` | float >= 0 | factor | 1 |
| `prone` | `{pitch, yaw}` float >= 0 | factor | 1 / 1 |
| `recovery` | `{delay: float s >= 0, rate: float 1/s >= 0}` | accumulated offset `*= exp(-rate dt)` after `delay` since last shot | 0 / 0 |

- curve = `[{time: float s >= 0, value: [min, max] deg}]`, >= 1 key, time strictly ascending; per shot one uniform draw `u` per axis, offset(t) = piecewise-linear over `lerp(min, max, u)`; hold last key.

### zeros
float[] m (= blocks), strictly ascending, non-empty; `[0]` initial; default `[100, 200, ..., 800]`. Zero: shot direction solved so the WFLib path (drag, gravity) from the bore crosses the sight line at the range; bore = sight line + heightOverBore in the sight's frame. Rockets (`motor`) unzeroed.

### rail
`{start: node, end: node, length: float mm > 0, height: float mm >= 0 = 65}`: mount segment, top `height` above the bore; notch k at `10 k` mm from `start` (pitch 10 mm), `floor(length / 10) + 1` notches.

### slotDef
| field | type | default | req |
|---|---|---|---|
| `accepts` | RL[] attachment defs, non-empty | | y |
| `node` | glTF node the slot parents to | gun `gunModel`; attachment slot: attachment root | n |
| `transform` | transform, slot-wide | identity | n |
| `default` | RL in `accepts`, fitted when crafted (rail: first free notch) | none | n |
| `placement` | map attachment RL -> placement | {} | n |
| `rail` | rail name (gun slots only) | none | n |
| `height` | float mm >= 0: mount base above the parent's (gun: above the bore), along the slot's `cant`; not with `rail` | rail `height`; else gun slot `ads.heightOverBore`, attachment slot 0 | n |
| `cant` | float deg [-180, 180]: roll about the bore, clockwise from behind | 0 | n |

placement: `{node: string?, transform, aimNode: string?, aimOffset: vec3?, aimRotate: vec3 deg?, hide: string[], show: string[]}`; `node` overrides slot `node`; `aimNode` = node of the attachment's model on the view axis on this gun (attachment needs `sight`); `hide`/`show` = gun nodes while fitted; `aimOffset`/`aimRotate` = viewmodel `aim` delta while this sight (gun slot) is fitted.
- Frame: `node` (rail: `node` orientation, origin on `start -> end` at the notch) x slot `transform` x placement `transform`, each `T S Ry Rx Rz` (MW `applyTransform`).
- Rail slots: fit needs `notch * 10 + mount.length <= length`; attachments on one rail never overlap (`[notch * 10, + mount.length)`). Server-checked.
- Slots: `sight`, `barrel`, `grip`, `stock`, `laser`, `flashlight`, `slide`, `charm`, `skin`, `magnifier`, `mount`. Attachment `slot` must equal the slot key. Nesting depth <= 4.

### animations
segment = `{clip: string, start: float s >= 0, end: float s >= start, speed: float > 0 = 1, reverse: bool = false}`.
- `clip` = glTF animation name in the gun `model`; `"*"` = every animation of the model on one timeline.
- `start`/`end` = ascending clip-time bounds; `speed` = playback rate, 1 = real time. `reverse: true` plays from `end` to `start`; duration remains `(end - start) / speed`. `start == end` => static pose held `1 / speed` s. Time past the clip's last key holds the final playback frame.
- segment[] = played in order.
- `sprint` single segment only: `nodes: string[]` (non-empty, unique, in model) => override layer over the base on exactly these nodes, lerped in by eased sprint, faded out over 0.15 s while an action runs (MW enhanced sprint blend); absent => sprint = whole-model base loop. `phase: time | move = time`; `move` => clip clock = horizontal blocks moved sprinting on ground x 0.2 s (MW `SPRINT_LOOP`), wraps.

| action | when |
|---|---|
| `draw` | equip |
| `drawEmpty` | equip, nothing chambered; fallback `draw` |
| `idle` | loop / pose |
| `idleEmpty` | nothing chambered; fallback `idle` |
| `fire` | shot |
| `fireLast` | shot emptying the gun; fallback `fire` |
| `reloadTactical` | magazine swap, round chambered |
| `reloadEmpty` | magazine swap, nothing chambered; fallback `reloadTactical` |
| `loadStart`, `loadLoop`, `loadEnd` | internal: per round (`loadLoop` x n; absent => every round at end of `loadStart`); magazine feed: insert into empty gun |
| `unload` | remove magazine / rounds |
| `cycle` | bolt / pump after shot (`action: manual`) |
| `modeSwitch` | fire mode change |
| `inspect` | inspect |
| `inspectEmpty` | fallback `inspect` |
| `aim` | ADS in; reversed out |
| `sprint` | sprint loop; layer with `nodes` |
| `beltLink` | co-op link, gunner side |
| `bipod` | additive over base + actions (delta from its first frame), scrubbed by deploy progress, stow reversed; one clip |
| `takedown` | unequip: plays before the next item draws (client); TACZ conversion reverses `draw` |
| `takedownEmpty` | nothing chambered; fallback `takedown` |
| `reloadQuick` | coupled magazine flip; fallback `reloadEmpty` > `reloadTactical`; needs an accepted `coupled` magazine |
| `fireAds` | shot at ADS > 0.5; fallback `fire` |
| `fireLastAds` | last shot at ADS > 0.5; fallback `fireLast` > `fireAds` > `fire` |
| `selector` | fire-mode lever: additive like `bipod`, `fireModes[i]` at `i / (n-1)` of its length, moves 1 mode per `modeSwitch` length; one clip, needs 2+ `fireModes` |

### persistent animation layers

`layers` is a map of named state layers. A motion is one `{clip, start, end, speed}` segment. `enter` and `exit` play once; `loop` repeats for as long as the activation remains active. A layer may define any combination of these motions, but needs `enter` or `loop`.

| field | meaning |
|---|---|
| `activation` | State that owns the layer lifecycle; currently `trigger_held` |
| `blend` | `additive` applies pose delta relative to the loop motion's first frame (or enter/exit if no loop); `override` overlays the current pose |
| `fadeIn`, `fadeOut` | Optional seconds for layer weight transitions; default 0 |

The activation transition plays `enter`, then `loop`; release plays `exit`, then removes the layer. With no `exit`, a configured `fadeOut` fades the loop layer out before removal. Layers run independently from one-shot `animations` such as `fire`, `mag_remove`, and `charge`. At most eight layers may be declared per gun.

### reusable motion assets

Definitions in `motions/` describe an external GLB clip: `{family: RL, action: action, model: RL, clip: string, start: float >= 0, end: float > start, speed: float > 0}`. Gun `animationFamily` selects the family fallback. An exact clip in the gun's own `animations` map takes precedence. The motion GLB marks channel nodes with `extras.mineassaultMotionChannel` (`weapon`, `hand_left`, `hand_right`). The motion GLB records `extras.mineassaultMotionNormalization` with `canonicalFrame: "mineassault-v1"`, source forward/up axes, and a row-major 3×3 `sourceToCanonicalMatrix`. Extraction converts every source delta `D` as `C D C⁻¹` and stores translations in metres. Target guns mark matching meshless frames with `extras.mineassaultMotionTarget`; those frames must use the canonical model/viewmodel basis. Runtime converts canonical deltas through target parent frames into target model units and does not apply another source-axis correction. The weapon channel drives the gun. Hand target frames are scene-root viewmodel goals, so their paths do not inherit weapon-root motion. Half-scale player arms render backward from the wrist; by default, wrists follow gun grip frames, and an active hand channel overrides its target without moving the gun. Missing grip anchors fall back to the viewmodel rest target. Magazine ownership and detach/seat events remain part of the operation system.

### sounds
sound = `{event: RL, volume: float = 1, pitch: float = 1, pitchRandom: float >= 0 = 0, range: float blocks = 16, delay: float s >= 0 = 0}`; `event` in some pack's `sounds.json`. Pitch per play `pitch + u * pitchRandom`, `u` uniform [0,1).

| key | when |
|---|---|
| `fire` | shot |
| `fireSuppressed` | shot, suppressed (`suppressor` fitted or `flash` `suppressed`); fallback `fire` |
| `fireDistant` | shot, listener beyond `fire.range`; suppressed => none |
| `fireLast` | last shot; fallback `fire` |
| `fire3p` | shot, listener != shooter within `fire.range` (`fire` chain's); fallback `fire` chain |
| `fireSuppressed3p` | same, suppressed; fallback `fireSuppressed` > `fire3p` > `fire` |
| `fireTail` | each shot, not suppressed; start stops this gun's previous tail |
| `casing` | spent case's first contact (shot for `action` open/closed, `cycle` start for `manual`); case not drawn => shooter feet after `delay` |
| `holster` | unequip (own gun only) |
| `hit`, `hitHead`, `kill` | shooter only: server-confirmed hit / headshot / kill, strongest per tick; `hitHead` fallback `hit`; `kill` absent => hit chain |
| `dryFire` | trigger, empty |
| `lockSeeking` | shooter only: every 6 ticks while a `guided` lock seeks; absent => built-in `mineassault:lock.seeking` |
| `lockLocked` | shooter only: every 3 ticks while LOCKED; absent => built-in `mineassault:lock.locked` |
| `<action>` | start of action `<action>`, clip or not |
| `<action>.<i>` | start of segment `i` (0-based) of a segment[] action |

### guided
| field | type | unit | default | req |
|---|---|---|---|---|
| `seeker` | `infrared` / `optical` / `active_radar` | WFLib `SeekerMode`; lock band: THERMAL (infrared, optical), RADAR (active_radar) | | y |
| `missile` | RL / inline | WFLib `MissilePresetRegistry` id (flies the preset's own stages), or inline airframe | | y |
| `lockTime` | float > 0 | s of valid ticks on one target => LOCKED | 2.5 | n |
| `lockCone` | float (0, 90] | deg half-angle about the sight line | 4 | n |
| `lockRange` | float > 0 | blocks; also unguided aim distance, active radar range | 512 | n |
| `lockGrace` | float >= 0 | s out of the gate tolerated: progress frozen, then reset | 0.5 | n |
| `requireLock` | bool | false => unlocked shot flies unguided (to `lockRange` along the sight line) | true | n |
| `minSignature` | float >= 0 | WFLib `SignatureRegistry` value in the lock band; player 0.05, drone 0.3, running ywzj engine ~1 | 0.1 | n |
| `targets` | `any` / `vehicles` / `air` | vehicles = non-living; air = airborne, >= 3 blocks over the motion-blocking heightmap | `any` | n |
| `decoyChance` | float [0, 1] | seduction per flare salvo | 0.9 | n |
| `seekerFov` | float (0, 180] | deg missile seeker half-angle after launch | 30 | n |
| `launchSpeed` | float >= 0 | m/s off the tube along the sight line, + carrier velocity | 25 | n |

inline = `{model: RL = wflib:guided_rocket, warhead: RL = wflib:standard, speed: m/s > 0 (req), accel: m/s^2 = 200, burn: s = 3, drag: 1/m = 0, maxG: g = 20, gSpeed: m/s = 50, proximity: blocks = 0, impactDamage: HP = 0, blast: {size: blocks = 0 (warhead's own), breaksBlocks: bool = true}, health: HP = 10}`. Flight: `air_launch` (unpowered drop) -> `direct`; burnt out => guided glide, `v -= drag v^2` per tick (v blocks/tick); full `maxG` from `gSpeed`, `(v / gSpeed)^2` below.
- Preset / inline `warhead` / `model` unknown after common setup => load error.
- Lock (server): ADS, hands free. Candidate: in the gate, not riding, not the shooter's vehicle, band signature >= `minSignature`, `targets`, line of sight (occluding block, WFLib `SightBlocker`; path through an unloaded chunk => blocked). Held target kept, else smallest off-axis angle. Item / slot change, ADS off, shot => reset.
- Fire: `requireLock` && !LOCKED => refused, round kept. Else WFLib missile from the eye along the sight line, designated on the lock (none unlocked); round def = the tube's ammunition only (flight from `missile`).
- `decoyChance`: flares come in salvos; per-flare rolls compound (`1 - (1 - p)^n`: 3 flares at 0.9 => 0.999) and WFLib's per-flare race depends on the target's signature. One roll per salvo keeps p per countermeasure use; salvo = decoys first seen by that missile within 1 s of the salvo's first.

### pose
| field | type | unit | default | req |
|---|---|---|---|---|
| `hip.offset` | vec3, each axis [-0.1, 0.1] | view m (+x right, +y up, +z back) added to the hip pocket; nothing at full ADS | [0, 0, 0] | n |
| `hip.gripNode` | model node string | explicit pistol hand-contact point; this selected node bypasses the legacy grip-to-muzzle distance check | automatic candidate selection | n |
| `ads.eyeRelief` | float [0.02, 0.4] | m, full-ADS eye to the nearest gun / mount geometry in the line-of-sight tube (+-10 mm): gun moved along the view axis to it (closer too) | declared aim (`ads.aimNode`, sight / placement `aimNode`): pack eye; else at least 0.07, never past tube geometry behind the eye | n |
| `hold` | `pistol` / `shoulder` | hip pocket | body < 0.4 m and no `socket_butt` => `pistol` | n |

- Push along the view axis within [-0.15, 0.3] m; muzzle kept 0.05 m inside the server origin reach (1.9 m). Shot origin = drawn muzzle.
- Client override `config/mineassault/pose_overrides.json`: `{"<gun id>": {"hip": {"offset": [x, y, z]}, "ads": {"eyeRelief": m}}}`, each present field over the pack's; out of bounds => clamped + warned; read at startup + resource reload. Written by the tuner: `/ma pose [on|off]`, `hip <x> <y> <z>`, `relief <m>|clear`, `nudge <x|y|z|relief> <d>`, `step <m>`, `reset`, `print` (click copies the gun's `"pose"` snippet); keys `pose_axis` / `pose_plus` / `pose_minus` (unbound). Dev environment or permission 2.
- Hip placement: a shouldered gun seats its rear body behind and right of the eye. A pistol places its authored `grip_r`, `socket_righthand_pos`, or `gun_hand2` at the forward hand pocket, then turns about the right shoulder so the hand and gun travel together; without a hand node, its rear-body point is the placement fallback. Generic legacy grip nodes must be within 0.3 m (or 1.2× body length) of the muzzle. A pack can explicitly select an exceptional hand marker with `pose.hip.gripNode`; only that selected node bypasses the distance check. The node must exist in the gun model. `pose.hip.offset` still corrects an individual gun.
- Client debug: set `debugNodes = true` in `config/mineassault-client.toml`, or toggle `/ma pose nodes [on|off]` in a dev world / with permission 2. Every gun, attachment, and separate magazine node is drawn as a screen-space cross; sight, socket, grip, hip pivot, and butt points are labelled. The overlay reports visible node count, pocket/pivot/butt coordinates in metres, and the node closest to the screen centre.

### pose sets
`assets/<ns>/player_animator/<path>.json`, id `<ns>:<path>`; TACZ `player_animator` format. Loaded both sides from pack files at construction: server rig == client render.
- Required clips: `hold_upper`, `hold_lower`. Optional: AHF `GunPoses.select` / `fallback` / `onceClip` names (absent => fallback chain; no `lie*` => procedural prone; no fire/reload clip => none).
- Load error: no `animations`; required clip missing; names colliding ignoring case; bone outside PA's six + `body`; `*_bend`; channel != `rotation`/`position`; `easingArgs`; easing != linear/constant/inoutsine.
- `ns` = mod id => load error: built-ins (`mineassault:*`) never overridden; a gun opts into a pack set by id.
- One id per install (two packs => load error). Gun in another pack => `requires`.
- In pack `sha256` (handshake): pose drift => refused.

## Attachment
| field | type | unit | default | req |
|---|---|---|---|---|
| `slot` | slot name | | | y |
| `modifiers` | map stat -> `{addend: float = 0, percent: float = 0, multiplier: float = 1}` | | {} | n |
| `sight` | `{zoom: float >= 1 [] non-empty, pip: bool = false, aimNode: string?, lensNode: string (mesh node)?, reticle: RL .png?, reticleSize: float MOA > 0 = 60, reticleColor: #rrggbb = #ffffff, height: float mm >= 0 = 0, zeros: zeros, eyeRelief: float > 0?, mask: RL .png?, channels?: [{id, zoom, pip?, reticle?, reticleSize?, reticleColor?, misalignment?}]}` | `channels` is the canonical multi-optic list and each `id` pairs with model interface frames; per-channel settings override these defaults. Legacy node-name fields remain for unannotated assets during migration. PiP: `reticle` fills the picture square, `reticleSize` / `reticleColor` = load error; `mask` (`pip` only) fills the picture square over the reticle, under the eye-box shadow | none | n |
| `magnifier` | `{zoom: float >= 1, folded: transform}` | `magnifier` slot only; flipped up: x `zoom` on an upright gun-level non-PiP `sight`; down: `folded` after the placement | none | n |
| `mount` | `{length: float mm > 0}` | rail footprint; required in rail slots | none | n |
| `slots` | map slot -> slotDef (no `rail`) | nested (piggyback, offset mount) | {} | n |
| `suppressor` | bool | | false | n |
| `hideFlash` | bool | | false | n |
| `massKg` | float >= 0 | | 0 | n |
| `centerOfMass` | vec3 | metres in attachment-local axes | geometry-bounds center | n |
| `inertia` | vec3 | diagonal `[Ix, Iy, Iz]`, kg m^2 | geometry-box estimate | n |

- Stats: `rpm`, `damage`, `velocity`, `spread`, `recoilPitch`, `recoilYaw`, `adsTime`; over the whole mounted tree.
- Sight list (ADS cycle order): iron (no gun-level `sight` fitted, or no mounted `sight` at all) first, then every mounted `sight` depth first, slots in the table order above. Never empty. Aim point: placement `aimNode` > `sight.aimNode` > placement `aimOffset` (view as authored, not aligned: MW / TACZ) > attachment bounds centre.
- `sight.height` MUST equal the drawn aim point's height over the mount base: ballistic sight line (zero) != drawn one otherwise.
- Non-PiP reticle: collimated (image centre = sight axis at infinity), `reticleSize` = image width, object space (world zoom scales it on screen); drawn >= 16 px per 1080 px of window height; rgb x `reticleColor`, unlit; fades in over eased ADS 0.5..0.9. Window = `lensNode` bounds (mesh never drawn), else circle about the axis inscribed in the sight bounds, at their front. No `reticle` => none.
- Built-in reticles `mineassault:textures/reticle/<name>.png` (MOA): `red_dot` / `green_dot` / `dot` (white) 8 (2 MOA dot), `holo` 80 (65 MOA ring), `acog` 400 (chevron = aim point, BDC stadia).
- Eval `(base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)` over fitted attachments.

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
