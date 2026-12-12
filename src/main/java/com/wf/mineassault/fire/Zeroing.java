package com.wf.mineassault.fire;

import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4d;
import org.joml.Vector3fc;

import java.util.Objects;
import java.util.function.DoubleUnaryOperator;

/**
 * Launch from the bore so the WFLib path ({@link Flight}) crosses the sight line at the zero range. Pure, both sides:
 * client prediction == server launch.
 */
public final class Zeroing {
    /** Hit error at the zero plane, blocks. */
    static final double TOLERANCE = 1e-5;
    static final int ITERATIONS = 8;
    static final int MAX_STEPS = 4000;

    private Zeroing() {
    }

    /** Active sight's bore offset + zero range, {@code preset} flight. */
    public static Solution sighted(GunDef def, GunState gs, KineticPreset preset, Vec3 aim, double speed) {
        return sighted(def, gs, preset, aim, speed, 0, 0);
    }

    public static Solution sighted(GunDef def, GunState gs, KineticPreset preset, Vec3 aim, double speed,
                                   float sightYaw, float sightPitch) {
        return sighted(SightGeometry.active(def, gs), preset, aim, speed, sightYaw, sightPitch);
    }

    /** {@code geometry}: the shot's resolved sight, shared with its flex check. */
    public static Solution sighted(SightGeometry geometry, KineticPreset preset, Vec3 aim, double speed,
                                   float sightYaw, float sightPitch) {
        Sights.Sight sight = geometry.selection();
        Vec3 unit = aim.normalize();
        Vec3 right = Math.abs(unit.y) > 0.999 ? new Vec3(1, 0, 0) : unit.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = right.cross(unit);
        Vec3 origin = right.scale(sight.boreX() / 1000.0).add(up.scale(sight.boreY() / 1000.0));
        return zeroed(geometry, unit, origin, Flight.of(preset, speed), sightYaw, sightPitch);
    }

    /**
     * From the shot's own origin {@code o} (eye -> muzzle, world axes, as launched) to the active sight's zero range:
     * pack sight height FORBIDDEN here (drawn muzzle != {@code heightOverBore}: Levka VSS 2 cm under the eye vs 65 mm).
     */
    public static Solution sighted(GunDef def, GunState gs, KineticPreset preset, Vec3 aim, double speed, Vec3 o) {
        return sighted(def, gs, preset, aim, speed, o, 0, 0);
    }

    public static Solution sighted(GunDef def, GunState gs, KineticPreset preset, Vec3 aim, double speed, Vec3 o,
                                   float sightYaw, float sightPitch) {
        return sighted(SightGeometry.active(def, gs), preset, aim, speed, o, sightYaw, sightPitch);
    }

    public static Solution sighted(SightGeometry geometry, KineticPreset preset, Vec3 aim, double speed, Vec3 o,
                                   float sightYaw, float sightPitch) {
        return zeroed(geometry, aim, o, Flight.of(preset, speed), sightYaw, sightPitch);
    }

    private static Solution zeroed(SightGeometry geometry, Vec3 aim, Vec3 o, Flight f, float sightYaw,
                                   float sightPitch) {
        return geometry.ladder() != null
                ? ladder(aim, o, geometry.zeroRange(), ladderFlight(geometry.ladder(), geometry.ladderWeapon()),
                        sightYaw, sightPitch)
                : solveWithSightError(aim, o, geometry.zeroRange(), f, sightYaw, sightPitch);
    }

    /**
     * Calibration round {@code id} from {@code weapon}'s own barrel ({@code velocityFactor} x {@link BarrelVelocity#factor};
     * attachments, stats ignored: the marks are fixed geometry).
     */
    public static Flight ladderFlight(ResourceLocation id, GunDef weapon) {
        KineticPreset p = Objects.requireNonNull(KineticPresets.get(id), () -> "ladder round " + id);
        return Flight.of(p, p.muzzleSpeed() * weapon.velocityFactor()
                * BarrelVelocity.factor(Round.of(id), weapon));
    }

    /** Full angular correction includes both the chosen zero and current sight flex. */
    public static Solution solveWithSightError(Vec3 sight, Vec3 origin, double range, Flight f,
                                               float sightYaw, float sightPitch) {
        Vec3 shifted = SightDynamics.ray(sight, sightYaw, sightPitch);
        Solution solved = solve(shifted, origin, range, f);
        return solution(origin, sight.normalize(), solved.dir());
    }

    /**
     * Ladder: one angle per step ({@link #ladderLocal}) for the calibration round, turned rigidly with the flexed sight
     * frame => no slope compensation, other rounds miss by their own drop; launch == drawn bore.
     */
    public static Solution ladder(Vec3 sight, Vec3 origin, double range, Flight f, float sightYaw, float sightPitch) {
        Vec3 aim = SightDynamics.ray(sight, sightYaw, sightPitch).normalize();
        Vec3 right = right(aim), up = right.cross(aim);
        Vec3 l = ladderLocal(new Vec3(origin.dot(right), origin.dot(up), origin.dot(aim)), range, f);
        return solution(origin, sight.normalize(), right.scale(l.x).add(up.scale(l.y)).add(aim.scale(l.z)));
    }

    /**
     * Launch direction for a level sight line, sight frame {@code (right, up, forward)}; {@code o}: bore from the eye,
     * same frame.
     */
    public static Vec3 ladderLocal(Vec3 o, double range, Flight f) {
        Vec3 d = solve(LEVEL, new Vec3(-o.x, o.y, o.z), range, f).dir();
        return new Vec3(-d.x, d.y, d.z);
    }

    private static final Vec3 LEVEL = new Vec3(0, 0, 1);

    /**
     * Per tick ({@code Rounds.step}, {@code RocketEntity.tick}): {@code x += v; v = v decay(|v|) - g}, then
     * {@code + nose accel} while tick <= {@code burn}. {@code speed}: blocks/tick.
     */
    public record Flight(double speed, DoubleUnaryOperator decay, double gravity, double accel, int burn) {
        public static Flight of(KineticPreset p, double speed) {
            return new Flight(speed, p::decay, p.gravity(), p.motorAccel(), p.burnTicks());
        }

        public static Flight unpowered(double speed, DoubleUnaryOperator decay, double gravity) {
            return new Flight(speed, decay, gravity, 0, 0);
        }
    }

    /**
     * Eye -> muzzle of a shot along {@code aim}: the weapon pose's {@code muzzle} (world axes) when there is one, else
     * the active sight's bore offset; no preset => the eye.
     */
    public static Vec3 shotOrigin(@Nullable Vector3fc muzzle, GunDef def, GunState gs, Round rd, Vec3 aim) {
        if (muzzle != null) {
            return new Vec3(muzzle.x(), muzzle.y(), muzzle.z());
        }
        KineticPreset preset = KineticPresets.get(rd.id());
        return preset == null ? Vec3.ZERO : sighted(def, gs, preset, aim, preset.muzzleSpeed()).origin();
    }

    /** Axis-angle correction rotates the sight ray onto the launch ray. Matrices are fresh and caller-owned. */
    public record AngularCorrection(Vec3 axis, double radians) {
        public Matrix4d matrix() {
            return new Matrix4d().rotation(radians, axis.x, axis.y, axis.z);
        }
    }

    /** {@code origin}: bore offset from the eye; {@code dir}: unit launch direction. */
    public record Solution(Vec3 origin, Vec3 dir, AngularCorrection angular) {
        public Matrix4d transform() {
            return angular.matrix();
        }
    }

    /**
     * {@code sight}: sight line direction. {@code boreX}, {@code boreY}: blocks, bore from the sight line in the sight frame
     * (right = {@code aim x up}, up = {@code right x aim}). Zero plane unreachable =>
     * direction of the sight line.
     */
    public static Solution solve(Vec3 sight, double boreX, double boreY, double range, Flight f) {
        // Mth.sin table: |directionFromRotation| != 1 by ~1e-5 => off the plane by mm at 100 m.
        Vec3 aim = sight.normalize();
        Vec3 right = right(aim);
        Vec3 up = right.cross(aim);
        return solve(aim, right.scale(boreX).add(up.scale(boreY)), range, f);
    }

    private static Vec3 right(Vec3 aim) {
        return Math.abs(aim.y) > 0.999 ? new Vec3(1, 0, 0) : aim.cross(new Vec3(0, 1, 0)).normalize();
    }

    /** {@code o}: launch point from the eye, blocks (any component along the sight line). {@code range <= 0} => along it. */
    public static Solution solve(Vec3 sight, Vec3 o, double range, Flight f) {
        Vec3 aim = sight.normalize();
        if (range <= 0) {
            return solution(o, aim, aim);
        }
        Vec3 target = aim.scale(range);
        Vec3 to = target.subtract(o);
        double dist = to.length();
        Vec3 d = to.scale(1 / dist);
        for (int i = 0; i < ITERATIONS; i++) {
            Vec3 hit = cross(o, d, aim, range, f);
            if (hit == null) {
                return solution(o, aim, aim);
            }
            Vec3 err = hit.subtract(target);
            if (err.lengthSqr() < TOLERANCE * TOLERANCE) {
                break;
            }
            d = d.subtract(err.scale(1 / dist)).normalize();
        }
        return solution(o, aim, d);
    }

    private static Solution solution(Vec3 origin, Vec3 sight, Vec3 launch) {
        Vec3 cross = sight.cross(launch);
        double sine = cross.length();
        double cosine = Math.clamp(sight.dot(launch), -1, 1);
        Vec3 axis = sine > 1e-12 ? cross.scale(1 / sine)
                : Math.abs(sight.y) < 0.9 ? sight.cross(new Vec3(0, 1, 0)).normalize()
                : sight.cross(new Vec3(1, 0, 0)).normalize();
        return new Solution(origin, launch, new AngularCorrection(axis, Math.atan2(sine, cosine)));
    }

    /** Path launched along unit {@code dir}: point on the plane {@code x . aim = range}; null => never reached. */
    public static Vec3 cross(Vec3 from, Vec3 dir, Vec3 aim, double range, Flight f) {
        double px = from.x, py = from.y, pz = from.z;
        double vx = dir.x * f.speed, vy = dir.y * f.speed, vz = dir.z * f.speed;
        Vec3 nose = f.burn > 0 ? nose(dir) : Vec3.ZERO;
        double s0 = px * aim.x + py * aim.y + pz * aim.z - range;
        for (int n = 0; n < MAX_STEPS; n++) {
            double nx = px + vx, ny = py + vy, nz = pz + vz;
            double s1 = nx * aim.x + ny * aim.y + nz * aim.z - range;
            if (s1 >= 0) {
                double t = s0 / (s0 - s1);
                return new Vec3(px + vx * t, py + vy * t, pz + vz * t);
            }
            if (s1 <= s0) {
                return null;
            }
            px = nx;
            py = ny;
            pz = nz;
            s0 = s1;
            double k = f.decay.applyAsDouble(Math.sqrt(vx * vx + vy * vy + vz * vz));
            vx *= k;
            vy = vy * k - f.gravity;
            vz *= k;
            if (n < f.burn) {
                vx += nose.x * f.accel;
                vy += nose.y * f.accel;
                vz += nose.z * f.accel;
            }
        }
        return null;
    }

    /** {@code RocketEntity}'s thrust axis: {@code face(dir)} then {@code getLookAngle()}, float rotations. */
    static Vec3 nose(Vec3 dir) {
        float yRot = (float) (Mth.atan2(-dir.x, dir.z) * Mth.RAD_TO_DEG);
        float xRot = (float) (Mth.atan2(-dir.y, Math.sqrt(dir.x * dir.x + dir.z * dir.z)) * Mth.RAD_TO_DEG);
        float f = xRot * (float) (Math.PI / 180.0);
        float f1 = -yRot * (float) (Math.PI / 180.0);
        float f4 = Mth.cos(f);
        return new Vec3(Mth.sin(f1) * f4, -Mth.sin(f), Mth.cos(f1) * f4);
    }
}
