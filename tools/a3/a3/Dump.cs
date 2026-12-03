using System.Globalization;
using System.IO.Compression;
using System.Text;
using System.Text.Json;

namespace AnimImport.A3;

/// <summary>
/// Engine-neutral dump: per move / gesture one <c>.json.gz</c> of raw RTM frames (Arma frame, local transforms as stored, bones of
/// <see cref="Keep"/> only) plus <c>skeleton.json</c>. Deterministic.
/// </summary>
public static class Dump {
    private static readonly string[] Body = [
        "pelvis", "spine", "spine1", "spine2", "spine3", "neck", "neck1", "head",
        "leftshoulder", "leftarm", "leftarmroll", "leftforearm", "leftforearmroll", "lefthand",
        "rightshoulder", "rightarm", "rightarmroll", "rightforearm", "rightforearmroll", "righthand",
        "leftupleg", "leftuplegroll", "leftleg", "leftlegroll", "leftfoot", "lefttoebase",
        "rightupleg", "rightuplegroll", "rightleg", "rightlegroll", "rightfoot", "righttoebase",
        "weapon", "launcher", "camera", "eyeleft", "eyeright"
    ];

    private static readonly string[] Categories = ["rifle", "pistol", "launcher", "binocular", "unarmed"];
    private static readonly string[] Tokens = ["rfl", "pst", "lnr", "bin", "non"];

    public static void Run(string[] args) {
        string addons = Cli.DefaultAddons(), outDir = "tools/a3_dump";
        var want = new HashSet<string>(["rifle", "pistol", "launcher"]);
        bool gestures = true;

        for (int i = 0; i < args.Length; i += 2) {
            switch (args[i]) {
                case "--addons": addons = args[i + 1]; break;
                case "--out": outDir = args[i + 1]; break;
                case "--category": want = [.. args[i + 1].Split(',')]; break;
                case "--gestures": gestures = args[i + 1] == "yes"; break;
                default: throw new ArgumentException($"unknown argument {args[i]}: dump [--addons DIR] [--out DIR] [--category rifle,pistol,launcher,binocular,unarmed,ladder] [--gestures yes|no]");
            }
        }

        var pbos = Directory.GetFiles(addons, "anims_f*.pbo").Order().Select(p => new Pbo(p)).ToList();
        var anims = pbos.Single(p => Path.GetFileName(p.Path) == "anims_f.pbo");
        var data = pbos.Single(p => Path.GetFileName(p.Path) == "anims_f_data.pbo");
        var root = RapConfig.Parse(anims.Read(@"config\sdr\config.bin"));
        var moves = root.Child("CfgMovesMaleSdr")!.Child("States")!;
        var gest = root.Child("CfgGesturesMale")!.Child("States")!;
        var pivots = Pivots.Read(data.Read(@"skeleton\skeletonpivots.p3d"));
        var counts = new SortedDictionary<string, int>();
        int missing = 0;

        Directory.CreateDirectory(outDir);
        WriteSkeleton(Path.Combine(outDir, "skeleton.json"), pivots);

        foreach (var (name, cls) in moves.Classes.OrderBy(c => c.Key, StringComparer.Ordinal)) {
            int t = Array.FindIndex(Tokens, k => name.Contains("W" + k, StringComparison.OrdinalIgnoreCase));
            string cat = t >= 0 ? Categories[t] : name.StartsWith("Ladder", StringComparison.OrdinalIgnoreCase) ? "ladder" : "other";

            if (!want.Contains(cat) || cls.Text("file") is not { Length: > 0 } file) {
                continue;
            }

            if (!Emit(pbos, Path.Combine(outDir, "moves", cat), name, "move", cat, file, cls, SpeedOf(cls), counts)) {
                missing++;
            }
        }

        if (gestures) {
            foreach (var (name, cls) in gest.Classes.OrderBy(c => c.Key, StringComparer.Ordinal)) {
                if (cls.Text("file") is not { Length: > 0 } file) {
                    continue;
                }

                if (!Emit(pbos, Path.Combine(outDir, "gestures"), name, "gesture", "gesture", file, cls, SpeedOf(cls), counts)) {
                    missing++;
                }
            }
        }

        foreach (var (k, v) in counts) {
            Console.WriteLine($"{k}: {v}");
        }

        Console.WriteLine($"no rtm found: {missing}");

        foreach (var p in pbos) {
            p.Dispose();
        }
    }

    private static double SpeedOf(CfgClass c) {
        double s = c.Number("speed") ?? 1;

        return s >= 1e9 ? 0 : s < 0 ? 1 / -s : s;
    }

    private static string Rtm(string file) {
        string f = file.ToLowerInvariant().Replace('/', '\\').TrimStart('\\');

        if (f.StartsWith(@"a3\anims_f\data\", StringComparison.Ordinal)) {
            f = f[@"a3\anims_f\data\".Length..];
        }

        return f.EndsWith(".rtm", StringComparison.Ordinal) ? f : f + ".rtm";
    }

    private static bool Emit(List<Pbo> pbos, string dir, string name, string kind, string cat, string file, CfgClass cls, double speed, SortedDictionary<string, int> counts) {
        string rtm = Rtm(file);
        var pbo = pbos.FirstOrDefault(p => p.Contains(rtm));

        if (pbo == null) {
            return false;
        }

        RtmClip clip;

        try {
            clip = RtmClip.Parse(pbo.Read(rtm));
        }
        catch (InvalidDataException) {
            counts[$"unparsed {kind}"] = counts.GetValueOrDefault($"unparsed {kind}") + 1;

            return true;
        }

        var idx = Body.Select(b => Array.FindIndex(clip.Bones, x => x.Equals(b, StringComparison.OrdinalIgnoreCase))).ToArray();

        if (idx.Any(i => i < 0)) {
            counts[$"skipped (bones) {kind}"] = counts.GetValueOrDefault($"skipped (bones) {kind}") + 1;

            return true;
        }

        Directory.CreateDirectory(dir);

        using var ms = new MemoryStream();

        using (var w = new Utf8JsonWriter(ms)) {
            w.WriteStartObject();
            w.WriteString("name", name);
            w.WriteString("kind", kind);
            w.WriteString("category", cat);
            w.WriteString("file", rtm);
            w.WriteString("pbo", Path.GetFileName(pbo.Path));
            w.WriteNumber("speed", Math.Round(speed, 6));
            WriteOpt(w, "mask", cls.Text("mask"));
            WriteOpt(w, "interpolateFrom", cls.Text("interpolateFrom"));
            WriteOpt(w, "interpolateTo", cls.Get("interpolateTo") is object[] ? string.Join(",", ((object[])cls.Get("interpolateTo")!).Select(x => x?.ToString())) : cls.Text("interpolateTo"));
            WriteOpt(w, "connectFrom", cls.Text("connectFrom"));
            WriteOpt(w, "looped", cls.Get("looped")?.ToString());
            WriteOpt(w, "variantAfter", cls.Get("variantAfter") is object[] va ? string.Join(",", va.Select(x => x?.ToString())) : null);
            w.WriteStartArray("step");
            w.WriteNumberValue(Math.Round(clip.Step.X, 6));
            w.WriteNumberValue(Math.Round(clip.Step.Y, 6));
            w.WriteNumberValue(Math.Round(clip.Step.Z, 6));
            w.WriteEndArray();
            w.WriteStartArray("bones");

            foreach (string b in Body) {
                w.WriteStringValue(b);
            }

            w.WriteEndArray();
            w.WriteStartArray("times");

            foreach (double t in clip.Times) {
                w.WriteNumberValue(Math.Round(t, 6));
            }

            w.WriteEndArray();
            w.WriteStartArray("rot");

            for (int f = 0; f < clip.Frames; f++) {
                w.WriteStartArray();

                foreach (int i in idx) {
                    var q = clip.Rot[f][i];

                    foreach (double c in new[] { q.X, q.Y, q.Z, q.W }) {
                        w.WriteNumberValue(Math.Round(c, 6));
                    }
                }

                w.WriteEndArray();
            }

            w.WriteEndArray();
            w.WriteStartArray("pos");

            for (int f = 0; f < clip.Frames; f++) {
                w.WriteStartArray();

                foreach (int i in idx) {
                    var p = clip.Pos[f][i];

                    foreach (double c in new[] { p.X, p.Y, p.Z }) {
                        w.WriteNumberValue(Math.Round(c, 6));
                    }
                }

                w.WriteEndArray();
            }

            w.WriteEndArray();
            w.WriteEndObject();
        }

        string path = Path.Combine(dir, name + ".json.gz");

        using (var fs = File.Create(path))
        using (var gz = new GZipStream(fs, CompressionLevel.Optimal)) {
            ms.Position = 0;
            ms.CopyTo(gz);
        }

        File.SetLastWriteTimeUtc(path, DateTime.UnixEpoch);
        counts[$"{kind} {cat}"] = counts.GetValueOrDefault($"{kind} {cat}") + 1;

        return true;
    }

    private static void WriteOpt(Utf8JsonWriter w, string key, string? v) {
        if (!string.IsNullOrEmpty(v)) {
            w.WriteString(key, v);
        }
    }

    private static void WriteSkeleton(string path, Dictionary<string, V> pivots) {
        var sb = new StringBuilder();

        sb.Append("{\n  \"frame\": \"Arma: +X right, +Y up, +Z forward; rest pivots as read from skeletonpivots.p3d (pelvis at origin)\",\n");
        sb.Append("  \"rtm\": \"rot = local quaternion (x y z w) per bone per frame, pos = local translation relative to the rest pivot (pelvis absolute); weapon, launcher, camera are root-level\",\n");
        sb.Append("  \"parents\": {");
        sb.Append(string.Join(", ", new[] {
            ("pelvis", ""), ("spine", "pelvis"), ("spine1", "spine"), ("spine2", "spine1"), ("spine3", "spine2"), ("neck", "spine3"), ("neck1", "neck"), ("head", "neck1"),
            ("leftshoulder", "spine3"), ("leftarm", "leftshoulder"), ("leftarmroll", "leftarm"), ("leftforearm", "leftarmroll"), ("leftforearmroll", "leftforearm"), ("lefthand", "leftforearmroll"),
            ("rightshoulder", "spine3"), ("rightarm", "rightshoulder"), ("rightarmroll", "rightarm"), ("rightforearm", "rightarmroll"), ("rightforearmroll", "rightforearm"), ("righthand", "rightforearmroll"),
            ("leftupleg", "pelvis"), ("leftuplegroll", "leftupleg"), ("leftleg", "leftuplegroll"), ("leftlegroll", "leftleg"), ("leftfoot", "leftlegroll"), ("lefttoebase", "leftfoot"),
            ("rightupleg", "pelvis"), ("rightuplegroll", "rightupleg"), ("rightleg", "rightuplegroll"), ("rightlegroll", "rightleg"), ("rightfoot", "rightlegroll"), ("righttoebase", "rightfoot"),
            ("eyeleft", "head"), ("eyeright", "head"), ("weapon", ""), ("launcher", ""), ("camera", "")
        }.Select(p => $"\"{p.Item1}\": \"{p.Item2}\"")));
        sb.Append("},\n  \"pivots\": {");
        sb.Append(string.Join(", ", Body.Where(pivots.ContainsKey).Select(b => FormattableString.Invariant($"\"{b}\": [{Math.Round(pivots[b].X, 6)}, {Math.Round(pivots[b].Y, 6)}, {Math.Round(pivots[b].Z, 6)}]"))));
        sb.Append("}\n}\n");
        File.WriteAllText(path, sb.ToString());
    }
}
