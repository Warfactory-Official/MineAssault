package com.wf.mineassault.anim;

import com.wf.mineassault.pack.def.Mechanics;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GunMotionTrackTest {
    @Test
    void observedSpinCoastsFromTheLastShot() {
        var w = new Mechanics.Trigger.Windup(0.5F, 1);
        assertEquals(0, GunMotionTrack.spin(Float.POSITIVE_INFINITY, w));
        assertEquals(1, GunMotionTrack.spin(0, w));
        assertEquals(0.25F, GunMotionTrack.spin(0.75F, w), 1e-6F);
        assertEquals(1, GunMotionTrack.spin(-0.1F, w));
    }
}
