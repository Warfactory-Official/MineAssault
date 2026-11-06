package com.wf.mineassault.soldier;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BotSensesTest {
    @Test void aShotBehindTheSoldierCanBeHeardWithoutBeingSeen() {
        Vec3 eye = new Vec3(0, 1.62, 0), shot = new Vec3(0, 1.62, -25);
        assertFalse(BotSenses.inView(eye, new Vec3(0, 0, 1), shot));
        assertTrue(BotSenses.hears(eye, shot, true));
        assertFalse(BotSenses.hears(eye, shot, false));
        assertTrue(BotSenses.hears(eye, new Vec3(0, 1.62, -10), false));
    }

    @Test void aWatchScanIsGradualAndStaysNearItsAssignedFacing() {
        for (int tick = 0; tick < 1000; tick++) {
            assertTrue(Math.abs(BotSenses.scan(90, tick, 42) - 90) <= 75);
            assertTrue(Math.abs(BotSenses.scan(90, tick + 1, 42) - BotSenses.scan(90, tick, 42)) < 1.4);
        }
    }
}
