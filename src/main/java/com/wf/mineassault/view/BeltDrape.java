package com.wf.mineassault.view;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.List;

/** Fired belt over the forearm under the exit: guides across its top and over the far edge; chain has no collisions. */
final class BeltDrape {
    /** Forearm half width, m: elbow, fist end; link half height over it. */
    private static final float ELBOW = 0.061F, FIST = 0.045F, LINK = 0.008F;
    /** m: widest crossing (belt near parallel to the arm); past the edge: out, down. */
    private static final float WIDEST = 0.14F, PAST = 0.014F, DOWN = 0.035F;

    private BeltDrape() {
    }

    /**
     * {@code out}: belt's way off the exit; {@code up}: unit. Exit beside / under the arm => {@code guides} left empty.
     * Crossing stays in the plane of {@code out} and {@code up}: links hinge about the cartridge axis only.
     */
    static void over(@Nullable Vector3fc elbow, Vector3fc wrist, Vector3fc exit, Vector3fc out, Vector3fc up, List<Vector3f> guides) {
        guides.clear();
        if (elbow == null) return;
        Vector3f arm = new Vector3f(wrist).sub(elbow);
        float rise = arm.dot(up);
        Vector3f flat = new Vector3f(arm).fma(-rise, up);
        float length = flat.length();
        Vector3f side = new Vector3f(out).fma(-out.dot(up), up);
        if (length < 0.05F || side.lengthSquared() < 0.01F) return;
        flat.div(length);
        side.normalize();
        Vector3f across = new Vector3f(up).cross(flat);
        if (across.dot(side) < 0) across.negate();
        Vector3f from = new Vector3f(exit).sub(elbow);
        float u = from.dot(across), t = from.dot(flat) / length, slip = across.dot(side), half = half(t) + LINK;
        if (t < 0 || t > 1 || u > half) return;
        float edge = slip > 1e-3F ? (half - u) / slip : Float.POSITIVE_INFINITY;
        if (edge > half + WIDEST) return;
        float height = from.dot(up), step = flat.dot(side) / length;
        if (height < top(t, rise, length)) return;
        float near = Math.max((-half - u) / slip, 0);
        for (float x : new float[]{(near + edge) / 2, edge}) {
            guides.add(new Vector3f(exit).fma(x, side).fma(top(Math.clamp(t + x * step, 0, 1), rise, length) - height, up));
        }
        guides.add(new Vector3f(guides.getLast()).fma(PAST, side).fma(-DOWN, up));
    }

    private static float half(float t) {
        return ELBOW + (FIST - ELBOW) * Math.clamp(t, 0, 1);
    }

    /** Upper face over the elbow's height; steeper arm => its square section stands taller. */
    private static float top(float t, float rise, float length) {
        return t * rise + (half(t) + LINK) * (float) Math.sqrt(1 + rise * rise / (length * length));
    }
}
