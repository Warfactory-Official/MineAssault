package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SightAlignTest {
    private static final float EPS = 1e-5F;

    /** Viewmodel-like: scaled, rotated a few degrees, off the eye. */
    private static Matrix4f vm(Random r) {
        return new Matrix4f().translate(r.nextFloat() - 0.5F, r.nextFloat() - 0.5F, -1 - r.nextFloat())
                .rotateXYZ((r.nextFloat() - 0.5F) * 0.2F, (r.nextFloat() - 0.5F) * 0.2F, (r.nextFloat() - 0.5F) * 0.2F)
                .scale(0.5F + r.nextFloat());
    }

    private static Matrix4f frame(Random r) {
        return new Matrix4f().translate(r.nextFloat(), r.nextFloat(), r.nextFloat())
                .rotateXYZ(r.nextFloat() * 6, r.nextFloat() * 6, r.nextFloat() * 6);
    }

    @Test
    void orientedFrameLandsOnTheAxisUpright() {
        Random r = new Random(7);
        SightAlign a = new SightAlign();
        for (int n = 0; n < 200; n++) {
            Matrix4f vm = vm(r);
            Matrix4f f = frame(r);
            Matrix4f out = a.solve(vm, f, null, 30).apply(vm, 1, new Matrix4f()).mul(f);
            Vector3f o = out.getTranslation(new Vector3f());
            assertEquals(0, o.x, EPS);
            assertEquals(0, o.y, EPS);
            Vector3f fwd = out.transformDirection(new Vector3f(0, 0, -1)).normalize();
            Vector3f up = out.transformDirection(new Vector3f(0, 1, 0)).normalize();
            assertEquals(-1, fwd.z, EPS);
            assertEquals(1, up.y, EPS);
            // Rear point of the line on the axis too.
            Vector3f rear = out.transformPosition(new Vector3f(0, 0, 0.3F));
            assertEquals(0, rear.x, EPS);
            assertEquals(0, rear.y, EPS);
        }
    }

    @Test
    void pointOnlyCentresThePointAndRollsByCant() {
        SightAlign a = new SightAlign();
        Matrix4f vm = new Matrix4f().translate(0.2F, -0.1F, -1).rotateY(0.1F);
        Vector3f p = new Vector3f(0.05F, 0.1F, 0.2F);
        Matrix4f out = a.solve(vm, null, p, 45).apply(vm, 1, new Matrix4f());
        Vector3f o = out.transformPosition(p, new Vector3f());
        assertEquals(0, o.x, EPS);
        assertEquals(0, o.y, EPS);
        // Pre-frame rule: Rz(cant) T(-(vm p).xy) vm.
        Vector3f c = vm.transformPosition(p, new Vector3f());
        Matrix4f pre = new Matrix4f().rotateZ(ViewmodelMath.rad(45)).translate(-c.x, -c.y, 0).mul(vm);
        for (int i = 0; i < 16; i++) {
            assertEquals(pre.get(i / 4, i % 4), out.get(i / 4, i % 4), EPS);
        }
    }

    @Test
    void mountedCantRollsTheViewLikeTheCantRule() {
        Random r = new Random(5);
        SightAlign a = new SightAlign();
        SightAlign b = new SightAlign();
        Matrix4f gun = frame(r);
        Matrix4f vm = new Matrix4f(gun).invert().translateLocal(0, 0, -1);
        Vector3f p = gun.transformPosition(new Vector3f(0.02F, 0.05F, -0.3F));
        a.solve(vm, SightAlign.mounted(gun, p, 45, new Matrix4f()), null, 0);
        b.solve(vm, null, p, 45);
        assertQuat(b.q, a.q);
        assertEquals(b.c.x, a.c.x, EPS);
        assertEquals(b.c.y, a.c.y, EPS);
    }

    @Test
    void noAimKeepsTheViewmodel() {
        SightAlign a = new SightAlign();
        Matrix4f vm = new Matrix4f().translate(0.2F, -0.1F, -1);
        Matrix4f out = a.solve(vm, null, null, 0).apply(vm, 1, new Matrix4f());
        assertEquals(vm, out);
    }

    @Test
    void adsZeroIsTheViewmodel() {
        Random r = new Random(3);
        SightAlign a = new SightAlign();
        Matrix4f vm = vm(r);
        Matrix4f out = a.solve(vm, frame(r), null, 0).apply(vm, 0, new Matrix4f());
        for (int i = 0; i < 16; i++) {
            assertEquals(vm.get(i / 4, i % 4), out.get(i / 4, i % 4), EPS);
        }
    }

    @Test
    void blendEndsAreTheSingleSolves() {
        Random r = new Random(11);
        SightAlign a = new SightAlign();
        SightAlign b = new SightAlign();
        Matrix4f vm = vm(r);
        Matrix4f fa = frame(r);
        Matrix4f fb = frame(r);
        a.blend(vm, fa, null, 0, fb, null, 0, 1);
        b.solve(vm, fa, null, 0);
        assertQuat(b.q, a.q);
        a.blend(vm, fa, null, 0, fb, null, 0, 0);
        b.solve(vm, fb, null, 0);
        assertQuat(b.q, a.q);
        assertEquals(b.c.x, a.c.x, EPS);
        assertEquals(b.c.y, a.c.y, EPS);
    }

    @Test
    void blendMidwayIsBetween() {
        SightAlign a = new SightAlign();
        Matrix4f vm = new Matrix4f().translate(0, 0, -1);
        Matrix4f fa = new Matrix4f().translate(0.1F, 0, 0);
        Matrix4f fb = new Matrix4f().translate(-0.1F, 0, 0).rotateZ(1);
        a.blend(vm, fa, null, 0, fb, null, 0, 0.5F);
        assertEquals(0.5, a.q.angle(), 1e-4);
    }

    private static void assertQuat(Quaternionf want, Quaternionf got) {
        float d = Math.abs(want.dot(got));
        assertEquals(1, d, EPS);
    }
}
