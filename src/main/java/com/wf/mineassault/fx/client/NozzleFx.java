package com.wf.mineassault.fx.client;

import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticleLook;
import com.wf.mineassault.pack.api.feature.Features;
import com.wf.mineassault.pack.api.feature.GunFeature;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.util.Random;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Igniting spray guns (flamers: {@code ignite} on the delivery, or a feature that {@link GunFeature#igniting()}) at the drawn muzzle: a pilot flame always lit, and while firing a jet that leaves the
 * nozzle as blue gas and catches into orange flame a hand's width out.
 */
final class NozzleFx {
    /** Pilot flame / jet, particles per second. */
    private static final float PILOT_RATE = 40, JET_RATE = 240;
    /** Jet speed along the bore, blocks per second; gas until {@code CATCH} blocks out. */
    private static final float JET_SPEED = 6, CATCH = 0.25F;
    private static final int GAS = 0x4A7CFF, FIRE = 0xFF8A2A, PILOT = 0xFFB040;
    private static final Random RANDOM = new Random();
    /** Shooter id -> GunFx tick its held spray stops counting as firing. */
    private static final Int2LongOpenHashMap FIRING = new Int2LongOpenHashMap();
    private static final Int2LongOpenHashMap LAST = new Int2LongOpenHashMap();

    private NozzleFx() {
    }

    static boolean applies(GunDef def) {
        if (!(def.mechanics().delivery() instanceof Mechanics.Delivery.Spray s)) {
            return false;
        }
        boolean[] burns = {s.ignite() != null};
        Features.each(def.mechanics().features(), GunFeature.class, (f, c) -> burns[0] |= f.igniting());
        return burns[0];
    }

    /** {@code shooter} is firing its held spray now: the local trigger each tick, others per server heldLoop sound. */
    static boolean firing(int shooter) {
        return FIRING.get(shooter) >= GunFx.tick();
    }

    static void firingFor(int shooter, int ticks) {
        FIRING.put(shooter, Math.max(FIRING.get(shooter), GunFx.tick() + ticks));
    }

    static void drawn(Entity shooter, Vec3 muzzle, Vec3 dir, Vec3 u, float pt) {
        long nowNs = System.nanoTime();
        long last = LAST.put(shooter.getId(), nowNs);
        float dt = last == 0 ? 0 : Math.min((nowNs - last) / 1e9F, 0.1F);
        if (dt <= 0) {
            return;
        }
        ParticleEmitter e = FxWorld.emitter(FxKind.FLAME, muzzle.x, muzzle.y, muzzle.z);
        if (e == null) {
            return;
        }
        // gun-up: world up off the bore (flamers are carried upright)
        Vec3 up = new Vec3(0, 1, 0).subtract(dir.scale(dir.y));
        up = up.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : up.normalize();
        Vec3 side = dir.cross(up);
        for (int i = count(PILOT_RATE * dt); i > 0; i--) {
            double j = 0.006;
            e.spawn(muzzle.x + up.x * 0.02 + RANDOM.nextGaussian() * j, muzzle.y + up.y * 0.02 + RANDOM.nextGaussian() * j,
                    muzzle.z + up.z * 0.02 + RANDOM.nextGaussian() * j, u.x + up.x * 0.25, u.y + up.y * 0.25,
                    u.z + up.z * 0.25, 0.15F + RANDOM.nextFloat() * 0.1F, 0.06F, RANDOM.nextFloat() * 6.28F, 1,
                    ParticleLook.of(PILOT));
        }
        if (FIRING.get(shooter.getId()) < GunFx.tick()) {
            return;
        }
        // jet leaves the bore centre, ~6 cm above the pilot light the muzzle socket sits on
        Vec3 bore = muzzle.add(up.scale(0.06));
        for (int i = count(JET_RATE * dt); i > 0; i--) {
            double a = RANDOM.nextDouble() * Math.PI * 2, r = RANDOM.nextDouble() * 0.05;
            Vec3 spread = up.scale(Math.cos(a) * r).add(side.scale(Math.sin(a) * r));
            float speed = JET_SPEED * (0.8F + RANDOM.nextFloat() * 0.4F);
            Vec3 v = dir.scale(speed).add(spread.scale(20)).add(u);
            boolean gas = RANDOM.nextFloat() < 0.4F;
            float life = gas ? CATCH / speed * 1.5F : 0.12F + RANDOM.nextFloat() * 0.12F;
            double out = gas ? 0 : CATCH * RANDOM.nextFloat();
            e.spawn(bore.x + dir.x * out, bore.y + dir.y * out, bore.z + dir.z * out, v.x, v.y, v.z, life,
                    gas ? 0.09F : 0.12F + RANDOM.nextFloat() * 0.12F, RANDOM.nextFloat() * 6.28F, gas ? 0.6F : 1,
                    ParticleLook.of(gas ? GAS : FIRE));
        }
    }

    /** {@code rate} as a whole count, the fraction rounded at random. */
    private static int count(float rate) {
        int n = (int) rate;
        return n + (RANDOM.nextFloat() < rate - n ? 1 : 0);
    }
}
