package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Sight-to-bore geometry from canonical semantic frames plus name-based migration support for legacy assets. */
final class AnchorSightGeometry {
    private AnchorSightGeometry() {
    }

    static float[] iron(GunDef gun) {
        return iron(gun, null);
    }

    static float[] iron(GunDef gun, @Nullable GunState state) {
        if (gun.semanticRig() != null && gun.semanticRig().has(RigRole.SIGHT_REAR)
                && gun.semanticRig().has(RigRole.SIGHT_FRONT)) {
            return offset(gun, ModelAnchors.lineFrame(gun.semanticRig().require(RigRole.SIGHT_REAR).referenceTransform(),
                    gun.semanticRig().require(RigRole.SIGHT_FRONT).referenceTransform(), new Matrix4f()), state);
        }
        if (gun.anchors() != null && gun.anchors().has("sight_rear") && gun.anchors().has("sight_front")) {
            return offset(gun, ModelAnchors.lineFrame(gun.anchors().require("sight_rear"),
                    gun.anchors().require("sight_front"), new Matrix4f()), state);
        }
        return new float[]{0, -gun.ads().heightOverBore()};
    }

    /** @deprecated Name-based optic eye lookup remains for unannotated legacy models. */
    @Deprecated(forRemoval = false)
    static float[] mounted(GunDef gun, ModelAnchors sightModel, Matrix4fc mount) {
        return offset(gun, new Matrix4f(mount).mul(sightModel.require("sight_eye")));
    }

    static float[] mounted(GunDef gun, GunState state, Matrix4fc eye, Matrix4fc mount) {
        return offset(gun, new Matrix4f(mount).mul(eye), state);
    }

    static float[] mounted(GunDef gun, Matrix4fc eye, Matrix4fc mount) {
        return offset(gun, new Matrix4f(mount).mul(eye));
    }

    static float[] offset(GunDef gun, Matrix4fc sight, @Nullable GunState state) {
        return offset(gun, sight, state, new Matrix4f());
    }

    /** Bore's closest point to the eye in the sight's own right/up frame, mm. */
    static float[] offset(GunDef gun, Matrix4fc sight) {
        return offset(gun, sight, null);
    }

    private static float[] offset(GunDef gun, Matrix4fc sight, @Nullable GunState state, Matrix4f effectiveMuzzle) {
        Vector3f eye = sight.getTranslation(new Vector3f());
        Vector3f breech = gun.semanticRig() == null ? gun.anchors().point("socket_breech")
                : gun.semanticRig().require(RigRole.BREECH).referenceTransform().getTranslation(new Vector3f());
        Vector3f muzzle = gun.semanticRig() == null ? gun.anchors().point("socket_muzzle")
                : gun.semanticRig().require(RigRole.MUZZLE).referenceTransform().getTranslation(new Vector3f());
        if (state != null && gun.semanticRig() != null) {
            Matrix4f attachedMuzzle = SemanticMount.effectiveMuzzle(gun, state.attachments(), effectiveMuzzle);
            if (attachedMuzzle != null) muzzle = attachedMuzzle.getTranslation(new Vector3f());
        }
        Vector3f bore = muzzle.sub(breech).normalize();
        float along = new Vector3f(eye).sub(breech).dot(bore);
        Vector3f nearest = new Vector3f(breech).fma(along, bore).sub(eye);
        Vector3f right = sight.transformDirection(new Vector3f(1, 0, 0)).normalize();
        Vector3f up = sight.transformDirection(new Vector3f(0, 1, 0)).normalize();
        float mm = 1000 * gun.metresPerUnit();
        return new float[]{nearest.dot(right) * mm, nearest.dot(up) * mm};
    }

    /** TODO(stage 11): remove this node/name transform after remaining legacy attachments use semantic interfaces. */
    static Matrix4f mount(GunDef gun, ModelAnchors parent, Matrix4fc inherited, GunDef.SlotDef sd,
                          @Nullable GunDef.Placement pl, Mount fitted, boolean top) {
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
        Matrix4f mountFrame = fitted.def().mountFrame();
        if (mountFrame != null) {
            f.mul(mountFrame.invertAffine());
        }
        return f;
    }

    /** Common-side mount transform using semantic socket/rail and attachment MOUNT frames when available. */
    static Matrix4f mount(GunDef gun, @Nullable SemanticRig parentSemantic, float parentMetresPerUnit,
                          Matrix4fc inherited, GunDef.SlotDef slotDef, Slot slot, Mount fitted,
                          @Nullable SemanticRig attachmentSemantic, @Nullable ModelAnchors parent,
                          @Nullable ModelAnchors attachment, @Nullable GunDef.Placement placement, boolean top,
                          boolean magnifierUp) {
        if (parentSemantic == null) {
            // TODO(stage 11): remove this name/offset-based branch after all supported parents have semantic sockets.
            Matrix4f legacy = mount(gun, parent, inherited, slotDef, placement, fitted, top);
            if (legacy != null && fitted.def().magnifier() != null && !magnifierUp) {
                mw(legacy, fitted.def().magnifier().folded());
            }
            return legacy;
        }
        Matrix4f frame = new Matrix4f(inherited);
        if (slotDef.rail() != null) {
            SemanticInterface rail = parentSemantic.interfaceById(slotDef.rail());
            if (rail == null) throw new IllegalStateException("missing semantic rail " + slotDef.rail());
            frame.mul(SemanticMount.railFrame(rail, fitted.notch() * GunDef.Rail.PITCH_MM,
                    parentMetresPerUnit, new Matrix4f()));
        } else {
            Matrix4f socket = SemanticMount.socket(parentSemantic, slot.key());
            if (socket == null) throw new IllegalStateException("missing mount_socket " + slot.key());
            frame.mul(socket);
        }
        Matrix4f mount = attachmentSemantic != null && attachmentSemantic.has(RigRole.MOUNT)
                ? attachmentSemantic.require(RigRole.MOUNT).referenceTransform()
                : attachment == null ? null : attachment.frame("mount_base");
        if (mount == null) throw new IllegalStateException("attachment has no semantic MOUNT frame");
        frame.set(SemanticMount.attach(frame, mount, new Matrix4f(), new Matrix4f()));
        if (fitted.def().magnifier() != null && !magnifierUp) {
            mw(frame, fitted.def().magnifier().folded());
        }
        return frame;
    }

    private static void mw(Matrix4f m, Transform t) {
        m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY((float) Math.toRadians(t.rotate().y()))
                .rotateX((float) Math.toRadians(t.rotate().x()))
                .rotateZ((float) Math.toRadians(t.rotate().z()));
    }
}
