package com.wf.mineassault.pack;

import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseChannel;
import com.wf.gemrender.gltf.PoseDriver;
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
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Contact-relative retarget. Gun: source pivot motion replayed about the target {@code grip_right} contact. Hands: source
 * goal in the moving pivot frame + {@code sum w_k (K'_k - K_k)}, {@code w_k ~ 1/d_k^4} over source contacts {@code K_k};
 * hand rotation {@code q_src * nlerp_k(w_k, q_k^-1 q'_k)}, grip contacts (hand frames) else identity: hand-local grip
 * offset, so the hand turns in the gun frame exactly as authored. Part {@link MotionChannel#grab()} contacts ride the
 * part's offset on both sides; {@link #pin} holds the working hand on them. Held keys (max {@code w_k >= }{@link #HELD}) keep that; free keys
 * ease displacement + offset in time between held runs: {@code 1/d^4} alone applies a contact's whole shift within the
 * last cm of approach => hand snap.
 * Magazine hold (target {@link SemanticRig#magLength} + source {@link MotionRig#magLengths}): hand near the source
 * magazine rides the target one ({@link #magHold}); hold point below half the source length moves {@code target - source}
 * length deeper => same grip on the base of a longer / shorter magazine.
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
    /** Source hand -> magazine axis segment (m): full ride at or under NEAR, none at FAR (smoothstep). */
    static final float MAG_HOLD_NEAR = 0.04F;
    static final float MAG_HOLD_FAR = 0.10F;
    /** Source magazine lips off the socket (m): no ride at or under SEATED, full at OUT (smoothstep). Seated mag =>
     * hands near it (grip, handguard) keep the contact retarget; a hand carrying it in keeps riding until its
     * {@link #magHold} drops under half (G36 loadStart end: 130 mm snap to the handguard retarget otherwise). */
    static final float MAG_SEATED = 0.005F;
    static final float MAG_OUT = 0.03F;
    /** s: ride weight 0 -> 1 at most this fast (mag shown already in the hand: G36 pouch 130 mm one-key snap). */
    static final float MAG_RIDE_IN = 0.15F;
    /** Contacts whose frames are hand frames (+Y forearm -> fist, vanilla arm cube axes). */
    public static final Set<RigRole> HAND_ORIENTED = EnumSet.of(RigRole.GRIP_RIGHT,
            RigRole.GRIP_LEFT);

    private MotionBinding() { }

    /** Target contacts relative to the target pivot, metres; base = target palette the motion starts from. */
    public static Map<RigRole, Vector3f> targetContacts(MotionRig source, SemanticRig semantic, NodeTable table,
                                                        Matrix4f[] base, float targetMetresPerUnit) {
        Vector3f pivot = base[contactSlot(semantic, table, MotionRig.PIVOT)].getTranslation(new Vector3f());
        EnumMap<RigRole, Vector3f> result = new EnumMap<>(RigRole.class);
        for (RigRole role : source.contacts().keySet()) {
            if (MotionChannel.optionalContact(role) && !semantic.has(role)) continue;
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
                             GltfAnimation sourceClip, MotionTargetRig targetRig, SemanticRig semantic,
                             NodeTable targetTable, Matrix4f[] base, float targetMetresPerUnit) {
        return bind(definition, motionRig, motionLayout, sourceClip, targetRig, semantic, targetTable, base,
                targetMetresPerUnit, null);
    }

    /**
     * Armed underbarrel of a host binding ({@link MotionRig#UNDER} contacts + parts): {@code frame} = its model -> host
     * model (host units), {@code rest} = its rest palette (its units).
     */
    public record Under(Matrix4fc frame, SemanticRig semantic, NodeTable table, Matrix4f[] rest) {
        /** {@code role}'s rest frame, host model space. */
        Matrix4f node(RigRole role) {
            return new Matrix4f(frame).mul(rest[contactSlot(semantic, table, role)]);
        }
    }

    /** Contact {@code role}: {@code under} => of the armed underbarrel; {@code target} = rest frame, host model space. */
    private record Contact(RigRole role, boolean under, Matrix4f source, Matrix4f target) {
    }

    /**
     * Part channel: target node {@code slot} of the host or ({@code under}) the underbarrel table, rest frame in host
     * model space; {@code travel} = {@link SemanticRig#travel} of the target role.
     */
    private record Part(MotionChannel channel, boolean under, int source, int slot, Matrix4f rest, @Nullable Vector3f origin,
                        float travel) {
    }

    /**
     * {@code under} non-null => {@link MotionRig#UNDER} contacts resolve on it and its parts' tracks land in
     * {@link Bound#underParts} (its table); null with such a motion => {@link IllegalArgumentException}.
     */
    public static Bound bind(MotionDef definition, MotionRig motionRig, GltfPaletteLayout motionLayout,
                             GltfAnimation sourceClip, MotionTargetRig targetRig, SemanticRig semantic,
                             NodeTable targetTable, Matrix4f[] base, float targetMetresPerUnit, @Nullable Under under) {
        if (!(targetMetresPerUnit > 0) || !Float.isFinite(targetMetresPerUnit)) {
            throw new IllegalArgumentException("target model metres per unit must be positive and finite");
        }
        if (motionRig.under() && under == null) {
            throw new IllegalArgumentException("underbarrel motion needs an armed underbarrel");
        }
        RigNode targetWeapon = targetRig.get(MotionChannel.WEAPON);
        int weaponSlot = targetTable.slotOfName(targetWeapon.gltfNodeName());
        if (weaponSlot < 0 || !targetTable.isPosable(weaponSlot)) {
            throw new IllegalArgumentException("target motion weapon frame is not TRS-posable");
        }
        List<Contact> contacts = new ArrayList<>();
        motionRig.contacts().forEach((role, node) -> {
            if (MotionChannel.optionalContact(role) && !semantic.has(role)) return;
            contacts.add(new Contact(role, false, node.localTransform(), base[contactSlot(semantic, targetTable, role)]));
        });
        motionRig.underContacts().forEach((role, node) -> contacts.add(new Contact(role, true, node.localTransform(),
                under.node(role))));
        int contactCount = contacts.size();
        Vector3f pivotPosition = base[contactSlot(semantic, targetTable, MotionRig.PIVOT)].getTranslation(new Vector3f());
        Vector3f[] sourceK = new Vector3f[contactCount];
        Vector3f[] targetK = new Vector3f[contactCount];
        Vector3f[] shift = new Vector3f[contactCount];
        Quaternionf[] gripOffset = new Quaternionf[contactCount];
        for (int k = 0; k < contactCount; k++) {
            Contact c = contacts.get(k);
            sourceK[k] = c.source.getTranslation(new Vector3f());
            targetK[k] = c.target.getTranslation(new Vector3f()).sub(pivotPosition).mul(targetMetresPerUnit);
            shift[k] = new Vector3f(targetK[k]).sub(sourceK[k]);
            if (HAND_ORIENTED.contains(c.role)) {
                Quaternionf target = c.target.getUnnormalizedRotation(new Quaternionf()).normalize();
                gripOffset[k] = c.source.getUnnormalizedRotation(new Quaternionf()).normalize().conjugate().mul(target);
            }
        }
        float[] weights = new float[contactCount];
        Quaternionf rotation = new Quaternionf();
        float unitsPerMetre = 1F / targetMetresPerUnit;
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

        List<Part> parts = new ArrayList<>(1);
        for (boolean onUnder : under == null ? new boolean[]{false} : new boolean[]{false, true}) {
            var channels = onUnder ? motionRig.underChannels() : motionRig.channels();
            SemanticRig rig = onUnder ? under.semantic() : semantic;
            NodeTable table = onUnder ? under.table() : targetTable;
            for (MotionChannel channel : channels.keySet()) {
                // part the target lacks: borrowed motion (gun `animations` naming another family's), Validator
                // requires the roles of the gun's own family
                if (channel.part() == null || !rig.has(channel.part()) || !rig.has(channel.origin())) continue;
                String what = (onUnder ? MotionRig.UNDER : "") + channel.part().key();
                int slot = contactSlot(rig, table, channel.part());
                if (!table.isPosable(slot)) throw new IllegalArgumentException("target part " + what + " is not TRS-posable");
                int rest = contactSlot(rig, table, channel.origin());
                if (table.parentSlots()[rest] != table.parentSlots()[slot]) {
                    throw new IllegalArgumentException("target part " + what + " and its rest " + channel.origin().key()
                            + " need one parent");
                }
                parts.add(new Part(channel, onUnder, sourceTable.slotOfName(channels.get(channel).gltfNodeName()), slot,
                        onUnder ? under.node(channel.origin()) : new Matrix4f(base[rest]),
                        (onUnder ? motionRig.underOrigins() : motionRig.origins()).get(channel),
                        rig.travel(channel.part())));
            }
        }
        Matrix4f weaponBaseInverse = base[weaponSlot].invertAffine(new Matrix4f());
        Matrix4f local = new Matrix4f();
        // target rest origins, weapon-local units
        Vector3f[] partOrigins = new Vector3f[parts.size()];
        for (int c = 0; c < parts.size(); c++) {
            partOrigins[c] = local.set(weaponBaseInverse).mul(parts.get(c).rest).getTranslation(new Vector3f());
        }
        // contacts riding a part: {contact index, part index}
        List<int[]> riders = new ArrayList<>(1);
        List<Vector3f> riderGrabs = new ArrayList<>(1);
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            RigRole grab = part.channel.grab();
            int contact = -1;
            for (int k = 0; k < contactCount; k++) {
                if (contacts.get(k).role == grab && contacts.get(k).under == part.under) contact = k;
            }
            if (grab == null || contact < 0) continue;
            riders.add(new int[]{contact, c});
            riderGrabs.add(weaponBaseInverse.transformPosition(contacts.get(contact).target.getTranslation(new Vector3f())));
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
                hand.set(weaponInverse).mul(sourcePalette[parts.get(c).source]);
                partS[c][i] = hand.getScale(new Vector3f());
                // scale 0 (hidden) keys hold the last rotation
                if (partS[c][i].x > WEIGHT_EPSILON) hand.getUnnormalizedRotation(partRotation[c]).normalize();
                partR[c][i] = new Quaternionf(partRotation[c]);
                partT[c][i] = hand.getTranslation(new Vector3f());
            }
        }

        // target part translation: source x travel; source side (hold detection, pins) keeps the source's
        Vector3f[][] targetT = new Vector3f[parts.size()][samples];
        for (int c = 0; c < parts.size(); c++) {
            for (int i = 0; i < samples; i++) targetT[c][i] = new Vector3f(partT[c][i]).mul(parts.get(c).travel);
        }
        // rider contact per key: source K(t) = O + d + R (K - O); target K'(t) the target part's same offset; hidden => rest
        Vector3f[][] riderSource = new Vector3f[riders.size()][samples];
        Vector3f[][] riderTarget = new Vector3f[riders.size()][samples];
        for (int r = 0; r < riders.size(); r++) {
            int contact = riders.get(r)[0], c = riders.get(r)[1];
            Vector3f origin = parts.get(c).origin;
            for (int i = 0; i < samples; i++) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {  // hidden (round in the pouch / seated): static contact
                    riderSource[r][i] = sourceK[contact];
                    riderTarget[r][i] = targetK[contact];
                    continue;
                }
                riderSource[r][i] = new Vector3f(sourceK[contact]).sub(origin).rotate(partR[c][i]).add(origin)
                        .add(partT[c][i]);
                Vector3f moved = new Vector3f(riderGrabs.get(r)).sub(partOrigins[c]).rotate(partR[c][i])
                        .add(partOrigins[c]).fma(unitsPerMetre, targetT[c][i]);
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
        // TODO: length from the loaded magazine def; another-length mag in the same gun keeps the seated one's
        if (semantic.magLength() != null) {
            Vector3f down = local.set(weaponBaseInverse).mul(base[contactSlot(semantic, targetTable, RigRole.MAG_SOCKET)])
                    .getColumn(1, new Vector3f()).normalize().negate();
            float[][] ride = new float[hands.size()][samples];
            for (int c = 0; c < parts.size(); c++) {
                Part part = parts.get(c);
                Float sourceLength = part.under ? null : motionRig.magLengths().get(part.channel);
                if (sourceLength == null || part.origin == null) continue;
                for (int side = 0; side < hands.size(); side++) {
                    boolean carrying = false;
                    float last = 0;
                    for (int i = 0; i < samples; i++) {
                        if (partS[c][i].x <= WEIGHT_EPSILON) {
                            carrying = false;
                            last = 0;
                            continue;
                        }
                        Vector3f lips = new Vector3f(part.origin).add(partT[c][i]);
                        Vector3f rel = new Vector3f(handPositions[side][i]).sub(lips)
                                .rotate(new Quaternionf(partR[c][i]).conjugate());
                        float hold = magHold(rel, sourceLength);
                        float f = carrying && hold >= 0.5F ? hold
                                : hold * smoothstep(MAG_SEATED, MAG_OUT, partT[c][i].length());
                        if (i > 0) f = Math.min(f, last + (times[i] - times[i - 1]) / MAG_RIDE_IN);
                        last = f;
                        carrying = f >= 0.5F;
                        if (f <= ride[side][i]) continue;
                        ride[side][i] = f;
                        float deeper = (semantic.magLength() - sourceLength)
                                * Math.clamp(-2 * rel.y / sourceLength, 0F, 1F);
                        Vector3f grip = new Vector3f(down).mul(deeper).add(rel).rotate(partR[c][i]).mul(unitsPerMetre)
                                .add(partOrigins[c]).fma(unitsPerMetre, targetT[c][i]);
                        Vector3f goal = base[weaponSlot].transformPosition(grip).sub(pivotPosition)
                                .mul(targetMetresPerUnit).sub(handPositions[side][i]);
                        handShift[side][i].lerp(goal, f);
                    }
                }
            }
        }
        // carried part, visible keys of a run before its pin: origin at the pinned hand's goal - its pin offset
        for (int r = 0; r < riders.size(); r++) {
            int c = riders.get(r)[1];
            if (parts.get(c).channel.grab() != parts.get(c).channel.origin()) continue;
            for (int[] run : pins.get(r)) {
                int side = run[0], from = run[1], start = run[2];
                Vector3f offset = new Vector3f(handPositions[side][start]).sub(riderSource[r][start]);
                for (int i = from; i < start; i++) {
                    if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                    Vector3f goal = new Vector3f(handPositions[side][i]).add(handShift[side][i]).sub(offset);
                    targetT[c][i] = weaponBaseInverse.transformPosition(goal.mul(unitsPerMetre).add(pivotPosition))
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
        Matrix4f underInverse = under == null ? null : new Matrix4f(under.frame()).invertAffine();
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
                Part part = parts.get(c);
                Vector3f origin = partOrigins[c];
                partDelta.translation(new Vector3f(targetT[c][i]).mul(unitsPerMetre).add(origin))
                        .rotate(partR[c][i]).translate(-origin.x, -origin.y, -origin.z);
                local.set(base[weaponSlot]).mul(partDelta).mul(weaponBaseInverse).mul(part.rest);
                NodeTable table = part.under ? under.table() : targetTable;
                int partParent = table.parentSlots()[part.slot];
                if (part.under) local.mulLocal(underInverse);
                if (partParent >= 0) {
                    local.mulLocal((part.under ? under.rest() : base)[partParent].invertAffine(new Matrix4f()));
                }
                float[] trs = partValues[c][i] = trs(local);
                for (int a = 0; a < 3; a++) trs[7 + a] *= partS[c][i].get(a);
            }
        }
        List<PoseDriver> drivers = new ArrayList<>(1 + hands.size());
        List<PoseDriver> underDrivers = new ArrayList<>(1);
        // unkeyed source weapon (parts-only motion, e.g. fire) => gun left to the base: fire overlays driven nodes
        if (sourceClip.drivers().stream().anyMatch(d -> sourceTable.slotOfOffset(d.offset()) == sourceWeapon)) {
            drivers.add(new Track(times, weaponValues, weaponSlot * NodeTable.TRS_STRIDE));
        }
        for (int c = 0; c < hands.size(); c++) {
            int slot = targetTable.slotOfName(targetRig.get(hands.get(c)).gltfNodeName());
            drivers.add(new Track(times, handValues[c], slot * NodeTable.TRS_STRIDE));
        }
        for (int c = 0; c < parts.size(); c++) {
            (parts.get(c).under ? underDrivers : drivers).add(new Track(times, partValues[c],
                    parts.get(c).slot * NodeTable.TRS_STRIDE));
        }
        PoleTrack rightPole = null, leftPole = null;
        for (int c = 0; c < poles.size(); c++) {
            PoleTrack track = new PoleTrack(times, poleValues[c]);
            if (poles.get(c) == MotionChannel.POLE_RIGHT) rightPole = track; else leftPole = track;
        }
        return new Bound(new GltfAnimation(definition.clipKey(), drivers, definition.clipEnd()), rightPole, leftPole,
                under == null ? null : new GltfAnimation(definition.clipKey(), underDrivers, definition.clipEnd()));
    }

    /**
     * {@link #bind} result: the bound clip, plus either side's elbow pole curve if the motion authored it;
     * {@code underParts}: {@link MotionRig#UNDER} part tracks on the underbarrel's table (bound with one).
     */
    public record Bound(GltfAnimation animation, @Nullable PoleTrack rightPole, @Nullable PoleTrack leftPole,
                        @Nullable GltfAnimation underParts) { }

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
        TreeSet<Float> keys = new TreeSet<>(List.of(start, end));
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

    /**
     * Hand {@code rel} (magazine frame, origin = lips, axis -Y, m) -> ride weight: smoothstep {@link #MAG_HOLD_FAR} ->
     * {@link #MAG_HOLD_NEAR} of its distance to the lips -> base segment.
     */
    static float magHold(Vector3f rel, float length) {
        float along = rel.y > 0 ? rel.y : Math.max(0, -length - rel.y);
        float d = (float) Math.sqrt(rel.x * rel.x + rel.z * rel.z + along * along);
        return smoothstep(MAG_HOLD_FAR, MAG_HOLD_NEAR, d);
    }

    /** 0 at {@code a}, 1 at {@code b} (either order), smoothstep between. */
    static float smoothstep(float a, float b, float x) {
        float t = Math.clamp((x - a) / (b - a), 0F, 1F);
        return t * t * (3 - 2 * t);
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
