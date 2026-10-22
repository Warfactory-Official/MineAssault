package com.wf.mineassault.fx;

import com.wf.wflib.audio.SoundSpec;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.net.HitConfirm;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BiConsumer;

/** PACK_FORMAT {@code sounds} keys: which def sound a shot or an action step plays, both sides. */
public final class GunSoundKeys {
    private GunSoundKeys() {
    }

    /** Flash {@code suppressed} (integral) or a fitted suppressor. */
    public static boolean suppressed(GunDef def, GunState s) {
        if (def.flash() == GunDef.Flash.SUPPRESSED) {
            return true;
        }
        for (Holder<Item> a : s.fitted()) {
            if (a.value() instanceof AttachmentItem ai && ai.def().suppressor()) {
                return true;
            }
        }
        return false;
    }

    /** {@code fireSuppressed} / {@code fireLast} with {@code fire} fallback; null => none. */
    @Nullable
    public static SoundSpec fire(GunDef def, boolean suppressed, boolean last) {
        SoundSpec s = null;
        if (suppressed) {
            s = def.sounds().get("fireSuppressed");
        } else if (last) {
            s = def.sounds().get("fireLast");
        }
        return s != null ? s : def.sounds().get(GunAction.FIRE.key());
    }

    /** Listener != shooter. */
    @Nullable
    public static SoundSpec fire3p(GunDef def, boolean suppressed, boolean last) {
        SoundSpec s = suppressed ? def.sounds().get("fireSuppressed3p") : null;
        if (s == null && suppressed) {
            s = def.sounds().get("fireSuppressed");
        }
        if (s == null) {
            s = def.sounds().get("fire3p");
        }
        return s != null ? s : fire(def, suppressed, last);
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

    /** Suppressor fitted => none. */
    @Nullable
    public static SoundSpec fireDistant(GunDef def, boolean suppressed) {
        return suppressed ? null : def.sounds().get("fireDistant");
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

    /** {@code <action>.<i>} at segment {@code i}'s start ({@code fireLast}: shot sounds stay {@link #fire}). */
    public static void segments(GunDef def, GunAction action, float start, BiConsumer<Float, SoundSpec> out) {
        List<GunDef.Segment> segs = def.animations().get(action);
        if (segs == null) {
            return;
        }
        float t = start;
        for (int i = 0; i < segs.size(); i++) {
            SoundSpec s = def.sounds().get(action.key() + "." + i);
            if (s != null) {
                out.accept(t + s.delay(), s);
            }
            t += duration(segs.get(i));
        }
    }

    /** Segment playback seconds (static pose held {@code 1 / speed}). */
    public static float duration(GunDef.Segment s) {
        return s.start() == s.end() ? 1 / s.speed() : Math.abs(s.end() - s.start()) / s.speed();
    }
}
