package com.wf.mineassault.aim;

/** Arma aim deadzone: mouse + recoil move the weapon inside a circle of {@code radius} degrees before the camera turns. */
public final class Deadzone {
    /** Weapon turn-inertia lag cap, degrees: client draws and shoots with it, the server widens its band by it. */
    public static final float TURN_LAG_DEG = 1.5F;

    private Deadzone() {
    }

    /** Effective radius: client setting capped by the server; 0 = off. */
    public static float radius(float client, float serverCap) {
        return Math.max(0, Math.min(client, serverCap));
    }

    /**
     * {@code offset}: weapon offset {@code [yaw, pitch]}, updated. {@code cam}: camera turn out. Degrees.
     * Past the rim the offset stays on it and the excess turns the camera.
     */
    public static void move(float[] offset, float dYaw, float dPitch, float radius, float[] cam) {
        float x = offset[0] + dYaw;
        float y = offset[1] + dPitch;
        if (radius <= 0) {
            offset[0] = 0;
            offset[1] = 0;
            cam[0] = x;
            cam[1] = y;
            return;
        }
        float len = (float) Math.sqrt(x * x + y * y);
        if (len <= radius) {
            offset[0] = x;
            offset[1] = y;
            cam[0] = 0;
            cam[1] = 0;
            return;
        }
        float k = radius / len;
        offset[0] = x * k;
        offset[1] = y * k;
        cam[0] = x - offset[0];
        cam[1] = y - offset[1];
    }
}
