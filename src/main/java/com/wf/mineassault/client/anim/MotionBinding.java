package com.wf.mineassault.client.anim;

import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseChannel;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.RigNode;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.def.MotionDef;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Contact-relative retarget. Gun: source pivot motion replayed about the target {@code grip_right} contact. Hands: source
 * goal in the moving pivot frame + {@code sum w_k (K'_k - K_k)}, {@code w_k ~ 1/d_k^4} over source contacts {@code K_k};
 * hand rotation {@code q_src * nlerp_g(w_g, q_g^-1 q'_g)} over grip contacts (hand frames): hand-local grip offset, so
 * the hand turns in the gun frame exactly as authored.
 * Sampled at the source keys: resampling between keys distorts fast turns (0.6 deg measured at 60 Hz on 24 fps keys).
 */
public final class MotionBinding {
    private static final float WEIGHT_EPSILON = 1e-12F;
    /** Contacts whose frames are hand frames (+Y forearm -> fist, vanilla arm cube axes). */
    public static final java.util.Set<RigRole> HAND_ORIENTED = java.util.EnumSet.of(RigRole.GRIP_RIGHT,
            RigRole.GRIP_LEFT);

    private MotionBinding() { }

    /** Target contacts relative to the target pivot, metres; base = target palette the motion starts from. */
    public static Map<RigRole, Vector3f> targetContacts(MotionRig source, SemanticRig semantic, NodeTable table,
                                                        Matrix4f[] base, float targetMetresPerUnit) {
        Vector3f pivot = base[contactSlot(semantic, table, MotionRig.PIVOT)].getTranslation(new Vector3f());
        EnumMap<RigRole, Vector3f> result = new EnumMap<>(RigRole.class);
        for (RigRole role : source.contacts().keySet()) {
            result.put(role, base[contactSlot(semantic, table, role)].getTranslation(new Vector3f())
                    .sub(pivot).mul(targetMetresPerUnit));
        }
        return result;
    }

    private static int contactSlot(SemanticRig semantic, NodeTable table, RigRole role) {
        RigNode node = semantic.get(role);
        if (node == null) throw new IllegalArgumentException("target has no motion contact " + role.key());
        int slot = table.slotOfName(node.gltfNodeName());
        if (slot < 0) throw new IllegalArgumentException("target contact node " + node.gltfNodeName() + " missing");
        return slot;
    }

    public static GltfAnimation bind(MotionDef definition, MotionRig motionRig, GltfPaletteLayout motionLayout,
                                     GltfAnimation sourceClip, MotionTargetRig targetRig,
                                     SemanticRig semantic, NodeTable targetTable, Matrix4f[] base,
                                     float targetMetresPerUnit) {
        if (!(targetMetresPerUnit > 0) || !Float.isFinite(targetMetresPerUnit)) {
            throw new IllegalArgumentException("target model metres per unit must be positive and finite");
        }
        RigNode targetWeapon = targetRig.get(MotionChannel.WEAPON);
        int weaponSlot = targetTable.slotOfName(targetWeapon.gltfNodeName());
        if (weaponSlot < 0 || !targetTable.isPosable(weaponSlot)) {
            throw new IllegalArgumentException("target motion weapon frame is not TRS-posable");
        }
        Map<RigRole, Vector3f> targetContacts = targetContacts(motionRig, semantic, targetTable, base,
                targetMetresPerUnit);
        int contactCount = targetContacts.size();
        Vector3f[] sourceK = new Vector3f[contactCount];
        Vector3f[] shift = new Vector3f[contactCount];
        Quaternionf[] gripOffset = new Quaternionf[contactCount];
        int k = 0;
        for (var entry : targetContacts.entrySet()) {
            Matrix4f source = motionRig.contacts().get(entry.getKey()).localTransform();
            sourceK[k] = source.getTranslation(new Vector3f());
            shift[k] = new Vector3f(entry.getValue()).sub(sourceK[k]);
            if (HAND_ORIENTED.contains(entry.getKey())) {
                Quaternionf target = base[contactSlot(semantic, targetTable, entry.getKey())]
                        .getUnnormalizedRotation(new Quaternionf()).normalize();
                gripOffset[k] = source.getUnnormalizedRotation(new Quaternionf()).normalize().conjugate().mul(target);
            }
            k++;
        }
        float[] weights = new float[contactCount];
        Quaternionf offset = new Quaternionf();
        Quaternionf rotation = new Quaternionf();
        float unitsPerMetre = 1F / targetMetresPerUnit;
        Matrix4f pivot = new Matrix4f().translation(base[contactSlot(semantic, targetTable,
                MotionRig.PIVOT)].getTranslation(new Vector3f()));
        Matrix4f pivotInverse = pivot.invertAffine(new Matrix4f());
        int parent = targetTable.parentSlots()[weaponSlot];
        Matrix4f parentInverse = parent < 0 ? new Matrix4f() : base[parent].invertAffine(new Matrix4f());

        NodeTable sourceTable = motionLayout.nodeTable();
        int sourceWeapon = sourceTable.slotOfName(motionRig.require(MotionChannel.WEAPON).gltfNodeName());
        List<MotionChannel> hands = new ArrayList<>(2);
        List<Integer> sourceHands = new ArrayList<>(2);
        for (MotionChannel channel : new MotionChannel[]{MotionChannel.HAND_RIGHT, MotionChannel.HAND_LEFT}) {
            if (!motionRig.channels().containsKey(channel)) continue;
            RigNode target = targetRig.get(channel);
            if (target == null) throw new IllegalArgumentException("target has no motion channel " + channel.key());
            if (!targetTable.isPosable(targetTable.slotOfName(target.gltfNodeName()))) {
                throw new IllegalArgumentException("target motion channel " + channel.key() + " is not TRS-posable");
            }
            hands.add(channel);
            sourceHands.add(sourceTable.slotOfName(motionRig.require(channel).gltfNodeName()));
        }

        List<MotionChannel> parts = new ArrayList<>(1);
        List<Integer> sourceParts = new ArrayList<>(1);
        List<Integer> targetParts = new ArrayList<>(1);
        List<Integer> partRests = new ArrayList<>(1);
        for (MotionChannel channel : motionRig.channels().keySet()) {
            if (channel.part() == null) continue;
            int slot = contactSlot(semantic, targetTable, channel.part());
            if (!targetTable.isPosable(slot)) {
                throw new IllegalArgumentException("target part " + channel.part().key() + " is not TRS-posable");
            }
            int rest = contactSlot(semantic, targetTable, channel.origin());
            if (targetTable.parentSlots()[rest] != targetTable.parentSlots()[slot]) {
                throw new IllegalArgumentException("target part " + channel.part().key() + " and its rest "
                        + channel.origin().key() + " need one parent");
            }
            parts.add(channel);
            sourceParts.add(sourceTable.slotOfName(motionRig.require(channel).gltfNodeName()));
            targetParts.add(slot);
            partRests.add(rest);
        }
        Matrix4f weaponBaseInverse = base[weaponSlot].invertAffine(new Matrix4f());

        float[] times = keyTimes(sourceClip, definition.start(), definition.clipEnd());
        int samples = times.length;
        float[][] weaponValues = new float[samples][];
        float[][][] handValues = new float[hands.size()][samples][];
        float[][][] partValues = new float[parts.size()][samples][];
        Matrix4f partDelta = new Matrix4f();
        Vector3f partOrigin = new Vector3f();
        Vector3f partScale = new Vector3f();
        Quaternionf[] partRotation = new Quaternionf[parts.size()];
        for (int c = 0; c < partRotation.length; c++) partRotation[c] = new Quaternionf();
        Matrix4f[] sourcePalette = new Matrix4f[motionLayout.size()];
        for (int i = 0; i < sourcePalette.length; i++) sourcePalette[i] = new Matrix4f();
        Matrix4f weaponInverse = new Matrix4f();
        Matrix4f motion = new Matrix4f();
        Matrix4f weaponModel = new Matrix4f();
        Matrix4f weaponModelInverse = new Matrix4f();
        Matrix4f hand = new Matrix4f();
        Matrix4f local = new Matrix4f();
        Vector3f h = new Vector3f();
        Vector3f displacement = new Vector3f();
        for (int i = 0; i < samples; i++) {
            float time = times[i];
            GltfPose.evaluate(motionLayout, sourceClip, time, sourcePalette);
            Matrix4f w = sourcePalette[sourceWeapon];
            motion.set(w);
            motion.setTranslation(w.getTranslation(h).mul(unitsPerMetre));
            weaponModel.set(pivot).mul(motion).mul(pivotInverse).mul(base[weaponSlot]);
            weaponValues[i] = trs(local.set(parentInverse).mul(weaponModel));
            weaponModel.invertAffine(weaponModelInverse);
            w.invertAffine(weaponInverse);
            for (int c = 0; c < hands.size(); c++) {
                hand.set(weaponInverse).mul(sourcePalette[sourceHands.get(c)]);
                hand.getTranslation(h);
                hand.getUnnormalizedRotation(rotation).normalize();
                contactWeights(h, sourceK, weights);
                contactDisplacement(weights, shift, displacement);
                gripOffset(weights, gripOffset, offset);
                hand.translationRotate(h.add(displacement).mul(unitsPerMetre), rotation.mul(offset));
                local.set(weaponModelInverse).mul(pivot).mul(motion).mul(hand);
                handValues[c][i] = trs(local);
            }
            for (int c = 0; c < parts.size(); c++) {
                // weapon-frame offset about the rest origin: parent^-1 W0 T(p) T(d) R T(-p) W0^-1 rest S, W0 = weapon at rest
                int rest = partRests.get(c);
                hand.set(weaponInverse).mul(sourcePalette[sourceParts.get(c)]);
                hand.getScale(partScale);
                // scale 0 (hidden) keys hold the last rotation
                if (partScale.x > WEIGHT_EPSILON) hand.getUnnormalizedRotation(partRotation[c]).normalize();
                local.set(weaponBaseInverse).mul(base[rest]).getTranslation(partOrigin);
                partDelta.translation(hand.getTranslation(h).mul(unitsPerMetre).add(partOrigin))
                        .rotate(partRotation[c]).translate(-partOrigin.x, -partOrigin.y, -partOrigin.z);
                int partParent = targetTable.parentSlots()[targetParts.get(c)];
                local.set(base[weaponSlot]).mul(partDelta).mul(weaponBaseInverse).mul(base[rest]);
                if (partParent >= 0) local.set(base[partParent].invertAffine(new Matrix4f()).mul(local));
                float[] trs = partValues[c][i] = trs(local);
                for (int a = 0; a < 3; a++) trs[7 + a] *= partScale.get(a);
            }
        }
        List<PoseDriver> drivers = new ArrayList<>(1 + hands.size());
        // unkeyed source weapon (parts-only motion, e.g. fire) => gun left to the base: fire overlays driven nodes
        if (sourceClip.drivers().stream().anyMatch(d -> sourceTable.slotOfOffset(d.offset()) == sourceWeapon)) {
            drivers.add(new Track(times, weaponValues, weaponSlot * NodeTable.TRS_STRIDE));
        }
        for (int c = 0; c < hands.size(); c++) {
            int slot = targetTable.slotOfName(targetRig.get(hands.get(c)).gltfNodeName());
            drivers.add(new Track(times, handValues[c], slot * NodeTable.TRS_STRIDE));
        }
        for (int c = 0; c < parts.size(); c++) {
            drivers.add(new Track(times, partValues[c], targetParts.get(c) * NodeTable.TRS_STRIDE));
        }
        return new GltfAnimation(definition.clipKey(), drivers, definition.clipEnd());
    }

    /** Clip key times strictly inside {@code [start, end]} (1e-4 s), plus both ends. */
    static float[] keyTimes(GltfAnimation clip, float start, float end) {
        java.util.TreeSet<Float> keys = new java.util.TreeSet<>(List.of(start, end));
        for (PoseDriver driver : clip.drivers()) {
            float[] times = switch (driver) {
                case PoseChannel channel -> channel.channel().getKeys();
                case Track track -> track.times;
                default -> throw new IllegalArgumentException("motion clip driver " + driver + " has no keys");
            };
            for (float time : times) if (time > start + 1e-4F && time < end - 1e-4F) keys.add(time);
        }
        float[] result = new float[keys.size()];
        int i = 0;
        for (float key : keys) result[i++] = key;
        return result;
    }

    /** Normalized {@code w_k ~ 1/|h - K_k|^4}: a hand on a contact weighs that contact alone. */
    static float[] contactWeights(Vector3f h, Vector3f[] contacts, float[] out) {
        float total = 0;
        for (int k = 0; k < contacts.length; k++) {
            float d2 = h.distanceSquared(contacts[k]);
            out[k] = 1F / (d2 * d2 + WEIGHT_EPSILON);
            total += out[k];
        }
        for (int k = 0; k < contacts.length; k++) out[k] /= total;
        return out;
    }

    static Vector3f contactDisplacement(float[] weights, Vector3f[] shift, Vector3f out) {
        out.zero();
        for (int k = 0; k < shift.length; k++) out.fma(weights[k], shift[k]);
        return out;
    }

    /** Weighted nlerp of the grip offsets, renormalized over hand-oriented contacts; none => identity. */
    static Quaternionf gripOffset(float[] weights, Quaternionf[] offsets, Quaternionf out) {
        out.set(0, 0, 0, 0);
        Quaternionf first = null;
        for (int k = 0; k < offsets.length; k++) {
            Quaternionf q = offsets[k];
            if (q == null) continue;
            if (first == null) first = q;
            float w = q.dot(first) < 0 ? -weights[k] : weights[k];
            out.set(out.x + w * q.x, out.y + w * q.y, out.z + w * q.z, out.w + w * q.w);
        }
        return first == null ? out.identity() : out.normalize();
    }

    private static float[] trs(Matrix4fc m) {
        Vector3f t = m.getTranslation(new Vector3f());
        Quaternionf r = m.getUnnormalizedRotation(new Quaternionf()).normalize();
        Vector3f s = m.getScale(new Vector3f());
        return new float[]{t.x, t.y, t.z, r.x, r.y, r.z, r.w, s.x, s.y, s.z};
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
            float t = Math.max(times[0], Math.min(times[times.length - 1], timeSeconds));
            int found = Arrays.binarySearch(times, t);
            int hi = Math.max(1, Math.min(times.length - 1, found >= 0 ? found : -found - 1));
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
