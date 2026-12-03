using AnimImport.A3;

switch (args.FirstOrDefault()) {
    case "probe": Probe.Run(args[1..]); break;
    case "dump": Dump.Run(args[1..]); break;
    default: Console.Error.WriteLine("usage: a3 probe [--addons DIR | --names gestures|<move regex>] | dump [--out DIR] [--category ..] [--gestures yes|no]"); return 2;
}

return 0;
