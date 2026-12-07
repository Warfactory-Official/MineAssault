package com.wf.mineassault.view;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * A gun's {@code chamber_seat} geometry off its closed (reference) pose: how far a posed palette has opened the action,
 * and where a round at the seat is drawn.
 */
final class ChamberRig {
    /** m: largest drop from the bore line to the magazine lips. */
    static final float LIPS_DROP = 0.05F;

    final int seat;
    private final int root;
    private final int[] openers;
    private final Vector3f[] rest;
    /** Bore muzzle -> breech, root space unit; metres per root unit. */
    private final Vector3f rootBack = new Vector3f();
    private final float rootUnit, metres;
    /** Seat local: per m of travel back; the drop to the magazine lips. */
    private final Vector3f back = new Vector3f(), lift = new Vector3f();
    /** m the EJECT frame sits behind the seat; 0 without one. */
    final float ejectBehind;
    private final Matrix4f inverse = new Matrix4f();
    private final Vector3f at = new Vector3f();

    /**
     * {@code openers}: slots whose travel back opens the action (bolt, slide, charging handle; -1 absent);
     * {@code eject}, {@code socket} (mag_socket) -1 absent; {@code metres} per model unit.
     */
    ChamberRig(Matrix4f[] reference, int seat, int root, int muzzle, int breech, int eject, int socket, float metres,
               int... openers) {
        this.seat = seat;
        this.root = root;
        this.metres = metres;
        this.openers = Arrays.stream(openers).filter(i -> i >= 0).toArray();
        rootUnit = metres * reference[root].getScale(new Vector3f()).x;
        Matrix4f toRoot = new Matrix4f(reference[root]).invertAffine();
        rest = new Vector3f[this.openers.length];
        for (int i = 0; i < rest.length; i++) {
            rest[i] = toRoot.transformPosition(reference[this.openers[i]].getTranslation(new Vector3f()));
        }
        Vector3f bore = reference[breech].getTranslation(new Vector3f())
                .sub(reference[muzzle].getTranslation(new Vector3f())).normalize();
        toRoot.transformDirection(rootBack.set(bore)).normalize();
        Matrix4f toSeat = new Matrix4f(reference[seat]).invertAffine();
        toSeat.transformDirection(back.set(bore).div(metres));
        Vector3f origin = reference[seat].getTranslation(new Vector3f());
        ejectBehind = eject < 0 ? 0 : reference[eject].getTranslation(new Vector3f()).sub(origin).dot(bore) * metres;
        if (socket >= 0) {
            Vector3f drop = reference[socket].getTranslation(new Vector3f()).sub(origin);
            drop.fma(-drop.dot(bore), bore);
            float length = drop.length() * metres;
            if (length > LIPS_DROP) drop.mul(LIPS_DROP / length);
            toSeat.transformDirection(lift.set(drop));
        }
    }

    /** Action opening of {@code palette}, m: furthest opener travel back along the bore; shut => 0. */
    float open(Matrix4fc[] palette) {
        float open = 0;
        palette[root].invertAffine(inverse);
        for (int i = 0; i < openers.length; i++) {
            inverse.transformPosition(palette[openers[i]].getTranslation(at)).sub(rest[i]);
            open = Math.max(open, at.dot(rootBack) * rootUnit);
        }
        return open;
    }

    /**
     * Round model frame (base at origin, nose +Z, m) in model space: rim {@code travel} m behind the seat, {@code drop}
     * of the way down to the magazine lips.
     */
    Matrix4f frame(Matrix4fc[] palette, float travel, float drop, Matrix4f out) {
        return out.set(palette[seat]).translate(back.x * travel + lift.x * drop, back.y * travel + lift.y * drop,
                back.z * travel + lift.z * drop).rotateY((float) Math.PI).scale(1 / metres);
    }
}
