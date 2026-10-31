package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.packs.api.PackHost;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

/** Scans a detached host over {@code providers} + {@code dir}, then loads. */
public final class PackTestHost {
    private PackTestHost() {
    }

    public static Content load(List<PackHost.Provider> providers, Path dir, Predicate<String> mods) {
        return PackHost.detached(MineAssault.packSpec(), providers, dir).scan(p -> PackLoader.load(p, mods));
    }

    public static Content load(List<PackHost.Provider> providers, Path dir, Predicate<String> mods,
                               Predicate<String> systemOn) {
        return PackHost.detached(MineAssault.packSpec(), providers, dir)
                .scan(p -> PackLoader.load(p, mods, systemOn));
    }
}
