package com.wf.mineassault.fx;

import com.wf.wflib.audio.SoundSpec;
import com.norwood.ahf.lagcomp.EntityHistory;
import com.norwood.ahf.pose.GunPoses;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.net.GunEvent;
import com.wf.mineassault.net.GunSound;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.round.Round;
import com.wf.wflib.ammo.Casing;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Shooter-side events for everyone else: fire sound by range (the shooter predicts its own), {@link GunEvent} to
 * trackers. Server thread.
 */
public final class ServerGunFx {
    private ServerGunFx() {
    }

    /** One accepted shot: {@link GunSoundKeys#fire3p} within {@code fire.range}, else {@code fireDistant}. */
    public static void fired(ServerPlayer p, GunDef def, GunState after, boolean last, Round round) {
        boolean suppressed = GunSoundKeys.suppressed(def, after);
        SoundSpec near = GunSoundKeys.fire3p(def, suppressed, last);
        SoundSpec far = GunSoundKeys.fireDistant(def, suppressed);
        long stamp = EntityHistory.broadcastTick(p.serverLevel());
        if (near != null || far != null) {
            SoundSpec fire = GunSoundKeys.fire(def, suppressed, last);
            float split = fire != null ? fire.range() : near != null ? near.range() : 0;
            long seed = p.getRandom().nextLong();
            float u = p.getRandom().nextFloat();
            for (ServerPlayer q : p.serverLevel().players()) {
                if (q == p) {
                    continue;
                }
                double d = q.distanceTo(p);
                SoundSpec s = d <= split ? near : far != null && d <= far.range() ? far : null;
                if (s != null) {
                    PacketDistributor.sendToPlayer(q, new GunSound(s.event(), p.getX(), p.getEyeY(), p.getZ(),
                            s.volume(), s.pitch() + u * s.pitchRandom(), s.range(), seed, stamp));
                }
            }
        }
        GunPoses.playOnce(p, GunPoses.Once.FIRE);
        PacketDistributor.sendToPlayersTrackingEntity(p, new GunEvent(p.getId(),
                last ? GunAction.FIRE_LAST : GunAction.FIRE, stamp, round.casing()));
    }

    /** Co-op belt link started on {@code gunner}: its own client plays {@code beltLink} too (it never sent a command). */
    public static void coopLink(ServerPlayer gunner) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(gunner, new GunEvent(gunner.getId(), GunAction.BELT_LINK,
                EntityHistory.broadcastTick(gunner.serverLevel()), Casing.NONE));
    }

    /** A timed-action step started (reload, load phase, unload, cycle, mode switch). */
    public static void action(ServerPlayer p, GunAction action) {
        GunPoses.Once once = PoseSets.once(action);
        if (once != null) {
            GunPoses.playOnce(p, once);
        }
        PacketDistributor.sendToPlayersTrackingEntity(p, new GunEvent(p.getId(), action,
                EntityHistory.broadcastTick(p.serverLevel()), Casing.NONE));
    }
}
