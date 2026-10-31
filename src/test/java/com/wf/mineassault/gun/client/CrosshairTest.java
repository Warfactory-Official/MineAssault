package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.ServerRules;
import com.wf.mineassault.pack.def.GunDef;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrosshairTest {
    @Test
    void shapeDerivation() {
        assertEquals(GunDef.Crosshair.PLUS, Crosshair.shape(null, 1, false, false), "rifle");
        assertEquals(GunDef.Crosshair.CIRCLE, Crosshair.shape(null, 8, false, false), "shotgun");
        assertEquals(GunDef.Crosshair.CIRCLE, Crosshair.shape(null, 1, false, true), "grenade launcher");
        assertEquals(GunDef.Crosshair.PLUS, Crosshair.shape(null, 1, true, true), "rocket launcher");
        assertEquals(GunDef.Crosshair.NONE, Crosshair.shape(GunDef.Crosshair.NONE, 8, false, false), "pack wins");
        assertEquals(GunDef.Crosshair.PLUS, Crosshair.shape(GunDef.Crosshair.PLUS, 1, false, true), "pack wins");
    }

    /** Cone edge lands where the projection puts a ray at that angle; scales with FOV and window. */
    @Test
    void spreadToPixels() {
        assertEquals(540, Crosshair.px(35, 70, 1080), 1e-3, "half the FOV = screen edge");
        assertEquals(0, Crosshair.px(0, 70, 1080));
        float r = Crosshair.px(1, 70, 1080);
        assertEquals(1080 / 2.0 * Math.tan(Math.toRadians(1)) / Math.tan(Math.toRadians(35)), r, 1e-3);
        assertTrue(Crosshair.px(1, 50, 1080) > r * 1.3F, "zoom enlarges the cone");
        assertEquals(2 * r, Crosshair.px(1, 70, 2160), 1e-3);
    }

    @Test
    void easedNotSnapped() {
        assertEquals(10, Crosshair.approach(-1, 10, 0.016F), "first frame takes the target");
        float one = Crosshair.approach(2, 10, 1 / 60F);
        assertTrue(one > 2 && one < 4, "one frame " + one);
        assertEquals(10, Crosshair.approach(2, 10, 1), 0.01);
    }

    @Test
    void rulesReachTheClient() {
        for (boolean on : new boolean[]{false, true, false}) {
            ByteBuf buf = Unpooled.buffer();
            ServerRules.CODEC.encode(buf, new ServerRules(on, 1.2F, 40, 80, 0.30F, !on));
            ServerRules rules = ServerRules.CODEC.decode(buf);
            Crosshair.onRules(rules.event());
            assertEquals(on, Crosshair.hipAllowed);
            assertEquals(1.2F, rules.turnInertiaMultiplier());
            assertEquals(40, rules.breathHoldLimitTicks());
            assertEquals(80, rules.breathHoldOverrunCooldownTicks());
            assertEquals(0.30F, rules.breathHoldMinStamina());
            assertEquals(!on, rules.autoCycle());
        }
        Crosshair.onRules(new ServerRules(true).event());
        assertEquals(1.0F, new ServerRules(true).turnInertiaMultiplier());
    }
}
