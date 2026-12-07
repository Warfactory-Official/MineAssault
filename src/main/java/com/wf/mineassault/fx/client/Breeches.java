package com.wf.mineassault.fx.client;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;

/**
 * Variants fired into the breech / cylinder of each shooter's weapon (host vs underbarrel) that keeps its cases until a
 * hand opens it. Pure; client thread.
 */
final class Breeches {
    /** More than any cylinder holds. */
    static final int KEPT = 16;

    /** {@code gun}: the held gun's serial ({@code PartWear.serial}): identical guns keep their own; 0 unassigned. */
    record Key(int shooter, ResourceLocation weapon, long gun) {
    }

    private static final class Fired {
        /** Newest first. */
        final ArrayDeque<ResourceLocation> variants = new ArrayDeque<>(1);
        /** Released since the last shot. */
        boolean out;
    }

    private final Map<Key, Fired> breeches = new HashMap<>();

    /** A kept shot of {@code variant}; {@code cylinder}: its case joins the others. */
    void shot(Key k, ResourceLocation variant, boolean cylinder) {
        Fired f = breeches.computeIfAbsent(k, i -> new Fired());
        if (!cylinder || f.out) {
            f.variants.clear();
        }
        f.out = false;
        f.variants.addFirst(variant);
        if (f.variants.size() > KEPT) {
            f.variants.removeLast();
        }
    }

    /**
     * Breech opened: the cases that leave, none if already released. {@code cylinder}: {@code spent} of them, unseen
     * shots (relog, picked up with empties) padded with the newest, else {@code fallback}. Else one, if a shot was seen
     * or {@code spent > 0} says a case sits there.
     */
    List<ResourceLocation> release(Key k, boolean cylinder, int spent, Supplier<ResourceLocation> fallback) {
        Fired f = breeches.get(k);
        int n = cylinder ? spent : f != null || spent > 0 ? 1 : 0;
        if (n <= 0 || f != null && f.out) {
            return List.of();
        }
        if (f == null) {
            f = new Fired();
            breeches.put(k, f);
        }
        List<ResourceLocation> out = new ArrayList<>(n);
        for (ResourceLocation v : f.variants) {
            if (out.size() < n) out.add(v);
        }
        if (out.size() < n) {
            ResourceLocation pad = out.isEmpty() ? fallback.get() : out.getFirst();
            while (pad != null && out.size() < n) out.add(pad);
        }
        f.out = true;
        return out;
    }

    /** Release undone (action cancelled before the cases left). */
    void cancel(Key k) {
        Fired f = breeches.get(k);
        if (f != null) f.out = false;
    }

    /** A case is still in there: shot seen, not released. */
    boolean holding(Key k) {
        Fired f = breeches.get(k);
        return f != null && !f.out && !f.variants.isEmpty();
    }

    boolean released(Key k) {
        Fired f = breeches.get(k);
        return f != null && f.out;
    }

    /** {@code newest}-th latest fired variant (clamped to the oldest seen); null => none seen. */
    @Nullable
    ResourceLocation fired(Key k, int newest) {
        Fired f = breeches.get(k);
        if (f == null) return null;
        ResourceLocation v = null;
        int i = 0;
        for (ResourceLocation r : f.variants) {
            v = r;
            if (i++ >= newest) break;
        }
        return v;
    }

    void clear() {
        breeches.clear();
    }
}
