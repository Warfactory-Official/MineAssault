package com.wf.mineassault.fire;

import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.Cells;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.api.feature.Features;
import com.wf.mineassault.pack.api.feature.GunFeature;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.core.api.HitRouter;
import com.wf.wflib.damage.api.WFDamageTypes;
import com.wf.wflib.fire.api.FireLingeringEntity;
import com.wf.wflib.laser.api.LaserDamage;
import com.wf.wflib.mist.api.spray.Sprays;
import com.wf.wflib.particle.api.WFParticles;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Held deliveries ({@link Mechanics.Delivery#held}): emitted by the server each tick the owner's trigger is down
 * ({@link TriggerInput} each tick), along the owner's last reported weapon offset and muzzle. Server thread.
 */
final class HeldFire {
    /** Owner input older than this, ticks => released (lost packets, focus loss). */
    static final int INPUT_TIMEOUT = 5;
    /** Held weapon offset bound beyond the deadzone cap, deg: sway + walk, no per-tick sway replay. */
    static final float AIM_SLACK_DEG = 6;
    static final int SPRAY_EMIT_TICKS = 5;
    /** {@code heldLoop} sound repeat, ticks. */
    static final int LOOP_SOUND_TICKS = 10;
    private static final int SPRAY_PARTICLES = 6;

    private HeldFire() {
    }

    static final class State {
        boolean down;
        boolean alt;
        long inputAt;
        @Nullable
        TriggerInput aim;
        /** Fractional feed units owed. */
        double debt;
        long ticks;
    }

    static void input(State h, ServerPlayer p, TriggerInput in) {
        h.alt = in.alt();
        h.down = in.down();
        h.inputAt = p.level().getGameTime();
        h.aim = in;
        if (!in.down()) {
            h.debt = 0;
            h.ticks = 0;
        }
    }

    /** One server tick of {@code p}'s held gun. */
    static void tick(ServerPlayer p, ShotSession session, State h, ItemStack gun, GunItem g, float aimCap) {
        if (!h.down || h.aim == null) {
            return;
        }
        if (p.level().getGameTime() - h.inputAt > INPUT_TIMEOUT) {
            h.down = false;
            return;
        }
        GunDef host = g.def();
        GunState hs = Guns.state(gun);
        Underbarrel.Armed a = Underbarrel.armed(host, hs);
        GunDef def = a.def();
        if (h.alt && !def.mechanics().altShot()) {
            h.down = false;
            return;
        }
        Mechanics.Effective eff = def.mechanics().effective(a.state().mode(), h.alt);
        if (!eff.delivery().held() || Gates.refusal(p, Gates.Activity.FIRE) != null) {
            return;
        }
        double t = session.clientTick(System.nanoTime());
        if (Double.isNaN(t) || !session.trigger(h.alt).allows(eff.trigger(), t)
                || Math.hypot(h.aim.dYaw(), h.aim.dPitch()) > aimCap + ShotSession.SLACK_DEG + AIM_SLACK_DEG) {
            return;
        }
        Vec3 origin = ShotRules.origin(p, h.aim.aim(), host);
        if (origin == null) {
            return;
        }
        GunDef.Feed.Cell cell = (GunDef.Feed.Cell) def.feed();
        Fluid fluid = cell instanceof GunDef.Feed.Fluid f && a.state().cell().isPresent()
                ? Cells.fluidOf(f, a.state().cell().get().stack()) : null;
        double owed = h.debt + cell.perSecond() / 20.0;
        long units = (long) owed;
        GunState after = GunLogic.drain(def, a.state(), units);
        if (after == null) {
            h.down = false;
            return;
        }
        h.debt = owed - units;
        if (units > 0) {
            Guns.set(gun, a.put(hs, after));
        }
        Vec3 dir = Vec3.directionFromRotation(p.getXRot() + h.aim.dPitch(), p.getYRot() + h.aim.dYaw()).normalize();
        boolean[] handled = {false};
        Features.each(def.mechanics().features(), GunFeature.class, (feature, config) -> {
            if (!handled[0]) {
                handled[0] = heldHook(feature, p, gun, def, config, origin, dir);
            }
        });
        SoundSpec loop = def.sounds().get("heldLoop");
        if (loop != null && h.ticks % LOOP_SOUND_TICKS == 0) {
            ServerGunFx.sound(p, loop);
        }
        if (!handled[0]) {
            switch (eff.delivery()) {
                case Mechanics.Delivery.Beam b -> beam(p, origin, dir, b);
                case Mechanics.Delivery.Spray s -> spray(p, origin, dir, s, fluid, h.ticks);
                default -> throw new IllegalStateException("not held: " + eff.delivery());
            }
        }
        h.ticks++;
    }

    @SuppressWarnings("unchecked")
    private static <C> boolean heldHook(GunFeature<C> f, ServerPlayer p, ItemStack gun, GunDef def, Object config,
                                        Vec3 origin, Vec3 dir) {
        return f.held(p, gun, def, (C) config, origin, dir);
    }

    /** Block-clipped end of {@code origin + dir * range}. */
    private static Vec3 end(ServerPlayer p, Vec3 origin, Vec3 dir, double range) {
        Vec3 to = origin.add(dir.scale(range));
        HitResult hit = p.level().clip(new ClipContext(origin, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS ? to : hit.getLocation();
    }

    private static boolean target(ServerPlayer p, Entity e) {
        return e.isPickable() && !e.isSpectator() && e.getRootVehicle() != p.getRootVehicle();
    }

    private static void hurt(ServerPlayer p, Entity target, ResourceKey<DamageType> type, Vec3 from, float amount) {
        ServerLevel level = p.serverLevel();
        DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(type), p, p, from);
        HitRouter.apply(level, target, () -> {
            target.invulnerableTime = 0;
            target.hurt(source, amount);
        });
    }

    static void beam(ServerPlayer p, Vec3 origin, Vec3 dir, Mechanics.Delivery.Beam b) {
        Vec3 end = end(p, origin, dir, b.range());
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p.level(), p, origin, end,
                new AABB(origin, end).inflate(1), e -> target(p, e), 0);
        if (hit != null) {
            end = hit.getLocation();
            hurt(p, hit.getEntity(), WFDamageTypes.LASER, origin, b.dps() / 20);
        }
        LaserDamage.draw(p.serverLevel(), origin, end, b.color(), p);
    }

    static void spray(ServerPlayer p, Vec3 origin, Vec3 dir, Mechanics.Delivery.Spray s, @Nullable Fluid fluid,
                      long tick) {
        ServerLevel level = p.serverLevel();
        Vec3 end = end(p, origin, dir, s.range());
        double reach = end.distanceTo(origin);
        double cos = Math.cos(Math.toRadians(s.cone()));
        if (s.dps() > 0) {
            double r = reach * Math.tan(Math.toRadians(s.cone())) + 1;
            for (Entity e : level.getEntities(p, new AABB(origin, end).inflate(r), e -> target(p, e)
                    && e instanceof LivingEntity)) {
                Vec3 to = e.getBoundingBox().getCenter().subtract(origin);
                double d = to.length();
                if (d <= reach + e.getBbWidth() && to.dot(dir) >= cos * d) {
                    if (s.ignite() != null) {
                        e.setRemainingFireTicks(Math.max(e.getRemainingFireTicks(), s.ignite().burnTicks));
                    }
                    hurt(p, e, s.ignite() != null ? WFDamageTypes.FIRE : WFDamageTypes.ACID, origin, s.dps() / 20);
                }
            }
        }
        SimpleParticleType particle = s.ignite() != null ? WFParticles.FLAME.get() : ParticleTypes.SPLASH;
        for (int i = 1; i <= SPRAY_PARTICLES; i++) {
            Vec3 at = origin.add(end.subtract(origin).scale(i / (double) SPRAY_PARTICLES));
            double spread = reach * i / SPRAY_PARTICLES * Math.tan(Math.toRadians(s.cone()));
            level.sendParticles(particle, at.x, at.y, at.z, 2, spread, spread, spread, 0.02);
        }
        if (tick % SPRAY_EMIT_TICKS != 0) {
            return;
        }
        if (s.ignite() != null) {
            float w = 2 * s.radius() + 1;
            FireLingeringEntity.spawn(level, end.x, end.y, end.z, w, 1.5F, s.ignite().burnTicks, s.ignite());
        } else if (fluid != null) {
            Sprays.emit(level, fluid, end, s.radius(), null);
        }
    }
}
