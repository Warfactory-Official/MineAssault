package com.wf.mineassault.view;

import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * One round into the mouth of a held magazine. Mouth frame, m: origin = mouth centre, +Y out of the mouth, -Z = where
 * the noses point. Stroke {@code x} 0 -> 1, 1 == 0 of the next round; unload = the stroke run backwards.
 */
class MagPacking {
    /** Next round out of the closed fist, set on the lips, pressed home: stroke fractions. */
    static final float OUT_FROM = 0.06F, OUT_TO = 0.40F, SET = 0.60F, HOME = 0.86F;
    /** Case inside the hand: share of the round, least m. */
    private static final float GRIP = 0.2F, GRIP_MIN = 0.008F;
    /** m: longer rounds do not fit in the closed fist => each one fetched from under the view. */
    static final float FIST = 0.080F;
    private static final Vector3fc FETCH = new Vector3f(0, -0.34F, 0.16F);
    private static final float LIPS = 0.001F, TILT = 0.16F, HEAVIEST = 1.2F, EPS = 0.002F;
    /** Thumb leaving a seated round: up and back, m per flight. */
    private static final Vector3fc SLIP = new Vector3f(0, 0.035F, 0.075F);

    final float length, radius, grip;
    /** Rounds left and right in turn under the lips; else one on the centre line. */
    final boolean twoColumns;

    /** Thumb edge of the fist; cartridge base; both mouth frame. */
    final Vector3f hand = new Vector3f(), base = new Vector3f();
    /** {@link #base}'s round is in sight or in the fist. */
    boolean held;
    /** {@link #base}'s round is in the hand. */
    boolean gripped;
    /** Rounds already in, pressed down by this many places. */
    float pushed;
    /** For {@link PackingSway#step}. */
    float push, meet, out;
    /** Round's nose up about its base, rad. */
    float tilt;


    MagPacking(Calibre c) {
        length = c.overallMm() * 1e-3F;
        grip = Math.max(GRIP * length, GRIP_MIN);
        radius = Math.max(c.caseMm(), c.bulletMm()) * 0.5e-3F;
        twoColumns = c.kind() == CalibreKind.RIFLE && c.bulletMm() < 12;
    }

    /** Base of round {@code n} (0 = bottom of the stack) {@code depth} places under the lips. */
    Vector3f seat(int n, float depth, Vector3f out) {
        float side = (n & 1) == 0 ? 1 : -1;
        float x = twoColumns ? 0.45F : 0.45F * Math.min(depth, 1);
        return out.set(side * x * radius, -LIPS - radius - depth * radius * (twoColumns ? 1.05F : 1.75F), length / 2);
    }

    void stroke(int n, float x) {
        x = warp(n, x);
        gripped = x <= HOME;
        held = !gripped || length <= FIST || x > OUT_TO / 2;
        float press = press(x);
        pushed = press;
        push = gripped ? press * Math.min((float) Math.sqrt(length / 0.057F), HEAVIEST) : 0;
        meet = smooth((x - 0.22F) / 0.26F) * (1 - smooth((x - SET) / 0.12F));
        out = 0;
        if (x < OUT_TO) {
            flight(n, x + 1 - HOME);
            base.set(hand).add(rel(x));
        } else if (gripped) {
            home(n, x);
        } else {
            flight(n + 1, x - HOME);
            seat(n, 0, base);
        }
        tilt = gripped ? TILT * (1 - press) : 0;
    }

    /** Hand from round {@code n - 1} seated to round {@code n} over the lips; {@code at}: stroke since the seating. */
    private void flight(int n, float at) {
        float span = 1 - HOME + OUT_TO, t = at / span;
        home(n, OUT_TO + EPS);
        Vector3f speed = new Vector3f(hand);
        home(n, OUT_TO);
        Vector3f end = new Vector3f(hand);
        speed.sub(end).mul(span / EPS);
        home(n - 1, HOME);
        float t2 = t * t, t3 = t2 * t;
        hand.mul(2 * t3 - 3 * t2 + 1).fma(t3 - 2 * t2 + t, SLIP).fma(3 * t2 - 2 * t3, end).fma(t3 - t2, speed);
        out = 16 * t2 * (1 - t) * (1 - t);
        if (length > FIST) {
            hand.fma(out * (1 + 0.12F * vary(n, 1)), FETCH).add(0.02F * out * vary(n, 2), 0, 0);
        } else {
            boolean refill = Math.floorMod(n * 7 + 3, 11) < 2;
            hand.add(out * (0.007F * vary(n, 1)), -out * (refill ? 0.060F : 0.010F + 0.009F * vary(n, 2)),
                    out * (refill ? 0.050F : 0.016F + 0.012F * vary(n, 3)));
        }
    }

    /** Round to round pace; seating stays at {@link #HOME}. */
    private static float warp(int n, float x) {
        if (x >= HOME) return x;
        float s = (float) Math.sin(Math.PI * x / HOME);
        return x + 0.055F * vary(n, 4) * s * s;
    }

    /** -1..1, fixed per round. */
    private static float vary(int n, int k) {
        int h = n * 0x9E3779B9 + k * 0x85EBCA6B;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        h ^= h >>> 13;
        return (h & 0xFFFF) / 32767.5F - 1;
    }

    /** Down onto the lips: arrives slowing. */
    protected static float over(float x) {
        float a = 1 - Math.clamp((x - OUT_TO) / (SET - OUT_TO), 0, 1);
        return a * a;
    }

    /** Against the spring, then through the lips: ends at speed. */
    protected static float press(float x) {
        float p = Math.clamp((x - SET + 0.05F) / (HOME - SET + 0.05F), 0, 1);
        return p * p * (1.6F - 0.6F * p);
    }

    /** {@code x} in {@link #OUT_TO}..{@link #HOME}: the round leads, the thumb follows it. */
    protected void home(int n, float x) {
        seat(n, 0, base);
        float over = over(x), press = press(x);
        float slide = twoColumns ? 0 : 0.3F * length * (1 - press);
        base.x *= press;
        base.y += (2 * radius + 0.002F) * (1 - press) + 0.025F * over;
        base.z += 0.05F * over - slide;
        hand.set(base).sub(rel(x));
    }

    protected final Vector3f rel = new Vector3f();

    /** Thumb edge -> cartridge base: inside the fist, then held by its rear, then the thumb on top of it. */
    protected Vector3f rel(float x) {
        float in = inside(x);
        float onTop = smooth((x - SET + 0.08F) / 0.16F);
        return rel.set(0, -radius * (0.2F + 0.9F * onTop + 1.5F * in), grip + in * length);
    }

    /** 1 = round out of sight in the fist. */
    protected final float inside(float x) {
        return length > FIST ? 0 : 1 - smooth((x - OUT_FROM) / (OUT_TO - OUT_FROM));
    }

    static float smooth(float x) {
        float t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
