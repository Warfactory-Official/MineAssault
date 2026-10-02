package com.wf.mineassault.fire;

import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.round.Round;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.kinetic.KineticPresetRegistry;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;
import org.joml.Matrix4d;

import java.util.function.DoubleUnaryOperator;

/**
 * Launch from the bore so the WFLib round path (per tick: {@code x += v; v *= decay(|v|); vy -= g}, doubles as
 * {@code Rounds.step}) crosses the sight line at the zero range. Pure, both sides: client prediction == server launch.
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
        SightGeometry geometry = SightGeometry.active(def, gs);
        Sights.Sight sight = geometry.selection();
        Vec3 unit = aim.normalize();
        Vec3 right = Math.abs(unit.y) > 0.999 ? new Vec3(1, 0, 0) : unit.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = right.cross(unit);
        Vec3 origin = right.scale(sight.boreX() / 1000.0).add(up.scale(sight.boreY() / 1000.0));
        return solveWithSightError(unit, origin, sight.zeroRange(), speed, preset::decay, preset.gravity(),
                sightYaw, sightPitch);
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
        return solveWithSightError(aim, o, SightGeometry.active(def, gs).zeroRange(), speed, preset::decay,
                preset.gravity(), sightYaw, sightPitch);
    }

    /** Full angular correction includes both the chosen zero and current sight flex. */
    public static Solution solveWithSightError(Vec3 sight, Vec3 origin, double range, double speed,
                                               DoubleUnaryOperator decay, double gravity,
                                               float sightYaw, float sightPitch) {
        Vec3 shifted = SightDynamics.ray(sight, sightYaw, sightPitch);
        Solution solved = solve(shifted, origin, range, speed, decay, gravity);
        return solution(origin, sight.normalize(), solved.dir());
    }

    /**
     * Eye -> muzzle of a shot along {@code aim}: the weapon pose's {@code muzzle} (world axes) when there is one, else
     * the active sight's bore offset; rocket / no preset => the eye.
     */
    public static Vec3 shotOrigin(@Nullable Vector3fc muzzle, GunDef def, GunState gs, Round rd, Vec3 aim) {
        if (muzzle != null) {
            return new Vec3(muzzle.x(), muzzle.y(), muzzle.z());
        }
        KineticPreset preset = KineticPresetRegistry.get(rd.id());
        return rd.motor() != null || preset == null ? Vec3.ZERO
                : sighted(def, gs, preset, aim, preset.muzzleSpeed()).origin();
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
     * (right = {@code aim x up}, up = {@code right x aim}). {@code speed}: blocks/tick. Zero plane unreachable =>
     * direction of the sight line.
     */
    public static Solution solve(Vec3 sight, double boreX, double boreY, double range, double speed,
                                 DoubleUnaryOperator decay, double gravity) {
        // Mth.sin table: |directionFromRotation| != 1 by ~1e-5 => off the plane by mm at 100 m.
        Vec3 aim = sight.normalize();
        Vec3 right = Math.abs(aim.y) > 0.999 ? new Vec3(1, 0, 0) : aim.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = right.cross(aim);
        return solve(aim, right.scale(boreX).add(up.scale(boreY)), range, speed, decay, gravity);
    }

    /** {@code o}: launch point from the eye, blocks (any component along the sight line). */
    public static Solution solve(Vec3 sight, Vec3 o, double range, double speed, DoubleUnaryOperator decay,
                                 double gravity) {
        Vec3 aim = sight.normalize();
        Vec3 target = aim.scale(range);
        Vec3 to = target.subtract(o);
        double dist = to.length();
        Vec3 d = to.scale(1 / dist);
        for (int i = 0; i < ITERATIONS; i++) {
            Vec3 hit = cross(o, d.scale(speed), aim, range, decay, gravity);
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

    /** Path point on the plane {@code x . aim = range}; null => never reached. */
    public static Vec3 cross(Vec3 from, Vec3 v0, Vec3 aim, double range, DoubleUnaryOperator decay, double gravity) {
        double px = from.x, py = from.y, pz = from.z;
        double vx = v0.x, vy = v0.y, vz = v0.z;
        double s0 = px * aim.x + py * aim.y + pz * aim.z - range;
        for (int n = 0; n < MAX_STEPS; n++) {
            double nx = px + vx, ny = py + vy, nz = pz + vz;
            double s1 = nx * aim.x + ny * aim.y + nz * aim.z - range;
            if (s1 >= 0) {
                double f = s0 / (s0 - s1);
                return new Vec3(px + vx * f, py + vy * f, pz + vz * f);
            }
            if (s1 <= s0) {
                return null;
            }
            px = nx;
            py = ny;
            pz = nz;
            s0 = s1;
            double k = decay.applyAsDouble(Math.sqrt(vx * vx + vy * vy + vz * vz));
            vx *= k;
            vy = vy * k - gravity;
            vz *= k;
        }
        return null;
    }
}
