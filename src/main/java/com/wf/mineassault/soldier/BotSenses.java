package com.wf.mineassault.soldier;

import net.minecraft.world.phys.Vec3;

/** Acquisition uses a view cone; remembered or reported contacts are locations, never live targets. */
final class BotSenses {
    private BotSenses() {}

    static boolean inView(Vec3 eye, Vec3 look, Vec3 at) {
        Vec3 delta = at.subtract(eye);
        return delta.lengthSqr() < 0.25 || look.dot(delta.normalize()) >= Math.cos(Math.toRadians(70));
    }

    static boolean hears(Vec3 ear, Vec3 shot, boolean clear) {
        double range = clear ? 64 : 20;
        return ear.distanceToSqr(shot) <= range * range;
    }

    static float scan(float baseYaw, long tick, int seed) {
        return baseYaw + (float) Math.sin((tick + Math.floorMod(seed, 200)) * 0.018) * 75;
    }
}
