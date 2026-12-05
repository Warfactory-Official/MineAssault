package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShotRulesTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));
    static final GunState S = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
            RIFLE.fireModes().getFirst(), Map.of());

    @Test
    void movingAboveThresholdPerTick() {
        assertFalse(ShotRules.moving(ShotRules.MOVING, 0));
        assertTrue(ShotRules.moving(0.022, 0.022));
    }

    @Test
    void coneBlendsPostureOrMovingToAds() {
        GunDef.Spread sp = RIFLE.spread();
        float hip = ShotRules.cone(RIFLE, S, null, Posture.STAND, 0, false, 0, 0, true);
        float ads = ShotRules.cone(RIFLE, S, null, Posture.STAND, 1, false, 0, 0, true);
        float move = ShotRules.cone(RIFLE, S, null, Posture.STAND, 0, true, 0, 0, true);
        assertEquals(sp.stand() - sp.ads(), hip - ads, 1e-5);
        assertEquals(sp.move() - sp.stand(), move - hip, 1e-5);
    }

    @Test
    void kickScalesByExoGripStretchDoesNot() {
        ShotRules.Kick one = ShotRules.kick(RIFLE, S, null, 0, Posture.STAND, Rest.NONE, 0, 100, 0, false, false, 1);
        ShotRules.Kick two = ShotRules.kick(RIFLE, S, null, 0, Posture.STAND, Rest.NONE, 0, 100, 0, false, false, 2);
        assertEquals(2 * one.pitch(), two.pitch(), 1e-6);
        assertEquals(2 * one.yaw(), two.yaw(), 1e-6);
        assertEquals(one.stretch(), two.stretch());
    }
}
