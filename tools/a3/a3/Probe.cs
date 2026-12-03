namespace AnimImport.A3;

/// <summary>Inventory of what the Arma 3 config offers (moves by weapon token, gestures).</summary>
public static class Probe {
    public static void Run(string[] args) {
        if (args.Length > 0 && args[0] == "--names") {
            using var a = new Pbo(Path.Combine(Cli.DefaultAddons(), "anims_f.pbo"));
            var root = RapConfig.Parse(a.Read(@"config\sdr\config.bin"));
            string kind = args[1];
            var set = kind == "gestures" ? root.Child("CfgGesturesMale")!.Child("States")! : root.Child("CfgMovesMaleSdr")!.Child("States")!;

            foreach (var (name, c) in set.Classes) {
                if (kind == "gestures" || System.Text.RegularExpressions.Regex.IsMatch(name, kind, System.Text.RegularExpressions.RegexOptions.IgnoreCase)) {
                    Console.WriteLine($"{name}\t{c.Text("file")}\t{c.Text("mask")}\t{c.Number("speed")}\t{c.Text("interpolateFrom")}");
                }
            }

            return;
        }

        string addons = args.Length > 1 && args[0] == "--addons" ? args[1] : Cli.DefaultAddons();

        foreach (string name in Directory.GetFiles(addons, "anims_f*.pbo").Order()) {
            using var pbo = new Pbo(name);
            var configs = pbo.Names.Where(n => n.EndsWith("config.bin")).ToList();
            Console.WriteLine($"{Path.GetFileName(name)}: {pbo.Names.Count()} entries, rtm {pbo.Names.Count(n => n.EndsWith(".rtm"))}, config {string.Join(" ", configs)}");

            foreach (string c in configs) {
                CfgClass root;

                try {
                    root = RapConfig.Parse(pbo.Read(c));
                }
                catch (Exception e) {
                    Console.WriteLine($"  {c}: {e.Message}");
                    continue;
                }

                Console.WriteLine($"  {c}: top classes {string.Join(",", root.Classes.Keys.Take(12))}");

                foreach (string section in new[] { "CfgMovesMaleSdr", "CfgGesturesMale", "CfgMovesBasic" }) {
                    if (root.Child(section) is not { } s) {
                        continue;
                    }

                    var states = s.Child("States") ?? s;
                    Console.WriteLine($"    {section}: {states.Classes.Count} classes");

                    var tokens = states.Classes.Keys
                        .Select(k => System.Text.RegularExpressions.Regex.Match(k, @"W(non|rfl|pst|lnr|bin|snp)", System.Text.RegularExpressions.RegexOptions.IgnoreCase).Value.ToLowerInvariant())
                        .GroupBy(t => t).OrderBy(g => g.Key);

                    Console.WriteLine("      weapon tokens: " + string.Join(", ", tokens.Select(g => $"{(g.Key.Length == 0 ? "-" : g.Key)}={g.Count()}")));
                }
            }
        }
    }
}
