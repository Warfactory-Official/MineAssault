package com.wf.mineassault.fx.client;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.debug.FxProbe;
import com.wf.mineassault.pack.Round;
import com.wf.wflib.audio.api.Acoustics;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.round.api.RoundEnd;
import com.wf.wflib.round.api.Rounds;
import com.wf.wflib.round.api.client.ClientRounds;
import com.wf.wflib.round.api.client.RoundObserver;
import com.wf.wflib.round.api.client.RoundPasses;
import com.wf.wflib.round.api.client.RoundCracks;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;

/**
 * Pass of another shooter's round near the listener (camera): closest approach of its step <= {@link #RADIUS} =>
 * {@code whine} (speed > {@link Acoustics#C}, on the emission of WFLib's crack; {@code crack} key: {@link #crack}) or
 * {@code flyby}.
 * Once per shot per listener while any of its rounds live at the pass flies (pellets fold: {@link RoundPasses.Fold}). Crack emitted {@link Acoustics#emissionBack}
 * before the closest point, heard {@link Acoustics#crackAfterClosest} after it; flyby from the closest point. Step spans
 * render time {@code [tick, tick + 1]} (drawn position = lerp(previous, position, pt)). Client thread.
 */
public final class NearMiss implements RoundObserver {
    private static final Logger LOG = LogUtils.getLogger();
    static final double RADIUS = 8;

    private static final RoundPasses.Fold HEARD = new RoundPasses.Fold();
    private static final double[] C = new double[2];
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

    public static void register() {
        ClientRounds.OBSERVERS.register(MineAssault.id("near_miss"), 0, new NearMiss());
        RoundCracks.OVERRIDE.set(MineAssault.MOD_ID, NearMiss::crack);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> HEARD.clear());
        NeoForge.EVENT_BUS.addListener(NearMiss::onFrame);
    }

    /** Pack {@code crack} in place of the built-in one. */
    private static List<SoundSpec> crack(ClientRounds.Round r) {
        Round def = Round.orNull(r.preset().id());
        SoundSpec s = def == null ? null : def.sounds().get("crack");
        return s == null ? List.of() : List.of(s);
    }

    /** Pass sound of {@code r} at {@code speed} m/s; null => none. */
    @Nullable
    static SoundSpec passSound(Round r, double speed) {
        return r.sounds().get(speed > Acoustics.C ? "whine" : "flyby");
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
        long key = RoundPasses.shotKey(r);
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
        boolean supersonic = speed > Acoustics.C;
        Vec3 from = supersonic ? closest.subtract(dir.scale(Acoustics.emissionBack(d, speed))) : closest;
        double heard = tClosest + (supersonic ? Acoustics.crackAfterClosest(d, speed) : Acoustics.delay(d));
        double travel = from.distanceTo(ear);
        if (FxProbe.PROBE.nearMiss) {
            probed = r;
            probedClosest = tClosest;
            probeMin = Double.MAX_VALUE;
            probeLast = Double.NaN;
            probeFrame = 0;
            probeSamples = 0;
        }
        String note = !FxProbe.PROBE.log ? "" : String.format(Locale.ROOT,
                "miss=%.3f speed=%.1f closest=%.4f closedForm=%.4f", d, speed, tClosest, heard);
        GunAudio.schedule(supersonic ? GunAudio.Kind.WHINE : GunAudio.Kind.FLYBY,
                GunAudio.point(s, from.x, from.y, from.z), heard - Acoustics.delay(travel), travel, note);
    }

    @Override
    public void ended(ClientRounds.Round r, Vec3 at, RoundEnd reason) {
        long key = RoundPasses.shotKey(r);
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
