package com.wf.mineassault.gun;

import com.wf.wflib.ammo.api.AmmoKind;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * {@link BarrelVelocity} curves. Fits, sources, quality per entry: memory {@code ma-barrel-velocity}.
 * Unlisted: {@code ref} by kind, {@code b} = {@link #expansion}; subsonic load => {@link #SUBSONIC_B}.
 */
public final class BarrelTable {

    /**
     * @param ref     barrel, mm, the catalogue speed is for
     * @param b       Le Duc travel, mm; {@code <= 0} => {@link #expansion}
     * @param refSeal catalogue speed / sealed barrel at {@code ref} (vented test barrel, revolver)
     * @param gap     revolver / sealed barrel, same quoted length
     */
    public record Curve(float ref, float b, float refSeal, float gap) {
    }

    /** BBTI revolvers vs sealed barrels, centerfire median (.357 0.87, .44 0.91, .45 Colt 0.92). */
    static final float GAP = 0.91F;
    /** Fitted subsonic loads: 147 gr 9x19 18.7, 7.62x39 sub 18.4 (fast powder, flat). */
    static final float SUBSONIC_B = 18.5F;
    static final float RIFLE_REF = 508, PISTOL_REF = 114, SHOTSHELL_REF = 762;

    private static final Map<String, Curve> CALIBRES = new HashMap<>();
    private static final Map<String, Curve> LOADS = new HashMap<>();

    private BarrelTable() {
    }

    private static void cal(String id, float ref, float b) {
        CALIBRES.put("wflib:" + id, new Curve(ref, b, 1, GAP));
    }

    private static void load(String id, float ref, float b) {
        LOADS.put("wflib:" + id, new Curve(ref, b, 1, GAP));
    }

    static {
        // Pistol / PDW.
        cal("9x19", 150, 24.4F);
        load("9x19/ap", 150, 28.7F);
        load("9x19/subsonic", 117, 18.7F);
        cal("9x18", 93.5F, 20.9F);
        cal("9x21", 150, 24.4F);
        cal("9x21_gyurza", 120, 0);
        cal("7.62x25", 152, 42.6F);
        cal("11.43x23", 127, 21.0F);
        CALIBRES.put("wflib:9x33r", new Curve(102, 60.2F, 0.959F, 0.87F));
        CALIBRES.put("wflib:11.43x33r", new Curve(140, 51.7F, 1, 0.92F));
        cal("10.9x33r", 190, 47.6F);
        cal("12.7x33", 152, 45.6F);
        cal("5.7x28", 264, 29.3F);
        cal("4.6x30", 180, 0);
        cal("5.6x27r", 610, 74.8F);
        cal("7.65x17", 102, 19.9F);
        cal("8x22", 117, 16.4F);
        cal("7.65x20", 109, 3.1F);
        CALIBRES.put("wflib:11.55x19r", new Curve(152, 0, GAP, GAP));
        // Intermediate rifle.
        cal("5.56x45", 508, 112.4F);
        load("5.56x45/mk318", 368, 112.4F);
        load("5.56x45/sff", 540, 112.4F);
        load("5.56x45/mk262", 508, 125.1F);
        cal("5.45x39", 378, 116.1F);
        load("5.45x39/subsonic", 206, SUBSONIC_B);
        cal("5.8x42", 463, 60);
        cal("6.8x43", 406, 93.9F);
        cal("6.8x51", 330, 146);
        cal("7.62x39", 415, 72.7F);
        load("7.62x39/subsonic", 415, SUBSONIC_B);
        cal("7.92x33", 419, 0);
        cal("7.62x33", 458, 0);
        cal("9x39", 200, SUBSONIC_B);
        cal("12.7x55", 450, SUBSONIC_B);
        // Full power / magnum.
        cal("7.62x51", 559, 143.6F);
        load("7.62x51/m118lr", 610, 143.6F);
        load("7.62x51/mk316", 610, 143.6F);
        load("7.62x51/mk319", 406, 143.6F);
        cal("7.62x54r", 610, 189.3F);
        load("7.62x54r/ap", 626, 189.3F);
        cal("9.3x64", 620, 0);
        cal("7.62x63", 610, 153.4F);
        cal("7.92x57", 600, 121.4F);
        cal("8.6x70", 680, 197.9F);
        cal("11.6x53r", 828, 0);
        cal("8x50r", 800, 0);
        cal("7.7x56r", 640, 104);
        cal("7.7x58", 657, 0);
        cal("7.62x67", 610, 177.9F);
        // Heavy.
        cal("12.7x99", 1143, 144.5F);
        cal("12.7x108", 1000, 177);
        cal("14.5x114", 1350, 50);
        cal("20x82", 1104, 0);
        cal("25x59b", 447, 0);
        cal("13.2x92sr", 960, 0);
        cal("13.9x99b", 914, 0);
        cal("20x110", 1700, 355.5F);
        // Shotshell.
        cal("12ga", 762, 18.3F);
        load("12ga/slug", 762, 153.5F);
        load("12ga/sabot", 762, 153.5F);
        cal("23x75r", 510, 0);
    }

    /** Null => kind without a barrel effect. */
    @Nullable
    public static Curve curve(Calibre c, AmmoVariant v) {
        Curve k = LOADS.get(v.id().toString());
        if (k == null) {
            k = CALIBRES.get(c.id().toString());
        }
        if (k == null) {
            float ref = switch (c.kind()) {
                case RIFLE -> RIFLE_REF;
                case PISTOL -> PISTOL_REF;
                case SHOTSHELL -> SHOTSHELL_REF;
                default -> 0;
            };
            if (ref == 0) {
                return null;
            }
            k = new Curve(ref, AmmoKind.of(v) == AmmoKind.SUBSONIC ? SUBSONIC_B : 0, 1, GAP);
        }
        return k.b() > 0 ? k : new Curve(k.ref(), expansion(c), k.refSeal(), k.gap());
    }

    /** {@code caseLength (case / bullet)^2}: case volume / bore area. Fitted b / this: rifles 0.8-1.2, pistols ~1. */
    static float expansion(Calibre c) {
        float r = c.caseMm() / c.bulletMm();
        return c.caseLengthMm() * r * r;
    }
}
