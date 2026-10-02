package com.wf.mineassault.attach;

import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Common-side physical geometry for the selected sight and the gun's bore/contact frames. */
public record SightGeometry(Sights.Sight selection, @Nullable Matrix4f eye, @Nullable Matrix4f lens,
                            @Nullable Matrix4f breech, @Nullable Matrix4f muzzle,
                            @Nullable Matrix4f cheek, @Nullable Matrix4f butt) {
    public SightGeometry {
        eye = copy(eye);
        lens = copy(lens);
        breech = copy(breech);
        muzzle = copy(muzzle);
        cheek = copy(cheek);
        butt = copy(butt);
    }

    @Override public Matrix4f eye() { return copy(eye); }
    @Override public Matrix4f lens() { return copy(lens); }
    @Override public Matrix4f breech() { return copy(breech); }
    @Override public Matrix4f muzzle() { return copy(muzzle); }
    @Override public Matrix4f cheek() { return copy(cheek); }
    @Override public Matrix4f butt() { return copy(butt); }

    public float zeroRange() { return selection.zeroRange(); }

    /** Resolve all shot-relevant and contact frames from the active fitted sight and gun rig. */
    public static SightGeometry active(GunDef gun, GunState state) {
        Sights.Sight selected = Sights.selected(gun, state);
        var rig = gun.semanticRig();
        Matrix4f breech = rig == null ? named(gun.anchors(), "socket_breech") : role(rig, RigRole.BREECH);
        Matrix4f muzzle = rig == null ? named(gun.anchors(), "socket_muzzle") : role(rig, RigRole.MUZZLE);
        if (rig != null) {
            Matrix4f attachmentMuzzle = SemanticMount.effectiveMuzzle(gun, state.attachments(), new Matrix4f());
            if (attachmentMuzzle != null) muzzle = attachmentMuzzle;
        }
        Matrix4f cheek = rig == null ? named(gun.anchors(), "socket_cheek") : role(rig, RigRole.CHEEK);
        Matrix4f butt = rig == null ? named(gun.anchors(), "socket_butt") : role(rig, RigRole.BUTT);
        return new SightGeometry(selected, selected.eyeFrame(), selected.lensFrame(), breech, muzzle, cheek, butt);
    }

    /** Bore direction in gun reference space, null when the model remains on the legacy path. */
    @Nullable public Vector3f boreDirection() {
        if (breech == null || muzzle == null) return null;
        return muzzle.getTranslation(new Vector3f()).sub(breech.getTranslation(new Vector3f())).normalize();
    }

    private static Matrix4f role(com.wf.mineassault.anim.SemanticRig rig, RigRole role) {
        var node = rig.get(role);
        return node == null ? null : node.referenceTransform();
    }

    private static Matrix4f named(@Nullable ModelAnchors anchors, String name) {
        return anchors == null ? null : anchors.frame(name);
    }

    private static Matrix4f copy(@Nullable Matrix4f matrix) {
        return matrix == null ? null : new Matrix4f(matrix);
    }
}
