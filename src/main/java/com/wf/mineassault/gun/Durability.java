package com.wf.mineassault.gun;

import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.barrel.api.BarrelState;

import java.util.Map;
import java.util.TreeMap;

/** Server toggle ({@link ServerConfig#DURABILITY}) + suppressor wear. */
public final class Durability {
    /** Suppressor condition: below => distant report returns; below {@link #FLASH} => flash shows; 0 => unsuppressed. */
    public static final float SUPPRESSOR_OK = 0.6F, FLASH = 0.3F;

    private Durability() {
    }

    /** Server side; client reads {@link #client}. */
    public static boolean on() {
        return ServerConfig.DURABILITY.get();
    }

    /** Client copy of the server's toggle ({@code ServerRules}); the integrated server's own value in singleplayer. */
    private static volatile boolean client = true;

    public static boolean client() {
        return client;
    }

    public static void client(boolean on) {
        client = on;
    }

    /** Off => barrel wear read as 0 (heat stays). */
    public static BarrelState effective(BarrelState b, boolean on) {
        return on || b.wear() == 0 ? b : new BarrelState(b.temp(), b.at(), 0);
    }

    /** Off => {@code after}'s barrel keeps {@code before}'s wear (heat moves on). */
    static BarrelState heatOnly(BarrelState before, BarrelState after, boolean on) {
        return on ? after : new BarrelState(after.temp(), after.at(), before.wear());
    }

    /** Suppressor baffles foul this many times a bare part's per-shot rate. */
    static final float SUPPRESSOR_FOUL = 2;

    /** Fouling cuts the suppressor's effective condition by up to this share. */
    static final float DIRT_PENALTY = 0.5F;

    /**
     * {@code used += durability.wear}, {@code dirt += shot fouling x fragility} on every fitted suppressor, capped at
     * {@code dp} / 1.
     */
    static Map<Slot, Mount> wearSuppressors(Map<Slot, Mount> tree, float fragility) {
        if (tree.isEmpty()) {
            return tree;
        }
        Map<Slot, Mount> out = new TreeMap<>();
        tree.forEach((slot, m) -> {
            AttachmentDef.Durability d = m.def().durability();
            Mount n = m.withChildren(wearSuppressors(m.children(), fragility));
            out.put(slot, d == null ? n : n.withUsed(Math.min(d.dp(), m.used() + d.wear()))
                    .withDirt(m.dirt() + Maintenance.DIRT_SHOT * SUPPRESSOR_FOUL * fragility));
        });
        return out;
    }

    /** Cleaning: every fitted suppressor's dirt down to its wear (never cleaner than its dp condition). */
    static Map<Slot, Mount> cleanSuppressors(Map<Slot, Mount> tree) {
        if (tree.isEmpty()) {
            return tree;
        }
        Map<Slot, Mount> out = new TreeMap<>();
        tree.forEach((slot, m) -> {
            AttachmentDef.Durability d = m.def().durability();
            Mount n = m.withChildren(cleanSuppressors(m.children()));
            out.put(slot, d == null ? n : n.withDirt(Math.min(m.dirt(), m.used() / d.dp())));
        });
        return out;
    }

    /** Some fitted suppressor is cleaner-able. */
    static boolean suppressorDirty(Map<Slot, Mount> tree) {
        for (Mount m : tree.values()) {
            AttachmentDef.Durability d = m.def().durability();
            if (d != null && m.dirt() > m.used() / d.dp() + 1e-4F || suppressorDirty(m.children())) {
                return true;
            }
        }
        return false;
    }

    /** Best fitted suppressor condition in {@code [0, 1]}; none fitted => -1; off => 1 when fitted. */
    public static float suppressor(GunState s, boolean on) {
        return best(s.attachments(), on, -1);
    }

    private static float best(Map<Slot, Mount> tree, boolean on, float best) {
        for (Mount m : tree.values()) {
            AttachmentDef a = m.def();
            if (a.suppressor()) {
                float c = !on || a.durability() == null ? 1
                        : Math.clamp(1 - m.used() / a.durability().dp(), 0, 1) * (1 - DIRT_PENALTY * m.dirt());
                best = Math.max(best, c);
            }
            best = best(m.children(), on, best);
        }
        return best;
    }

    /** {@code distant}: fraction of the {@code fireDistant} range heard; {@code flash}: muzzle flash drawn. */
    public record Suppression(boolean suppressed, float distant, boolean flash) {
        public static final Suppression NONE = new Suppression(false, 1, true);
        public static final Suppression FULL = new Suppression(true, 0, false);
    }

    /** Integral => full; best fitted suppressor by condition; none / condition 0 => none. */
    public static Suppression suppression(GunDef def, GunState s, boolean on) {
        if (def.flash() == GunDef.Flash.SUPPRESSED) {
            return Suppression.FULL;
        }
        float c = suppressor(s, on);
        if (c <= 0) {
            return Suppression.NONE;
        }
        return c >= SUPPRESSOR_OK ? Suppression.FULL
                : new Suppression(true, (SUPPRESSOR_OK - c) / SUPPRESSOR_OK, c < FLASH);
    }
}
