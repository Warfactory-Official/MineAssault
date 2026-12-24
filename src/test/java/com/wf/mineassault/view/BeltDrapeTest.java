package com.wf.mineassault.view;

import com.wf.wflib.belt.api.BeltChain;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Belt out of an authored mouth (NTM MK108 drum: 34 mm links), loose -> hand -> tray: no link ever snaps. */
class BeltDrapeTest {
    private static final float PITCH = 0.034F;
    private static final int LEAD = 6, FRAMES = 132;
    private static final Vector3f FEED = new Vector3f(0.082F, 0.154F, 0), MOUTH = new Vector3f(), INTO = new Vector3f(0, -1, 0),
            OUT = new Vector3f(-1, 0, 0), AXIS = new Vector3f(0, 0, 1);

    @Test
    void looseLeadHangsStill() {
        BeltChain chain = new BeltChain(PITCH);
        Vector3f last = new Vector3f();
        for (int i = 0; i <= 240; i++) {
            BeltView.drape(chain, LEAD, i % 3 == 0 ? 1 / 20F : 1 / 144F);
            Vector3f end = new Vector3f(chain.position(LEAD - 1));
            assertTrue(end.x < -PITCH, "drapes over the outer side");
            assertTrue(i == 0 || end.distance(last) < 0.001F, "moves " + end.distance(last) + " m in frame " + i);
            last.set(end);
        }
    }

    @Test
    void takenAndLaidWithoutASnap() {
        BeltChain lead = new BeltChain(PITCH), fed = new BeltChain(PITCH);
        BeltStrand strand = new BeltStrand();
        Matrix4f pose = new Matrix4f(), before = new Matrix4f();
        Vector3f p = new Vector3f(), q = new Vector3f();
        Vector3f[] last = new Vector3f[8], lastX = new Vector3f[8];
        List<Vector3f> guides = List.of(new Vector3f(0.014F, 0.154F, 0), new Vector3f(-0.012F, 0.132F, 0),
                new Vector3f(-0.006F, 0.099F, 0));
        float worst = 0, turn = 0;
        for (int i = 0; i <= FRAMES; i++) { // 0.55 s at 240 Hz
            float t = i / (float) FRAMES;
            BeltView.drape(lead, LEAD, 1 / 240F);
            fed.update(FEED, OUT, AXIS, guides, MOUTH, INTO, 30, new Vector3f(0, -9.81F, 0), new Matrix4f(), 1 / 240F);
            Vector3f hand = new Vector3f(lead.position(LEAD - 1)).lerp(new Vector3f(-0.04F, 0.1F, 0), smooth(t));
            strand.lay(lead, new Matrix4f(), INTO, hand, smooth(t / 0.18F), smooth(t / 0.45F), fed, OUT,
                    smooth((t - 1) / 0.55F + 1));
            for (int k = 0; k < last.length; k++) {
                strand.link(k, pose).getTranslation(p);
                Vector3f x = pose.getColumn(0, new Vector3f());
                assertTrue(p.isFinite() && x.isFinite(), "link " + k + " at " + t);
                if (last[k] != null) {
                    worst = Math.max(worst, p.distance(last[k]));
                    turn = Math.max(turn, x.angle(lastX[k]));
                }
                last[k] = new Vector3f(p);
                lastX[k] = x;
                if (k > 0) {
                    float gap = p.distance(before.getTranslation(q));
                    assertTrue(gap > PITCH * 0.8F && gap < PITCH * 1.02F, "gap " + gap + " at link " + k + ", " + t);
                }
                before.set(pose);
            }
        }
        assertTrue(worst < 0.006F, "jumps " + worst + " m in a frame");
        assertTrue(turn < Math.toRadians(12), "turns " + Math.toDegrees(turn) + " deg in a frame");
        for (int k = 0; k < fed.links(); k++) {
            assertTrue(last[k].distance(fed.position(k)) < PITCH / 10, "link " + k + " hops when fed: " + last[k].distance(fed.position(k)));
        }
    }

    private static float smooth(float x) {
        float t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
