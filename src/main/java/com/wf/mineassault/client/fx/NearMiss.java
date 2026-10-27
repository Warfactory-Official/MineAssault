package com.wf.mineassault.client.fx;

import com.wf.wflib.audio.Acoustics;
import com.wf.wflib.audio.SoundSpec;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.round.Round;
import com.wf.wflib.round.RoundEnd;
import com.wf.wflib.round.Rounds;
import com.wf.wflib.round.client.ClientRounds;
import com.wf.wflib.round.client.RoundObserver;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * Pass of another shooter's round near the listener (camera): closest approach of its step <= {@link #RADIUS} =>
 * {@code crack} (speed > {@link Acoustics#C}; absent => built-in {@code mineassault:crack.<class>}, plus optional {@code whine}
 * layered on the same emission) or {@code flyby}.
 * Once per shot per listener while any of its rounds live at the pass flies (pellets fold: {@link Fold}). Crack emitted {@link Acoustics#emissionBack}
 * before the closest point, heard {@link Acoustics#crackAfterClosest} after it; flyby from the closest point. Step spans
 * render time {@code [tick, tick + 1]} (drawn position = lerp(previous, position, pt)). Client thread.
 */
public final class NearMiss implements RoundObserver {
    private static final Logger LOG = LogUtils.getLogger();
    static final double RADIUS = 8;
    /** Built-in crack class bounds, calibre mm: < 6.5 small, < 10 medium, else large (SOUND_PROPOSAL). */
    static final float SMALL_BELOW = 6.5F;
    static final float MEDIUM_BELOW = 10;
    static final SoundSpec CRACK_SMALL = builtIn("small");
    static final SoundSpec CRACK_MEDIUM = builtIn("medium");
    static final SoundSpec CRACK_LARGE = builtIn("large");

    private static final Fold HEARD = new Fold();
    private static final double[] C = new double[2];
    /** Harness: per frame, drawn distance of the last passed round to the camera; {@code MA_PASS} past its minimum / at its end, with the longest frame between. */
    public static volatile boolean probe;
    @Nullable
    private static ClientRounds.Round probed;
    private static double probedClosest;
    private static double probeMin;
    private static double probeAt;
    private static double probeLast;
    private static double probeFrame;
    private static int probeSamples;

    private NearMiss() {
    }

    private static SoundSpec builtIn(String cls) {
        return new SoundSpec(MineAssault.id("crack." + cls), 1, 1, 0.1F, 24, 0);
    }

    public static void register() {
        ClientRounds.addObserver(new NearMiss());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> HEARD.clear());
        NeoForge.EVENT_BUS.addListener(NearMiss::onFrame);
    }

    /**
     * Shots passed, value = rounds of the shot live at the pass; each end of one decrements. Absent => not heard.
     * Pellets ending before the pass never counted.
     */
    static final class Fold {
        private final Long2IntOpenHashMap live = new Long2IntOpenHashMap();

        /** First pass of shot {@code key} with {@code rounds} live => true. */
        boolean pass(long key, int rounds) {
            return live.putIfAbsent(key, rounds) == 0;
        }

        void ended(long key) {
            if (live.addTo(key, -1) <= 1) {
                live.remove(key);
            }
        }

        boolean heard(long key) {
            return live.containsKey(key);
        }

        void clear() {
            live.clear();
        }
    }

    static SoundSpec defaultCrack(float caliberMm) {
        return caliberMm < SMALL_BELOW ? CRACK_SMALL : caliberMm < MEDIUM_BELOW ? CRACK_MEDIUM : CRACK_LARGE;
    }

    /** Pass sound of {@code r} at {@code speed} m/s; null => none. */
    @Nullable
    static SoundSpec passSound(Round r, double speed) {
        if (speed > Acoustics.C) {
            SoundSpec s = r.sounds().get("crack");
            return s != null ? s : defaultCrack(r.caliberMm());
        }
        return r.sounds().get("flyby");
    }

    /** Pellets of one shot share its seq: one pass per shot. */
    static long shotKey(ClientRounds.Round r) {
        return r.seq() == Rounds.NO_SEQ ? r.key() : (long) r.shooterId() << 32 | (r.seq() & 0xFFFFFFFFL);
    }

    @Override
    public void tick(ClientRounds.Round r) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || r.resting() || r.shooterId() == mc.player.getId()) {
            return;
        }
        Vec3 a = r.previous();
        Vec3 b = r.position();
        Vec3 ear = mc.gameRenderer.getMainCamera().getPosition();
        Acoustics.closest(a.x, a.y, a.z, b.x, b.y, b.z, ear.x, ear.y, ear.z, C);
        double f = C[0];
        double d = C[1];
        if (f < 0 || f >= 1 || d > RADIUS) {
            return;
        }
        Round def = Round.orNull(r.preset().id());
        long key = shotKey(r);
        if (def == null || HEARD.heard(key)) {
            return;
        }
        double speed = r.velocity().length() * 20;
        SoundSpec s = passSound(def, speed);
        if (s == null) {
            return;
        }
        HEARD.pass(key, r.seq() == Rounds.NO_SEQ ? 1 : ClientRounds.byShot(r.shooterId(), r.seq()).size());
        Vec3 dir = b.subtract(a).normalize();
        Vec3 closest = a.add(b.subtract(a).scale(f));
        double tClosest = GunAudio.now(0) + f / 20;
        boolean crack = speed > Acoustics.C;
        Vec3 from = crack ? closest.subtract(dir.scale(Acoustics.emissionBack(d, speed))) : closest;
        double heard = tClosest + (crack ? Acoustics.crackAfterClosest(d, speed) : Acoustics.delay(d));
        double travel = from.distanceTo(ear);
        if (probe) {
            probed = r;
            probedClosest = tClosest;
            probeMin = Double.MAX_VALUE;
            probeLast = Double.NaN;
            probeFrame = 0;
            probeSamples = 0;
        }
        String note = !GunAudio.log ? "" : String.format(Locale.ROOT,
                "miss=%.3f speed=%.1f closest=%.4f closedForm=%.4f", d, speed, tClosest, heard);
        GunAudio.schedule(crack ? GunAudio.Kind.CRACK : GunAudio.Kind.FLYBY,
                GunAudio.point(s, from.x, from.y, from.z), heard - Acoustics.delay(travel), travel, note);
        SoundSpec whine = crack ? def.sounds().get("whine") : null;
        if (whine != null) {
            GunAudio.schedule(GunAudio.Kind.WHINE, GunAudio.point(whine, from.x, from.y, from.z),
                    heard - Acoustics.delay(travel), travel, note);
        }
    }

    @Override
    public void ended(ClientRounds.Round r, Vec3 at, RoundEnd reason) {
        long key = shotKey(r);
        if (HEARD.heard(key)) {
            HEARD.ended(key);
        }
        if (r == probed) {
            logProbe(true);
        }
    }

    /** {@code ended}: round ended before its drawn distance grew past the minimum => pass not fully drawn. */
    private static void logProbe(boolean ended) {
        LOG.info(String.format(Locale.ROOT,
                "MA_PASS closest=%.4f drawn=%.4f miss=%.3f frame=%.4f samples=%d ended=%b", probedClosest, probeAt,
                probeMin, probeFrame, probeSamples, ended));
        probed = null;
    }

    private static void onFrame(RenderFrameEvent.Post e) {
        ClientRounds.Round r = probed;
        if (r == null) {
            return;
        }
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 drawn = r.previous().lerp(r.position(), pt);
        double d = drawn.distanceTo(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
        double now = GunAudio.now(pt);
        if (!Double.isNaN(probeLast)) {
            probeFrame = Math.max(probeFrame, now - probeLast);
        }
        probeLast = now;
        probeSamples++;
        if (d < probeMin) {
            probeMin = d;
            probeAt = now;
        } else if (d > probeMin + 2 * RADIUS) {
            logProbe(false);
        }
    }
}
