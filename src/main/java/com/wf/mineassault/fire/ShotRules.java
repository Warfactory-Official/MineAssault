package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.aim.RecoilPhysics;
import com.wf.mineassault.aim.WalkSway;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.gun.Weights;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** Shot rules both sides: owner prediction, server validation + launch, cook-off, labs. */
public final class ShotRules {
    /** Horizontal blocks/tick above which the shooter counts as moving. */
    public static final double MOVING = 0.03;
    /** Eye -> muzzle along the shot, blocks, floor for guns without {@code barrelMm}; see {@link #reach}. */
    public static final double ORIGIN_REACH = 1.9;
    /** Eye -> breech + muzzle device + slack, blocks: {@link #reach} = this + {@code barrelMm}. */
    static final double ORIGIN_BREECH = 0.9;
    /** Muzzle off the shot line through the eye, blocks: hip sight line 0.09 (one-handed 0.18) + bore + sway. */
    public static final double ORIGIN_LATERAL = 0.5;
    /** Barrel turned off the aim swings the muzzle about the shoulder: extra lateral room, blocks, full at this turn, deg. */
    static final double TURN_LATERAL = 0.5, TURN_LATERAL_DEG = 20;
    /** {@link FireShot.Shot#turnDeg} bound, deg: animation and visual kick; carry poses (pistol wall ready 51). */
    static final float TURN_DEG = 10, CARRY_TURN_DEG = 60;
    /** Sprint carry after the server saw the sprint end, ticks: 7 of client ease + jitter. */
    static final int CARRY_TICKS = 20;
    /** Muzzle behind the eye along the shot, blocks: pocket depth 0.1 + wall pull 0.3. */
    public static final double ORIGIN_BEHIND = 0.4;
    /** Blocked eye -> muzzle: origin this far back from the hit toward the eye. */
    static final double ORIGIN_BACKOFF = 1e-3;

    private ShotRules() {
    }

    /** Per-tick horizontal displacement; each side samples its own. */
    public static boolean moving(double dx, double dz) {
        return dx * dx + dz * dz > MOVING * MOVING;
    }

    /**
     * Cone half-angle, degrees: posture (or moving) blended to ADS, then attachments, widened by {@code air}
     * ({@link WalkSway#air}), plus barrel at tick {@code now}; x {@code rd}'s cone factor ({@code rd} null => gun
     * only).
     * {@code durability}: {@link Durability#on} server, {@link Durability#client} client.
     */
    public static float cone(GunDef def, GunState gs, @Nullable Round rd, Posture posture, float ads, boolean moving,
                             float air, long now, boolean durability) {
        return cone(def, gs, rd, posture, ads, moving, air, now, durability, false);
    }

    public static float cone(GunDef def, GunState gs, @Nullable Round rd, Posture posture, float ads, boolean moving,
                             float air, long now, boolean durability, boolean offhandBusy) {
        GunDef.Spread sp = def.spread();
        float base = moving ? sp.move() : switch (posture) {
            case STAND -> sp.stand();
            case KNEEL -> sp.kneel();
            case PRONE, DOWNED -> sp.prone();
        };
        float gun = Stats.eval(gs, Stat.SPREAD, base + (sp.ads() - base) * ads) * (1 + WalkSway.AIR_SPREAD * air)
                * Recoil.oneHand(def, gs, offhandBusy).cone()
                + Durability.effective(gs.barrel().at(def.barrel(), now), durability).spread(def.barrel());
        return rd == null ? gun : gun * rd.coneMul();
    }

    /** Unit direction at {@code pitch}, {@code yaw} turned {@code right}, {@code up} in its own frame; deg. */
    public static Vec3 barrel(float pitch, float yaw, float right, float up) {
        Vec3 f = Vec3.directionFromRotation(pitch, yaw).normalize();
        if (right == 0 && up == 0) {
            return f;
        }
        Vec3 r = right(yaw);
        double a = Math.toRadians(right), b = Math.toRadians(up);
        return f.scale(Math.cos(a) * Math.cos(b)).add(r.scale(Math.sin(a) * Math.cos(b)))
                .add(r.cross(f).scale(Math.sin(b))).normalize();
    }

    /** Inverse of {@link #barrel}: unit {@code d} -> {@code out} = {right, up}. */
    public static void turn(Vec3 d, float pitch, float yaw, float[] out) {
        Vec3 f = Vec3.directionFromRotation(pitch, yaw).normalize(), r = right(yaw);
        out[0] = (float) Math.toDegrees(Math.atan2(d.dot(r), d.dot(f)));
        out[1] = (float) Math.toDegrees(Math.asin(Math.clamp(d.dot(r.cross(f)), -1, 1)));
    }

    private static Vec3 right(float yaw) {
        double y = Math.toRadians(yaw);
        return new Vec3(-Math.cos(y), 0, -Math.sin(y));
    }

    /** Server has no model: muzzle bound from the def's barrel. */
    public static double reach(GunDef def) {
        return Math.max(ORIGIN_REACH, ORIGIN_BREECH + def.barrelMm() * 1e-3);
    }

    /**
     * Eye + the shot's muzzle offset; along the shot outside [-{@link #ORIGIN_BEHIND}, {@link #reach}] or over
     * {@link #ORIGIN_LATERAL} (+ up to {@link #TURN_LATERAL} for a turned barrel) off its line => null; else {@link #clip}.
     */
    @Nullable
    public static Vec3 origin(Player p, FireShot.Shot s, GunDef host) {
        Vec3 o = new Vec3(s.ox(), s.oy(), s.oz());
        Vec3 aim = s.barrel(p.getXRot(), p.getYRot());
        double along = o.dot(aim);
        double lateral = ORIGIN_LATERAL + TURN_LATERAL * Math.min(1, s.turnDeg() / TURN_LATERAL_DEG);
        if (along > reach(host) || along < -ORIGIN_BEHIND
                || o.subtract(aim.scale(along)).lengthSqr() > lateral * lateral) {
            return null;
        }
        return clip(p, p.getEyePosition(), o);
    }

    /**
     * {@code eye + o}, or the first collider / pickable entity (not the shooter's vehicle tree) on the way there backed
     * off {@link #ORIGIN_BACKOFF} toward {@code eye}.
     */
    public static Vec3 clip(Player p, Vec3 eye, Vec3 o) {
        Vec3 to = eye.add(o);
        BlockHitResult hit = p.level().clip(new ClipContext(eye, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        boolean blocked = hit.getType() != HitResult.Type.MISS;
        Vec3 end = blocked ? hit.getLocation() : to;
        Entity root = p.getRootVehicle();
        for (Entity e : p.level().getEntities(p, new AABB(eye, end), e -> e.isPickable() && !e.isSpectator()
                && e.getRootVehicle() != root)) {
            Optional<Vec3> at = e.getBoundingBox().clip(eye, end);
            if (at.isPresent()) {
                end = at.get();
                blocked = true;
            }
        }
        if (!blocked) {
            return to;
        }
        return end.subtract(o.scale(Math.min(ORIGIN_BACKOFF, eye.distanceTo(end)) / o.length()));
    }

    /** Whole carried gun after {@code armed} fired into {@code after}: host incl. underbarrel. */
    public static float loadedKg(GunDef host, GunState hostState, Underbarrel.Armed armed, GunState after) {
        return (float) Weights.gun(host, armed.put(hostState, after));
    }

    /** One shot's recoil: pitch / yaw scale on the profile, grip stretch. */
    public record Kick(float pitch, float yaw, float stretch) {
    }

    /**
     * {@code s}: state after the shot; {@code round} null => reference shot; {@code loadedKg}: {@link #loadedKg};
     * {@code gap}: {@code ShotLedger.gap}; {@code exo}: {@code Exo.recoilMul}. Order fixed:
     * {@code ((shot x grip) x exo) x physics}, both sides.
     */
    public static Kick kick(GunDef def, GunState s, @Nullable Round round, float loadedKg, float ads, Posture posture,
                            Rest rest,
                            float fatigue, float gap, float air, boolean moving, boolean offhandBusy, float exo) {
        GunDef.Recoil r = def.recoil();
        Recoil.OneHand hand = Recoil.oneHand(def, s, offhandBusy);
        float scale = Recoil.shotScale(r, rest, fatigue, gap, air) * Recoil.gripScale(moving, hand) * exo
                * (round == null ? 1 : RecoilPhysics.shotFactor(def, s, round, KineticPresets.get(round.id()),
                Stats.eval(s, Stat.VELOCITY, def.velocityFactor()), loadedKg));
        return new Kick(Recoil.pitchFactor(r, ads, posture, rest) * Stats.eval(s, Stat.RECOIL_PITCH, 1) * scale,
                Recoil.yawFactor(r, ads, posture, rest) * Stats.eval(s, Stat.RECOIL_YAW, 1) * scale * hand.yaw(),
                Recoil.gripStretch(moving, hand, posture, rest));
    }

    /**
     * {@code speed}: blocks/tick (rocket => preset's: {@code RocketEntity.fire}); {@code damage}: scale passed to
     * {@code Rounds.launch}.
     */
    public record Launch(KineticPreset preset, Round round, double speed, float damage, float pattern) {
        public Launch(KineticPreset preset, Round round, double speed, float damage) {
            this(preset, round, speed, damage, round.patternDeg());
        }

        /** Pellet {@code k} along {@code dir}, cone {@code cone}, carried by {@code carrier}. */
        public Vec3 pellet(Vec3 dir, float cone, long seed, int k, Vec3 carrier) {
            return FireMath.pellet(dir, cone, pattern, seed, k).scale(speed).add(carrier);
        }
    }

    /** {@code rd}'s preset registered. */
    public static Launch launch(GunDef def, GunState gs, Round rd) {
        KineticPreset preset = KineticPresets.get(rd.id());
        // TODO(wflib): a preset cannot say "no direct damage" (perKJ 0 falls back to 0.1 of energy); scale 0 instead.
        return new Launch(preset, rd, rd.motor() != null ? preset.muzzleSpeed()
                : BarrelVelocity.muzzleSpeed(preset, rd, def, gs),
                rd.damagePerKJ() > 0 ? Stats.eval(gs, Stat.DAMAGE, def.damageFactor()) : 0,
                Stats.eval(gs, Stat.PATTERN, rd.patternDeg()));
    }

    /** {@link #launch} scaled by a charge trigger's {@code charge}. */
    public static Launch launch(GunDef def, GunState gs, Round rd, Mechanics.Trigger trigger, float charge) {
        Launch l = launch(def, gs, rd);
        return trigger instanceof Mechanics.Trigger.Charge c
                ? new Launch(l.preset(), rd, l.speed() * c.velocity(charge), l.damage() * c.damage(charge), l.pattern()) : l;
    }

    /** Vehicle velocity the round inherits. */
    public static Vec3 carrier(Entity shooter) {
        Entity root = shooter.getRootVehicle();
        return root == shooter ? Vec3.ZERO : root.getDeltaMovement();
    }
}
