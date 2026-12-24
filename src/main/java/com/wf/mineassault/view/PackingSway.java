package com.wf.mineassault.view;

import org.joml.Vector3f;

/** Both arms' give while packing: magazine lifted to meet the round, pushed down by it; wrist and elbows late. */
final class PackingSway {
    /** Hz, damping ratio. */
    private static final float GIVE_HZ = 6.5F, GIVE_DAMP = 0.42F, LATE_HZ = 3.2F, LATE_DAMP = 0.6F;
    private static final float SUBSTEP = 1 / 240F;
    /** m, rad at full load. */
    private static final float DOWN = 0.013F, MEET = 0.009F, TIP = 0.10F, LEAN = 0.05F;
    private static final float DRIFT = 0.0035F, DRIFT_RAD = 0.022F;
    private static final float ROLL_OUT = -0.22F, ROLL_PRESS = 0.20F;

    /** Mouth frame offset, m; turn about its X (rear down) and Z, rad. */
    final Vector3f give = new Vector3f();
    float tip, lean;
    /** Working wrist, rad. */
    float roll;
    /** Per arm (0 working): added to the elbow's pole; to the shoulder, m. */
    final Vector3f[] pole = {new Vector3f(), new Vector3f()}, shoulder = {new Vector3f(), new Vector3f()};

    private float load, loadV, late, lateV, away, awayV, time;

    /** {@code push}: thumb's load on the magazine; {@code meet}, {@code out}: 0..1, round coming in / hand away from it. */
    void step(float dt, float push, float meet, float out) {
        time += dt;
        float goal = push - meet * MEET / DOWN;
        for (float left = dt; left > 0; left -= SUBSTEP) {
            float h = Math.min(left, SUBSTEP);
            loadV += accel(goal - load, loadV, GIVE_HZ, GIVE_DAMP) * h;
            load += loadV * h;
            lateV += accel(push - late, lateV, LATE_HZ, LATE_DAMP) * h;
            late += lateV * h;
            awayV += accel(out - away, awayV, LATE_HZ, LATE_DAMP) * h;
            away += awayV * h;
        }
        give.set(DRIFT * noise(0.31F, 0), -DOWN * load + DRIFT * noise(0.43F, 1), DRIFT * noise(0.37F, 2) + 0.004F * late);
        tip = TIP * load + DRIFT_RAD * noise(0.39F, 3);
        lean = LEAN * (late - away * 0.6F) + DRIFT_RAD * noise(0.29F, 4);
        roll = ROLL_OUT * away + ROLL_PRESS * late + 0.05F * noise(0.61F, 5);
        pole[0].set(0.30F * late + 0.12F * noise(0.47F, 6), 0.35F * late - 0.30F * away, 0);
        pole[1].set(-0.10F * late + 0.10F * noise(0.33F, 7), 0.22F * late - 0.10F * away, 0);
        shoulder[0].set(0.004F * noise(0.27F, 8), 0.010F * late - 0.014F * away, -0.012F * late + 0.010F * away);
        shoulder[1].set(0, -0.008F * late, 0.006F * late);
    }

    private static float accel(float off, float v, float hz, float damp) {
        float w = (float) (2 * Math.PI) * hz;
        return w * w * off - 2 * damp * w * v;
    }

    /** ~[-1, 1], {@code hz} base rate. */
    private float noise(float hz, int k) {
        double t = 2 * Math.PI * hz * time + 2.4 * k;
        return (float) (0.6 * Math.sin(t) + 0.4 * Math.sin(1.73 * t + 1.1 * k));
    }
}
