package com.wf.mineassault.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ChamberRigTest {
    static final int ROOT = 0, MUZZLE = 1, BREECH = 2, SEAT = 3, BOLT = 4, HANDLE = 5, EJECT = 6, MAG = 7;
    static final float MPU = 0.1F;

    /** Units of 0.1 m, bore along z (muzzle -z): seat at z 0, eject 0.8 behind, magazine 0.3 below. */
    static Matrix4f[] rest() {
        Matrix4f[] p = new Matrix4f[8];
        Arrays.setAll(p, i -> new Matrix4f());
        p[MUZZLE].translation(0, 1, -5);
        p[BREECH].translation(0, 1, 1);
        p[SEAT].translation(0, 1, 0);
        p[BOLT].translation(0, 1, 0.5F);
        p[HANDLE].translation(0.2F, 1, 1);
        p[EJECT].translation(0.2F, 1, 0.8F);
        p[MAG].translation(0, 0.7F, -0.2F);
        return p;
    }

    static ChamberRig rig() {
        return new ChamberRig(rest(), SEAT, ROOT, MUZZLE, BREECH, EJECT, MAG, MPU, BOLT, -1, HANDLE);
    }

    /** Whole gun moved and turned: the opening is read in the gun's frame. */
    static Matrix4f[] posed(float bolt, float handle) {
        Matrix4f[] p = rest();
        p[BOLT].translateLocal(0, 0, bolt);
        p[HANDLE].translateLocal(0, 0, handle);
        Matrix4f swing = new Matrix4f().translation(3, -2, 1).rotateY(0.7F).rotateX(0.3F);
        for (Matrix4f m : p) m.mulLocal(swing);
        return p;
    }

    @Test
    void openingIsTheFurthestPartBackAlongTheBore() {
        ChamberRig r = rig();
        assertEquals(0, r.open(posed(0, 0)), 1e-6F);
        assertEquals(0.07F, r.open(posed(0.7F, 0.2F)), 1e-5F, "metres");
        assertEquals(0.09F, r.open(posed(0, 0.9F)), 1e-5F, "handle alone");
        assertEquals(0, r.open(posed(-0.3F, 0)), 1e-6F, "never negative");
        assertEquals(0.08F, r.ejectBehind, 1e-5F);
    }

    @Test
    void roundSitsRimOnTheSeatNoseToTheMuzzle() {
        ChamberRig r = rig();
        Matrix4f[] p = rest();
        Matrix4f m = r.frame(p, 0, 0, new Matrix4f());
        assertTrue(m.transformPosition(new Vector3f()).distance(0, 1, 0) < 1e-5F, "rim");
        assertTrue(m.transformPosition(new Vector3f(0, 0, 0.057F)).distance(0, 1, -0.57F) < 1e-5F, "nose ahead");
        assertTrue(r.frame(p, 0.04F, 0, m).transformPosition(new Vector3f()).distance(0, 1, 0.4F) < 1e-5F, "ridden back");
        assertTrue(r.frame(p, 0.04F, 1, m).transformPosition(new Vector3f()).distance(0, 0.7F, 0.4F) < 1e-5F,
                "at the magazine lips");
    }
}
