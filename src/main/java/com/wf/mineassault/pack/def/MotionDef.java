package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One reusable authored action clip, attached to an animation family and stored in a separate glTF asset.
 * {@code framed}: gun placed for the viewer by the clip => no {@code PortPresentation}.
 */
public record MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                        String clip, float start, float end, float speed, List<Float> cuts, @Nullable Float commit,
                        float tail, boolean reverse, @Nullable Held beltHeld, @Nullable Held beltDrawn,
                        @Nullable Float swap, @Nullable Held lever, @Nullable Held stock, boolean framed) {
    /** Actions with a {@code lever} window: {@code draw} safe -> mode, {@code takedown} mode -> safe. */
    public static final Set<GunAction> LEVER = Set.of(GunAction.DRAW, GunAction.TAKEDOWN, GunAction.MODE_SWITCH);
    /** Actions with a {@code stock} window: {@code draw} unfolds, {@code takedown} folds. */
    public static final Set<GunAction> STOCK = Set.of(GunAction.DRAW, GunAction.TAKEDOWN);

    /**
     * Clip s. {@code beltHeld}: belt lead rides the off hand, grabbed -> in the tray; {@code beltDrawn}: the old belt,
     * off the tray -> back at its box; {@code lever}: selector turns; {@code stock}: stock moves. {@code swap}: one-piece
     * reload, old magazine out of view => the incoming one shown from here.
     */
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
        if (lever != null && !(LEVER.contains(action) && !reverse && start <= lever.from() && lever.from() < lever.to()
                && lever.to() <= end)) {
            throw new IllegalArgumentException("motion lever needs a " + LEVER.stream().map(GunAction::key).sorted()
                    .toList() + " action, no reverse and start <= from < to <= end");
        }
        if (stock != null && !(STOCK.contains(action) && !reverse && start <= stock.from() && stock.from() < stock.to()
                && stock.to() <= end)) {
            throw new IllegalArgumentException("motion stock needs a " + STOCK.stream().map(GunAction::key).sorted()
                    .toList() + " action, no reverse and start <= from < to <= end");
        }
        // mode index runs both ways through one window
        if (lever != null && action == GunAction.MODE_SWITCH
                && Math.abs(lever.from() - start - (end - lever.to())) > 1e-3F) {
            throw new IllegalArgumentException("motion lever of modeSwitch needs a window centred in the clip");
        }
        if (beltDrawn != null && !(beltHeld != null && start <= beltDrawn.from() && beltDrawn.from() < beltDrawn.to()
                && beltDrawn.to() <= beltHeld.from())) {
            throw new IllegalArgumentException("motion belt.drawn needs start <= from < to <= belt.held from");
        }
        if (swap != null && !(start <= swap && swap <= end)) {
            throw new IllegalArgumentException("motion swap needs start <= swap <= end");
        }
    }

    public MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                     String clip, float start, float end, float speed, List<Float> cuts, @Nullable Float commit,
                     float tail, boolean reverse) {
        this(id, family, action, model, clip, start, end, speed, cuts, commit, tail, reverse, null, null, null, null, null, false);
    }

    /** Folded share of the stock at clip s {@code time}: 0 open, 1 folded; no {@code stock} window => 0. */
    public float folded(float time) {
        if (stock == null) return 0;
        float u = Math.clamp((time - stock.from()) / (stock.to() - stock.from()), 0, 1);
        u *= u * (3 - 2 * u);
        return action == GunAction.DRAW ? 1 - u : u;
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
