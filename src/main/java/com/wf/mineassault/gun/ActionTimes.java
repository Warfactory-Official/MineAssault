package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.GunOperation;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Action duration = its animation's segments; no animation => {@link #FALLBACK_S}. */
public final class ActionTimes {
    // TODO(pack format): no duration field for guns without clips; TACZ defaults (reload 2.0 / 2.5 s) otherwise guessed.
    static final Map<GunAction, Float> FALLBACK_S = new EnumMap<>(Map.ofEntries(
            Map.entry(GunAction.RELOAD_TACTICAL, 2.0f), Map.entry(GunAction.RELOAD_EMPTY, 2.5f),
            Map.entry(GunAction.LOAD_START, 0.4f), Map.entry(GunAction.LOAD_LOOP, 0.5f),
            Map.entry(GunAction.LOAD_END, 0.4f), Map.entry(GunAction.UNLOAD, 1.0f), Map.entry(GunAction.CYCLE, 0.6f),
            Map.entry(GunAction.MODE_SWITCH, 0f), Map.entry(GunAction.BELT_LINK, 2.0f),
            Map.entry(GunAction.CHARGE, 0.6f),
            Map.entry(GunAction.RELOAD_QUICK, 1.0f), Map.entry(GunAction.UNJAM, 1.5f)));

    private ActionTimes() {
    }

    public static boolean has(GunDef def, GunAction a) {
        return def.animations().containsKey(a);
    }

    /** Fallback duration of an action without clips, seconds. */
    public static float fallbackSeconds(GunAction a) {
        return FALLBACK_S.getOrDefault(a, 0f);
    }

    /** Procedural mode switch (rig selector data, no clip): reach + drag + release, s. */
    public static final float SELECTOR_SWITCH_S = 0.4F;

    /**
     * Barrel change: {@code barrel.swap} self / coop; mode switch with operation {@code selector}:
     * {@link #SELECTOR_SWITCH_S}; else {@link #fallbackSeconds(GunAction)}.
     */
    public static float fallbackSeconds(GunDef def, GunAction a) {
        return switch (a) {
            case BARREL_CHANGE -> def.barrel().swap().self();
            case BARREL_ASSIST -> def.barrel().swap().coop();
            case MODE_SWITCH -> def.operations().contains(GunOperation.SELECTOR) ? SELECTOR_SWITCH_S : 0;
            default -> fallbackSeconds(a);
        };
    }

    /** First animated of {@code chain}; none => fallback of {@code chain[0]}. */
    public static int ticks(GunDef def, GunAction... chain) {
        for (GunAction a : chain) {
            List<GunDef.Segment> s = def.animations().get(a);
            if (s != null) {
                return Math.round(GunDef.Segment.seconds(s) * 20);
            }
        }
        return Math.round(fallbackSeconds(def, chain[0]) * 20);
    }

    /**
     * Authored takedown (empty: {@code takedownEmpty}, else {@code takedown}) seconds; none => 0. No end fade: last
     * frame (gun off screen) held to the swap; a fade to the base brought the gun back up first.
     */
    public static float takedownSeconds(GunDef def, boolean empty) {
        Map<GunAction, List<GunDef.Segment>> animations = def.animations();
        GunAction a = empty && animations.containsKey(GunAction.TAKEDOWN_EMPTY)
                ? GunAction.TAKEDOWN_EMPTY : GunAction.TAKEDOWN;
        List<GunDef.Segment> s = animations.get(a);
        return s == null ? 0 : GunDef.Segment.seconds(s);
    }
}
