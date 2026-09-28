package com.wf.mineassault.client.fx;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.round.Round;
import com.wf.wflib.ammo.Ammo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Muzzle presets, pass acoustics (closed forms vs brute force), pass sound choice, surfaces, mark inset. */
class FxTest {
    static final Content C = PackLoader.link(PackLoader.load(null, Path.of(System.getProperty("mineassault.testPacks")), ns -> false));

    static GunDef gun(String id) {
        return C.guns().get(ResourceLocation.parse(id));
    }

    @Test
    void presetFollowsFlashAndAttachments() {
        assertNull(MuzzleFx.preset(gun("matestg:lmg"), false, false), "flash none");
        assertSame(MuzzleFx.RIFLE, MuzzleFx.preset(gun("matestg:rifle"), false, false));
        assertSame(MuzzleFx.PISTOL, MuzzleFx.preset(gun("matestg:pistol"), false, false));
        assertSame(MuzzleFx.SUPPRESSED, MuzzleFx.preset(gun("matestg:rifle"), true, false), "suppressor");
        assertSame(MuzzleFx.SUPPRESSED, MuzzleFx.preset(gun("matestg:lmg"), true, false),
                "suppressor wins over flash none");
        MuzzleFx.Preset h = MuzzleFx.preset(gun("matestg:rifle"), false, true);
        assertEquals(0, h.size(), "hider: no flash");
        assertEquals(MuzzleFx.RIFLE.smoke(), h.smoke(), "hider keeps smoke");
        assertTrue(MuzzleFx.SUPPRESSED.size() < MuzzleFx.PISTOL.size() && MuzzleFx.SUPPRESSED.tint() < 1);
    }

    /** Arrival of the first shock = min over emission points of (emit time + travel), sampled along the track. */
    static double bruteCrack(double d, double v) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i <= 2_000_000; i++) {
            double x = i * 1e-5 * d * 20;
            best = Math.min(best, -x / v + Math.hypot(x, d) / Acoustics.C);
        }
        return best;
    }

    @Test
    void crackArrivalIsTheMachConeClosedForm() {
        for (double[] dv : new double[][]{{1, 900}, {4, 900}, {8, 400}, {3, 2000}}) {
            double d = dv[0], v = dv[1];
            assertEquals(bruteCrack(d, v), Acoustics.crackAfterClosest(d, v), 1e-6, "d " + d + " v " + v);
            double x = Acoustics.emissionBack(d, v);
            assertEquals(Acoustics.crackAfterClosest(d, v), -x / v + Math.hypot(x, d) / Acoustics.C, 1e-12,
                    "emission point reproduces the arrival");
        }
        assertTrue(Acoustics.crackLead(300, 2, 900) > 0, "downrange: crack before the report");
        assertEquals(300 / 900.0 + Acoustics.crackAfterClosest(2, 900),
                Math.hypot(300, 2) / Acoustics.C - Acoustics.crackLead(300, 2, 900), 1e-12);
    }

    @Test
    void closestApproachOfAStep() {
        double[] c = new double[2];
        Acoustics.closest(-10, 1, 0, 10, 1, 0, 0, 0, 0, c);
        assertEquals(0.5, c[0], 1e-12);
        assertEquals(1, c[1], 1e-12);
        Acoustics.closest(0, 0, 0, 10, 0, 0, -5, 3, 0, c);
        assertEquals(-0.5, c[0], 1e-12, "behind the step: unclamped parameter");
        assertEquals(Math.hypot(5, 3), c[1], 1e-12, "distance at the clamped end");
    }

    @Test
    void passSoundBySpeedAndCalibre() {
        RoundDef d556 = C.rounds().get(ResourceLocation.parse("matest:r556"));
        Round r556 = new Round(d556.variant(), Ammo.calibre(d556.variant().calibre()), d556.sounds());
        assertSame(r556.sounds().get("crack"), NearMiss.passSound(r556, 900), "pack crack");
        RoundDef d12g = C.rounds().get(ResourceLocation.parse("matest:r12g"));
        Round r12g = new Round(d12g.variant(), C.calibres().get(d12g.variant().calibre()), d12g.sounds());
        assertNull(r12g.sounds().get("crack"));
        assertSame(NearMiss.defaultCrack(r12g.caliberMm()), NearMiss.passSound(r12g, 400), "built-in crack");
        assertNull(NearMiss.passSound(r12g, 300), "subsonic, no flyby => none");
        assertSame(NearMiss.CRACK_SMALL, NearMiss.defaultCrack(5.56F));
        assertSame(NearMiss.CRACK_MEDIUM, NearMiss.defaultCrack(7.62F));
        assertSame(NearMiss.CRACK_LARGE, NearMiss.defaultCrack(12.7F));
        assertSame(NearMiss.CRACK_MEDIUM, NearMiss.defaultCrack(6.5F), "6.5 is medium");
    }

    /** Full queue drops the latest due, never the next to play; cancel dequeues an unstarted sound. */
    @Test
    void soundQueueKeepsTheSoonest() {
        GunAudio.reset();
        GunDef.Sound s = new GunDef.Sound(ResourceLocation.parse("matest:gun/fire"), 1, 1, 0, 16, 0);
        for (int i = 0; i < GunAudio.MAX_QUEUED; i++) {
            GunAudio.schedule(GunAudio.Kind.FIRE, GunAudio.point(s, 0, 0, 0), 10 + i, 0, "");
        }
        var first = GunAudio.point(s, 0, 0, 0);
        GunAudio.schedule(GunAudio.Kind.FIRE, first, 1, 0, "");
        assertEquals(GunAudio.MAX_QUEUED, GunAudio.QUEUE.size());
        assertSame(first, GunAudio.QUEUE.peek().sound(), "sooner sound queued");
        assertTrue(GunAudio.QUEUE.stream().noneMatch(d -> d.at() == 10 + GunAudio.MAX_QUEUED - 1), "latest dropped");
        GunAudio.schedule(GunAudio.Kind.FIRE, GunAudio.point(s, 0, 0, 0), 1e6, 0, "");
        assertTrue(GunAudio.QUEUE.stream().noneMatch(d -> d.at() == 1e6), "later than all: not queued");
        assertTrue(GunAudio.cancel(first));
        assertFalse(GunAudio.cancel(first), "cancelled once");
        assertEquals(10, GunAudio.QUEUE.peek().at());
        GunAudio.reset();
    }

    /** Shot of 3 pellets live at the pass: heard until all 3 end, whichever ends first. */
    @Test
    void pelletsFoldUntilTheLastEnds() {
        NearMiss.Fold f = new NearMiss.Fold();
        assertTrue(f.pass(7, 3));
        assertFalse(f.pass(7, 3), "second pellet of the shot");
        f.ended(7);
        f.ended(7);
        assertTrue(f.heard(7), "one pellet still flies");
        assertFalse(f.pass(7, 1));
        f.ended(7);
        assertFalse(f.heard(7));
        assertTrue(f.pass(7, 1), "next shot, same key");
    }

    @Test
    void surfacesFromSoundType() {
        assertSame(Surface.STONE, Surface.of(Blocks.STONE.defaultBlockState()));
        assertSame(Surface.STONE, Surface.of(Blocks.DEEPSLATE_BRICKS.defaultBlockState()));
        assertSame(Surface.WOOD, Surface.of(Blocks.OAK_PLANKS.defaultBlockState()));
        assertSame(Surface.METAL, Surface.of(Blocks.IRON_BLOCK.defaultBlockState()));
        assertSame(Surface.METAL, Surface.of(SoundType.COPPER_GRATE));
        assertSame(Surface.GLASS, Surface.of(Blocks.GLASS.defaultBlockState()));
        assertSame(Surface.DIRT, Surface.of(Blocks.GRASS_BLOCK.defaultBlockState()));
        assertSame(Surface.DIRT, Surface.of(Blocks.SAND.defaultBlockState()));
    }

    @Test
    void markStaysInsideTheFace() {
        assertEquals(10.05, ImpactFx.clampIn(10.0, 10), 1e-12);
        assertEquals(10.95, ImpactFx.clampIn(10.999, 10), 1e-12);
        assertEquals(10.5, ImpactFx.clampIn(10.5, 10), 1e-12);
        assertEquals(-4.95, ImpactFx.clampIn(-5.0, -5), 1e-12);
    }
}
