package com.wf.mineassault.client;

import com.wf.mineassault.client.item.GeneratedModels;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * glTF def => builtin/entity; no model => flat icon of its own texture path + a fallback silhouette there; pack calibre
 * => WFLib cartridge template.
 */
class GeneratedModelsTest {
    static final Content C = PackLoader.link(PackLoader.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));

    @Test
    void flatIconsGetAModelAndAFallbackTexture() {
        Map<ResourceLocation, byte[]> f = GeneratedModels.files(C);
        String gun = new String(f.get(ResourceLocation.parse("matestg:models/item/shotgun.json")), StandardCharsets.UTF_8);
        assertTrue(gun.contains("builtin/entity"), gun);
        assertNull(f.get(ResourceLocation.parse("matestg:textures/item/shotgun.png")), "glTF def got a texture");
        String mag = new String(f.get(ResourceLocation.parse("matest:models/item/stanag.json")), StandardCharsets.UTF_8);
        assertEquals("{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"matest:item/stanag\"}}", mag);
        byte[] png = f.get(ResourceLocation.parse("matest:textures/item/stanag.png"));
        assertNotNull(png, "no fallback texture");
        assertEquals((byte) 0x89, png[0], "not a PNG");
        assertNull(f.get(ResourceLocation.parse("matest:textures/item/r556.png")), "rounds are WFLib variants: no item");
        assertEquals("{\"parent\":\"wflib:item/cartridge\"}", new String(f.get(ResourceLocation.parse(
                "matest:models/item/cartridge_12g.json")), StandardCharsets.UTF_8), "pack calibre cartridge model");
    }
}
