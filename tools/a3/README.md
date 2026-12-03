# a3
Arma 3 motion reader (copied from the Igblon importer, MA-owned from here). `ARMA3_ADDONS` = Addons dir (default Steam path).
- `dotnet run -- probe [--names gestures|<regex>]`: config inventory.
- `dotnet run -- dump --out ../a3_dump [--category rifle,pistol,launcher,binocular,unarmed,ladder] [--gestures yes|no]`: raw frames, deterministic. Untracked output (`tools/a3_dump`, ~120 MB).
- Dump: `skeleton.json` {frame, parents, pivots}; `moves/<cat>/<state>.json.gz`, `gestures/<class>.json.gz` {name, kind, category, file, pbo, speed (loops/s; 0 = held), mask, interpolateFrom/To, connectFrom, looped, step, bones[37], times[frame] (phase 0..1), rot[frame][bone*4 xyzw], pos[frame][bone*3]}.
- Frames: Arma +X right, +Y up, +Z forward. rot = local quaternion as stored (conjugated rotation of coordinate vectors, already inverted by the reader). pos = local offset from the rest pivot; pelvis absolute. `weapon`, `launcher`, `camera` root-level.
- Not dumped: fingers, face bones. 67 config entries name an RTM absent from the anims_f* pbos.
