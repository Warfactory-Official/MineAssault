package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;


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
            Matrix4f attachedMuzzle = Muzzles.effectiveMuzzle(gun, state.attachments(), new Matrix4f());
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

    /** Roll of an eye frame about the gun's line of sight, deg clockwise from behind; below 1e-3 deg => 0. */
    static float cant(Matrix4fc eye) {
        float deg = (float) -Math.toDegrees(Math.atan2(eye.m01(), eye.m00()));
        return Math.abs(deg) < 1e-3F ? 0 : deg;
    }
}
