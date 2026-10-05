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
        TreeMap<String, ContentPack> localNs = new TreeMap<>();
        for (ContentPack p : local) {
            p.defs().forEach(id -> localNs.putIfAbsent(id.getNamespace(), p));
        }
        Set<String> absent = new TreeSet<>(), stale = new TreeSet<>();
        boolean jar = false, dir = false;
        for (ResourceKey<?> k : unknown) {
            String ns = k.location().getNamespace();
            ContentPack p = localNs.get(ns);
            if (p != null) {
                boolean inJar = p.origin() == ContentPack.Origin.JAR;
                stale.add(ns + " (pack " + p.id() + (inJar ? " from mod " + p.mod() : "") + ")");
                jar |= inJar;
                dir |= !inJar;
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
        // Absent: in a server mod jar or its packs dir; unknown which.
        if (jar || !absent.isEmpty()) {
            b.append("\nUse the server's versions of content mods (jar packs).");
        }
        if (dir || !absent.isEmpty()) {
            b.append("\nCopy the server's <game dir>/mineassault/packs.");
        }
        return b.toString();
    }
}
