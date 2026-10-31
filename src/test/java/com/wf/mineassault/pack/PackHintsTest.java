package com.wf.mineassault.pack;

import com.google.gson.JsonObject;
import com.wf.wflib.packs.api.Pack;
import com.wf.wflib.packs.api.Pack.Origin;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackHintsTest {
    static ResourceKey<?> item(String id) {
        return ResourceKey.create(Registries.ITEM, ResourceLocation.parse(id));
    }

    @Test
    void namesPackNamespaces() {
        ContentPack local = content("mwarchive.x", Origin.DIRECTORY, "", List.of(ResourceLocation.parse("mwarchive:x/gun")));
        String h = PackHints.hint(List.of(item("mwwarzone:w/m4"), item("mwarchive:x/other"), item("somemod:thing")),
                Set.of("minecraft", "somemod")::contains, List.of(local));
        assertTrue(h.contains("No installed pack provides namespace(s) mwwarzone."), h);
        assertTrue(h.contains("mwarchive (pack mwarchive.x)"), h);
        assertTrue(!h.contains("somemod"), h);
    }

    static ContentPack pack(String id, String mod, String def) {
        return content(id, mod.isEmpty() ? Origin.DIRECTORY : Origin.JAR, mod, List.of(ResourceLocation.parse(def)));
    }

    private static ContentPack content(String id, Origin origin, String mod, List<ResourceLocation> defs) {
        return new ContentPack(new Pack(id, "", List.of(), Path.of("x"), Path.of("x"), origin, mod, "00",
                new JsonObject()), "", defs);
    }

    @Test
    void staleJarPackAsksForTheServersMod() {
        String h = PackHints.hint(List.of(item("mwnakara:n/gun2")), "minecraft"::equals,
                List.of(pack("mwnakara.n", "nakaraguns", "mwnakara:n/gun")));
        assertTrue(h.contains("mwnakara (pack mwnakara.n from mod nakaraguns)"), h);
        assertTrue(h.contains("Use the server's versions of content mods"), h);
        assertFalse(h.contains("mineassault/packs"), h);
    }

    @Test
    void staleExternalAsksForThePacksDir() {
        String h = PackHints.hint(List.of(item("mwx:x/gun2")), "minecraft"::equals,
                List.of(pack("mwx.x", "", "mwx:x/gun")));
        assertTrue(h.contains("Copy the server's <game dir>/mineassault/packs."), h);
        assertFalse(h.contains("content mods"), h);
    }

    @Test
    void absentNamesBoth() {
        String h = PackHints.hint(List.of(item("mwy:y/gun")), "minecraft"::equals, List.of());
        assertTrue(h.contains("content mods") && h.contains("mineassault/packs"), h);
    }

    @Test
    void silentForModNamespaces() {
        assertEquals("", PackHints.hint(List.of(item("somemod:thing")), "somemod"::equals, List.of()));
    }
}
