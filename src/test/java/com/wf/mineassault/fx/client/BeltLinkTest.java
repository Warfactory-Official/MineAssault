package com.wf.mineassault.fx.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BeltLinkTest {
    private static final Path PACKS = Path.of(System.getProperty("mineassault.contentPacks", "content/packs"));

    @Test
    void onlyDisintegratingBeltsShedALink() {
        ResourceLocation link = ResourceLocation.parse("t:link"), empty = ResourceLocation.parse("t:empty");
        assertEquals(empty, MuzzleFx.shedLink(new MagazineDef.Belt(link, 0.014F, empty, true)));
        assertNull(MuzzleFx.shedLink(new MagazineDef.Belt(link, 0.014F, empty, false)));
        assertNull(MuzzleFx.shedLink(null));
    }

    @Test
    void shippedEmptyLinkModelsExist() throws IOException {
        List<String> missing = new ArrayList<>();
        int belts = 0;
        try (Stream<Path> files = Files.walk(PACKS)) {
            for (Path p : files.filter(p -> p.toString().contains("magazines") && p.toString().endsWith(".json")).toList()) {
                JsonObject mag = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
                if (!mag.has("belt")) continue;
                belts++;
                ResourceLocation empty = ResourceLocation.parse(mag.getAsJsonObject("belt").get("empty").getAsString());
                Path pack = PACKS.resolve(PACKS.relativize(p).getName(0));
                if (!Files.isRegularFile(pack.resolve("assets/" + empty.getNamespace() + "/" + empty.getPath()))) {
                    missing.add(p + ": " + empty);
                }
            }
        }
        assertTrue(belts >= 15, "belt magazines: " + belts);
        assertEquals(List.of(), missing);
    }

    @Test
    void emptyLinksCarryNothingOfTheRound() throws IOException {
        List<String> loose = new ArrayList<>();
        try (Stream<Path> files = Files.walk(PACKS)) {
            for (Path p : files.filter(p -> p.toString().endsWith("_empty.glb")).toList()) {
                ByteBuffer glb = ByteBuffer.wrap(Files.readAllBytes(p)).order(ByteOrder.LITTLE_ENDIAN);
                JsonObject doc = JsonParser.parseString(new String(glb.array(), 20, glb.getInt(12), StandardCharsets.UTF_8)).getAsJsonObject();
                float shell = Float.NaN;
                for (JsonElement mesh : doc.getAsJsonArray("meshes")) {
                    for (JsonElement prim : mesh.getAsJsonObject().getAsJsonArray("primitives")) {
                        JsonObject box = doc.getAsJsonArray("accessors").get(prim.getAsJsonObject().getAsJsonObject("attributes")
                                .get("POSITION").getAsInt()).getAsJsonObject();
                        if (Float.isNaN(shell)) shell = box.getAsJsonArray("max").get(2).getAsFloat();
                        else if (box.getAsJsonArray("min").get(2).getAsFloat() > shell) loose.add(p.getFileName().toString());
                    }
                }
            }
        }
        assertEquals(List.of(), loose);
    }
}
