package com.wf.mineassault.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class HoldEditsPivotTest {
    @Test
    void pivotPointStaysPutWhateverTheTurn() {
        Vector3f pivot = new Vector3f(-0.45F, 0.73F, -5.6F);
        Quaternionf q = new Quaternionf().rotationXYZ((float) java.lang.Math.toRadians(90), (float) java.lang.Math.toRadians(20), (float) java.lang.Math.toRadians(-35));
        Vector3f shift = HoldEdits.pivotShift(q, pivot.x, pivot.y, pivot.z, new Vector3f());
        // the node's own turn q plus the shift: the pivot (node-local) lands where it was
        Vector3f landed = q.transform(new Vector3f(pivot)).add(shift);
        assertEquals(pivot.x, landed.x, 1e-5F);
        assertEquals(pivot.y, landed.y, 1e-5F);
        assertEquals(pivot.z, landed.z, 1e-5F);
    }

    @Test
    void noTurnNeedsNoShift() {
        Vector3f shift = HoldEdits.pivotShift(new Quaternionf(), 1, 2, 3, new Vector3f());
        assertEquals(0F, shift.length(), 1e-6F);
    }
}
