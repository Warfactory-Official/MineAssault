package com.wf.mineassault.net;

import com.wf.mineassault.pack.ContentPack;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackHintsTest {
    static ResourceKey<?> item(String id) {
        return ResourceKey.create(Registries.ITEM, ResourceLocation.parse(id));
    }

    @Test
    void namesPackNamespaces() {
        ContentPack local = new ContentPack("mwarchive.x", "", List.of(), Path.of("x"), false, false, "00",
                List.of(ResourceLocation.parse("mwarchive:x/gun")));
        String h = PackHints.hint(List.of(item("mwwarzone:w/m4"), item("mwarchive:x/other"), item("somemod:thing")),
                Set.of("minecraft", "somemod")::contains, List.of(local));
        assertTrue(h.contains("No installed pack provides namespace(s) mwwarzone."), h);
        assertTrue(h.contains("mwarchive (pack mwarchive.x)"), h);
        assertTrue(!h.contains("somemod"), h);
    }

    @Test
    void silentForModNamespaces() {
        assertEquals("", PackHints.hint(List.of(item("somemod:thing")), "somemod"::equals, List.of()));
    }
}
