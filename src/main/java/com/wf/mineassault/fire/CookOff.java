package com.wf.mineassault.fire;

import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Busy;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Chambered round ignited by barrel heat: held host weapon, closed / manual breech, bolt ready, idle
 * {@link #IDLE_TICKS}; hazard {@code barrel.cookOff} per tick. Fires along the look through the normal round path.
 */
public final class CookOff {
    static final int IDLE_TICKS = 10;
    /** Muzzle ahead of the eye, blocks. */
    static final double MUZZLE = 0.6;

    private CookOff() {
    }

    static void tick(ServerPlayer p) {
        long now = p.level().getGameTime();
        if (armed(p, now) && BarrelState.happens(rate(p, now), 0.05, p.getRandom().nextDouble())) {
            fire(p, now);
        }
    }

    /** Could cook off now (rate aside). */
    public static boolean armed(ServerPlayer p, long now) {
        ItemStack gun = p.getMainHandItem();
        if (!(gun.getItem() instanceof GunItem g) || !p.isAlive() || GunActions.busy(p) || Busy.others(p)) {
            return false;
        }
        GunDef def = g.def();
        GunState s = Guns.state(gun);
        return def.action() != GunDef.Action.OPEN && def.guided() == null && def.disposable() == null
                && s.chamber().isPresent() && s.bolt() == Bolt.READY && now - s.barrel().at() >= IDLE_TICKS
                && Round.of(s.chamber().get()).motor() == null;
    }

    public static float rate(ServerPlayer p, long now) {
        GunDef def = ((GunItem) p.getMainHandItem().getItem()).def();
        return Guns.state(p.getMainHandItem()).barrel().at(def.barrel(), now).cookOffRate(def.barrel());
    }

    /** The chambered round goes off ({@link #armed} checked by the caller). */
    public static void fire(ServerPlayer p, long now) {
        ItemStack gun = p.getMainHandItem();
        GunDef def = ((GunItem) gun.getItem()).def();
        GunState s = Guns.state(gun);
        GunLogic.Shot shot = GunLogic.fire(def, s, now, p.getRandom().nextLong(), Durability.on());
        if (shot == null || shot.misfire()) {
            return;
        }
        Guns.set(gun, shot.after());
        Round rd = Round.of(shot.round());
        ServerGunFx.fired(p, def, shot.after(), GunLogic.roundsLeft(def, shot.after()) == 0, rd, GunAction.COOK_OFF);
        KineticPreset preset = KineticPresets.get(rd.id());
        Vec3 look = p.getLookAngle();
        Vec3 origin = ServerFire.clip(p, p.getEyePosition(), look.scale(MUZZLE));
        float cone = ServerFire.spread(def, s, AhfStance.posture(p), 0, false, now) * rd.coneMul();
        double speed = BarrelVelocity.muzzleSpeed(preset, rd, def, s);
        float damage = rd.damagePerKJ() > 0 ? Stats.eval(s, Stat.DAMAGE, def.damageFactor()) : 0;
        Entity root = p.getRootVehicle();
        Vec3 carrier = root == p ? Vec3.ZERO : root.getDeltaMovement();
        long seed = p.getRandom().nextLong();
        for (int k = 0; k < rd.pellets(); k++) {
            Vec3 v = FireMath.pellet(look, cone, rd.patternDeg(), seed, k).scale(speed).add(carrier);
            Rounds.launch(p.serverLevel(), preset, origin, v, p, null, damage, 0, Rounds.NO_SEQ);
        }
    }
}
