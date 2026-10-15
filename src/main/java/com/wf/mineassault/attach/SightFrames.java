package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;

/** Sight-to-bore geometry from semantic frames. */
final class SightFrames {
    private SightFrames() {
    }

    static float[] iron(GunDef gun) {
        return iron(gun, null);
    }

    static float[] iron(GunDef gun, @Nullable GunState state) {
        return offset(gun, Sights.ironLine(gun), state);
    }

    /** Bore's closest point to the eye in the sight's own right/up frame, mm. */
    static float[] offset(GunDef gun, Matrix4fc sight) {
        return offset(gun, sight, null);
    }

    static float[] offset(GunDef gun, Matrix4fc sight, @Nullable GunState state) {
        Vector3f eye = sight.getTranslation(new Vector3f());
        Vector3f breech = gun.semanticRig().require(RigRole.BREECH).referenceTransform().getTranslation(new Vector3f());
        Vector3f muzzle = gun.semanticRig().require(RigRole.MUZZLE).referenceTransform().getTranslation(new Vector3f());
        if (state != null) {
            Matrix4f attachedMuzzle = SemanticMount.effectiveMuzzle(gun, state.attachments(), new Matrix4f());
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

    /** {@link #offset} for the bore through {@code muzzle} along its {@code -z}. */
    static float[] boreOffset(GunDef gun, Matrix4fc sight, Matrix4fc muzzle) {
        Vector3f eye = sight.getTranslation(new Vector3f());
        Vector3f exit = muzzle.getTranslation(new Vector3f());
        Vector3f bore = muzzle.transformDirection(new Vector3f(0, 0, -1)).normalize();
        Vector3f nearest = exit.fma(new Vector3f(eye).sub(exit).dot(bore), bore).sub(eye);
        Vector3f right = sight.transformDirection(new Vector3f(1, 0, 0)).normalize();
        Vector3f up = sight.transformDirection(new Vector3f(0, 1, 0)).normalize();
        float mm = 1000 * gun.metresPerUnit();
        return new float[]{nearest.dot(right) * mm, nearest.dot(up) * mm};
    }

    /** Mount at {@code path}: its model -> gun model space, rest. */
    static Matrix4f mount(GunDef gun, GunState s, List<Slot> path) {
        Matrix4f frame = new Matrix4f();
        SemanticRig rig = gun.semanticRig();
        float mpu = gun.metresPerUnit();
        Map<Slot, GunDef.SlotDef> defs = gun.slots();
        Map<Slot, Mount> level = s.attachments();
        for (Slot slot : path) {
            Mount m = level.get(slot);
            frame = mount(rig, mpu, frame, defs.get(slot), slot, m, s.magnifier());
            rig = m.def().semanticRig();
            mpu = m.def().metresPerUnit(mpu);
            defs = m.def().slots();
            level = m.children();
        }
        return frame;
    }

    /** Attachment model -> gun model space: parent socket or rail notch x attachment MOUNT; magnifier folded. */
    static Matrix4f mount(SemanticRig parent, float parentMetresPerUnit, Matrix4fc inherited,
                          GunDef.SlotDef slotDef, Slot slot, Mount fitted, boolean magnifierUp) {
        Matrix4f frame = new Matrix4f(inherited);
        if (slotDef.rail() != null) {
            SemanticInterface rail = parent.interfaceById(slotDef.rail());
            if (rail == null) throw new IllegalStateException("missing semantic rail " + slotDef.rail());
            frame.mul(SemanticMount.railFrame(rail, fitted.notch() * GunDef.Rail.PITCH_MM,
                    parentMetresPerUnit, new Matrix4f()));
        } else {
            Matrix4f socket = SemanticMount.socket(parent, slot.key());
            if (socket == null) throw new IllegalStateException("missing mount_socket " + slot.key());
            frame.mul(socket);
        }
        frame.set(SemanticMount.attach(frame, fitted.def().mountFrame(), parentMetresPerUnit,
                fitted.def().metresPerUnit(parentMetresPerUnit), new Matrix4f(), new Matrix4f()));
        if (fitted.def().magnifier() != null && !magnifierUp) {
            mw(frame, fitted.def().magnifier().folded());
        }
        return frame;
    }

    /** Roll of an eye frame about the gun's line of sight, deg clockwise from behind; below 1e-3 deg => 0. */
    static float cant(Matrix4fc eye) {
        float deg = (float) -Math.toDegrees(Math.atan2(eye.m01(), eye.m00()));
        return Math.abs(deg) < 1e-3F ? 0 : deg;
    }

    private static void mw(Matrix4f m, Transform t) {
        m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY((float) Math.toRadians(t.rotate().y()))
                .rotateX((float) Math.toRadians(t.rotate().x()))
                .rotateZ((float) Math.toRadians(t.rotate().z()));
    }
}
