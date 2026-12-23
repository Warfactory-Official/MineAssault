package com.wf.mineassault.fx;

import com.wf.ahf.lagcomp.EntityHistory;
import com.wf.ahf.pose.GunPoses;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.anim.ServerGunMotion;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.audio.api.Report;
import com.wf.wflib.audio.api.SoundSpec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Optional;

/**
 * Shooter-side events: fire sound by range for everyone else (the shooter predicts its own), {@link GunEvent} to
 * trackers. The shooter is sent both too, for its Flashback recording: its live client drops them. Server thread.
 */
public final class ServerGunFx {
    private ServerGunFx() {
    }

    /** One accepted shot: {@link GunSoundKeys#fire3p} within {@code fire.range}, else {@code fireDistant}; {@link GunReport}. */
    public static void fired(ServerPlayer p, GunDef def, GunState after, boolean last, Round round) {
        fired(p, def, after, last, round, last ? GunAction.FIRE_LAST : GunAction.FIRE);
    }

    /** {@code event}: {@link GunAction#COOK_OFF} => the shooter's client plays it too (nothing predicted). */
    public static void fired(ServerPlayer p, GunDef def, GunState after, boolean last, Round round, GunAction event) {
        Durability.Suppression sup = Durability.suppression(def, after, Durability.on());
        boolean suppressed = sup.suppressed();
        SoundSpec near = GunSoundKeys.fire3p(def, round, suppressed, last);
        SoundSpec far = GunSoundKeys.fireDistant(def, round, sup.distant());
        float farRange = far == null ? 0 : far.range() * sup.distant();
        long stamp = EntityHistory.broadcastTick(p.serverLevel());
        if (near != null || far != null) {
            SoundSpec fire = GunSoundKeys.fire(def, round, suppressed, last);
            float split = fire != null ? fire.range() : near != null ? near.range() : 0;
            long seed = p.getRandom().nextLong();
            float u = p.getRandom().nextFloat();
            for (ServerPlayer q : p.serverLevel().players()) {
                double d = q.distanceTo(p);
                // Own copy is for a recording: heard from anywhere, so the near sound.
                SoundSpec s = q == p ? near != null ? near : far
                        : d <= split ? near : far != null && d <= farRange ? far : null;
                if (s != null) {
                    PacketDistributor.sendToPlayer(q, new GunSound(p.getId(), s.event(), p.getX(), p.getEyeY(),
                            p.getZ(), s.volume(), s.pitch() + u * s.pitchRandom(), s.range(), seed, stamp));
                }
            }
        }
        if (!suppressed) {
            Report report = Report.of(round.calibre());
            GunReport packet = new GunReport(p.getId(), report, GunSoundKeys.fireTail(def, round) == null, p.getX(),
                    p.getEyeY(), p.getZ(), stamp);
            for (ServerPlayer q : p.serverLevel().players()) {
                if (q.distanceTo(p) < report.reach()) {
                    PacketDistributor.sendToPlayer(q, packet);
                }
            }
        }
        GunPoses.playOnce(p, GunPoses.Once.FIRE);
        ServerGunMotion.event(p, event, stamp);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(p, new GunEvent(p.getId(), event, stamp, Optional.of(round.id())));
    }

    /** {@code s} at the shooter to every player within its range, the shooter included. */
    public static void sound(ServerPlayer p, SoundSpec s) {
        long stamp = EntityHistory.broadcastTick(p.serverLevel());
        long seed = p.getRandom().nextLong();
        float pitch = s.pitch() + p.getRandom().nextFloat() * s.pitchRandom();
        for (ServerPlayer q : p.serverLevel().players()) {
            if (q.distanceTo(p) <= s.range()) {
                PacketDistributor.sendToPlayer(q, new GunSound(p.getId(), s.event(), p.getX(), p.getEyeY(), p.getZ(),
                        s.volume(), pitch, s.range(), seed, stamp));
            }
        }
    }

    /** Co-op belt link started on {@code gunner}: its own client plays {@code beltLink} too (it never sent a command). */
    public static void coopLink(ServerPlayer gunner) {
        send(gunner, GunAction.BELT_LINK, Optional.empty());
    }

    /** Co-op barrel change started on {@code gunner}: its own client plays {@code barrelAssist} (fire blocked). */
    public static void coopBarrel(ServerPlayer gunner) {
        send(gunner, GunAction.BARREL_ASSIST, Optional.empty());
    }

    /** A timed-action step started (reload, load phase, unload, cycle, mode switch). */
    public static void action(ServerPlayer p, GunAction action) {
        action(p, action, Optional.empty());
    }

    /** {@code thrown}: {@link GunEvent#round}. */
    public static void action(ServerPlayer p, GunAction action, Optional<ResourceLocation> thrown) {
        GunPoses.Once once = PoseSets.once(action);
        if (once != null) {
            GunPoses.playOnce(p, once);
        }
        send(p, action, thrown);
    }

    /** Non-shot {@link GunEvent} to trackers + self, and to the server rig's motion. */
    private static void send(ServerPlayer p, GunAction action, Optional<ResourceLocation> round) {
        long stamp = EntityHistory.broadcastTick(p.serverLevel());
        ServerGunMotion.event(p, action, stamp);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(p, new GunEvent(p.getId(), action, stamp, round));
    }
}
