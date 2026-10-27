package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.gun.GunState;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/**
 * Draw start / takedown end off screen at any FOV: gun dropped along view -Y by {@link #drop}, weight
 * {@link #weight} of the draw progress (takedown = draw reversed). Clips alone left draw frame 0 on screen for
 * 16 / 89 / 148 of 193 default guns at vertical FOV 70 / 90 / 110 (2026-10-26). Render thread (scratch).
 */
final class DrawLead {
    /** Draw progress over which the drop eases out. */
    static final float LEAD = 0.5F;
    /** m below the bottom edge (arm boxes around the grips, box-corner test). */
    static final float MARGIN = 0.03F;

    private static final float[] BOX = new float[6];
    private static final Vector3f C = new Vector3f();
    private static final Matrix4f TO_VIEW = new Matrix4f();
    private static float tanHalf;
    private static float need;
    private static final Matrix4f VIEW = new Matrix4f();
    private static final MountRender.Visitor MOUNTS = (a, path, model, rest, frame) ->
            boxes(model, rest, TO_VIEW.set(VIEW).mul(frame), null);

    private DrawLead() { }

    /** 1 at progress 0 (off-screen end), smoothstep to 0 at {@link #LEAD}; NaN (not drawing) => 0. */
    static float weight(float progress) {
        if (Float.isNaN(progress)) return 0;
        float t = Math.clamp(progress / LEAD, 0, 1);
        return 1 - t * t * (3 - 2 * t);
    }

    /**
     * m the gun ({@code x}: gun model -> view) must drop for every box corner in front of the eye to sit below the
     * bottom edge at vertical half-FOV tangent {@code tan}: gun body (less {@code hidden} and collapsed nodes), drawn
     * magazine ({@code mag} at {@code magPose}, gun model space), mounted attachments. >= 0.
     */
    static float drop(GunDef def, GunState s, GunRig rig, @Nullable MagRig mag, Matrix4fc magPose, float hinge,
                      Matrix4fc x, float tan) {
        tanHalf = tan;
        need = Float.NEGATIVE_INFINITY;
        boxes(rig.model, rig.palette, x, rig.hidden);
        if (mag != null) boxes(mag.model, mag.palette, TO_VIEW.set(x).mul(magPose), null);
        VIEW.set(x);
        MountRender.visit(def, s, hinge, rig.palette, MOUNTS);
        return need == Float.NEGATIVE_INFINITY ? 0 : Math.max(0, need + MARGIN);
    }

    private static void boxes(GemRenderGltfModel model, Matrix4f[] palette, Matrix4fc toView, int @Nullable [] hidden) {
        SkinnedBounds b = model.bounds();
        boxes:
        for (int i = 0; i < b.size(); i++) {
            int slot = b.slot(i);
            if (hidden != null) {
                for (int h : hidden) {
                    if (h == slot) continue boxes;
                }
            }
            Matrix4f node = palette[slot];
            if (Math.abs(node.determinant3x3()) < 1e-12F) continue;
            b.box(i, BOX);
            for (int k = 0; k < 8; k++) {
                node.transformPosition(BOX[(k & 1) != 0 ? 3 : 0], BOX[(k & 2) != 0 ? 4 : 1], BOX[(k & 4) != 0 ? 5 : 2],
                        C);
                toView.transformPosition(C);
                if (C.z < 0) need = Math.max(need, C.y - tanHalf * C.z);
            }
        }
    }
}
