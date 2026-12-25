package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.aim.SwayTuning;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Packet + shot verdicts of one session; honest sight angles as {@link ServerFire#sight}. */
class ShotSessionTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(Ids.parse("matestg:rifle"));
    static final ResourceLocation BALL = Ids.parse("wflib:5.56x45/ball");
    static final Holder<Item> MAG = magItem();
    static final ShotSession.Body STILL = new ShotSession.Body(Posture.STAND, Rest.NONE, 0, 0, 1, 1, false, false, 0, SwayTuning.DEFAULT, false, true);
    /** {@code ServerConfig} defaults: deadzone cap 5 + turn lag 1.5. */
    static final float AIM_CAP = 6.5F;
    static final long NOW = 100 * 50_000_000L;
    static final ShotSession.World WORLD = new ShotSession.World() {
        @Override
        public Rest restNow(Rest stored) {
            return stored;
        }

        @Override
        public Vec3 origin() {
            return Vec3.ZERO;
        }

        @Override
        public Entity lock(GunDef def) {
            return null;
        }
    };

    static Holder<Item> magItem() {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return Holder.direct(new PackMagazineItem(C.magazines().get(Ids.parse("matest:stanag"))));
    }

    /** Session + rifle, 10 in the magazine, ball chambered; shots stored like {@code ServerFire}. */
    static final class Rig {
        final ShotSession s = new ShotSession(42);
        GunDef def = RIFLE;
        GunState gs = new GunState(Optional.of(new MagRef(MAG, new MagContents(List.of(new Run(BALL, 10)), 1))),
                MagContents.EMPTY, Optional.of(BALL), Bolt.READY, RIFLE.fireModes().getFirst(), Map.of());

        /** {@code [subTick, dYaw, dPitch]} per shot; zero sight angles => honest ones. */
        List<Verdict> fire(int seq, long clientTick, long now, float[]... shots) {
            Verdict packet = s.packet(seq, shots.length, clientTick, now);
            List<Verdict> out = new ArrayList<>();
            for (float[] k : shots) {
                if (packet != null) {
                    out.add(packet);
                    continue;
                }
                double t = clientTick + (double) k[0];
                float[] sight = new float[2];
                s.sight(def, SightGeometry.active(def, gs).selection(), 1, t, sight);
                FireShot.Shot shot = new FireShot.Shot(k[0], k[1], k[2], 0, 0, 0, sight[0], sight[1], 0);
                ShotSession.Judged j = s.judge(new ShotSession.Shot("rifle", def, gs, shot, t, STILL, AIM_CAP, 0, 1,
                        true, false, false), WORLD, now);
                if (j.fired() != null) {
                    gs = j.fired().shot().after();
                    charges.add(j.fired().charge());
                }
                out.add(j.verdict());
            }
            return out;
        }

        final List<Float> charges = new ArrayList<>();

        int left() {
            return GunLogic.roundsLeft(def, gs);
        }

        void trigger(boolean down, long clientTick, long now) {
            assertTrue(s.trigger("rifle", false, down, clientTick, def.mechanics().trigger(), now));
        }

        Rig with(Mechanics.Trigger trigger, Map<GunDef.FireMode, Mechanics.ModeDef> modes) {
            def = RIFLE.withMechanics(new Mechanics(new Mechanics.Delivery.Round(), trigger, modes, null, false,
                    Map.of()));
            return this;
        }
    }

    static final long TICK = 50_000_000L;

    /** Pull 0.25 s = 5 ticks from the press: no press / early => TRIGGER; semi => one shot per pull. */
    @Test
    void pullTriggerTimedFromThePress() {
        Rig r = new Rig().with(new Mechanics.Trigger.Pull(0.25F), Map.of());
        assertEquals(List.of(Verdict.TRIGGER), r.fire(0, 100, NOW, aim(0)), "no press");
        r.trigger(true, 101, NOW + TICK);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(1, 105, NOW + 5 * TICK, aim(0.5F)), "4.5 ticks into the pull");
        assertEquals(List.of(Verdict.FIRED), r.fire(2, 106, NOW + 6 * TICK, aim(0)));
        assertEquals(List.of(Verdict.TRIGGER), r.fire(3, 110, NOW + 10 * TICK, aim(0)), "semi: pull spent");
        r.trigger(false, 111, NOW + 11 * TICK);
        r.trigger(true, 112, NOW + 12 * TICK);
        assertEquals(List.of(Verdict.FIRED), r.fire(4, 117, NOW + 17 * TICK, aim(0)), "next pull");
    }

    /** The cone the owner fired with holds while its walking, jumping could still be news to the server; no longer. */
    @Test
    void coneHoldsAcrossAChangeOfMotion() {
        float still = cone(false, 0), walk = cone(true, 0), air = cone(false, 1);
        assertTrue(still < walk && still < air);
        assertEquals(walk, judged(walk, 0, true, true), 1e-4F, "set off: the server's tick has not seen it");
        assertEquals(still, judged(still, 5, false, true), 1e-4F, "stopped just now");
        assertEquals(air, judged(air, 0, false, false), 1e-4F, "jumped just now");
        assertEquals(still, judged(walk, 0, false, true), 1e-4F, "long still: no walking cone");
        assertEquals(still, judged(air, 0, false, true), 1e-4F, "long grounded");
    }

    private static float cone(boolean moving, float air) {
        Rig r = new Rig();
        GunLogic.Shot shot = GunLogic.fire(RIFLE, r.gs, 0, 0, true);
        return ShotRules.cone(RIFLE, r.gs, com.wf.mineassault.pack.Round.of(shot.round()), Posture.STAND, 0, moving, air, 0, true);
    }

    /** Fires {@code claimed} after 20 still ticks, then {@code walked} walking ones, in motion as given. */
    private static float judged(float claimed, int walked, boolean moving, boolean onGround) {
        Rig r = new Rig();
        for (int i = 0; i < 20 + walked; i++) {
            r.s.tick(new ShotSession.Tick("rifle", false, 0.1F, 0.1F, i < 20 ? 0 : 0.2, 0, true, false));
        }
        r.s.packet(0, 1, 100, NOW);
        float[] sight = new float[2];
        r.s.sight(r.def, SightGeometry.active(r.def, r.gs).selection(), 1, 100, sight);
        ShotSession.Body b = new ShotSession.Body(Posture.STAND, Rest.NONE, 0, 0, 1, 1, false, false, 0, SwayTuning.DEFAULT,
                moving, onGround);
        return r.s.judge(new ShotSession.Shot("rifle", r.def, r.gs, new FireShot.Shot(0, 0, 0, 0, 0, 0, sight[0], sight[1],
                claimed), 100, b, AIM_CAP, 0, 1, true, false, false), WORLD, NOW).fired().cone();
    }

    /** Press edge backdated within the clock bank: client times fit, the press arrived too recently => TRIGGER. */
    @Test
    void backdatedPressRefusedOnWallTime() {
        Rig r = new Rig().with(new Mechanics.Trigger.Pull(0.25F), Map.of());
        r.trigger(false, 100, NOW);
        r.trigger(true, 102, NOW + 10 * TICK);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(0, 110, NOW + 11 * TICK, aim(0)), "8 ticks client, 1 wall");
        assertEquals(List.of(Verdict.FIRED), r.fire(1, 111, NOW + 14 * TICK, aim(0)));
    }

    /** Charge 1 s, min 0.25: under min refused; release at 0.5 => charge 0.5; one shot per press. */
    @Test
    void chargeShotCarriesItsCharge() {
        Rig r = new Rig().with(new Mechanics.Trigger.Charge(1, 0.25F, 0, 0.2F, 0.5F), Map.of());
        r.trigger(true, 100, NOW);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(0, 103, NOW + 3 * TICK, aim(0)), "0.15 < min");
        assertEquals(List.of(Verdict.FIRED), r.fire(1, 110, NOW + 10 * TICK, aim(0)));
        assertEquals(List.of(0.5F), r.charges);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(2, 130, NOW + 30 * TICK, aim(0)), "charge spent");
    }

    /** Spin up 0.5 s: shots before full spin refused; release spins down over spinDown. */
    @Test
    void windupFiresOnlySpunUp() {
        Rig r = new Rig().with(new Mechanics.Trigger.Windup(0.5F, 1), Map.of());
        r.trigger(true, 100, NOW);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(0, 109, NOW + 9 * TICK, aim(0)), "0.9 spin");
        assertEquals(List.of(Verdict.FIRED), r.fire(1, 110, NOW + 10 * TICK, aim(0)));
        r.trigger(false, 112, NOW + 12 * TICK);
        r.trigger(true, 114, NOW + 14 * TICK);
        assertEquals(List.of(Verdict.TRIGGER), r.fire(2, 114, NOW + 14 * TICK, aim(0.5F)), "0.9 spin after 2 down");
        assertEquals(List.of(Verdict.FIRED), r.fire(3, 115, NOW + 15 * TICK, aim(0)), "back at 1 in 1 tick");
    }

    /** Volley 2: both rounds at one instant fire; a third at that instant => CADENCE. */
    @Test
    void volleyRoundsShareTheInstant() {
        Rig r = new Rig().with(new Mechanics.Trigger.Instant(),
                Map.of(RIFLE.fireModes().getFirst(), new Mechanics.ModeDef(2, null, null)));
        assertEquals(List.of(Verdict.FIRED, Verdict.FIRED, Verdict.CADENCE),
                r.fire(0, 100, NOW, aim(0), aim(0), aim(0)));
        assertEquals(9, r.left());
    }

    static float[] aim(float sub) {
        return new float[]{sub, 0, 0};
    }

    /**
     * Same tick / 1.5 ticks later (750 rpm => 1.6) refused, 1.6 fired; seq ahead => refused and resynced; seq behind
     * (replay) => refused, expected seq kept; client tick not rising or far ahead => refused.
     */
    @Test
    void cadenceRejectsTooFast() {
        Rig r = new Rig();
        assertEquals(List.of(Verdict.FIRED, Verdict.CADENCE), r.fire(0, 100, NOW, aim(0), aim(0.5F)));
        assertEquals(List.of(Verdict.CADENCE, Verdict.FIRED), r.fire(2, 101, NOW, aim(0.5F), aim(0.6F)));
        assertEquals(List.of(Verdict.CLOCK), r.fire(4, 101, NOW, aim(0.9F)), "client tick not rising");
        assertEquals(List.of(Verdict.SEQ), r.fire(6, 104, NOW, aim(0)), "seq gap");
        assertEquals(List.of(Verdict.SEQ), r.fire(3, 105, NOW, aim(0)), "replayed seq");
        assertEquals(List.of(Verdict.CLOCK), r.fire(7, 100_000, NOW, aim(0)), "client clock far ahead");
        assertEquals(List.of(Verdict.FIRED), r.fire(8, 104, NOW, aim(0)), "resynced forward past the gap");
        assertEquals(8, r.left());
    }

    /**
     * Refused shots cost budget: 8 off-aim shots in one packet (cadence passes) run out the 750 rpm budget (10 ticks +
     * 1 = 7.25) => the 8th refused before the direction check; 11 packets in one 50 ms => the 11th refused whole.
     */
    @Test
    void floodIsRateLimited() {
        Rig r = new Rig();
        float[][] off = new float[8][];
        for (int i = 0; i < off.length; i++) {
            off[i] = new float[]{i / 8F, 20, 0};
        }
        List<Verdict> v = r.fire(0, 100, NOW, off);
        assertEquals(List.of(Verdict.DIRECTION, Verdict.DIRECTION, Verdict.DIRECTION, Verdict.DIRECTION,
                Verdict.DIRECTION, Verdict.DIRECTION, Verdict.DIRECTION, Verdict.RATE), v);
        List<Verdict> last = null;
        for (int i = 1; i <= 10; i++) {
            last = r.fire(7 + i, 100 + i, NOW, new float[]{0, 20, 0});
        }
        assertEquals(List.of(Verdict.RATE), last, "11th packet in 50 ms");
        assertEquals(11, r.left(), "nothing fired");
    }

    /** Offset past deadzone cap + sway: refused, nothing consumed; inside: fired. */
    @Test
    void directionRejectsSilentAim() {
        Rig r = new Rig();
        assertEquals(List.of(Verdict.DIRECTION), r.fire(0, 100, NOW, new float[]{0, 20, 0}), "20 deg");
        assertEquals(List.of(Verdict.DIRECTION), r.fire(1, 102, NOW, new float[]{0, 0, -8}), "8 deg up");
        assertEquals(11, r.left());
        assertEquals(List.of(Verdict.FIRED), r.fire(2, 104, NOW, new float[]{0, 3, 0}), "inside cap");
    }

    /** Lazy world: cadence-refused shot never asks for the rest solve, origin or lock. */
    @Test
    void refusedBeforeTheWorldIsAsked() {
        Rig r = new Rig();
        r.fire(0, 100, NOW, aim(0));
        List<String> asked = new ArrayList<>();
        ShotSession.World spy = new ShotSession.World() {
            @Override
            public Rest restNow(Rest stored) {
                asked.add("rest");
                return stored;
            }

            @Override
            public Vec3 origin() {
                asked.add("origin");
                return Vec3.ZERO;
            }

            @Override
            public Entity lock(GunDef def) {
                asked.add("lock");
                return null;
            }
        };
        r.s.packet(1, 1, 101, NOW);
        ShotSession.Judged j = r.s.judge(new ShotSession.Shot("rifle", RIFLE, r.gs,
                new FireShot.Shot(0, 0, 0, 0, 0, 0), 100.5, STILL, AIM_CAP, 0, 1, true, false, false), spy, NOW);
        assertEquals(Verdict.CADENCE, j.verdict());
        assertEquals(List.of(), asked);
    }
}
