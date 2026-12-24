package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class ShotRulesTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(Ids.parse("matestg:rifle"));
    static final GunState S = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
            RIFLE.fireModes().getFirst(), Map.of());

    @Test
    void attachmentPatternChangesPelletSpread() {
        AttachmentDef base = C.attachments().get(ResourceLocation.parse("matest:suppressor"));
        AttachmentDef choke = new AttachmentDef(base.id(), base.display(), Slot.BARREL,
                Map.of(AttachmentDef.Stat.PATTERN, new AttachmentDef.Modifier(0, 0, 0.5F)), null, null,
                false, false, 0, 0, Map.of(), List.of(), null, null, false, null, List.of(), null, null, null);
        ((MappedRegistry<Item>) BuiltInRegistries.ITEM).unfreeze();
        GunState fitted = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                RIFLE.fireModes().getFirst(), Map.of(Slot.BARREL,
                new Mount(Holder.direct(new AttachmentItem(choke)), 0, 0, Map.of())));
        float pattern = Stats.eval(fitted, AttachmentDef.Stat.PATTERN, 8);
        assertEquals(4, pattern);
        Vec3 direction = new Vec3(0, 0, 1);
        var launch = new ShotRules.Launch(null, null, 1, 1, pattern);
        assertEquals(FireMath.pellet(direction, 2, 4, 123, 2), launch.pellet(direction, 2, 123, 2, Vec3.ZERO));
        assertNotEquals(FireMath.pellet(direction, 2, 8, 123, 2), launch.pellet(direction, 2, 123, 2, Vec3.ZERO));
        assertEquals(8, Stats.eval(S, AttachmentDef.Stat.PATTERN, 8));
    }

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
        ShotRules.Kick one = ShotRules.kick(RIFLE, S, null, 1, 0, Posture.STAND, Rest.NONE, 0, 100, 0, false, false, 1);
        ShotRules.Kick two = ShotRules.kick(RIFLE, S, null, 1, 0, Posture.STAND, Rest.NONE, 0, 100, 0, false, false, 2);
        assertEquals(2 * one.pitch(), two.pitch(), 1e-6);
        assertEquals(2 * one.yaw(), two.yaw(), 1e-6);
        assertEquals(one.stretch(), two.stretch());
    }
}
