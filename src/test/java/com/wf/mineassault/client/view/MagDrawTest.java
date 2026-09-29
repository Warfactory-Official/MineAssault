package com.wf.mineassault.client.view;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.vendor.jgltf.model.AnimationModel;
import com.wf.gemrender.vendor.jgltf.model.GltfModel;
import com.wf.gemrender.vendor.jgltf.model.io.GltfModelReader;
import com.wf.gemrender.vendor.mcgltf.animation.GltfAnimationCreator;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Magazine shown at the gun's magazine node: own model per magazine, swap at the clip's hidden point. */
class MagDrawTest {
    static final Path PACKS = Path.of(System.getProperty("mineassault.testPacks"));
    static final Content C = PackLoader.link(PackLoader.load(null, PACKS, ns -> false));
    static final GunDef GUN = C.guns().get(ResourceLocation.parse("matestg:magtest"));
    static final MagazineDef BOX = C.magazines().get(ResourceLocation.parse("matest:mag_box"));
    static final MagazineDef DRUM = C.magazines().get(ResourceLocation.parse("matest:mag_drum"));
    static final MagazineDef STANAG = C.magazines().get(ResourceLocation.parse("matest:stanag"));

    static MagDraw seated(MagazineDef m, int rounds) {
        return MagDraw.of(GUN, m, rounds, 0, null, false, 0, Float.POSITIVE_INFINITY);
    }

    @Test
    void eachMagazineDrawsItsOwnModel() {
        MagDraw box = seated(BOX, 20);
        MagDraw drum = seated(DRUM, 100);
        assertTrue(box.modelled() && drum.modelled(), "both modelled => gun mesh hidden");
        assertNotEquals(box.def().display().model(), drum.def().display().model());
        assertEquals(ResourceLocation.parse("matest:models/mag_drum.gltf"), drum.def().display().model());
        assertNull(box.render(), "magazineRender optional");
        assertEquals(0.8F, drum.render().transforms().getFirst().scale().x(), 1e-6);
        assertFalse(seated(STANAG, 30).modelled(), "no model => gun's own mesh");
    }

    @Test
    void reloadSwapsAtTheHiddenPoint() {
        MagDraw.Incoming drum = new MagDraw.Incoming(DRUM, 100);
        assertSame(BOX, MagDraw.of(GUN, BOX, 7, 0, drum, true, 0.49F, 0.5F).def(), "old magazine out");
        assertEquals(7, MagDraw.of(GUN, BOX, 7, 0, drum, true, 0.49F, 0.5F).rounds());
        assertSame(DRUM, MagDraw.of(GUN, BOX, 7, 0, drum, true, 0.5F, 0.5F).def(), "new magazine in");
        assertEquals(100, MagDraw.of(GUN, BOX, 7, 0, drum, true, 0.5F, 0.5F).rounds());
        assertSame(BOX, MagDraw.of(GUN, BOX, 7, 0, drum, false, 0.9F, 0.5F).def(), "no reload => seated");
        assertSame(BOX, MagDraw.of(GUN, BOX, 7, 0, drum, true, 0.9F, Float.POSITIVE_INFINITY).def(),
                "clip never hides => seated until the server swaps");
        assertSame(DRUM, MagDraw.of(GUN, null, 0, 0, drum, true, 0, 0.5F).def(), "none seated => incoming");
        assertNull(MagDraw.of(GUN, null, 0, 0, drum, false, 0, 0.5F), "none seated, no reload => none");
    }

    /** matestg:magtest `reload` hides ammoModel from 0.5 s to 0.7 s; `idle` never. */
    @Test
    void clipHiddenPoint() throws IOException {
        Path src = PACKS.resolve("matest_guns/assets/matestg/models/magtest.gltf");
        JsonObject json = JsonParser.parseString(Files.readString(src)).getAsJsonObject();
        for (JsonElement b : json.getAsJsonArray("buffers")) {
            JsonObject o = b.getAsJsonObject();
            o.remove("extras");
            o.addProperty("uri", src.resolveSibling(o.get("uri").getAsString()).toUri().toString());
        }
        json.remove("images");
        json.remove("textures");
        json.remove("materials");
        for (JsonElement m : json.getAsJsonArray("meshes")) {
            m.getAsJsonObject().getAsJsonArray("primitives").get(0).getAsJsonObject().remove("material");
        }
        Path copy = Files.createTempFile("magtest", ".gltf");
        Files.writeString(copy, json.toString());
        GltfModel gltf = new GltfModelReader().read(copy);
        Files.delete(copy);
        NodeTable table = NodeTable.of(gltf.getNodeModels());
        int mag = table.slotOfName(GunRig.MAG);
        float hidden = Float.NaN;
        float idle = Float.NaN;
        for (AnimationModel a : gltf.getAnimationModels()) {
            GltfAnimation c = GltfAnimation.of(a.getName(), GltfAnimationCreator.createGltfAnimation(a), table);
            float t = GunRig.firstHidden(table, c, mag);
            if (a.getName().equals("reload")) {
                hidden = t;
            } else {
                idle = t;
            }
        }
        assertEquals(0.5F, hidden, 1.01F / GunRig.SWAP_HZ);
        assertEquals(Float.POSITIVE_INFINITY, idle);
        assertNotNull(GUN.display().model());
    }
}
