package com.wf.mineassault.view;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/** Assistants' hands on the barrel they change: world goal = the gunner's drawn {@code barrel_grab}. */
public final class HelpingHands {
    /** Reach out / let go, ticks. */
    private static final float EASE = 5;
    /** Drawn point older than this (gunner culled) => ahead of the gunner's eyes. */
    private static final int STALE = 2;
    private static final double AHEAD = 0.8, BELOW = 0.2;

    private static final Map<Integer, Job> JOBS = new HashMap<>();
    /** By gunner. */
    private static final Map<Integer, Grab> GRABS = new HashMap<>();

    /** Assistant ticks. */
    private record Job(int gunner, int from, int to) {
    }

    /** Gunner tick. */
    private record Grab(Vec3 at, int tick) {
    }

    private HelpingHands() {
    }

    public static void clear() {
        JOBS.clear();
        GRABS.clear();
    }

    /** {@code ticks} 0 => off the barrel now. */
    public static void accept(int assistant, int gunner, int ticks) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity helper = level == null ? null : level.getEntity(assistant);
        if (helper == null) {
            return;
        }
        int now = helper.tickCount;
        if (ticks > 0) {
            JOBS.put(assistant, new Job(gunner, now, now + ticks));
        } else {
            JOBS.computeIfPresent(assistant, (id, j) -> new Job(j.gunner, j.from, Math.min(j.to, now)));
        }
    }

    public static boolean helped(Entity gunner) {
        for (Job j : JOBS.values()) {
            if (j.gunner == gunner.getId()) {
                return true;
            }
        }
        return false;
    }

    /** Draw of a {@link #helped} gunner (own first person: the viewmodel): world {@code barrel_grab}. */
    public static void drawn(Entity gunner, Vec3 grab) {
        GRABS.put(gunner.getId(), new Grab(grab, gunner.tickCount));
    }

    /** 0 = own hands .. 1 = on the barrel. */
    public static float weight(Player assistant, float pt) {
        Job j = JOBS.get(assistant.getId());
        if (j == null) {
            return 0;
        }
        float now = assistant.tickCount + pt;
        if (now > j.to + EASE) {
            JOBS.remove(assistant.getId());
            return 0;
        }
        float w = Math.clamp(Math.min(now - j.from, j.to + EASE - now) / EASE, 0, 1);
        return w * w * (3 - 2 * w);
    }

    /** World goal; null => not helping, gunner gone. */
    @Nullable
    public static Vec3 goal(Player assistant, float pt) {
        Job j = JOBS.get(assistant.getId());
        Entity gunner = j == null ? null : assistant.level().getEntity(j.gunner);
        if (gunner == null) {
            return null;
        }
        Grab g = GRABS.get(j.gunner);
        return g != null && gunner.tickCount - g.tick <= STALE ? g.at
                : gunner.getEyePosition(pt).add(gunner.getViewVector(pt).scale(AHEAD)).subtract(0, BELOW, 0);
    }
}
