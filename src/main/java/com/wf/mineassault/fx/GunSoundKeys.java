package com.wf.mineassault.fx;

import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.audio.api.SoundSpec;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;

/** PACK_FORMAT {@code sounds} keys: which def sound a shot or an action step plays, both sides. */
public final class GunSoundKeys {
    private GunSoundKeys() {
    }

    /** Flash {@code suppressed} (integral) or a fitted suppressor with condition left ({@link Durability#suppression}). */
    public static boolean suppressed(GunDef def, GunState s, boolean durability) {
        return Durability.suppression(def, s, durability).suppressed();
    }

    /** Round key before gun key; {@code round} null => gun only. */
    @Nullable
    private static SoundSpec pick(GunDef def, @Nullable Round round, String key) {
        SoundSpec s = round != null ? round.sounds().get(key) : null;
        return s != null ? s : def.sounds().get(key);
    }

    /** {@code fireSuppressed} / {@code fireLast} with {@code fire} fallback, each key round > gun; null => none. */
    @Nullable
    public static SoundSpec fire(GunDef def, @Nullable Round round, boolean suppressed, boolean last) {
        SoundSpec s = null;
        if (suppressed) {
            s = pick(def, round, "fireSuppressed");
        } else if (last) {
            s = def.sounds().get("fireLast");
        }
        return s != null ? s : pick(def, round, GunAction.FIRE.key());
    }

    /** Listener != shooter. */
    @Nullable
    public static SoundSpec fire3p(GunDef def, @Nullable Round round, boolean suppressed, boolean last) {
        SoundSpec s = suppressed ? pick(def, round, "fireSuppressed3p") : null;
        if (s == null && suppressed) {
            s = pick(def, round, "fireSuppressed");
        }
        if (s == null) {
            s = pick(def, round, "fire3p");
        }
        return s != null ? s : fire(def, round, suppressed, last);
    }

    /** {@code fireTail}, round > gun; null => none. */
    @Nullable
    public static SoundSpec fireTail(GunDef def, @Nullable Round round) {
        return pick(def, round, "fireTail");
    }

    /** {@code kill} (none => the hit key), {@code hitHead} > {@code hit}; null => none. */
    @Nullable
    public static SoundSpec hit(GunDef def, HitConfirm.Kind k) {
        SoundSpec s = k == HitConfirm.Kind.KILL ? def.sounds().get("kill") : null;
        if (s == null && k != HitConfirm.Kind.HIT) {
            s = def.sounds().get("hitHead");
        }
        return s != null ? s : def.sounds().get("hit");
    }

    /** {@code distant}: {@link Durability.Suppression#distant}; 0 => none. Range scaled by the caller. */
    @Nullable
    public static SoundSpec fireDistant(GunDef def, @Nullable Round round, float distant) {
        return distant <= 0 ? null : pick(def, round, "fireDistant");
    }

    /**
     * Sounds of one action step starting at {@code start} s: {@code <action>} at its start, {@code <action>.<i>} at
     * segment {@code i}'s start; clipless step => {@code <action>} only.
     */
    public static void step(GunDef def, GunAction action, float start, BiConsumer<Float, SoundSpec> out) {
        SoundSpec whole = def.sounds().get(action.key());
        if (whole != null) {
            out.accept(start + whole.delay(), whole);
        }
        segments(def, action, start, out);
    }

    /**
     * {@code <action>.<i>} + atoms {@code <action>.<i>.<k>} (k = 0.. contiguous) + atoms of one random take
     * {@code <action>.<i>.t<j>.<k>} at segment {@code i}'s start ({@code fireLast}: shot sounds stay {@link #fire}).
     */
    public static void segments(GunDef def, GunAction action, float start, BiConsumer<Float, SoundSpec> out) {
        List<GunDef.Segment> segs = def.animations().get(action);
        if (segs == null) {
            return;
        }
        float t = start;
        for (int i = 0; i < segs.size(); i++) {
            String key = action.key() + "." + i;
            SoundSpec s = def.sounds().get(key);
            if (s != null) {
                out.accept(t + s.delay(), s);
            }
            atoms(def, key, t, out);
            int takes = 0;
            while (def.sounds().containsKey(key + ".t" + takes + ".0")) {
                takes++;
            }
            if (takes > 0) {
                atoms(def, key + ".t" + ThreadLocalRandom.current().nextInt(takes), t, out);
            }
            t += duration(segs.get(i));
        }
    }

    private static void atoms(GunDef def, String prefix, float t, BiConsumer<Float, SoundSpec> out) {
        SoundSpec s;
        for (int k = 0; (s = def.sounds().get(prefix + "." + k)) != null; k++) {
            out.accept(t + s.delay(), s);
        }
    }

    /** Segment playback seconds (static pose held {@code 1 / speed}). */
    public static float duration(GunDef.Segment s) {
        return s.start() == s.end() ? 1 / s.speed() : Math.abs(s.end() - s.start()) / s.speed();
    }

    /** Trigger edge of a {@code windup}: {@code spinUp} / {@code spinDown}; other triggers null. */
    @Nullable
    public static SoundSpec spin(GunDef def, Mechanics.Trigger trigger, boolean down) {
        return trigger instanceof Mechanics.Trigger.Windup ? def.sounds().get(down ? "spinUp" : "spinDown") : null;
    }

    /**
     * Event a magazine-seating step ends in ({@code reload*}, {@code magIn*}, {@code load*} of a magazine feed);
     * null => step seats nothing.
     */
    @Nullable
    public static GunSoundEvent seatedEvent(GunDef def, GunAction a, boolean chamberEmpty) {
        boolean seats = switch (a) {
            case RELOAD_TACTICAL, RELOAD_EMPTY, RELOAD_QUICK, MAG_IN_TACTICAL, MAG_IN_EMPTY -> true;
            case LOAD_START, LOAD_END -> !(def.feed() instanceof GunDef.Feed.Internal);
            default -> false;
        };
        return !seats ? null : chamberEmpty ? GunSoundEvent.MAG_SEATED_EMPTY : GunSoundEvent.MAG_SEATED;
    }

    /**
     * Seconds into step {@code a} the magazine is seated: its {@code commit}, else its clip's end; a first half
     * ({@code reload*} before an animated {@code magIn*}, {@code loadStart} before an animated {@code loadEnd}) with
     * no commit => -1 (the second half seats it).
     */
    public static float seatedAt(GunDef def, GunAction a) {
        GunAction clip = a == GunAction.RELOAD_EMPTY && !def.animations().containsKey(a) ? GunAction.RELOAD_TACTICAL : a;
        Float commit = def.commits().get(clip);
        if (commit != null) {
            return commit;
        }
        GunAction half = switch (a) {
            case RELOAD_TACTICAL -> GunAction.MAG_IN_TACTICAL;
            case RELOAD_EMPTY -> GunAction.MAG_IN_EMPTY;
            case LOAD_START -> GunAction.LOAD_END;
            default -> null;
        };
        if (half != null && def.animations().containsKey(half)) {
            return -1;
        }
        List<GunDef.Segment> segs = def.animations().get(clip);
        return segs == null ? 0 : GunDef.Segment.seconds(segs);
    }
}
