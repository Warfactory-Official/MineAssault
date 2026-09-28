package com.wf.mineassault.client.fx;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

import java.util.Collections;
import java.util.Locale;
import java.util.PriorityQueue;

/**
 * World sounds of guns and rounds, started at emission time + distance / {@link Acoustics#C} from the listener
 * (camera). Clock {@link #now}: client ticks (counted at {@code ClientTickEvent.Pre}) + frame partial tick, seconds;
 * scheduled from a tick = that tick's start. Falloff: OpenAL linear over the pack {@code range} ({@link RangedSounds}).
 * {@link #log}: one {@code MA_SOUND} line per started sound. Client thread.
 */
public final class GunAudio {
    private static final Logger LOG = LogUtils.getLogger();

    public enum Kind {
        FIRE, TAIL, ACTION, CASING, IMPACT, CRACK, FLYBY, HIT
    }

    record Due(double at, double emitted, Kind kind, SoundInstance sound, double distance, String note)
            implements Comparable<Due> {
        @Override
        public int compareTo(Due o) {
            return Double.compare(at, o.at);
        }
    }

    static final PriorityQueue<Due> QUEUE = new PriorityQueue<>();
    static final int MAX_QUEUED = 512;
    private static long ticks;
    private static final RandomSource RANDOM = RandomSource.create();
    /** Harness: {@code MA_SOUND} log lines. */
    public static volatile boolean log;
    /** Started sounds per kind (harness). */
    static final int[] STARTED = new int[Kind.values().length];

    private GunAudio() {
    }

    /** Client seconds at partial tick {@code pt} of the current tick. */
    public static double now(float pt) {
        return (ticks + pt) / 20.0;
    }

    /** {@code s} at a point, emitted {@code after} s from now (tick start); + travel time to the listener. */
    public static void at(Kind kind, GunDef.Sound s, double x, double y, double z, float after) {
        at(kind, point(s, x, y, z), after, "");
    }

    public static void at(Kind kind, SoundInstance sound, double after, String note) {
        atTime(kind, sound, now(0) + after, note);
    }

    /** Emitted at client second {@code emitted}. */
    public static void atTime(Kind kind, SoundInstance sound, double emitted, String note) {
        Vec3 ear = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        schedule(kind, sound, emitted, ear.distanceTo(new Vec3(sound.getX(), sound.getY(), sound.getZ())), note);
    }

    /** Travel time from {@code distance}; {@code emitted}: client seconds. */
    /** Full => the latest due of queue + new dropped. */
    static void schedule(Kind kind, SoundInstance sound, double emitted, double distance, String note) {
        Due d = new Due(emitted + Acoustics.delay(distance), emitted, kind, sound, distance, note);
        if (QUEUE.size() >= MAX_QUEUED) {
            Due last = Collections.max(QUEUE);
            if (last.at <= d.at) {
                return;
            }
            QUEUE.remove(last);
        }
        QUEUE.add(d);
    }

    /** {@code sound} still queued => dequeued, true. */
    static boolean cancel(SoundInstance sound) {
        return QUEUE.removeIf(d -> d.sound == sound);
    }

    public static SoundInstance point(GunDef.Sound s, double x, double y, double z) {
        float pitch = s.pitch() + RANDOM.nextFloat() * s.pitchRandom();
        return new SimpleSoundInstance(SoundEvent.createVariableRangeEvent(s.event()), SoundSource.PLAYERS,
                s.volume(), pitch, RandomSource.create(RANDOM.nextLong()), x, y, z) {
            @Override
            public WeighedSoundEvents resolve(SoundManager m) {
                WeighedSoundEvents w = super.resolve(m);
                sound = RangedSounds.withRange(sound, s.range());
                return w;
            }
        };
    }

    public static void onTickPre(ClientTickEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            QUEUE.clear();
            return;
        }
        if (!mc.isPaused()) {
            ticks++;
        }
    }

    public static void onFrame(RenderFrameEvent.Pre e) {
        if (QUEUE.isEmpty()) {
            return;
        }
        double now = now(e.getPartialTick().getGameTimeDeltaPartialTick(false));
        while (!QUEUE.isEmpty() && QUEUE.peek().at <= now) {
            Due d = QUEUE.poll();
            start(d.kind, d.sound, d.emitted, d.at, now, d.distance, d.note);
        }
    }

    /** Started now, no travel (the local player's own sounds). */
    public static void started(Kind kind, SoundInstance sound) {
        double now = now(0);
        start(kind, sound, now, now, now, 0, "local");
    }

    private static void start(Kind kind, SoundInstance sound, double emitted, double due, double now, double distance,
                              String note) {
        SoundManager sm = Minecraft.getInstance().getSoundManager();
        sm.play(sound);
        STARTED[kind.ordinal()]++;
        if (log) {
            // resolved: event in a loaded sounds.json; file: variant picked (ogg).
            LOG.info(String.format(Locale.ROOT,
                    "MA_SOUND kind=%s event=%s resolved=%b file=%s emitted=%.4f due=%.4f started=%.4f dist=%.3f "
                            + "pos=%.3f,%.3f,%.3f %s", kind, sound.getLocation(),
                    sm.getSoundEvent(sound.getLocation()) != null,
                    sound.getSound() == null ? "-" : sound.getSound().getLocation(), emitted, due, now, distance,
                    sound.getX(), sound.getY(), sound.getZ(), note));
        }
    }

    static void reset() {
        QUEUE.clear();
    }
}
