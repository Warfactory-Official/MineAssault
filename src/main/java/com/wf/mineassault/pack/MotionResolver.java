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
        for (MotionDef motion : motions.values()) {
            if (motion.family().equals(gun.animationFamily())) merged.putIfAbsent(motion.action(), List.of(motion.segment()));
        }
        return gun.withAnimations(Map.copyOf(merged));
    }

    public static MotionDef byClipKey(Content content, String key) {
        if (key == null || !key.startsWith("@motion/")) return null;
        var id = ResourceLocation.tryParse(key.substring("@motion/".length()));
        return id == null ? null : content.motions().get(id);
    }
}
