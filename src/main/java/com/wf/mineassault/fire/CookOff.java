package com.wf.mineassault.fire;

import com.wf.ahf.stance.AhfStance;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.server.level.ServerPlayer;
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
        if (!(gun.getItem() instanceof GunItem g) || Gates.refusal(p, Gates.Activity.COOK_OFF) != null) {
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
        Vec3 look = p.getLookAngle();
        Vec3 origin = ShotRules.clip(p, p.getEyePosition(), look.scale(MUZZLE));
        float cone = ShotRules.cone(def, s, rd, AhfStance.posture(p), 0, false, 0, now, Durability.on());
        ShotRules.Launch l = ShotRules.launch(def, s, rd);
        Vec3 carrier = ShotRules.carrier(p);
        long seed = p.getRandom().nextLong();
        for (int k = 0; k < rd.pellets(); k++) {
            Rounds.launch(p.serverLevel(), l.preset(), origin, l.pellet(look, cone, seed, k, carrier), p, null,
                    l.damage(), 0, Rounds.NO_SEQ);
        }
        ServerFire.cookedOff(p, def, shot.after());
    }
}
