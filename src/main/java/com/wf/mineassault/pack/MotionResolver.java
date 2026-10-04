package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Resolves reusable action clips only when the gun has no exact embedded action. */
public final class MotionResolver {
    private MotionResolver() { }

    public static Map<GunAction, List<GunDef.Segment>> familyFallbacks(Content content, GunDef gun) {
        if (gun.animationFamily() == null) return Map.of();
        EnumMap<GunAction, List<GunDef.Segment>> resolved = new EnumMap<>(GunAction.class);
        for (MotionDef motion : content.motions().values()) {
            if (!motion.family().equals(gun.animationFamily()) || gun.animations().containsKey(motion.action())) continue;
            resolved.putIfAbsent(motion.action(), List.of(motion.segment()));
        }
        return Map.copyOf(resolved);
    }

    public static MotionDef byClipKey(Content content, String key) {
        if (key == null || !key.startsWith("@motion/")) return null;
        var id = net.minecraft.resources.ResourceLocation.tryParse(key.substring("@motion/".length()));
        return id == null ? null : content.motions().get(id);
    }
}
