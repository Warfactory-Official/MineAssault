package com.wf.mineassault.client.item;

import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Body box: socket markers neither widen it nor count as parked. */
class PackItemBodyTest {
    @Test
    void socketsLeftOut() {
        String[] names = {"gun", "socket_lefthand_pos", "ammoModel_1"};
        float[] trs = new float[names.length * NodeTable.TRS_STRIDE];
        for (int i = 0; i < names.length; i++) {
            trs[i * NodeTable.TRS_STRIDE + NodeTable.ROTATION + 3] = 1;
            for (int a = 0; a < 3; a++) {
                trs[i * NodeTable.TRS_STRIDE + NodeTable.SCALE + a] = 1;
            }
        }
        NodeTable t = NodeTable.ofNodes(names, new int[]{-1, -1, -1}, trs);
        SkinnedBounds b = new SkinnedBounds.Builder()
                .addBox(0, 0, 0, -0.1F, 1, 0.2F, 0.1F)
                .addBox(1, -0.5F, 0, -0.1F, 0.2F, 0.3F, 0.1F)
                .addBox(2, 0, -60, 0, 0.1F, -59, 0.1F)
                .build();
        Matrix4f[] palette = {new Matrix4f(), new Matrix4f(), new Matrix4f()};
        float[] out = new float[6];
        List<Integer> parked = PackItemAppearance.body(b, palette, t, out);
        assertArrayEquals(new float[]{0, 0, -0.1F, 1, 0.2F, 0.1F}, out, 1e-6F);
        assertEquals(List.of(2), parked);
    }
}
