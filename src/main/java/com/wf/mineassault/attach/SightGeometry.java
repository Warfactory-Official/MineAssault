package com.wf.mineassault.attach;

import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/**
 * Common-side physical geometry for the selected sight and the gun's bore/contact frames. {@code ladder}: gun irons'
 * {@code ads.ladder} round, else null; {@code ladderWeapon}: its barrel. Selected {@link Underbarrel}: its {@code ads}
 * zeros ({@link Mount#zero}) + ladder on the host's sight line.
 */
public record SightGeometry(Sights.Sight selection, Matrix4f eye, @Nullable Matrix4f lens,
                            Matrix4f breech, Matrix4f muzzle,
                            @Nullable Matrix4f cheek, @Nullable Matrix4f butt,
                            @Nullable ResourceLocation ladder, @Nullable GunDef ladderWeapon) {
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
        ResourceLocation ladder = selected.path() == null ? gun.ads().ladder() : null;
        GunDef ladderWeapon = gun;
        List<Slot> under = Underbarrel.selected(state);
        if (under != null) {
            Mount m = Tree.mount(state.attachments(), under);
            ladderWeapon = m.def().weapon();
            GunDef.Ads ads = ladderWeapon.ads();
            selected = selected.rezeroed(ads.zeros(), m.zero());
            ladder = ads.ladder();
        }
        SemanticRig rig = gun.semanticRig();
        Matrix4f muzzle = SemanticMount.effectiveMuzzle(gun, state.attachments(), new Matrix4f());
        return new SightGeometry(selected, selected.eyeFrame(), selected.lensFrame(), role(rig, RigRole.BREECH),
                muzzle != null ? muzzle : role(rig, RigRole.MUZZLE), role(rig, RigRole.CHEEK), role(rig, RigRole.BUTT),
                ladder, ladder == null ? null : ladderWeapon);
    }

    public Vector3f boreDirection() {
        return muzzle.getTranslation(new Vector3f()).sub(breech.getTranslation(new Vector3f())).normalize();
    }

    @Nullable
    private static Matrix4f role(SemanticRig rig, RigRole role) {
        var node = rig.get(role);
        return node == null ? null : node.referenceTransform();
    }

    private static Matrix4f copy(@Nullable Matrix4f matrix) {
        return matrix == null ? null : new Matrix4f(matrix);
    }
}
