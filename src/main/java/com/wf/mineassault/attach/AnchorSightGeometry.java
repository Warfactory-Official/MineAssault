package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Transform;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Sight-to-bore geometry from baked glTF frames, in the same model units used by the rendered mounts. */
final class AnchorSightGeometry {
    private AnchorSightGeometry() {
    }

    static float[] iron(GunDef gun) {
        return offset(gun, ModelAnchors.lineFrame(gun.anchors().require("sight_rear"),
                gun.anchors().require("sight_front"), new Matrix4f()));
    }

    static float[] mounted(GunDef gun, ModelAnchors sightModel, Matrix4fc mount) {
        return offset(gun, new Matrix4f(mount).mul(sightModel.require("sight_eye")));
    }

    /** Bore's closest point to the eye in the sight's own right/up frame, mm. */
    static float[] offset(GunDef gun, Matrix4fc sight) {
        Vector3f eye = sight.getTranslation(new Vector3f());
        Vector3f breech = gun.anchors().point("socket_breech");
        Vector3f bore = gun.anchors().point("socket_muzzle").sub(breech).normalize();
        float along = new Vector3f(eye).sub(breech).dot(bore);
        Vector3f nearest = new Vector3f(breech).fma(along, bore).sub(eye);
        Vector3f right = sight.transformDirection(new Vector3f(1, 0, 0)).normalize();
        Vector3f up = sight.transformDirection(new Vector3f(0, 1, 0)).normalize();
        float mm = 1000 * gun.metresPerUnit();
        return new float[]{nearest.dot(right) * mm, nearest.dot(up) * mm};
    }

    /** MountRender's frame construction, shared with the common-side zeroing path. */
    static Matrix4f mount(GunDef gun, ModelAnchors parent, Matrix4fc inherited, GunDef.SlotDef sd,
                          @Nullable GunDef.Placement pl, Mount fitted, @Nullable ModelAnchors attachment,
                          boolean top) {
        Matrix4f f = new Matrix4f(inherited);
        String node = pl != null && pl.node() != null ? pl.node() : sd.node();
        Matrix4f on = node == null ? null : parent.frame(node);
        if (top && sd.rail() != null) {
            GunDef.Rail rail = gun.rails().get(sd.rail());
            Vector3f start = parent.point(rail.start());
            Vector3f end = parent.point(rail.end());
            start.lerp(end, Math.min(fitted.notch() * GunDef.Rail.PITCH_MM / rail.length(), 1));
            if (on != null) {
                f.mul(on.setTranslation(start));
            } else {
                f.translate(start);
            }
        } else if (on != null) {
            f.mul(on);
        }
        mw(f, sd.transform());
        if (pl != null) {
            mw(f, pl.transform());
        }
        if (attachment != null && attachment.has("mount_base")) {
            f.mul(attachment.require("mount_base").invertAffine());
        }
        return f;
    }

    private static void mw(Matrix4f m, Transform t) {
        m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY((float) Math.toRadians(t.rotate().y()))
                .rotateX((float) Math.toRadians(t.rotate().x()))
                .rotateZ((float) Math.toRadians(t.rotate().z()));
    }
}
