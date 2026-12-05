package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunDef;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Packet + shot verdicts of one session; honest sight angles as {@link ServerFire#sight}. */
class ShotSessionTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));
    static final ResourceLocation BALL = ResourceLocation.parse("wflib:5.56x45/ball");
    static final Holder<Item> MAG = magItem();
    static final ShotSession.Body STILL = new ShotSession.Body(Posture.STAND, Rest.NONE, 0, 0, 1, 1, false, false, 0);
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
        return Holder.direct(new PackMagazineItem(C.magazines().get(ResourceLocation.parse("matest:stanag"))));
    }

    /** Session + rifle, 10 in the magazine, ball chambered; shots stored like {@code ServerFire}. */
    static final class Rig {
        final ShotSession s = new ShotSession(42);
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
                s.sight(RIFLE, SightGeometry.active(RIFLE, gs).selection(), 1, t, sight);
                FireShot.Shot shot = new FireShot.Shot(k[0], k[1], k[2], 0, 0, 0, sight[0], sight[1], 0);
                ShotSession.Judged j = s.judge(new ShotSession.Shot("rifle", RIFLE, gs, shot, t, STILL, AIM_CAP, 0, 1,
                        true, false), WORLD, now);
                if (j.fired() != null) {
                    gs = j.fired().shot().after();
                }
                out.add(j.verdict());
            }
            return out;
        }

        int left() {
            return GunLogic.roundsLeft(RIFLE, gs);
        }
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
                new FireShot.Shot(0, 0, 0, 0, 0, 0), 100.5, STILL, AIM_CAP, 0, 1, true, false), spy, NOW);
        assertEquals(Verdict.CADENCE, j.verdict());
        assertEquals(List.of(), asked);
    }
}
