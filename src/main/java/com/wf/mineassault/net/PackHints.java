package com.wf.mineassault.net;

import com.wf.mineassault.pack.ContentPack;
import net.minecraft.resources.ResourceKey;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Appended to NeoForge's registry-sync unknown-keys disconnect: which namespaces point at content packs. */
public final class PackHints {
    private PackHints() {
    }

    /** Empty => every unknown namespace is a mod id. */
    public static String hint(Collection<? extends ResourceKey<?>> unknown, Predicate<String> isModId,
                              List<ContentPack> local) {
        TreeMap<String, String> localNs = new TreeMap<>();
        for (ContentPack p : local) {
            p.defs().forEach(id -> localNs.putIfAbsent(id.getNamespace(), p.id()));
        }
        Set<String> absent = new TreeSet<>(), stale = new TreeSet<>();
        for (ResourceKey<?> k : unknown) {
            String ns = k.location().getNamespace();
            if (localNs.containsKey(ns)) {
                stale.add(ns + " (pack " + localNs.get(ns) + ")");
            } else if (!isModId.test(ns)) {
                absent.add(ns);
            }
        }
        if (absent.isEmpty() && stale.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder("\n\nMineAssault content packs:");
        if (!absent.isEmpty()) {
            b.append("\nNo installed pack provides namespace(s) ").append(String.join(", ", absent)).append('.');
        }
        if (!stale.isEmpty()) {
            b.append("\nInstalled pack differs from the server's: ").append(String.join(", ", stale)).append('.');
        }
        return b.append("\nCopy the server's <game dir>/mineassault/packs.").toString();
    }
}
