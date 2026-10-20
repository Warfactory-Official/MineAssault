package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Reusable action clips fill only actions the gun has no exact embedded clip for. */
public final class MotionResolver {
    private MotionResolver() { }

    /** {@code gun} with its family's motions added (link time: server timing and client playback agree). */
    public static GunDef withFamilyMotions(Map<ResourceLocation, MotionDef> motions, GunDef gun) {
        if (gun.animationFamily() == null) return gun;
        EnumMap<GunAction, List<GunDef.Segment>> merged = new EnumMap<>(GunAction.class);
        merged.putAll(gun.animations());
        EnumMap<GunAction, Float> commits = new EnumMap<>(GunAction.class);
        commits.putAll(gun.commits());
        EnumMap<GunAction, Float> tails = new EnumMap<>(GunAction.class);
        tails.putAll(gun.tails());
        for (MotionDef motion : motions.values()) {
            if (!motion.family().equals(gun.animationFamily()) || merged.containsKey(motion.action())) continue;
            merged.put(motion.action(), motion.segments());
            if (motion.commit() != null) commits.putIfAbsent(motion.action(), motion.commit());
            if (motion.tail() > 0) tails.put(motion.action(), motion.tail());
        }
        return gun.withAnimations(Map.copyOf(merged), Map.copyOf(commits), Map.copyOf(tails));
    }

    public static MotionDef byClipKey(Content content, String key) {
        if (key == null || !key.startsWith("@motion/")) return null;
        var id = ResourceLocation.tryParse(key.substring("@motion/".length()));
        return id == null ? null : content.motions().get(id);
    }
}
