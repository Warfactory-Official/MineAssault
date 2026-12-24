package com.wf.mineassault.view;

import com.wf.wflib.ammo.api.Calibre;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * {@link MagPacking} for a belt: its lead comes up out of the box, over the rim to +X and hangs there; the round goes
 * forward into the bare link on the rim, then the belt draws in one pitch. Links of the lead by distance out of the mouth.
 */
final class BeltPacking extends MagPacking {
    private static final float RIM = 0.012F, BEND = 0.020F, REACH = 0.045F, DROOP = 0.05F;
    /** Bare links hanging past the one being filled. */
    static final int BARE = 3;

    final float pitch;
    /** Cartridge base from the link's origin, +Z, m. */
    private final float rear;
    /** Lead to +X; -1 => -X. */
    float side = 1;
    private float rise;
    /** Belt drawn in, pitches: 0 = last filled link on the rim, 1 = bare link there. */
    float drawn;

    private final Vector3f at = new Vector3f(), along = new Vector3f();

    BeltPacking(Calibre c, float pitch, float rear) {
        super(c);
        this.pitch = pitch;
        this.rear = rear;
    }

    /** {@code depth}: mouth under the box's top, m. */
    void depth(float depth) {
        rise = Math.max(depth, 0) + RIM;
    }

    /** Link {@code k} places in from the rim (< 0: past it). */
    Matrix4f link(float k, Matrix4f out) {
        path(work() - k * pitch);
        return out.set(side * along.x, side * along.y, 0, 0, -side * along.y, side * along.x, 0, 0, 0, 0, 1, 0, at.x, at.y, at.z, 1);
    }

    /** Filled links outside the mouth. */
    int shown() {
        return (int) Math.ceil(work() / pitch) + 2;
    }

    private float work() {
        return rise + BEND * (float) Math.PI / 2 + REACH;
    }

    private void path(float s) {
        lead(s);
        at.x *= side;
        along.x *= side;
    }

    private void lead(float s) {
        float quarter = BEND * (float) Math.PI / 2;
        if (s < rise) {
            at.set(0, s, 0);
            along.set(0, 1, 0);
        } else if (s < rise + quarter) {
            float a = (s - rise) / BEND;
            at.set(BEND * (1 - (float) Math.cos(a)), rise + BEND * (float) Math.sin(a), 0);
            along.set((float) Math.sin(a), (float) Math.cos(a), 0);
        } else {
            float d = s - rise - quarter, a = Math.min(Math.max(d - REACH / 2, 0) / DROOP, (float) Math.PI / 2);
            float bend = a * DROOP, flat = Math.min(d, REACH / 2), hang = Math.max(d - flat - bend, 0);
            at.set(BEND + flat + DROOP * (float) Math.sin(a), rise + BEND - DROOP * (1 - (float) Math.cos(a)) - hang, 0);
            along.set((float) Math.cos(a), -(float) Math.sin(a), 0);
        }
    }

    @Override
    Vector3f seat(int n, float depth, Vector3f out) {
        path(work() - depth * pitch);
        return out.set(at).add(0, 0, rear);
    }

    @Override
    void stroke(int n, float x) {
        super.stroke(n, x);
        pushed = 0;
        drawn = smooth(x / OUT_TO);
        push *= 0.45F;
        tilt = 0;
    }

    @Override
    protected void home(int n, float x) {
        float over = over(x), press = press(x);
        path(work());
        base.set(at).add(0, 0.02F * over, rear + 0.75F * length * (1 - press) + 0.03F * over);
        hand.set(base).sub(rel(x));
    }

    @Override
    protected Vector3f rel(float x) {
        return rel.set(0, 0, grip + inside(x) * length);
    }
}
