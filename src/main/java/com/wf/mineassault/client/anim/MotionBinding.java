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
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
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
 * hand rotation {@code q_src * nlerp_k(w_k, q_k^-1 q'_k)}, grip contacts (hand frames) else identity: hand-local grip
 * offset, so the hand turns in the gun frame exactly as authored. Part {@link MotionChannel#grab()} contacts ride the
 * part's offset on both sides; {@link #pin} holds the working hand on them. Held keys (max {@code w_k >= }{@link #HELD}) keep that; free keys
 * ease displacement + offset in time between held runs: {@code 1/d^4} alone applies a contact's whole shift within the
 * last cm of approach => hand snap.
 * Sampled at the source keys: resampling between keys distorts fast turns (0.6 deg measured at 60 Hz on 24 fps keys).
 */
public final class MotionBinding {
    private static final float WEIGHT_EPSILON = 1e-12F;
    /** Dominant contact weight of a key holding that contact. */
    static final float HELD = 0.99F;
    /** Rider part still between keys: metres, radians. */
    static final float PIN_STILL = 1e-4F;
    static final float PIN_STILL_TURN = 1e-3F;
    /** Still gap (s) inside one rider run (bolt held up / back). */
    static final float PIN_GAP = 0.25F;
    /** Mean hand-rider distance (m) of a hand working the part. */
    static final float PIN_REACH = 0.12F;
    /** m/s: hand-rider offset change past which the hand has let go (spring-return handle flies on). */
    static final float PIN_SLIP = 0.6F;
    /** m/s: retarget shift change peak between held runs. */
    static final float EASE_SPEED = 1.5F;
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

    public static Bound bind(MotionDef definition, MotionRig motionRig, GltfPaletteLayout motionLayout,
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
        RigRole[] roles = new RigRole[contactCount];
        Vector3f[] sourceK = new Vector3f[contactCount];
        Vector3f[] shift = new Vector3f[contactCount];
        Quaternionf[] gripOffset = new Quaternionf[contactCount];
        int k = 0;
        for (var entry : targetContacts.entrySet()) {
            roles[k] = entry.getKey();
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
        Quaternionf rotation = new Quaternionf();
        float unitsPerMetre = 1F / targetMetresPerUnit;
        Vector3f pivotPosition = base[contactSlot(semantic, targetTable, MotionRig.PIVOT)].getTranslation(new Vector3f());
        Matrix4f pivot = new Matrix4f().translation(pivotPosition);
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

        // Poles never bind to a target node: unauthored by a motion, or by this target's gun model, keeps the static pole.
        List<MotionChannel> poles = new ArrayList<>(2);
        List<Integer> sourcePoles = new ArrayList<>(2);
        for (MotionChannel channel : new MotionChannel[]{MotionChannel.POLE_RIGHT, MotionChannel.POLE_LEFT}) {
            if (!motionRig.channels().containsKey(channel)) continue;
            poles.add(channel);
            sourcePoles.add(sourceTable.slotOfName(motionRig.require(channel).gltfNodeName()));
        }
        Matrix3f weaponBaseRotationInverse = new Matrix3f(base[weaponSlot]).invert();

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
        Matrix4f local = new Matrix4f();
        // target rest origins, weapon-local units
        Vector3f[] partOrigins = new Vector3f[parts.size()];
        for (int c = 0; c < parts.size(); c++) {
            partOrigins[c] = local.set(weaponBaseInverse).mul(base[partRests.get(c)]).getTranslation(new Vector3f());
        }
        // contacts riding a part: {contact index, part index}
        List<int[]> riders = new ArrayList<>(1);
        List<Vector3f> riderGrabs = new ArrayList<>(1);
        for (int c = 0; c < parts.size(); c++) {
            RigRole grab = parts.get(c).grab();
            if (grab == null || !targetContacts.containsKey(grab)) continue;
            riders.add(new int[]{List.of(roles).indexOf(grab), c});
            riderGrabs.add(weaponBaseInverse.transformPosition(
                    base[contactSlot(semantic, targetTable, grab)].getTranslation(new Vector3f())));
        }

        float[] times = keyTimes(sourceClip, definition.start(), definition.clipEnd());
        int samples = times.length;
        Matrix4f[] sourceWeapons = new Matrix4f[samples];
        Matrix4f[][] sourceHandFrames = new Matrix4f[hands.size()][samples];
        Vector3f[][] handPositions = new Vector3f[hands.size()][samples];
        float[][][] poleValues = new float[poles.size()][samples][];
        Vector3f[][] partT = new Vector3f[parts.size()][samples];
        Quaternionf[][] partR = new Quaternionf[parts.size()][samples];
        Vector3f[][] partS = new Vector3f[parts.size()][samples];
        Quaternionf[] partRotation = new Quaternionf[parts.size()];
        for (int c = 0; c < partRotation.length; c++) partRotation[c] = new Quaternionf();
        Matrix4f[] sourcePalette = new Matrix4f[motionLayout.size()];
        for (int i = 0; i < sourcePalette.length; i++) sourcePalette[i] = new Matrix4f();
        Matrix4f weaponInverse = new Matrix4f();
        Matrix4f hand = new Matrix4f();
        Vector3f h = new Vector3f();
        for (int i = 0; i < samples; i++) {
            GltfPose.evaluate(motionLayout, sourceClip, times[i], sourcePalette);
            sourceWeapons[i] = new Matrix4f(sourcePalette[sourceWeapon]);
            sourcePalette[sourceWeapon].invertAffine(weaponInverse);
            for (int c = 0; c < hands.size(); c++) {
                sourceHandFrames[c][i] = new Matrix4f(weaponInverse).mul(sourcePalette[sourceHands.get(c)]);
                handPositions[c][i] = sourceHandFrames[c][i].getTranslation(new Vector3f());
            }
            // weapon-local direction (frame-relative by construction, see tools/malib/motion.py), re-expressed in the
            // target weapon's base axes: motion/pivot rotation cancels against weaponModelInverse's, leaving base^-1.
            for (int c = 0; c < poles.size(); c++) {
                hand.set(weaponInverse).mul(sourcePalette[sourcePoles.get(c)]);
                hand.getTranslation(h);
                weaponBaseRotationInverse.transform(h);
                poleValues[c][i] = new float[]{h.x, h.y, h.z};
            }
            for (int c = 0; c < parts.size(); c++) {
                hand.set(weaponInverse).mul(sourcePalette[sourceParts.get(c)]);
                partS[c][i] = hand.getScale(new Vector3f());
                // scale 0 (hidden) keys hold the last rotation
                if (partS[c][i].x > WEIGHT_EPSILON) hand.getUnnormalizedRotation(partRotation[c]).normalize();
                partR[c][i] = new Quaternionf(partRotation[c]);
                partT[c][i] = hand.getTranslation(new Vector3f());
            }
        }

        // rider contact per key: source K(t) = O + d + R (K - O); target K'(t) the target part's same offset; hidden => rest
        Vector3f[][] riderSource = new Vector3f[riders.size()][samples];
        Vector3f[][] riderTarget = new Vector3f[riders.size()][samples];
        for (int r = 0; r < riders.size(); r++) {
            int contact = riders.get(r)[0], c = riders.get(r)[1];
            Vector3f origin = motionRig.origins().get(parts.get(c));
            for (int i = 0; i < samples; i++) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {  // hidden (round in the pouch / seated): static contact
                    riderSource[r][i] = sourceK[contact];
                    riderTarget[r][i] = targetContacts.get(roles[contact]);
                    continue;
                }
                riderSource[r][i] = new Vector3f(sourceK[contact]).sub(origin).rotate(partR[c][i]).add(origin)
                        .add(partT[c][i]);
                Vector3f moved = new Vector3f(riderGrabs.get(r)).sub(partOrigins[c]).rotate(partR[c][i])
                        .add(partOrigins[c]).fma(unitsPerMetre, partT[c][i]);
                riderTarget[r][i] = base[weaponSlot].transformPosition(moved).sub(pivotPosition)
                        .mul(targetMetresPerUnit);
            }
        }

        Vector3f[][] handShift = new Vector3f[hands.size()][samples];
        Quaternionf[][] handOffset = new Quaternionf[hands.size()][samples];
        boolean[][] held = new boolean[hands.size()][samples];
        Vector3f[] contactK = new Vector3f[contactCount];
        Vector3f[] contactShift = new Vector3f[contactCount];
        for (int c = 0; c < hands.size(); c++) {
            for (int i = 0; i < samples; i++) {
                System.arraycopy(sourceK, 0, contactK, 0, contactCount);
                System.arraycopy(shift, 0, contactShift, 0, contactCount);
                for (int r = 0; r < riders.size(); r++) {
                    int contact = riders.get(r)[0];
                    contactK[contact] = riderSource[r][i];
                    contactShift[contact] = new Vector3f(riderTarget[r][i]).sub(riderSource[r][i]);
                }
                contactWeights(handPositions[c][i], contactK, weights);
                float top = 0;
                for (float wk : weights) top = Math.max(top, wk);
                held[c][i] = top >= HELD;
                handShift[c][i] = contactDisplacement(weights, contactShift, new Vector3f());
                handOffset[c][i] = gripOffset(weights, gripOffset, new Quaternionf());
            }
        }
        List<int[][]> pins = new ArrayList<>(riders.size());
        for (int r = 0; r < riders.size(); r++) {
            int c = riders.get(r)[1];
            pins.add(pin(times, partT[c], partR[c], partS[c], riderSource[r], riderTarget[r], handPositions, handShift,
                    held));
        }
        for (int c = 0; c < hands.size(); c++) easeFree(times, held[c], handShift[c], handOffset[c]);
        // carried part, visible keys of a run before its pin: origin at the pinned hand's goal - its pin offset
        for (int r = 0; r < riders.size(); r++) {
            int c = riders.get(r)[1];
            if (parts.get(c).grab() != parts.get(c).origin()) continue;
            for (int[] run : pins.get(r)) {
                int side = run[0], from = run[1], start = run[2];
                Vector3f offset = new Vector3f(handPositions[side][start]).sub(riderSource[r][start]);
                for (int i = from; i < start; i++) {
                    if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                    Vector3f goal = new Vector3f(handPositions[side][i]).add(handShift[side][i]).sub(offset);
                    partT[c][i] = weaponBaseInverse.transformPosition(goal.mul(unitsPerMetre).add(pivotPosition))
                            .sub(partOrigins[c]).mul(targetMetresPerUnit);
                }
            }
        }

        float[][] weaponValues = new float[samples][];
        float[][][] handValues = new float[hands.size()][samples][];
        float[][][] partValues = new float[parts.size()][samples][];
        Matrix4f partDelta = new Matrix4f();
        Matrix4f motion = new Matrix4f();
        Matrix4f weaponModel = new Matrix4f();
        Matrix4f weaponModelInverse = new Matrix4f();
        for (int i = 0; i < samples; i++) {
            Matrix4f w = sourceWeapons[i];
            motion.set(w);
            motion.setTranslation(w.getTranslation(h).mul(unitsPerMetre));
            weaponModel.set(pivot).mul(motion).mul(pivotInverse).mul(base[weaponSlot]);
            weaponValues[i] = trs(local.set(parentInverse).mul(weaponModel));
            weaponModel.invertAffine(weaponModelInverse);
            for (int c = 0; c < hands.size(); c++) {
                hand.set(sourceHandFrames[c][i]);
                hand.getTranslation(h);
                hand.getUnnormalizedRotation(rotation).normalize();
                hand.translationRotate(h.add(handShift[c][i]).mul(unitsPerMetre), rotation.mul(handOffset[c][i]));
                local.set(weaponModelInverse).mul(pivot).mul(motion).mul(hand);
                handValues[c][i] = trs(local);
            }
            for (int c = 0; c < parts.size(); c++) {
                // weapon-frame offset about the rest origin: parent^-1 W0 T(p) T(d) R T(-p) W0^-1 rest S, W0 = weapon at rest
                int rest = partRests.get(c);
                Vector3f origin = partOrigins[c];
                partDelta.translation(new Vector3f(partT[c][i]).mul(unitsPerMetre).add(origin))
                        .rotate(partR[c][i]).translate(-origin.x, -origin.y, -origin.z);
                int partParent = targetTable.parentSlots()[targetParts.get(c)];
                local.set(base[weaponSlot]).mul(partDelta).mul(weaponBaseInverse).mul(base[rest]);
                if (partParent >= 0) local.set(base[partParent].invertAffine(new Matrix4f()).mul(local));
                float[] trs = partValues[c][i] = trs(local);
                for (int a = 0; a < 3; a++) trs[7 + a] *= partS[c][i].get(a);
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
        PoleTrack rightPole = null, leftPole = null;
        for (int c = 0; c < poles.size(); c++) {
            PoleTrack track = new PoleTrack(times, poleValues[c]);
            if (poles.get(c) == MotionChannel.POLE_RIGHT) rightPole = track; else leftPole = track;
        }
        return new Bound(new GltfAnimation(definition.clipKey(), drivers, definition.clipEnd()), rightPole, leftPole);
    }

    /** {@link #bind} result: the bound clip, plus either side's elbow pole curve if the motion authored it. */
    public record Bound(GltfAnimation animation, @Nullable PoleTrack rightPole, @Nullable PoleTrack leftPole) { }

    /** Per-frame elbow-pole direction, target weapon base axes; arbitrary magnitude (consumers normalize). */
    public static final class PoleTrack {
        private final float[] times;
        private final float[][] values;

        PoleTrack(float[] times, float[][] values) {
            this.times = times;
            this.values = values;
        }

        public Vector3f sample(float timeSeconds, Vector3f out) {
            float t = Math.max(times[0], Math.min(times[times.length - 1], timeSeconds));
            int found = Arrays.binarySearch(times, t);
            int hi = Math.max(1, Math.min(times.length - 1, found >= 0 ? found : -found - 1));
            int lo = hi - 1;
            float span = times[hi] - times[lo];
            float f = span <= 0 ? 0 : (t - times[lo]) / span;
            float[] x = values[lo], y = values[hi];
            return out.set(x[0] + (y[0] - x[0]) * f, x[1] + (y[1] - x[1]) * f, x[2] + (y[2] - x[2]) * f);
        }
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

    /**
     * Free keys (not {@code held}) between held runs: shift / offset smoothstep in time from the last held key's to the
     * next one's, over at least {@code 1.5 |dShift| / }{@link #EASE_SPEED} (eats into both runs, up to half of each;
     * pin end -> grip held 2 keys later moved the hand 0.16 m in 67 ms); before the first / after the last held key:
     * that key's. No held key => unchanged.
     */
    static void easeFree(float[] times, boolean[] held, Vector3f[] shift, Quaternionf[] offset) {
        int n = times.length;
        List<int[]> runs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!held[i]) continue;
            if (runs.isEmpty() || runs.getLast()[1] != i - 1) runs.add(new int[]{i, i});
            else runs.getLast()[1] = i;
        }
        if (runs.isEmpty()) return;
        ease(times, shift, offset, -1, runs.getFirst()[0], runs.getFirst()[0]);
        for (int r = 1; r < runs.size(); r++) {
            int[] a = runs.get(r - 1), b = runs.get(r);
            int from = a[1], to = b[0];
            float need = 1.5F * shift[from].distance(shift[to]) / EASE_SPEED;
            while (times[to] - times[from] < need) {
                boolean grew = false;
                if (from > (a[0] + a[1] + 1) / 2) {
                    from--;
                    grew = true;
                }
                if (times[to] - times[from] < need && to < (b[0] + b[1]) / 2) {
                    to++;
                    grew = true;
                }
                if (!grew) break;
            }
            ease(times, shift, offset, from, to, to);
        }
        int last = runs.getLast()[1];
        ease(times, shift, offset, last, n, last);
    }

    /** Keys strictly between {@code from} and {@code to}: smoothstep key {@code from}'s -> {@code at}'s; from < 0 => at's. */
    private static void ease(float[] times, Vector3f[] shift, Quaternionf[] offset, int from, int to, int at) {
        int a = from < 0 ? at : from;
        for (int j = from + 1; j < to; j++) {
            float f = a == at ? 0 : (times[j] - times[a]) / (times[at] - times[a]);
            f = f * f * (3 - 2 * f);
            shift[j].set(shift[a]).lerp(shift[at], f);
            offset[a].slerp(offset[at], f, offset[j]);
        }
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

    /** Weighted nlerp of the contact offsets, non-oriented contacts identity: a hand on a bolt keeps its authored turn. */
    static Quaternionf gripOffset(float[] weights, Quaternionf[] offsets, Quaternionf out) {
        out.set(0, 0, 0, 0);
        for (int k = 0; k < offsets.length; k++) {
            Quaternionf q = offsets[k];
            if (q == null) {
                out.w += weights[k];
                continue;
            }
            float w = q.w < 0 ? -weights[k] : weights[k];
            out.set(out.x + w * q.x, out.y + w * q.y, out.z + w * q.z, out.w + w * q.w);
        }
        return out.normalize();
    }

    /**
     * Rider runs (visible keys of a part move +-1 key, gaps {@code <= }{@link #PIN_GAP} merged): the hand nearest the source
     * rider (mean, {@code < }{@link #PIN_REACH}) keeps its offset at its nearest key to the target rider from that key
     * until the run end or the source hand's release (rider farther than {@link #PIN_REACH}, or their offset changing
     * faster than {@link #PIN_SLIP}), held. Source hands trail their bolt by up to 86 mm (TACZ kar98 cycle). -> {hand,
     * run start, pin start} per pinned run.
     */
    static int[][] pin(float[] times, Vector3f[] partT, Quaternionf[] partR, Vector3f[] partS, Vector3f[] riderSource,
                       Vector3f[] riderTarget, Vector3f[][] hands, Vector3f[][] shift, boolean[][] held) {
        int n = times.length;
        boolean[] moving = new boolean[n];
        for (int i = 1; i < n; i++) {
            if (partS[i].x <= WEIGHT_EPSILON || partS[i - 1].x <= WEIGHT_EPSILON) continue;
            float turn = 2 * (float) Math.acos(Math.min(1, Math.abs(partR[i].dot(partR[i - 1]))));
            if (partT[i].distance(partT[i - 1]) > PIN_STILL || turn > PIN_STILL_TURN) moving[i - 1] = moving[i] = true;
        }
        List<int[]> pinned = new ArrayList<>(1);
        int a = -1, b = -1;
        for (int i = 0; i <= n; i++) {
            if (i < n && !moving[i]) continue;
            if (i < n && (a < 0 || times[i] - times[b] <= PIN_GAP)) {
                if (a < 0) a = i;
                b = i;
                continue;
            }
            if (a >= 0) {
                int[] run = pinRun(times, a, b, riderSource, riderTarget, hands, shift, held);
                if (run != null) pinned.add(run);
            }
            a = b = i < n ? i : -1;
        }
        return pinned.toArray(new int[0][]);
    }

    private static int @Nullable [] pinRun(float[] times, int a, int b, Vector3f[] riderSource, Vector3f[] riderTarget,
                                          Vector3f[][] hands, Vector3f[][] shift, boolean[][] held) {
        int best = -1;
        float nearest = PIN_REACH;
        for (int c = 0; c < hands.length; c++) {
            float sum = 0;
            for (int i = a; i <= b; i++) sum += hands[c][i].distance(riderSource[i]);
            if (sum / (b - a + 1) < nearest) {
                nearest = sum / (b - a + 1);
                best = c;
            }
        }
        if (best < 0) return null;
        int start = a;
        for (int i = a; i <= b; i++) {
            if (hands[best][i].distance(riderSource[i]) < hands[best][start].distance(riderSource[start])) start = i;
        }
        // spring-return handle runs on after the hand leaves: held past the release => hand dragged at handle speed
        int end = start;
        Vector3f was = new Vector3f(), now = new Vector3f();
        while (end < b && hands[best][end + 1].distance(riderSource[end + 1]) < PIN_REACH
                && now.set(hands[best][end + 1]).sub(riderSource[end + 1])
                .distance(was.set(hands[best][end]).sub(riderSource[end]))
                <= PIN_SLIP * (times[end + 1] - times[end])) end++;
        Vector3f offset = new Vector3f(hands[best][start]).sub(riderSource[start]);
        for (int i = start; i <= end; i++) {
            shift[best][i].set(riderTarget[i]).add(offset).sub(hands[best][i]);
            held[best][i] = true;
        }
        return new int[]{best, a, start};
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
