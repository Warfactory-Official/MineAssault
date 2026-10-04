package com.wf.mineassault.client.anim;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.pack.def.MotionDef;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Binds metric weapon motion and viewmodel-space hand goals onto target frame sockets. */
public final class MotionBinding {
    private static final float SAMPLE_HZ = 30;

    private MotionBinding() { }

    public static GltfAnimation bind(MotionDef definition, MotionRig motionRig, GemRenderGltfModel motionModel,
                                     MotionTargetRig targetRig, GemRenderGltfModel targetModel,
                                     float targetMetresPerUnit) {
        if (!(targetMetresPerUnit > 0) || !Float.isFinite(targetMetresPerUnit)) {
            throw new IllegalArgumentException("target model metres per unit must be positive and finite");
        }
        GltfAnimation sourceClip = motionModel.animations().get(definition.clip());
        if (sourceClip == null) throw new IllegalArgumentException("motion clip " + definition.clip() + " missing");
        NodeTable targetTable = targetModel.layout().nodeTable();
        float clipDuration = definition.end() - definition.start();
        int samples = Math.max(2, (int) Math.ceil(clipDuration * SAMPLE_HZ) + 1);
        float[] sampleTimes = new float[samples];
        for (int i = 0; i < samples; i++) {
            sampleTimes[i] = definition.start() + clipDuration * i / (samples - 1);
        }

        Matrix4f[] sourcePalette = motionModel.newPalette();
        float[] sourceMorphs = motionModel.morphs().isEmpty() ? null : new float[motionModel.morphs().blockFloats()];
        GltfPose.Scratch sourceScratch = new GltfPose.Scratch();
        Matrix4f sourceRestInv = new Matrix4f();
        Matrix4f delta = new Matrix4f();
        Matrix4f targetPose = new Matrix4f();
        var targetWeapon = targetRig.get(MotionChannel.WEAPON);
        if (targetWeapon == null) throw new IllegalArgumentException("target has no motion channel weapon");
        Matrix4f parentReference = new Matrix4f();
        Matrix4f convertedDelta = new Matrix4f();
        Vector3f translation = new Vector3f();
        Vector3f scale = new Vector3f();
        Quaternionf rotation = new Quaternionf();
        float targetUnitsPerMeter = 1F / targetMetresPerUnit;
        List<PoseDriver> drivers = new ArrayList<>(MotionChannel.values().length);

        if (motionRig.channels().get(MotionChannel.WEAPON) == null) {
            throw new IllegalArgumentException("motion has no weapon channel");
        }
        for (MotionChannel channel : MotionChannel.values()) {
            var sourceNode = motionRig.channels().get(channel);
            var targetNode = targetRig.get(channel);
            if (sourceNode == null && targetNode == null) continue;
            if (sourceNode == null) continue;
            if (targetNode == null) throw new IllegalArgumentException("target has no motion channel " + channel.key());
            int sourceSlot = sourceNode.nodeSlot();
            int targetSlot = targetNode.nodeSlot();
            if (!targetTable.isPosable(targetSlot)) {
                throw new IllegalArgumentException("target motion channel " + channel.key() + " is not TRS-posable");
            }
            sourceNode.referenceTransform().invertAffine(sourceRestInv);
            Matrix4f targetReference = targetNode.referenceTransform();

            float[][] values = new float[samples][10];
            int parentSlot = targetNode.parentSlot();
            if (parentSlot < 0) parentReference.identity();
            else targetReference.mul(new Matrix4f(targetNode.localTransform()).invertAffine(), parentReference);
            for (int i = 0; i < samples; i++) {
                float clipTime = sampleTimes[i];
                GltfPose.evaluate(motionModel.layout(), sourceClip, clipTime, sourcePalette,
                        motionModel.morphs(), sourceMorphs, sourceScratch);
                delta.set(sourceRestInv).mul(sourcePalette[sourceSlot]);
                // Motion deltas are already normalized to MineAssault's canonical axes.
                // Convert the desired world pose through this target's actual parent
                // frame, including nested TACZ hand-controller nodes.
                retargetModelDelta(targetReference, parentReference, delta, targetUnitsPerMeter, targetPose,
                        convertedDelta);
                targetPose.getTranslation(translation);
                targetPose.getUnnormalizedRotation(rotation).normalize();
                targetPose.getScale(scale);
                float[] row = values[i];
                row[0] = translation.x; row[1] = translation.y; row[2] = translation.z;
                row[3] = rotation.x; row[4] = rotation.y; row[5] = rotation.z; row[6] = rotation.w;
                row[7] = scale.x; row[8] = scale.y; row[9] = scale.z;
            }
            drivers.add(new Track(sampleTimes, values, targetSlot * NodeTable.TRS_STRIDE));
        }
        return new GltfAnimation(definition.clipKey(), drivers, definition.end());
    }

    static Matrix4f retargetModelDelta(Matrix4fc targetReference, Matrix4fc targetParentReference,
                                       Matrix4fc modelSpaceDelta, float targetUnitsPerMeter, Matrix4f out,
                                       Matrix4f deltaScratch) {
        deltaScratch.set(modelSpaceDelta);
        deltaScratch.setTranslation(deltaScratch.getTranslation(new Vector3f()).mul(targetUnitsPerMeter));
        return out.set(targetParentReference).invertAffine().mul(deltaScratch).mul(targetReference);
    }

    static final class Track implements PoseDriver {
        private final float[] times;
        private final float[][] values;
        private final int offset;
        private final Quaternionf a = new Quaternionf();
        private final Quaternionf b = new Quaternionf();
        private final Quaternionf q = new Quaternionf();

        Track(float[] times, float[][] values, int offset) {
            this.times = times;
            this.values = values;
            this.offset = offset;
        }

        @Override
        public void apply(float timeSeconds, float[] scratch) {
            float t = Math.max(0, Math.min(times[times.length - 1], timeSeconds));
            int hi = 1;
            while (hi < times.length - 1 && times[hi] < t) hi++;
            int lo = hi - 1;
            float span = times[hi] - times[lo];
            float f = span <= 0 ? 0 : (t - times[lo]) / span;
            float[] x = values[lo], y = values[hi];
            for (int k = 0; k < 3; k++) {
                scratch[offset + k] = x[k] + (y[k] - x[k]) * f;
                scratch[offset + NodeTable.SCALE + k] = x[7 + k] + (y[7 + k] - x[7 + k]) * f;
            }
            a.set(x[3], x[4], x[5], x[6]);
            b.set(y[3], y[4], y[5], y[6]);
            a.slerp(b, f, q);
            scratch[offset + NodeTable.ROTATION] = q.x;
            scratch[offset + NodeTable.ROTATION + 1] = q.y;
            scratch[offset + NodeTable.ROTATION + 2] = q.z;
            scratch[offset + NodeTable.ROTATION + 3] = q.w;
        }

        @Override public float cycleSeconds() { return times[times.length - 1]; }
        @Override public int offset() { return offset; }
    }
}
