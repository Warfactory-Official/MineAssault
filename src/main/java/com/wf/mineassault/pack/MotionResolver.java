package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import com.wf.wflib.platform.ids.Ids;

/** Reusable action clips fill only actions the gun has no exact embedded clip for. */
public final class MotionResolver {
    private MotionResolver() { }

    /**
     * {@code gun} with its family's motions added (link time: server timing and client playback agree).
     * {@code selector}: rig {@link SemanticRig#selector} => family {@code modeSwitch} without a
     * {@link MotionDef#lever} skipped (procedural).
     */
    public static GunDef withFamilyMotions(Map<ResourceLocation, MotionDef> motions, GunDef gun, boolean selector) {
        if (gun.animationFamily() == null) return gun;
        EnumMap<GunAction, Float> borrowedTails = new EnumMap<>(GunAction.class);
        gun.animations().forEach((action, segs) -> {
            MotionDef last = byClip(motions, segs.getLast().clip());
            if (last != null && last.tail() > 0 && Math.abs(segs.getLast().end() - last.end()) < 1e-4F) {
                borrowedTails.put(action, last.tail());
            }
        });
        EnumMap<GunAction, List<GunDef.Segment>> merged = new EnumMap<>(GunAction.class);
        merged.putAll(gun.animations());
        EnumMap<GunAction, Float> commits = new EnumMap<>(GunAction.class);
        commits.putAll(gun.commits());
        EnumMap<GunAction, Float> tails = new EnumMap<>(GunAction.class);
        tails.putAll(gun.tails());
        tails.putAll(borrowedTails);
        boolean sprint = false;
        for (MotionDef motion : motions.values()) {
            if (!motion.family().equals(gun.animationFamily()) || merged.containsKey(motion.action())
                    || selector && motion.action() == GunAction.MODE_SWITCH && motion.lever() == null) continue;
            merged.put(motion.action(), motion.segments());
            sprint |= motion.action() == GunAction.SPRINT;
            if (motion.commit() != null) commits.putIfAbsent(motion.action(), motion.commit());
            if (motion.tail() > 0) tails.put(motion.action(), motion.tail());
        }
        GunDef linked = gun.withAnimations(Map.copyOf(merged), Map.copyOf(commits), Map.copyOf(tails));
        return sprint ? linked.withSprint(GunDef.Sprint.FAMILY) : linked;
    }

    /** Gun segment naming a motion ({@link MotionDef#clipKey}) -> it; else null. */
    public static MotionDef byClip(Map<ResourceLocation, MotionDef> motions, String key) {
        if (key == null || !key.startsWith(MotionDef.CLIP_PREFIX)) return null;
        var id = Ids.tryParse(key.substring(MotionDef.CLIP_PREFIX.length()));
        return id == null ? null : motions.get(id);
    }

    public static MotionDef byClipKey(Content content, String key) {
        return byClip(content.motions(), key);
    }
}
