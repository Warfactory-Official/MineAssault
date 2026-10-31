package com.wf.mineassault.attach;

import com.wf.mineassault.attach.WeaponLight.Mode;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.pack.def.GunDef;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeaponLightModeTest {
    private static GunState bare() {
        return new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY, GunDef.FireMode.SEMI,
                Map.of());
    }

    @Test
    void theKeyStepsLaserFlashlightBothAndBackAround() {
        assertEquals(Mode.LASER, Mode.of(bare()));
        Mode m = Mode.LASER.next();
        assertEquals(Mode.FLASHLIGHT, m);
        assertEquals(Mode.BOTH, m.next());
        assertEquals(Mode.LASER, m.next().next());
    }

    @Test
    void eachModeIsWhatItSaysOnTheState() {
        GunState laser = Mode.LASER.apply(bare());
        assertFalse(laser.light());
        assertFalse(laser.laserOff());

        GunState flashlight = Mode.FLASHLIGHT.apply(bare());
        assertTrue(flashlight.light());
        assertTrue(flashlight.laserOff());

        GunState both = Mode.BOTH.apply(bare());
        assertTrue(both.light());
        assertFalse(both.laserOff());

        for (Mode mode : Mode.values()) {
            assertEquals(mode, Mode.of(mode.apply(bare())), "the state reads back as the mode that wrote it");
        }
    }

    @Test
    void onlyACombinedUnitsLaserFollowsTheMode() {
        GunState off = bare().withLaserOff(true);
        assertTrue(WeaponLight.laserShows(true, false, off), "a laser on its own is always on");
        assertFalse(WeaponLight.laserShows(true, true, off), "a combined unit's laser is off in flashlight mode");
        assertTrue(WeaponLight.laserShows(true, true, bare()));
        assertFalse(WeaponLight.laserShows(false, false, bare()), "no laser, nothing to show");
    }

    @Test
    void modeSurvivesEveryOtherChangeToTheState() {
        GunState s = Mode.FLASHLIGHT.apply(bare());
        assertTrue(s.withSight(0).withMagnifier(true).withUnder(false).withMode(GunDef.FireMode.AUTO).laserOff());
        assertEquals(s.laserOff(), s.withTree(Map.of()).laserOff());
        assertEquals(s.light(), s.withAttachments(Map.of()).light());
    }

    @Test
    void everyModeSurvivesTheWireAndTheSave() {
        for (Mode mode : Mode.values()) {
            GunState in = mode.apply(bare());

            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), null);
            GunState.STREAM_CODEC.encode(buf, in);
            assertEquals(in, GunState.STREAM_CODEC.decode(buf), mode + " over the wire");
            assertEquals(0, buf.readableBytes());

            var json = GunState.CODEC.encodeStart(JsonOps.INSTANCE, in).getOrThrow();
            assertEquals(in, GunState.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(), mode + " saved");
        }
    }

    @Test
    void aSaveFromBeforeTheModeLoadsWithTheLaserOn() {
        var json = GunState.CODEC.encodeStart(JsonOps.INSTANCE, bare().withLight(true)).getOrThrow();
        ((JsonObject) json).remove("laserOff");
        GunState loaded = GunState.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertTrue(loaded.light());
        assertFalse(loaded.laserOff());
    }
}
