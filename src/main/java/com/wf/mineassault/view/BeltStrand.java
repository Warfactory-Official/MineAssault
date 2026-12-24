package com.wf.mineassault.view;

import com.wf.wflib.belt.api.BeltChain;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Belt out of an authored mouth while it is not on the tray: one curve, belt's end -> mouth, blended from the loose
 * lead over the hand to the fed belt; links lie on it a pitch apart from the end, the rest still in the box. No state
 * => as steady as its inputs. {@link BeltChain} to the hand FORBIDDEN: whole links between hand and mouth => the belt
 * snaps at every count change (MK108: 34 mm links).
 */
final class BeltStrand {
    private static final int STEPS = 96;
    /** Held: Hermite tangents / chord, near straight. */
    private static final float TENSION = 0.5F;

    private final Vector3f[] at = new Vector3f[STEPS + 1], axis = new Vector3f[STEPS + 1];
    private final float[] arc = new float[STEPS + 1];
    private final Vector3f start = new Vector3f(), into = new Vector3f(), from = new Vector3f(), to = new Vector3f(),
            a = new Vector3f(), b = new Vector3f(), x = new Vector3f(), y = new Vector3f(), z = new Vector3f();
    private final Matrix4f link = new Matrix4f();
    private float pitch;

    BeltStrand() {
        for (int i = 0; i <= STEPS; i++) {
            at[i] = new Vector3f();
            axis[i] = new Vector3f();
        }
    }

    /**
     * {@code lead}: loose lead, {@code box} space, link 0 in the mouth; {@code hand}: its end's place at {@code grab} 1;
     * {@code taut} 0..1: draped -> pulled straight by the hand; {@code fed}, {@code out}: belt on the tray and its first link's
     * direction, reached at {@code lay} 1; {@code into}: into the mouth.
     */
    void lay(BeltChain lead, Matrix4fc box, Vector3fc into, Vector3fc hand, float grab, float taut, BeltChain fed,
             Vector3fc out, float lay) {
        pitch = lead.pitch();
        this.into.set(into);
        int n = lead.links() - 1;
        box.transformPosition(from.set(lead.position(n)));
        Vector3f drag = b.set(hand).sub(from).mul(grab);
        for (int i = 0; i <= STEPS; i++) {
            float u = i / (float) STEPS;
            box.transformPosition(along(lead, n * (1 - u), at[i])).fma(1 - u, drag);
            box.getColumn(2, axis[i]).normalize();
        }
        if (taut > 0) {
            box.getTranslation(to);
            from.set(at[0]);
            start.set(to).sub(from).mul(TENSION);
            float h = start.length();
            for (int i = 0; i <= STEPS; i++) {
                float u = i / (float) STEPS, u2 = u * u, u3 = u2 * u;
                a.set(from).mul(2 * u3 - 3 * u2 + 1).fma(u3 - 2 * u2 + u, start).fma(3 * u2 - 2 * u3, to)
                        .fma((u3 - u2) * h, into);
                at[i].lerp(a, taut);
            }
        }
        if (lay > 0) for (int i = 0; i <= STEPS; i++) {
            float k = (fed.links() - 1) * i / (float) STEPS;
            at[i].lerp(along(fed, k, a), lay);
            axis[i].lerp(fed.link(Math.round(k), link).getColumn(2, a), lay);
        }
        for (int i = 1; i <= STEPS; i++) arc[i] = arc[i - 1] + at[i].distance(at[i - 1]);
        start.set(at[1]).sub(at[0]);
        if (start.lengthSquared() < 1e-12F) start.set(into); // last round: no length
        start.normalize().lerp(out, lay).normalize();
    }

    /** Links out of the box. */
    int links() {
        return (int) (arc[STEPS] / pitch + 0.01F) + 1;
    }

    /** Link {@code k} from the belt's end, frame as {@link BeltChain#link}; past the mouth along {@code into}. */
    Matrix4f link(int k, Matrix4f dest) {
        point(k * pitch, a);
        if (k == 0) x.set(start);
        else x.set(a).sub(point((k - 1) * pitch, b)).normalize();
        z.fma(-z.dot(x), x).normalize();
        z.cross(x, y);
        return dest.set(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, a.x, a.y, a.z, 1);
    }

    private Vector3f point(float s, Vector3f dest) {
        int i = 1;
        while (i < STEPS && arc[i] < s) i++;
        float span = arc[i] - arc[i - 1], f = span > 0 ? Math.clamp((s - arc[i - 1]) / span, 0, 1) : 0;
        if (dest == a) z.set(axis[i - 1]).lerp(axis[i], f);
        return dest.set(at[i - 1]).lerp(at[i], f).fma(Math.max(s - arc[STEPS], 0), into);
    }

    private static Vector3f along(BeltChain chain, float k, Vector3f dest) {
        int i = Math.min((int) k, Math.max(chain.links() - 2, 0));
        dest.set(chain.position(i));
        return i + 1 < chain.links() ? dest.lerp(chain.position(i + 1), k - i) : dest;
    }
}
