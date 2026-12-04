package com.wf.mineassault.grenade;

import com.norwood.ahf.pose.PoseClip;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import com.wf.mineassault.anim.PoseSets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrenadePoseSetTest {

    private static final List<String> THROWS = List.of("normal_fire_upper", "aim_fire_upper",
            "crouch_normal_fire_upper", "crouch_aim_fire_upper", "lie_normal_fire", "lie_aim_fire");

    private static byte[] file() throws Exception {
        try (var in = GrenadePoseSetTest.class.getResourceAsStream("/assets/mineassault/animations/grenade.glb")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    @Test
    void loads() throws Exception {
        assertEquals(List.of(), PoseSets.problems(file()));
    }

    @Test
    void throwsEndInsideTheHeldSetWindow() throws Exception {
        Map<String, PoseClip> c = PoseClip.read(file());
        for (String n : THROWS) {
            assertTrue(c.get(n).stopTick <= GrenadePoses.THROW_HOLD_TICKS, n + " " + c.get(n).stopTick);
        }
    }

    /** One-shot last frame == the hold loop's rest: the 3-tick end blend moves nothing. */
    @Test
    void oneShotsEndOnTheHold() throws Exception {
        Map<String, PoseClip> c = PoseClip.read(file());
        for (String n : List.of("reload_upper", "normal_fire_upper", "aim_fire_upper", "crouch_reload_upper",
                "crouch_normal_fire_upper", "crouch_aim_fire_upper", "lie_reload", "lie_normal_fire", "lie_aim_fire")) {
            PoseClip once = c.get(n);
            PoseClip hold = c.get(n.startsWith("lie") ? "lie"
                    : n.startsWith("crouch") ? "crouch_upper" : "hold_upper");
            for (int b = 0; b <= PoseClip.BODY; b++) {
                double[] end = new double[PoseClip.CHANNELS];
                double[] rest = new double[PoseClip.CHANNELS];
                once.applyAt(b, once.endTick, end);
                hold.applyRest(b, rest);
                for (int ch = 0; ch < PoseClip.CHANNELS; ch++) {
                    if (once.animates(b)) {
                        assertEquals(rest[ch], end[ch], 1e-5, n + " bone " + b + " ch " + ch);
                    }
                }
            }
        }
    }
}
