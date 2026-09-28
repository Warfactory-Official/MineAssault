package com.wf.mineassault.client.fx;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.round.RoundEnd;
import com.wf.wflib.round.Rounds;
import com.wf.wflib.round.client.ClientRounds;
import com.wf.wflib.round.client.RoundObserver;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Pass of another shooter's round near the listener (camera): closest approach of its step <= {@link #RADIUS} =>
 * {@code crack} (speed > {@link Acoustics#C}; absent => built-in {@code mineassault:crack.<class>}) or {@code flyby}.
 * Once per shot while its first round flies (pellets fold) per listener. Crack emitted {@link Acoustics#emissionBack}
 * before the closest point, heard {@link Acoustics#crackAfterClosest} after it; flyby from the closest point. Step spans
 * render time {@code [tick, tick + 1]} (drawn position = lerp(previous, position, pt)). Client thread.
 */
public final class NearMiss implements RoundObserver {
    static final double RADIUS = 8;
    /** Built-in crack class bounds, calibre mm: < 6.5 small, < 10 medium, else large (SOUND_PROPOSAL). */
    static final float SMALL_BELOW = 6.5F;
    static final float MEDIUM_BELOW = 10;
    static final GunDef.Sound CRACK_SMALL = builtIn("small");
    static final GunDef.Sound CRACK_MEDIUM = builtIn("medium");
    static final GunDef.Sound CRACK_LARGE = builtIn("large");

    private static final LongOpenHashSet HEARD = new LongOpenHashSet();
    private static final double[] C = new double[2];

    private NearMiss() {
    }

    private static GunDef.Sound builtIn(String cls) {
        return new GunDef.Sound(MineAssault.id("crack." + cls), 1, 1, 0.1F, 24, 0);
    }

    public static void register() {
        ClientRounds.addObserver(new NearMiss());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> HEARD.clear());
    }

    static GunDef.Sound defaultCrack(float caliberMm) {
        return caliberMm < SMALL_BELOW ? CRACK_SMALL : caliberMm < MEDIUM_BELOW ? CRACK_MEDIUM : CRACK_LARGE;
    }

    /** Pass sound of {@code r} at {@code speed} m/s; null => none. */
    @Nullable
    static GunDef.Sound passSound(RoundDef r, double speed) {
        if (speed > Acoustics.C) {
            GunDef.Sound s = r.sounds().get("crack");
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
        RoundDef def = MineAssault.content().rounds().get(r.preset().id());
        long key = shotKey(r);
        if (def == null || HEARD.contains(key)) {
            return;
        }
        double speed = r.velocity().length() * 20;
        GunDef.Sound s = passSound(def, speed);
        if (s == null) {
            return;
        }
        HEARD.add(key);
        Vec3 dir = b.subtract(a).normalize();
        Vec3 closest = a.add(b.subtract(a).scale(f));
        double tClosest = GunAudio.now(0) + f / 20;
        boolean crack = speed > Acoustics.C;
        Vec3 from = crack ? closest.subtract(dir.scale(Acoustics.emissionBack(d, speed))) : closest;
        double heard = tClosest + (crack ? Acoustics.crackAfterClosest(d, speed) : Acoustics.delay(d));
        double travel = from.distanceTo(ear);
        GunAudio.schedule(crack ? GunAudio.Kind.CRACK : GunAudio.Kind.FLYBY,
                GunAudio.point(s, from.x, from.y, from.z), heard - Acoustics.delay(travel), travel,
                !GunAudio.log ? "" : String.format(Locale.ROOT, "miss=%.3f speed=%.1f closest=%.4f closedForm=%.4f", d,
                        speed, tClosest, heard));
    }

    @Override
    public void ended(ClientRounds.Round r, Vec3 at, RoundEnd reason) {
        HEARD.remove(shotKey(r));
    }
}
