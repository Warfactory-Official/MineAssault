package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** One reusable authored action clip, attached to an animation family and stored in a separate glTF asset. */
public record MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                        String clip, float start, float end, float speed, List<Float> cuts, @Nullable Float commit,
                        float tail, boolean reverse, @Nullable Held beltHeld) {
    /** Clip s the belt lead rides the off hand: grabbed at {@code from}, in the tray at {@code to}. */
    public record Held(float from, float to) {
    }

    public MotionDef {
        if (start < 0 || end <= start || speed <= 0 || !Float.isFinite(start) || !Float.isFinite(end)
                || !Float.isFinite(speed)) {
            throw new IllegalArgumentException("motion segment needs finite 0 <= start < end and speed > 0");
        }
        float previous = start;
        for (float cut : cuts) {
            if (!(cut > previous) || !(cut < end)) {
                throw new IllegalArgumentException("motion cuts need start < cut < end, strictly ascending");
            }
            previous = cut;
        }
        cuts = List.copyOf(cuts);
        if (commit != null && (!GunDef.COMMITS.contains(action) || !(commit > 0)
                || commit > (end - start) / speed + 1e-4F)) {
            throw new IllegalArgumentException("motion commit needs a " + GunDef.COMMITS.stream().map(GunAction::key)
                    .toList() + " action and 0 < commit <= duration");
        }
        if (!(tail >= 0) || !Float.isFinite(tail)) throw new IllegalArgumentException("motion tail needs finite >= 0");
        if (reverse && (tail > 0 || commit != null)) {
            throw new IllegalArgumentException("motion reverse excludes tail and commit");
        }
        if (beltHeld != null && !(start <= beltHeld.from() && beltHeld.from() < beltHeld.to() && beltHeld.to() <= end)) {
            throw new IllegalArgumentException("motion belt.held needs start <= from < to <= end");
        }
    }

    public MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                     String clip, float start, float end, float speed, List<Float> cuts, @Nullable Float commit,
                     float tail, boolean reverse) {
        this(id, family, action, model, clip, start, end, speed, cuts, commit, tail, reverse, null);
    }

    public MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                     String clip, float start, float end, float speed, List<Float> cuts, @Nullable Float commit,
                     float tail) {
        this(id, family, action, model, clip, start, end, speed, cuts, commit, tail, false);
    }

    public MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                     String clip, float start, float end, float speed, List<Float> cuts) {
        this(id, family, action, model, clip, start, end, speed, cuts, null, 0);
    }

    public MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                     String clip, float start, float end, float speed) {
        this(id, family, action, model, clip, start, end, speed, List.of());
    }

    /** {@link #clipKey} prefix. */
    public static final String CLIP_PREFIX = "@motion/";

    /** Runtime clip key kept distinct from clips embedded in the gun model. */
    public String clipKey() {
        return CLIP_PREFIX + id;
    }

    /** {@code start -> cuts... -> end}: one segment per window between neighbours ({@code <action>.<i>} sounds);
     * {@code reverse}: last window first, each played backward. */
    public List<GunDef.Segment> segments() {
        List<GunDef.Segment> out = new ArrayList<>(cuts.size() + 1);
        float from = start;
        for (float cut : cuts) {
            out.add(new GunDef.Segment(clipKey(), from, cut, speed));
            from = cut;
        }
        out.add(new GunDef.Segment(clipKey(), from, end, speed));
        if (reverse) {
            out = out.reversed().stream().map(g -> new GunDef.Segment(g.clip(), g.start(), g.end(), g.speed(), true))
                    .toList();
        }
        return List.copyOf(out);
    }

    /** Clip end incl. the {@code tail} keyed past {@code end} (played under the end-of-action fade). */
    public float clipEnd() {
        return end + tail * speed;
    }

    public float duration() {
        return (end - start) / speed;
    }
}
