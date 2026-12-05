package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.wear.GunClass;
import com.wf.mineassault.wear.PartRole;
import com.wf.mineassault.wear.WearMath;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static com.wf.mineassault.gun.GunLogicTest.C;
import static com.wf.mineassault.gun.GunLogicTest.gun;
import static com.wf.mineassault.gun.GunLogicTest.withMag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartWearTest {
    static GunDef wearing(GunDef g, float wear) {
        Maintenance m = g.maintenance();
        return g.withMaintenance(new Maintenance(m.family(), m.familyName(), m.gunClass(), wear, m.rainRate(),
                m.swimRate(), m.modularBarrel(), m.parts(), m.calibre(), m.length(), m.barrelGroup(), m.fragility()));
    }

    static GunState worn(GunState s, PartRole r, float used) {
        return s.withWear(s.wear().withUsed(r, used));
    }

    @Test
    void familyAndClassDefaultsResolve() {
        Maintenance rifle = gun("matestg:rifle").maintenance();
        assertEquals(ResourceLocation.parse("matestg:rifles_family"), rifle.family());
        assertEquals("Test rifle", rifle.familyName());
        assertEquals(GunClass.RIFLE_GAS, rifle.gunClass());
        assertEquals(GunClass.RIFLE_GAS.roles, rifle.parts().keySet());
        assertEquals(80, rifle.parts().get(PartRole.BOLT_GROUP).dp(), "family override");
        assertEquals(1, rifle.parts().get(PartRole.BOLT_GROUP).swap());
        assertEquals(Maintenance.DP, rifle.parts().get(PartRole.SPRING).dp());
        assertEquals(GunClass.RIFLE_GAS.wear, rifle.wear());
        assertFalse(rifle.modularBarrel());
        assertEquals(gun("matestg:carbine").maintenance().family(), rifle.family(), "shared family");
        assertTrue(gun("matestg:lmg").maintenance().modularBarrel(), "quick-change barrel => modular");
        assertEquals(ResourceLocation.parse("matestg:pistol"), gun("matestg:pistol").maintenance().family(),
                "no family def => own");
        assertEquals(GunClass.NONE, gun("matestg:disposable").maintenance().gunClass());
        assertTrue(gun("matestg:disposable").maintenance().parts().isEmpty());
    }

    @Test
    void catalogSharesFamilyPartsAndSplitsBarrels() {
        Map<ResourceLocation, Parts.Entry> cat = Parts.catalog(C);
        Parts.Entry bolt = cat.get(ResourceLocation.parse("matestg:part/rifles_family/bolt_group"));
        assertTrue(bolt.members().contains(ResourceLocation.parse("matestg:rifle")));
        assertTrue(bolt.members().contains(ResourceLocation.parse("matestg:carbine")));
        assertEquals(80, bolt.dp());
        GunDef rifle = gun("matestg:rifle");
        Parts.Key barrel = Parts.key(rifle, PartRole.BARREL);
        assertEquals(rifle.maintenance().calibre(), barrel.calibre());
        assertTrue(cat.containsKey(barrel.id()), barrel.id().toString());
        assertTrue(cat.keySet().stream().noneMatch(id -> id.getPath().contains("disposable")));
    }

    @Test
    void shotWearLandsOnTheSeededPicks() {
        GunDef g = wearing(gun("matestg:rifle"), 1);
        Maintenance m = g.maintenance();
        GunState s = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        s = s.withWear(s.wear().withSerial(1234));
        for (int i = 0; i < 25; i++) {
            s = GunLogic.fire(g, s, 0, i, true).after();
        }
        assertEquals(25, s.wear().points());
        PartRole[] roles = m.roles();
        float[] expect = new float[PartRole.values().length];
        for (int p = 0; p < 25; p++) {
            expect[roles[WearMath.pick(1234, p, m.weights(roles))].ordinal()]++;
        }
        for (PartRole r : roles) {
            float got = r == PartRole.BARREL ? s.barrel().wear() * m.parts().get(r).dp() : s.wear().used(r);
            assertEquals(expect[r.ordinal()], got, 1e-3, r.key());
        }
    }

    @Test
    void offAppliesNoWearAndIgnoresWornParts() {
        GunDef g = wearing(gun("matestg:rifle"), 1);
        GunState s = worn(GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30))), PartRole.FIRE_CONTROL, 100);
        s = worn(s, PartRole.BOLT_GROUP, 80);
        for (long seed = 0; seed < 200; seed++) {
            GunLogic.Shot sh = GunLogic.fire(g, s, 0, seed, false);
            assertFalse(sh.misfire());
            assertEquals(Bolt.READY, sh.after().bolt());
            assertSame(s.wear(), sh.after().wear());
        }
    }

    @Test
    void wornFireControlClicksWithoutConsuming() {
        GunDef g = gun("matestg:rifle");
        GunState s = worn(GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30))), PartRole.FIRE_CONTROL, 100);
        int clicks = 0;
        for (long seed = 0; seed < 4000; seed++) {
            GunLogic.Shot sh = GunLogic.fire(g, s, 0, seed, true);
            if (sh.misfire()) {
                clicks++;
                assertSame(s, sh.after(), "nothing consumed");
            }
        }
        assertEquals(2000, clicks, 150, "curve max 0.5 at condition 0");
        GunState fresh = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        for (long seed = 0; seed < 500; seed++) {
            assertFalse(GunLogic.fire(g, fresh, 0, seed, true).misfire());
        }
    }

    @Test
    void wornBoltJamsAtTheCurve() {
        GunDef g = gun("matestg:rifle");
        GunState s = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        int half = 0, dead = 0;
        for (long seed = 0; seed < 4000; seed++) {
            half += GunLogic.fire(g, worn(s, PartRole.BOLT_GROUP, 56), 0, seed, true).after().bolt() == Bolt.JAMMED ? 1 : 0;
            dead += GunLogic.fire(g, worn(s, PartRole.BOLT_GROUP, 80), 0, seed, true).after().bolt() == Bolt.JAMMED ? 1 : 0;
            assertEquals(Bolt.READY, GunLogic.fire(g, worn(s, PartRole.BOLT_GROUP, 32), 0, seed, true).after().bolt(),
                    "condition 0.6 => no part jams");
        }
        // condition 0.3: 0.5 (0.3 / 0.6)^2 = 0.125
        assertEquals(500, half, 80);
        assertEquals(2000, dead, 150);
    }

    static GunState dirty(GunState s, PartRole r, float dirt) {
        return s.withWear(s.wear().withDirt(r, dirt));
    }

    @Test
    void dirtyBoltJamsAtTheCleanCurve() {
        GunDef g = gun("matestg:rifle");
        GunState s = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        int jams = 0;
        for (long seed = 0; seed < 4000; seed++) {
            jams += GunLogic.fire(g, dirty(s, PartRole.BOLT_GROUP, 0.75F), 0, seed, true).after().bolt() == Bolt.JAMMED ? 1 : 0;
            assertEquals(Bolt.READY, GunLogic.fire(g, dirty(s, PartRole.BOLT_GROUP, 0.5F), 0, seed, true).after().bolt(),
                    "clean 0.5 => no jam");
        }
        // clean 0.25: 0.35 (0.25 / 0.5)^2 = 0.0875
        assertEquals(350, jams, 70);
        assertEquals(Maintenance.CLEAN.at(0.25F), PartWear.jamChance(g.maintenance(),
                dirty(s, PartRole.BOLT_GROUP, 0.75F)), 1e-6);
    }

    @Test
    void shotsAndMoistureFoulByRoleShareAndFragility() {
        GunDef g = gun("matestg:rifle");
        Maintenance m = g.maintenance();
        GunState s = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        GunState shot = PartWear.foul(m, s);
        assertEquals(Maintenance.DIRT_SHOT * PartRole.GAS_SYSTEM.shotFoul * m.fragility(),
                shot.wear().dirt(PartRole.GAS_SYSTEM), 1e-7);
        assertEquals(0, shot.wear().dirt(PartRole.BARREL), "barrel does not foul");
        GunState rain = PartWear.moisten(m, s, false), swim = PartWear.moisten(m, s, true);
        assertTrue(swim.wear().dirt(PartRole.FIRE_CONTROL) > 4 * rain.wear().dirt(PartRole.FIRE_CONTROL));
        assertTrue(rain.wear().dirt(PartRole.FIRE_CONTROL) > shot.wear().dirt(PartRole.FIRE_CONTROL) * 2,
                "a wet second fouls more than twice a shot");
    }

    @Test
    void cleaningStopsAtTheWearCondition() {
        GunDef g = gun("matestg:rifle");
        Maintenance m = g.maintenance();
        GunState s = GunLogic.chamberIfEmpty(g, withMag(g, mag(1, BALL, 30)));
        s = dirty(worn(s, PartRole.SPRING, 40), PartRole.SPRING, 0.9F);
        s = dirty(s, PartRole.BOLT_GROUP, 0.8F);
        assertTrue(PartWear.dirty(m, s));
        GunState c = PartWear.cleaned(m, s);
        assertEquals(0.4F, c.wear().dirt(PartRole.SPRING), 1e-6, "worn 40% => cleanliness caps at 60%");
        assertEquals(0, c.wear().dirt(PartRole.BOLT_GROUP));
        assertFalse(PartWear.dirty(m, c));
        assertEquals(0.1F, PartWear.cleaned(m, dirty(s, PartRole.SPRING, 0.1F)).wear().dirt(PartRole.SPRING), 1e-6,
                "already cleaner than the wear cap stays");
    }
}
