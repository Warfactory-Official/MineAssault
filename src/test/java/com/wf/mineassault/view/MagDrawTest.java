package com.wf.mineassault.view;

import com.wf.mineassault.gun.MagIncoming;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Magazine shown at MAG_SOCKET: own model per magazine; the seated one until the server swaps it. */
class MagDrawTest {
    static final Path PACKS = Path.of(System.getProperty("mineassault.testPacks"));
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), PACKS, ns -> false));
    static final GunDef GUN = C.guns().get(ResourceLocation.parse("matestg:magtest"));
    static final MagazineDef BOX = C.magazines().get(ResourceLocation.parse("matest:mag_box"));
    static final MagazineDef DRUM = C.magazines().get(ResourceLocation.parse("matest:mag_drum"));
    static final MagazineDef STANAG = C.magazines().get(ResourceLocation.parse("matest:stanag"));

    static MagDraw seated(MagazineDef m, int rounds) {
        return MagDraw.of(GUN, m, rounds, 0, null, false, false);
    }

    @Test
    void eachMagazineDrawsItsOwnModel() {
        MagDraw box = seated(BOX, 20);
        MagDraw drum = seated(DRUM, 100);
        assertTrue(box.modelled() && drum.modelled());
        assertNotEquals(box.def().display().model(), drum.def().display().model());
        assertEquals(ResourceLocation.parse("matest:models/mag_drum.gltf"), drum.def().display().model());
        assertNull(box.render(), "magazineRender optional");
        assertFalse(seated(STANAG, 30).modelled(), "no model => gun's own mesh");
    }

    @Test
    void incomingShowsOnlyWhileNoneIsSeated() {
        MagIncoming drum = new MagIncoming(DRUM, 100);
        assertSame(BOX, MagDraw.of(GUN, BOX, 7, 0, drum, true, false).def(), "seated until the server swaps");
        assertEquals(7, MagDraw.of(GUN, BOX, 7, 0, drum, true, false).rounds());
        assertSame(DRUM, MagDraw.of(GUN, null, 0, 0, drum, true, false).def(), "none seated => incoming");
        assertEquals(100, MagDraw.of(GUN, null, 0, 0, drum, true, false).rounds());
        assertNull(MagDraw.of(GUN, null, 0, 0, drum, false, false), "none seated, no reload => none");
        assertSame(DRUM, MagDraw.of(GUN, BOX, 0, 0, drum, true, true).def(), "seated dropping => incoming");
        assertTrue(MagDraw.of(GUN, BOX, 0, 0, drum, true, true).incoming());
        assertFalse(MagDraw.of(GUN, BOX, 7, 0, drum, true, false).incoming());
        assertTrue(MagDraw.inStep(GunAction.MAG_IN_EMPTY) && MagDraw.inStep(GunAction.BELT_FEED)
                && !MagDraw.inStep(GunAction.RELOAD_TACTICAL) && !MagDraw.inStep(GunAction.BELT_REMOVE),
                "box-in / belt-feed steps follow the box-out => incoming");
    }
}
