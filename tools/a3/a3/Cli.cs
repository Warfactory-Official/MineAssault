namespace AnimImport.A3;

public static class Cli {
    public const string AddonsVariable = "ARMA3_ADDONS";

    public static string DefaultAddons() {
        if (Environment.GetEnvironmentVariable(AddonsVariable) is { Length: > 0 } env) {
            return env;
        }

        return OperatingSystem.IsWindows()
            ? @"C:\Program Files (x86)\Steam\steamapps\common\Arma 3\Addons"
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".local/share/Steam/steamapps/common/Arma 3/Addons");
    }
}
