package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.List;
import java.util.Map;

/** Frame of a mounted attachment down a {@link Tree} path; the one place the socket/rail -> MOUNT chain is composed. */
public final class MountChain {
    private MountChain() {
    }

    /** Mount at {@code path}: its model -> gun model space, rest. */
    public static Matrix4f frame(GunDef gun, GunState s, List<Slot> path) {
        return frame(gun, s.attachments(), s.magnifier(), path);
    }

    /** {@code magnifierUp} false folds a fitted magnifier on the chain. */
    public static Matrix4f frame(GunDef gun, Map<Slot, Mount> tree, boolean magnifierUp, List<Slot> path) {
        Matrix4f frame = new Matrix4f();
        SemanticRig rig = gun.semanticRig();
        float mpu = gun.metresPerUnit();
        Map<Slot, GunDef.SlotDef> defs = gun.slots();
        Map<Slot, Mount> level = tree;
        for (Slot slot : path) {
            Mount m = level.get(slot);
            frame = step(rig, mpu, frame, defs.get(slot), slot, m, magnifierUp);
            rig = m.def().semanticRig();
            mpu = m.def().metresPerUnit(mpu);
            defs = m.def().slots();
            level = m.children();
        }
        return frame;
    }

    /** Rig of the mount at {@code path} (empty: the gun). */
    public static SemanticRig rig(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        return path.isEmpty() ? gun.semanticRig() : Tree.mount(tree, path).def().semanticRig();
    }

    /** Attachment model -> gun model space: parent socket or rail notch x attachment MOUNT; magnifier folded. */
    public static Matrix4f step(SemanticRig parent, float parentMetresPerUnit, Matrix4fc inherited,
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
        if (fitted.def().magnifier() != null && !fitted.def().magnifierHinged() && !magnifierUp) {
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
