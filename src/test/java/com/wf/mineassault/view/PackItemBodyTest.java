package com.wf.mineassault.view;

import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Body box: the connected boxes; a part parked off the body is left out and reported. */
class PackItemBodyTest {
    @Test
    void parkedPartsLeftOut() {
        String[] names = {"gun", "ammoModel_1"};
        float[] trs = new float[names.length * NodeTable.TRS_STRIDE];
        for (int i = 0; i < names.length; i++) {
            trs[i * NodeTable.TRS_STRIDE + NodeTable.ROTATION + 3] = 1;
            for (int a = 0; a < 3; a++) {
                trs[i * NodeTable.TRS_STRIDE + NodeTable.SCALE + a] = 1;
            }
        }
        NodeTable t = NodeTable.ofNodes(names, new int[]{-1, -1}, trs);
        SkinnedBounds b = new SkinnedBounds.Builder()
                .addBox(0, 0, 0, -0.1F, 1, 0.2F, 0.1F)
                .addBox(1, 0, -60, 0, 0.1F, -59, 0.1F)
                .build();
        Matrix4f[] palette = {new Matrix4f(), new Matrix4f()};
        float[] out = new float[6];
        List<Integer> parked = PackItemBody.measure(b, palette, out);
        assertArrayEquals(new float[]{0, 0, -0.1F, 1, 0.2F, 0.1F}, out, 1e-6F);
        assertEquals(List.of(1), parked);
    }

    @Test
    void boxThroughTransform() {
        Matrix4f m = new Matrix4f().translate(1, 2, 3).scale(2);
        float[] out = PackItemBody.box(m, new float[]{0, 0, 0, 1, 1, 1});
        assertArrayEquals(new float[]{1, 2, 3, 3, 4, 5}, out, 1e-6F);
    }

    @Test
    void guiScaleFitsLongestSide() {
        assertEquals(PackItemBody.GUI_FILL / 4, PackItemBody.guiScale(new float[]{0, 0, 0, 4, 1, 2}), 1e-6F);
        assertEquals(1, PackItemBody.guiScale(new float[6]), 0);
    }
}
