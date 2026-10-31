package com.wf.mineassault.fx.client;

import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticleLook;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.barrel.api.client.BarrelGlow;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Hot barrel per drawn frame: rising wisps at the muzzle ({@link #WISPS} /s at full haze), glow light behind it. */
final class BarrelHeatFx {
    static final float WISPS = 10;
    /** Glow source behind the muzzle along the bore, blocks. */
    static final double GLOW_BACK = 0.25;
    private static final RandomSource RANDOM = RandomSource.create();
    /** Shooter -> {last frame s, fractional wisps owed}. */
    private static final Int2ObjectOpenHashMap<float[]> OWED = new Int2ObjectOpenHashMap<>();

    private BarrelHeatFx() {
    }

    static void drawn(ClientLevel level, Entity shooter, GunDef def, GunState s, Vec3 muzzle, Vec3 dir, float pt) {
        BarrelState b = s.barrel().at(def.barrel(), level.getGameTime());
        float haze = b.haze();
        if (haze <= 0) {
            OWED.remove(shooter.getId());
            return;
        }
        BarrelGlow.submit(muzzle.x - dir.x * GLOW_BACK, muzzle.y - dir.y * GLOW_BACK, muzzle.z - dir.z * GLOW_BACK,
                b.glow());
        float now = GunFx.now(pt);
        float[] o = OWED.computeIfAbsent(shooter.getId(), k -> new float[]{now, 0});
        o[1] += Math.min(now - o[0], 0.1F) * WISPS * haze;
        o[0] = now;
        if (o[1] < 1) {
            return;
        }
        ParticleEmitter smoke = FxWorld.emitter(FxKind.SMOKE, muzzle.x, muzzle.y, muzzle.z);
        if (smoke == null) {
            return;
        }
        int look = ParticleLook.lit(level, muzzle.x, muzzle.y, muzzle.z, ParticleLook.WHITE);
        for (; o[1] >= 1; o[1]--) {
            double back = RANDOM.nextFloat() * GLOW_BACK * 2;
            smoke.spawn(muzzle.x - dir.x * back, muzzle.y - dir.y * back, muzzle.z - dir.z * back,
                    RANDOM.nextGaussian() * 0.03, 0.25 + 0.2 * RANDOM.nextFloat(), RANDOM.nextGaussian() * 0.03,
                    1.4F + RANDOM.nextFloat(), 0.12F + 0.12F * haze, RANDOM.nextFloat() * 6.2832F, 0.6F, look);
        }
    }

    static void reset() {
        OWED.clear();
    }
}
