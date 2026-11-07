package com.wf.mineassault.pack;

import com.wf.wflib.audio.api.SoundSpec;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.Casing;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** WFLib variant + its calibre + pack round sounds (none when no pack round def names it). */
public record Round(AmmoVariant variant, Calibre calibre, Map<String, SoundSpec> sounds) {
    private static final Map<ResourceLocation, Round> CACHE = new ConcurrentHashMap<>();

    /** Unknown variant => {@link IllegalArgumentException}. */
    public static Round of(ResourceLocation id) {
        Round r = orNull(id);
        if (r == null) {
            throw new IllegalArgumentException("unknown ammo variant " + id);
        }
        return r;
    }

    /** Content reload: round sounds may change. */
    public static void clear() {
        CACHE.clear();
    }

    @Nullable
    public static Round orNull(ResourceLocation id) {
        Round r = CACHE.get(id);
        if (r != null) {
            return r;
        }
        AmmoVariant v = Ammo.variant(id);
        if (v == null) {
            return null;
        }
        r = new Round(v, Ammo.calibre(v.calibre()), MineAssault.content().roundSounds().getOrDefault(id, Map.of()));
        CACHE.put(id, r);
        return r;
    }

    public ResourceLocation id() {
        return variant.id();
    }

    public float caliberMm() {
        return calibre.bulletMm();
    }

    public Casing casing() {
        return calibre.casing();
    }

    public int pellets() {
        return variant.pellets();
    }

    public float patternDeg() {
        return variant.patternDeg();
    }

    /** x gun cone; 1 when {@code RoundConfig.ammoAccuracy} is off. */
    public float coneMul() {
        return variant.effectiveConeMul();
    }

    @Nullable
    public AmmoVariant.Motor motor() {
        return variant.motor();
    }

    @Nullable
    public AmmoVariant.Explosive explosive() {
        return variant.explosive();
    }

    public float damagePerKJ() {
        return variant.damagePerKJ();
    }

    /** Carried mass per round. */
    public float massKg() {
        return calibre.massKg();
    }
}
