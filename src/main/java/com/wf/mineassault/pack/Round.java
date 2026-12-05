package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.Casing;
import com.wf.wflib.audio.api.SoundSpec;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** WFLib variant + its calibre + pack round sounds (none when no pack round def names it). */
public record Round(AmmoVariant variant, Calibre calibre, Map<String, SoundSpec> sounds) {
    /** Per content instance: one map + clear on reload => reader of pre-reload content re-caches old sounds. */
    private static volatile Cache cache = new Cache(Content.EMPTY, new ConcurrentHashMap<>());

    private record Cache(Content content, Map<ResourceLocation, Round> rounds) {
    }

    /** Unknown variant => {@link IllegalArgumentException}. */
    public static Round of(ResourceLocation id) {
        Round r = orNull(id);
        if (r == null) {
            throw new IllegalArgumentException("unknown ammo variant " + id);
        }
        return r;
    }

    /** Against {@link MineAssault#content()}. */
    @Nullable
    public static Round orNull(ResourceLocation id) {
        Content content = MineAssault.content();
        Cache c = cache;
        if (c.content != content) {
            c = new Cache(content, new ConcurrentHashMap<>());
            cache = c;
        }
        Round r = c.rounds.get(id);
        if (r != null) {
            return r;
        }
        AmmoVariant v = Ammo.variant(id);
        if (v == null) {
            return null;
        }
        r = of(content, v);
        c.rounds.put(id, r);
        return r;
    }

    /** Uncached: {@code content} need not be published. */
    static Round of(Content content, AmmoVariant v) {
        return new Round(v, Ammo.calibre(v.calibre()), content.roundSounds().getOrDefault(v.id(), Map.of()));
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
