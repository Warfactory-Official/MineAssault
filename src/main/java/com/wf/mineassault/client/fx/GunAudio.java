package com.wf.mineassault.client.fx;

import com.mojang.logging.LogUtils;
import com.wf.wflib.audio.AudioCategory;
import com.wf.wflib.audio.SoundSpec;
import com.wf.wflib.audio.client.Emitter;
import com.wf.wflib.audio.client.SoundScheduler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.util.RandomSource;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * Gun and round sounds on WFLib's {@link SoundScheduler} (travel time, clock), category WEAPONS; per-kind start
 * counts and {@link #log}: one {@code MA_SOUND} line per started sound. Client thread.
 */
public final class GunAudio {
    private static final Logger LOG = LogUtils.getLogger();

    public enum Kind {
        FIRE, TAIL, ACTION, CASING, IMPACT, CRACK, WHINE, FLYBY, HIT
    }

    private static final RandomSource RANDOM = RandomSource.create();
    /** Harness: {@code MA_SOUND} log lines. */
    public static volatile boolean log;
    /** Started sounds per kind (harness). */
    static final int[] STARTED = new int[Kind.values().length];

    private GunAudio() {
    }

    /** Client seconds at partial tick {@code pt} of the current tick. */
    public static double now(float pt) {
        return SoundScheduler.now(pt);
    }

    /** {@code s} at a point, emitted {@code after} s from now (tick start); + travel time to the listener. */
    public static void at(Kind kind, SoundSpec s, double x, double y, double z, float after) {
        at(kind, point(s, x, y, z), after, "");
    }

    public static void at(Kind kind, SoundInstance sound, double after, String note) {
        at(kind, sound, after, note, null);
    }

    /** {@code then}: on its start. */
    public static void at(Kind kind, SoundInstance sound, double after, String note,
                          @Nullable Consumer<SoundInstance> then) {
        SoundScheduler.atTime(sound, now(0) + after, hook(kind, note, then));
    }

    /** Emitted at client second {@code emitted}. */
    public static void atTime(Kind kind, SoundInstance sound, double emitted, String note) {
        SoundScheduler.atTime(sound, emitted, hook(kind, note, null));
    }

    /** Travel from {@code distance}; {@code emitted}: client seconds. */
    static void schedule(Kind kind, SoundInstance sound, double emitted, double distance, String note) {
        SoundScheduler.schedule(sound, emitted, distance, hook(kind, note, null));
    }

    /** {@code sound} still queued => dequeued, true. */
    static boolean cancel(SoundInstance sound) {
        return SoundScheduler.cancel(sound);
    }

    public static SoundInstance point(SoundSpec s, double x, double y, double z) {
        return Emitter.at(s, AudioCategory.WEAPONS, x, y, z, RANDOM.nextLong());
    }

    /** Started now, no travel (the local player's own sounds). */
    public static void started(Kind kind, SoundInstance sound) {
        started(kind, sound, null);
    }

    public static void started(Kind kind, SoundInstance sound, @Nullable Consumer<SoundInstance> then) {
        SoundScheduler.startNow(sound, hook(kind, "local", then));
    }

    private static SoundScheduler.Started hook(Kind kind, String note, @Nullable Consumer<SoundInstance> then) {
        return (sound, emitted, due, now, distance) -> {
            STARTED[kind.ordinal()]++;
            if (then != null) {
                then.accept(sound);
            }
            if (log) {
                SoundManager sm = Minecraft.getInstance().getSoundManager();
                // resolved: event in a loaded sounds.json; file: variant picked (ogg).
                LOG.info(String.format(Locale.ROOT,
                        "MA_SOUND kind=%s event=%s resolved=%b file=%s emitted=%.4f due=%.4f started=%.4f dist=%.3f "
                                + "pos=%.3f,%.3f,%.3f %s", kind, sound.getLocation(),
                        sm.getSoundEvent(sound.getLocation()) != null,
                        sound.getSound() == null ? "-" : sound.getSound().getLocation(), emitted, due, now, distance,
                        sound.getX(), sound.getY(), sound.getZ(), note));
            }
        };
    }

    static void reset() {
        SoundScheduler.reset();
    }
}
