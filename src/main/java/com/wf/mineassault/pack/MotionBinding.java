package com.wf.mineassault.pack;

import com.wf.gemrender.gltf.*;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MotionDef;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;
import java.util.*;

/**
 * Contact-relative retarget. Gun: source pivot motion replayed about the target {@code grip_right} contact. Hands: source
 * goal in the moving pivot frame + {@code sum w_k (K'_k - K_k)}, {@code w_k ~ 1/d_k^4} over source contacts {@code K_k};
 * hand rotation {@code q_src * nlerp_k(w_k, q_k^-1 q'_k)}, grip contacts (hand frames) else identity: hand-local grip
 * offset, so the hand turns in the gun frame exactly as authored. Part {@link MotionChannel#grab()} contacts ride the
 * part's offset on both sides; {@link #pin} holds the working hand on them. Held keys (max {@code w_k >= }{@link #HELD}) keep that; free keys
 * ease displacement + offset in time between held runs: {@code 1/d^4} alone applies a contact's whole shift within the
 * last cm of approach => hand snap.
 * Magazine hold (target {@link SemanticRig#magBase} + source {@link MotionRig#magBases}): hand near the source
 * magazine rides the target one ({@link #magHold}); hold point past half the source lips -> base segment moves by
 * {@code target - source} base => same grip on the base of a longer / shorter / curved magazine.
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
    /** m: hand this little nearer later in the run => already on it. */
    static final float PIN_TIE = 0.002F;
    /** rad: rider turned this far within its run => turn bolt, no {@link #PIN_SLIP} release. */
    static final float PIN_TURN = 0.2F;
    /** Turning rider let go mid-run: least time in reach, s. */
    static final float PIN_THROW = 0.06F;
    /** m: magazine past {@link SemanticRig#wellDepth} over which the source rotation / offset returns. */
    static final float WELL_EASE = 0.02F;
    /** m: magazine this near its seat counts as seated (well constraint run anchor). */
    static final float WELL_SEATED = 0.002F;
    /** rad: rocking well, hinge (front lug) travel smoothstepped in over this turn; less => lug driven through its ledge. */
    static final float ROCK_FREE = 0.15F;
    /** s: magazine release pressed this long before its magazine leaves the seat / let go over. */
    static final float PRESS_LEAD = 0.15F;
    static final float PRESS_OUT = 0.1F;
    /** m: magazine travel off its seat while the release stays pressed (catch clear). */
    static final float PRESS_CLEAR = 0.012F;
    /** m: hand farther from the release than this => not the pressing hand (lever / button turns alone). */
    static final float PRESS_NEAR = 0.12F;
    /** m: pressing hand nudged at most this far onto the release, at most {@link #PRESS_SHARE} of the gap. */
    static final float PRESS_NUDGE = 0.015F;
    static final float PRESS_SHARE = 0.4F;
    /** m: charge handle farther back than this => pulled / starts back (bolt release clip). */
    static final float PULL_BACK = 0.005F;
    /** m: source hand this close to the handle => contact (pull starts). */
    static final float PULL_CONTACT = 0.05F;
    /** Handle travel share still counted as held at the peak. */
    static final float PULL_HOLD = 0.98F;
    /** s: shortest contact -> peak pull. */
    static final float PULL_MIN = 0.1F;
    /** m: pulling hand at most this far off the grab (source hand hovering 50 - 150 mm: bullpups). */
    static final float PULL_GRIP = 0.07F;
    /** m: handle at most this far ahead of the trigger fist (right side) => trigger hand pulls. */
    static final float TRIGGER_PULL_AHEAD = 0.015F;
    /** s: trigger hand reach onto the handle before contact / back to the grip after the peak. */
    static final float TRIGGER_PULL_REACH = 0.25F;
    /** s: {@link #WELL_EASE} blend 0 -> 1 at most this fast. */
    static final float WELL_EASE_S = 0.1F;
    /** m: grab off the bore plane, target rest => left-side part ({@link Work#left}). */
    static final float WORK_SIDE = 0.01F;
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
    /**
     * Belt motions authored left-fed (TACZ M249). Right-fed target ({@code belt_feed} X toward +X): support hand
     * mirrored across the bore plane over {@code belt.held} widened by {@link #CROSS_S}, lifted to the feed +
     * {@link #CROSS_CLEAR} mid-crossing (over the receiver, never through it); gun rolled right side up by
     * {@link #CROSS_ROLL}.
     */
    static final float CROSS_S = 0.3F;
    static final float CROSS_CLEAR = 0.06F;
    static final float CROSS_ROLL = (float) Math.toRadians(22);
    /** m: front-loaded round base this far ahead of the muzzle => swing + bore offset fully removed at the muzzle. */
    static final float INSERT_APPROACH = 0.12F;
    /** m: base this far off the bore line => full {@link #insert} lock, none at twice (carried past beside the tube). */
    static final float INSERT_CAPTURE = 0.06F;
    /** m: hand within this of the round's axis carries it ({@link #insert}): full correction, none at twice. */
    static final float INSERT_HOLD = 0.1F;
    /**
     * m, gun model axes: gated tube (LOAD_GATE) reload pulled toward the body (user 2026-12-06: butt under the arm),
     * along the line of sight to the port (~28 % nearer). Straight back + down (0, -0.03, 0.12) FORBIDDEN: port + round
     * 35-50 deg under the view centre.
     */
    static final Vector3fc TUCK = new Vector3f(-0.03F, 0.02F, 0.1F);
    /** rad: gun roll the support fist follows (tanh); the forend turns inside it past that (SPAS 153 deg roll =>
     * forearm through the receiver). */
    static final float CRADLE_ROLL = (float) Math.toRadians(20);
    /** rad: least forearm angle out of the gun's radial plane; full once the cradle turn reaches {@link #CRADLE_TIP}. */
    static final float CRADLE_LEAVE = (float) Math.toRadians(60);
    static final float CRADLE_TIP = (float) Math.toRadians(10);
    /** s: forearm tip ease at loadStart's start / loadEnd's end. */
    static final float CRADLE_EASE = 0.15F;
    /** m: support fist off grip_left / pump_grab => full cradle at <= this, none at twice. */
    static final float CRADLE_NEAR = 0.06F;
    /** m: rim inside the carrying fist; fist end onto the rim over the last {@link #HOLD_PUSH} before the mouth. */
    static final float HOLD_INSET = 0.012F;
    static final float HOLD_PUSH = 0.03F;
    /** m: carrying fist off the round out of the port and sideways away from {@link #HOLD_EYE}. On the round's axis =>
     * forearm through the trigger guard; port faces the camera => fist hid the round. */
    static final float HOLD_DROP = 0.02F;
    static final float HOLD_SIDE = 0.03F;
    /** Tucked port -> hip eye, gun model axes at rest. */
    static final Vector3fc HOLD_EYE = new Vector3f(-0.36F, 0.18F, 0.91F).normalize();
    /** m: source hand mean distance to the shown round under this => carries it. */
    static final float HOLD_REACH = 0.15F;
    /** s: carrying fist ease onto the round (ending as it appears) / off it (from its last key), at least; longer past
     * {@link #HOLD_SPEED}. */
    static final float HOLD_EASE = 0.1F;
    /** m/s clip time: mean fist speed of that ease cap (870 chamber release: 0.17 m in 0.1 s read as a snap). */
    static final float HOLD_SPEED = 0.6F;
    /** loadStartEmpty round: m off the ejection port (eject +X) it is brought to, then pushed home over the run's last
     * CHAMBER_PUSH s; fist stopped CHAMBER_WALL out of the chamber (receiver side wall). */
    static final float CHAMBER_OFF = 0.05F;
    static final float CHAMBER_PUSH = 0.15F;
    static final float CHAMBER_WALL = 0.015F;
    /** m: chamber carrying fist out of the port / sideways off the eye (beside the receiver; tube values put the
     * forearm under it, 55 mm through the 870), back-off along the port normal peaking mid release. */
    static final float CHAMBER_HOLD_OUT = 0.045F;
    static final float CHAMBER_HOLD_SIDE = 0.01F;
    static final float CHAMBER_BACK_OFF = 0.08F;
    /** s: chamber release ease, at least (source path back crosses the receiver). */
    static final float CHAMBER_RELEASE = 0.25F;
    /** rad: chamber carrying forearm out of the port (60: forearm ran under the flipped receiver, 870 / SPAS 22-32 of 34
     * frames up to 60 mm). */
    static final float CHAMBER_LEAVE = (float) Math.toRadians(80);
    /** m: bolt travel under which a ridden round counts as chambered (hidden). */
    static final float CHAMBER_SHUT = 0.002F;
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
                        float travel, float stop, float turn) {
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
            if (role == RigRole.SELECTOR || MotionChannel.optionalContact(role) && !semantic.has(role)) return;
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
                if (channel == MotionChannel.MAG_RELEASE && rig.press() != null) continue;  // generated: release()
                int source = sourceTable.slotOfName(channels.get(channel).gltfNodeName());
                // unkeyed round: at rest in the port, not carried => no hand on it
                if (channel == MotionChannel.ROUND && !drives(sourceClip, sourceTable, source)) continue;
                String what = (onUnder ? MotionRig.UNDER : "") + channel.part().key();
                int slot = contactSlot(rig, table, channel.part());
                if (!table.isPosable(slot)) throw new IllegalArgumentException("target part " + what + " is not TRS-posable");
                int rest = contactSlot(rig, table, channel.origin());
                if (table.parentSlots()[rest] != table.parentSlots()[slot]) {
                    throw new IllegalArgumentException("target part " + what + " and its rest " + channel.origin().key()
                            + " need one parent");
                }
                parts.add(new Part(channel, onUnder, source, slot,
                        onUnder ? under.node(channel.origin()) : new Matrix4f(base[rest]),
                        (onUnder ? motionRig.underOrigins() : motionRig.origins()).get(channel),
                        rig.travel(channel.part()), rig.stop(channel.part()), rig.turn(channel.part())));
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
        // visibility track (any hidden key): source grow-in / shrink-out ramps (TACZ rocket, mags, shells; 35 tracks)
        // shown at full scale; Track steps hidden <-> shown. Uneven axes = an authored squash, kept
        for (Vector3f[] scales : partS) {
            Vector3f full = new Vector3f();
            boolean hides = false, squashed = false;
            for (Vector3f v : scales) {
                hides |= v.x <= WEIGHT_EPSILON;
                squashed |= Math.abs(v.x - v.y) > 0.05F * v.x || Math.abs(v.x - v.z) > 0.05F * v.x;
                full.max(v);
            }
            if (hides && !squashed) for (Vector3f v : scales) if (v.x > WEIGHT_EPSILON) v.set(full);
        }

        // target part translation: source x travel, length <= stop; source side (hold detection, pins) keeps the source's
        Vector3f[][] targetT = new Vector3f[parts.size()][samples];
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            for (int i = 0; i < samples; i++) {
                targetT[c][i] = new Vector3f(partT[c][i]).mul(part.travel);
                float length = targetT[c][i].length();
                if (length > part.stop) targetT[c][i].mul(part.stop / length);
            }
        }
        // target turn: source's angle x part.turn, same axis; source side (hold detection, pins) keeps the source's
        Quaternionf[][] turned = partR.clone();
        for (int c = 0; c < parts.size(); c++) {
            float k = parts.get(c).turn;
            if (k == 1) continue;
            turned[c] = new Quaternionf[samples];
            AxisAngle4f a = new AxisAngle4f();
            for (int i = 0; i < samples; i++) {
                a.set(partR[c][i]).angle *= k;
                turned[c][i] = new Quaternionf(a);
            }
        }
        // target part rotation: source's; magazine in a well: hinge travel along the socket axis + (hinged well) the
        // source's turn about the socket X axis through the hinge, until that travel clears the well
        Quaternionf[][] targetR = turned.clone();
        Float well = semantic.wellDepth();
        Vector3fc wellHinge = semantic.wellHinge();
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (well == null || part.under
                    || part.channel != MotionChannel.MAGAZINE && part.channel != MotionChannel.MAGAZINE_DROP) continue;
            Matrix4f socket = local.set(weaponBaseInverse).mul(part.rest);
            Vector3f out = socket.getColumn(1, new Vector3f()).normalize().negate();
            Vector3f across = socket.getColumn(0, new Vector3f()).normalize();
            Vector3f hinge = wellHinge == null ? new Vector3f()
                    : socket.normalize3x3(new Matrix4f()).transformDirection(new Vector3f(wellHinge));
            targetR[c] = new Quaternionf[samples];
            float[] depth = new float[samples], k = new float[samples];
            for (int i = 0; i < samples; i++) {
                Vector3f moved = partR[c][i].transform(new Vector3f(hinge)).add(targetT[c][i]).sub(hinge);
                // slide: whole displacement drives the pull; a clip may carry it sideways before its own well clears
                depth[i] = wellHinge == null ? moved.length() : Math.max(0, moved.dot(out));
            }
            // in the well only while joined to a seated key without clearing it: a stowed magazine never re-enters
            float clear = well + WELL_EASE;
            boolean[] inside = new boolean[samples];
            for (int i = 0; i < samples; i++) {
                inside[i] = depth[i] < clear && (depth[i] < WELL_SEATED || i > 0 && inside[i - 1]);
            }
            for (int i = samples - 1; i >= 0; i--) {
                inside[i] |= depth[i] < clear && i < samples - 1 && inside[i + 1];
                k[i] = inside[i] ? smoothstep(well, clear, depth[i]) : 1;
            }
            // rate-limited both ways: no pop as the lips clear (2.7 m/s yank), straight before they re-enter
            for (int i = 1; i < samples; i++) k[i] = Math.min(k[i], k[i - 1] + (times[i] - times[i - 1]) / WELL_EASE_S);
            for (int i = samples - 2; i >= 0; i--) k[i] = Math.min(k[i], k[i + 1] + (times[i + 1] - times[i]) / WELL_EASE_S);
            for (int i = 0; i < samples; i++) {
                Quaternionf rock = wellHinge == null ? new Quaternionf() : twist(partR[c][i], across);
                float free = wellHinge == null ? 1 : smoothstep(0, ROCK_FREE, rock.angle());
                Vector3f seated = new Vector3f(out).mul(depth[i] * free).add(hinge).sub(rock.transform(new Vector3f(hinge)));
                targetR[c][i] = rock.slerp(partR[c][i], k[i]);
                targetT[c][i] = seated.lerp(targetT[c][i], k[i]);
            }
        }
        // magazine turn capped forward then backward: seated / hidden keys exact, a shown run never outpaces the cap
        float turnRate = semantic.magTurnRate();
        for (int c = 0; c < parts.size() && turnRate > 0; c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.MAGAZINE && part.channel != MotionChannel.MAGAZINE_DROP) continue;
            Quaternionf[] r = new Quaternionf[samples];
            for (int i = 0; i < samples; i++) r[i] = new Quaternionf(targetR[c][i]);
            for (int pass = 0; pass < 2; pass++) {
                for (int j = 1; j < samples; j++) {
                    int i = pass == 0 ? j : samples - 1 - j, prev = pass == 0 ? i - 1 : i + 1;
                    if (partS[c][i].x <= WEIGHT_EPSILON || partS[c][prev].x <= WEIGHT_EPSILON) continue;
                    float most = turnRate * Math.abs(times[i] - times[prev]);
                    float angle = new Quaternionf(r[prev]).conjugate().mul(r[i]).angle();
                    if (angle > most) r[prev].slerp(r[i], most / angle, r[i]);
                }
            }
            targetR[c] = r;
        }
        // part whose target node sits under another bound part's (round under the MGL front frame): its offset is in
        // that part's rest frame => riders + carried goals compose the parent's motion; -1 none
        int[] parentPart = new int[parts.size()];
        for (int c = 0; c < parts.size(); c++) {
            parentPart[c] = -1;
            if (parts.get(c).under) continue;
            for (int s = targetTable.parentSlots()[parts.get(c).slot]; s >= 0 && parentPart[c] < 0;
                 s = targetTable.parentSlots()[s]) {
                for (int q = 0; q < parts.size(); q++) {
                    if (q != c && !parts.get(q).under && parts.get(q).slot == s) parentPart[c] = q;
                }
            }
        }
        // rider contact per key: source K(t) = O + d + R (K - O); target K'(t) the target part's same offset; hidden => rest
        Vector3f[][] riderSource = new Vector3f[riders.size()][samples];
        Vector3f[][] riderTarget = new Vector3f[riders.size()][samples];
        for (int r = 0; r < riders.size(); r++) {
            int contact = riders.get(r)[0], c = riders.get(r)[1], q = parentPart[c];
            Vector3f origin = parts.get(c).origin;
            for (int i = 0; i < samples; i++) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {  // hidden (round in the pouch / seated): static contact
                    riderSource[r][i] = q < 0 ? sourceK[contact] : moved(sourceK[contact], parts.get(q).origin, partR[q][i],
                            partT[q][i], 1);
                    riderTarget[r][i] = q < 0 ? targetK[contact] : riderAt(riderGrabs.get(r), partOrigins[q], targetR[q][i],
                            targetT[q][i], null, null, null, base[weaponSlot], pivotPosition, targetMetresPerUnit);
                    continue;
                }
                riderSource[r][i] = moved(sourceK[contact], origin, partR[c][i], partT[c][i], 1);
                if (q >= 0) riderSource[r][i] = moved(riderSource[r][i], parts.get(q).origin, partR[q][i], partT[q][i], 1);
                riderTarget[r][i] = riderAt(riderGrabs.get(r), partOrigins[c], turned[c][i], targetT[c][i],
                        q < 0 ? null : partOrigins[q], q < 0 ? null : targetR[q][i], q < 0 ? null : targetT[q][i],
                        base[weaponSlot], pivotPosition, targetMetresPerUnit);
            }
        }
        // charge: hand on the handle from contact through the pull peak; a clip starting with the handle back (bolt
        // release, G36 / M14) keeps handle + bolt at rest until contact, then eases them to the peak
        int[] pull = null;
        int pullRider = -1;
        if (definition.action() == GunAction.CHARGE) {
            // handle rider, else bolt rider (SCAR: handle rides the bolt carrier, rigged as `bolt` + `bolt_grab`)
            for (MotionChannel handle : new MotionChannel[]{MotionChannel.CHARGING_HANDLE, MotionChannel.BOLT}) {
                for (int r = 0; r < riders.size() && pull == null; r++) {
                    int c = riders.get(r)[1];
                    if (parts.get(c).under || parts.get(c).channel != handle) continue;
                    pull = pull(times, partT[c], riderSource[r], handPositions);
                    pullRider = r;
                }
            }
        }
        int trigger = -1;  // pulling hand swapped to the trigger hand: its index
        if (pull != null && hands.get(pull[0]) == MotionChannel.HAND_LEFT && hands.contains(MotionChannel.HAND_RIGHT)) {
            Vector3f grab = riderGrabs.get(pullRider);
            for (Contact k : contacts) {
                if (k.role != RigRole.GRIP_RIGHT || k.under) continue;
                // support hand stays put; contact no earlier than one reach into the clip, handle + bolt at rest
                // until then
                if (semantic.triggerPull() || triggerPull(grab,
                        weaponBaseInverse.transformPosition(k.target.getTranslation(new Vector3f())), targetMetresPerUnit)) {
                    trigger = hands.indexOf(MotionChannel.HAND_RIGHT);
                    int[] w = triggerWindow(times, pull[1], pull[2]);
                    pull[1] = w[0];
                    pull[2] = w[1];
                }
            }
        }
        if (pull != null) {
            int k0 = pull[1], peak = pull[2];
            // forward handle on a caught bolt (non-reciprocating, SCAR NRCH): bolt stays caught until the handle meets it
            int handle = parts.get(riders.get(pullRider)[1]).channel == MotionChannel.CHARGING_HANDLE
                    ? riders.get(pullRider)[1] : -1;
            boolean caught = handle >= 0 && partT[handle][0].length() <= PULL_BACK;
            for (int d = 0; d < parts.size(); d++) {
                Part part = parts.get(d);
                if (part.under || part.channel != MotionChannel.CHARGING_HANDLE && part.channel != MotionChannel.BOLT
                        || partT[d][0].length() <= PULL_BACK && trigger < 0
                        || caught && part.channel == MotionChannel.BOLT && partT[d][0].length() > PULL_BACK) continue;
                Vector3f top = new Vector3f(targetT[d][pull[3]]);
                Quaternionf peakTurn = new Quaternionf(turned[d][pull[3]]);
                targetR[d] = targetR[d].clone();
                for (int i = 0; i <= peak; i++) {
                    float f = smoothstep(times[k0], times[peak], times[i]);
                    targetT[d][i] = new Vector3f(top).mul(f);
                    targetR[d][i] = new Quaternionf().slerp(peakTurn, f);
                }
            }
            for (int r = 0; r < riders.size(); r++) {
                int c = riders.get(r)[1];
                if (parts.get(c).under) continue;
                for (int i = 0; i < samples; i++) {
                    if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                    int q = parentPart[c];
                    riderTarget[r][i] = riderAt(riderGrabs.get(r), partOrigins[c], targetR[c][i], targetT[c][i],
                            q < 0 ? null : partOrigins[q], q < 0 ? null : targetR[q][i], q < 0 ? null : targetT[q][i],
                            base[weaponSlot], pivotPosition, targetMetresPerUnit);
                }
            }
        }

        Vector3f[][] handShift = new Vector3f[hands.size()][samples];
        Quaternionf[][] handOffset = new Quaternionf[hands.size()][samples];
        boolean[][] held = new boolean[hands.size()][samples];
        Vector3f[] contactK = new Vector3f[contactCount];
        Vector3f[] contactShift = new Vector3f[contactCount];
        // shot-cycled part: no hand rides it (M3: crank handle 6 cm off the trigger hand's path)
        boolean shot = switch (definition.action()) {
            case FIRE, FIRE_LAST, FIRE_ADS, FIRE_LAST_ADS -> true;
            default -> false;
        };
        for (int c = 0; c < hands.size(); c++) {
            for (int i = 0; i < samples; i++) {
                System.arraycopy(sourceK, 0, contactK, 0, contactCount);
                System.arraycopy(shift, 0, contactShift, 0, contactCount);
                for (int r = 0; !shot && r < riders.size(); r++) {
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
            int[][] pin = shot ? new int[0][] : pin(times, partT[c], partR[c], partS[c], riderSource[r], riderTarget[r],
                    handPositions, handShift, held, carried(parts.get(c)));
            pins.add(pin);
            if (!parts.get(c).under || !carried(parts.get(c))) continue;
            // own frame, path exact: hand rides the round (host parts: round rides the hand, below)
            for (int[] run : pin) {
                for (int i = run[1]; i < run[2]; i++) {
                    if (partS[c][i].x <= WEIGHT_EPSILON
                            || handPositions[run[0]][i].distance(riderSource[r][i]) >= PIN_REACH) continue;
                    handShift[run[0]][i].set(riderTarget[r][i]).sub(riderSource[r][i]);
                    held[run[0]][i] = true;
                }
            }
        }
        if (pull != null) {
            int side = pull[0], k0 = pull[1], peak = pull[2];
            if (trigger >= 0) {
                int ks = k0, ke = peak;
                while (ks > 0 && times[ks - 1] >= times[k0] - TRIGGER_PULL_REACH) ks--;
                while (ke < samples - 1 && times[ke + 1] <= times[peak] + TRIGGER_PULL_REACH) ke++;
                Vector3f stay = new Vector3f(handPositions[side][0]).add(handShift[side][0]);
                Quaternionf still = sourceHandFrames[side][0].getUnnormalizedRotation(new Quaternionf()).normalize()
                        .mul(handOffset[side][0]);
                for (int i = 0; i < samples; i++) {
                    handShift[side][i].set(stay).sub(handPositions[side][i]);
                    handOffset[side][i] = sourceHandFrames[side][i].getUnnormalizedRotation(new Quaternionf()).normalize()
                            .conjugate().mul(still);
                    held[side][i] = true;
                }
                for (int i = ks; i <= ke; i++) {
                    float w = i < k0 ? smoothstep(times[ks], times[k0], times[i])
                            : i <= peak ? 1 : 1 - smoothstep(times[peak], times[ke], times[i]);
                    // released at the peak: hand stays where it let go while the handle runs home
                    handShift[trigger][i].lerp(new Vector3f(riderTarget[pullRider][Math.min(i, peak)])
                            .sub(handPositions[trigger][i]), w);
                    held[trigger][i] = true;
                }
            } else {
                Vector3f grip = new Vector3f(handPositions[side][k0]).sub(riderSource[pullRider][k0]);
                if (grip.length() > PULL_GRIP) grip.mul(PULL_GRIP / grip.length());
                for (int i = k0; i <= peak; i++) {
                    handShift[side][i].set(riderTarget[pullRider][i]).add(grip).sub(handPositions[side][i]);
                    held[side][i] = true;
                }
            }
        }
        List<Work> works = new ArrayList<>(1);
        boolean pinned = false;
        for (int r = 0; r < riders.size(); r++) {
            Part part = parts.get(riders.get(r)[1]);
            if (part.under || part.channel != MotionChannel.BOLT && part.channel != MotionChannel.CHARGING_HANDLE) continue;
            boolean left = riderGrabs.get(r).x * targetMetresPerUnit < -WORK_SIDE;
            int c = riders.get(r)[1];
            int support = hands.indexOf(MotionChannel.HAND_LEFT);
            for (int[] w : works(times, partT[c], partR[c], partS[c], riderSource[r], handPositions)) {
                int worker = r == pullRider && trigger >= 0 ? trigger : w[0];
                if (semantic.supportPull() && support >= 0 && hands.get(worker) == MotionChannel.HAND_RIGHT) {
                    // left-side handle (BA50, user 2026-12-03): support hand works it while the handle moves,
                    // trigger hand holds its pose
                    int k0 = w[1], k1 = w[2];
                    while (k0 < k1 && partT[c][k0].length() <= PULL_BACK) k0++;
                    while (k1 > k0 && partT[c][k1].length() <= PULL_BACK) k1--;
                    if (partT[c][k0].length() > PULL_BACK) {
                        if (k0 > w[1]) k0--;
                        if (k1 < w[2]) k1++;
                        int ks = k0, ke = k1;
                        while (ks > 0 && times[ks - 1] >= times[k0] - TRIGGER_PULL_REACH) ks--;
                        while (ke < samples - 1 && times[ke + 1] <= times[k1] + TRIGGER_PULL_REACH) ke++;
                        if (!pinned) {  // trigger hand stays on the grip for the clip
                            Vector3f stay = new Vector3f(handPositions[worker][0]).add(handShift[worker][0]);
                            Quaternionf still = sourceHandFrames[worker][0].getUnnormalizedRotation(new Quaternionf())
                                    .normalize().mul(handOffset[worker][0]);
                            for (int i = 0; i < samples; i++) {
                                handShift[worker][i].set(stay).sub(handPositions[worker][i]);
                                handOffset[worker][i] = sourceHandFrames[worker][i].getUnnormalizedRotation(new Quaternionf())
                                        .normalize().conjugate().mul(still);
                                held[worker][i] = true;
                            }
                            pinned = true;
                        }
                        Vector3f fist = new Vector3f(handPositions[worker][k0]).sub(riderSource[r][k0]).mul(-1, 1, 1);
                        for (int i = ks; i <= ke; i++) {
                            float f = i < k0 ? smoothstep(times[ks], times[k0], times[i])
                                    : i <= k1 ? 1 : 1 - smoothstep(times[k1], times[ke], times[i]);
                            handShift[support][i].lerp(new Vector3f(riderTarget[r][i]).add(fist)
                                    .sub(handPositions[support][i]), f);
                            held[support][i] = true;
                        }
                        worker = support;
                    }
                }
                works.add(new Work(hands.get(worker) == MotionChannel.HAND_LEFT ? 1 : 0, left, false, false, times[w[1]],
                        times[w[2]]));
            }
        }
        if (semantic.has(RigRole.BELT_FEED) && beltWork(definition.action())) {
            works.add(new Work(1, true, true, false, times[0], times[samples - 1]));
        }
        if (semantic.gate() != null && tubeLoad(definition.action())) {
            works.add(new Work(-1, false, false, false, times[0], times[samples - 1]));
        }
        for (int c = 0; c < hands.size(); c++) easeFree(times, held[c], handShift[c], handOffset[c]);
        RigNode sourceLever = motionRig.contacts().get(RigRole.SELECTOR);
        if (sourceLever != null && definition.lever() != null && semantic.selector() != null) {
            work(definition.lever(), sourceLever.localTransform().getTranslation(new Vector3f()), semantic.selector(),
                    base[contactSlot(semantic, targetTable, RigRole.SELECTOR)], pivotPosition, targetMetresPerUnit,
                    times, held, handPositions, handShift);
        }
        int folder = hands.indexOf(MotionChannel.HAND_LEFT);
        if (definition.stock() != null && folder >= 0 && semantic.has(RigRole.STOCK_GRAB)) {
            fold(definition, semantic, targetTable, base, pivotPosition, targetMetresPerUnit, times, held[folder],
                    handPositions[folder], handShift[folder]);
        }
        // TODO: base from the loaded magazine def; another magazine in the same gun keeps the seated one's
        if (semantic.magBase() != null) {
            Vector3f targetBase = local.set(weaponBaseInverse).mul(base[contactSlot(semantic, targetTable, RigRole.MAG_SOCKET)])
                    .normalize3x3().transformDirection(new Vector3f(semantic.magBase()));
            float[][] ride = new float[hands.size()][samples];
            Vector3f[][] lean = new Vector3f[hands.size()][samples];
            for (int c = 0; c < parts.size(); c++) {
                Part part = parts.get(c);
                Vector3f sourceBase = part.under ? null : motionRig.magBases().get(part.channel);
                if (sourceBase == null || part.origin == null) continue;
                Vector3f grow = new Vector3f(targetBase).sub(sourceBase);
                for (int side = 0; side < hands.size(); side++) {
                    Vector3f[] rel = new Vector3f[samples];
                    float[] hold = new float[samples];
                    for (int i = 0; i < samples; i++) {
                        if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                        Vector3f lips = new Vector3f(part.origin).add(partT[c][i]);
                        rel[i] = new Vector3f(handPositions[side][i]).sub(lips)
                                .rotate(new Quaternionf(partR[c][i]).conjugate());
                        hold[i] = magHold(rel[i], sourceBase);
                    }
                    float[] ridden = magRide(times, hold, partT[c], rel);
                    for (int i = 0; i < samples; i++) {
                        float f = ridden[i];
                        if (f <= ride[side][i]) continue;
                        ride[side][i] = f;
                        float along = Math.clamp(2 * rel[i].dot(sourceBase) / sourceBase.lengthSquared(), 0F, 1F);
                        Vector3f grip = new Vector3f(grow).mul(along).add(rel[i]).rotate(targetR[c][i]).mul(unitsPerMetre)
                                .add(partOrigins[c]).fma(unitsPerMetre, targetT[c][i]);
                        Vector3f goal = base[weaponSlot].transformPosition(grip).sub(pivotPosition)
                                .mul(targetMetresPerUnit).sub(handPositions[side][i]);
                        lean[side][i] = goal.sub(handShift[side][i]);
                    }
                }
            }
            for (int side = 0; side < hands.size(); side++) lean(times, held[side], ride[side], lean[side], handShift[side]);
        }
        // carried part, visible keys of a run before its pin: origin at the pinned hand's goal - its pin offset
        for (int r = 0; r < riders.size(); r++) {
            int c = riders.get(r)[1];
            if (parts.get(c).under || !carried(parts.get(c))) continue;
            for (int[] run : pins.get(r)) {
                int side = run[0], from = run[1], start = run[2];
                Vector3f offset = new Vector3f(handPositions[side][start]).sub(riderSource[r][start]);
                for (int i = from; i < start; i++) {
                    if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                    Vector3f goal = new Vector3f(handPositions[side][i]).add(handShift[side][i]).sub(offset);
                    Vector3f at = weaponBaseInverse.transformPosition(goal.mul(unitsPerMetre).add(pivotPosition));
                    int q = parentPart[c];
                    if (q >= 0) {  // into the parent's rest frame: O + R^-1 (p - O - d)
                        at.sub(partOrigins[q]).fma(-unitsPerMetre, targetT[q][i])
                                .rotate(new Quaternionf(targetR[q][i]).conjugate()).add(partOrigins[q]);
                    }
                    targetT[c][i] = at.sub(partOrigins[c]).mul(targetMetresPerUnit);
                }
            }
        }

        if (semantic.gate() != null) {
            cradle(semantic, targetTable, base, sourceWeapons, hands, sourceHandFrames, handPositions, handShift,
                    handOffset, contacts, targetK, targetMetresPerUnit, pivotPosition, definition.action(), times,
                    definition.start(), definition.clipEnd());
            boolean chamber = definition.action() == GunAction.LOAD_START_EMPTY;
            if (chamber) {
                for (float[] push : chamberRound(semantic, targetTable, base, weaponBaseInverse, times, parts, partS,
                        partOrigins, targetT, targetR, targetMetresPerUnit)) {
                    works.add(new Work(-1, false, false, true, push[0], push[1]));
                }
            } else {
                seatRound(semantic, targetTable, base, weaponBaseInverse, parts, partS, partOrigins, targetT, targetR,
                        targetMetresPerUnit);
            }
            holdRound(semantic, targetTable, base, weaponSlot, weaponBaseInverse, times, parts, partS, partT, partOrigins,
                    targetT, targetR, sourceWeapons, sourceHandFrames, handPositions, handShift, handOffset,
                    targetMetresPerUnit, pivotPosition, chamber);
            if (chamber) {
                chamberRide(semantic, targetTable, base, weaponBaseInverse, parts, partS, partOrigins, targetT, targetR,
                        targetMetresPerUnit);
            }
        }
        if (semantic.insertDepth() > 0 && semantic.has(RigRole.BREECH)) {
            insert(semantic, targetTable, base, weaponSlot, weaponBaseInverse, parts, parentPart, partS, partOrigins,
                    targetT, targetR, sourceHandFrames, handPositions, handShift, handOffset, targetMetresPerUnit,
                    pivotPosition);
        }
        float[][] releaseValues = release(semantic, targetTable, base, times, parts, partS, targetT, pivotPosition,
                targetMetresPerUnit, hands, handPositions, handShift);

        float[] cross = cross(definition, semantic, targetTable, base, times);
        int crossing = cross == null ? -1 : hands.indexOf(MotionChannel.HAND_LEFT);
        Vector3f crossFeed = cross == null ? null : base[contactSlot(semantic, targetTable, RigRole.BELT_FEED)]
                .getTranslation(new Vector3f()).sub(pivotPosition);
        float crossPlane = cross == null ? 0 : base[contactSlot(semantic, targetTable, RigRole.BREECH)].m30() - pivotPosition.x;
        float crossTop = cross == null ? 0 : crossFeed.y + CROSS_CLEAR * unitsPerMetre;

        float[][] weaponValues = new float[samples][];
        float[][][] handValues = new float[hands.size()][samples][];
        float[][][] partValues = new float[parts.size()][samples][];
        Matrix4f partDelta = new Matrix4f();
        Matrix4f motion = new Matrix4f();
        Matrix4f weaponModel = new Matrix4f();
        Matrix4f weaponModelInverse = new Matrix4f();
        Matrix4f underInverse = under == null ? null : new Matrix4f(under.frame()).invertAffine();
        Matrix4f tucked = new Matrix4f();
        for (int i = 0; i < samples; i++) {
            Matrix4f w = sourceWeapons[i];
            motion.set(w);
            motion.setTranslation(w.getTranslation(h).mul(unitsPerMetre));
            if (cross != null) motion.rotateZ(CROSS_ROLL * cross[i]);
            float tuck = semantic.gate() == null ? 0 : tuck(definition.action(), times[i], definition.start(),
                    definition.clipEnd());
            tucked.translation(new Vector3f(TUCK).mul(tuck * unitsPerMetre)).mul(pivot).mul(motion);
            weaponModel.set(tucked).mul(pivotInverse).mul(base[weaponSlot]);
            weaponValues[i] = trs(local.set(parentInverse).mul(weaponModel));
            weaponModel.invertAffine(weaponModelInverse);
            for (int c = 0; c < hands.size(); c++) {
                hand.set(sourceHandFrames[c][i]);
                hand.getTranslation(h);
                hand.getUnnormalizedRotation(rotation).normalize();
                hand.translationRotate(h.add(handShift[c][i]).mul(unitsPerMetre), rotation.mul(handOffset[c][i]));
                if (c == crossing) cross(hand, crossPlane, crossTop, cross[i]);
                local.set(weaponModelInverse).mul(tucked).mul(hand);
                handValues[c][i] = trs(local);
            }
            for (int c = 0; c < parts.size(); c++) {
                // weapon-frame offset about the rest origin: parent^-1 W0 T(p) T(d) R T(-p) W0^-1 rest S, W0 = weapon at rest
                Part part = parts.get(c);
                Vector3f origin = partOrigins[c];
                partDelta.translation(new Vector3f(targetT[c][i]).mul(unitsPerMetre).add(origin))
                        .rotate(targetR[c][i]).translate(-origin.x, -origin.y, -origin.z);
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
        if (drives(sourceClip, sourceTable, sourceWeapon)) {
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
        if (releaseValues != null) {
            drivers.add(new Track(times, releaseValues,
                    contactSlot(semantic, targetTable, RigRole.MAG_RELEASE) * NodeTable.TRS_STRIDE));
        }
        PoleTrack rightPole = null, leftPole = null;
        for (int c = 0; c < poles.size(); c++) {
            PoleTrack track = new PoleTrack(times, poleValues[c]);
            if (poles.get(c) == MotionChannel.POLE_RIGHT) rightPole = track; else leftPole = track;
        }
        return new Bound(new GltfAnimation(definition.clipKey(), drivers, definition.clipEnd()), rightPole, leftPole,
                under == null ? null : new GltfAnimation(definition.clipKey(), underDrivers, definition.clipEnd()),
                List.copyOf(works));
    }

    /** Some key of bound {@code clip} shows target node {@code slot}. */
    public static boolean shows(GltfAnimation clip, int slot) {
        for (PoseDriver d : clip.drivers()) {
            if (!(d instanceof Track t) || t.offset != slot * NodeTable.TRS_STRIDE) continue;
            for (float[] key : t.values) if (!Track.hidden(key)) return true;
        }
        return false;
    }

    private static boolean drives(GltfAnimation clip, NodeTable table, int slot) {
        return clip.drivers().stream().anyMatch(d -> table.slotOfOffset(d.offset()) == slot);
    }

    /** Per key mirror weight ({@link #CROSS_S}); null => not a belt motion on a right-fed gun. */
    @Nullable
    static float[] cross(MotionDef definition, SemanticRig semantic, NodeTable table, Matrix4f[] base, float[] times) {
        MotionDef.Held held = definition.beltHeld();
        if (held == null || definition.action() != GunAction.BELT_FEED
                && definition.action() != GunAction.BELT_FEED_OPEN && definition.action() != GunAction.BELT_REMOVE
                || !semantic.has(RigRole.BELT_FEED)
                || base[contactSlot(semantic, table, RigRole.BELT_FEED)].m00() <= 0) return null;
        float[] w = new float[times.length];
        for (int i = 0; i < w.length; i++) {
            w[i] = smoothstep(held.from() - CROSS_S, held.from(), times[i])
                    * (1 - smoothstep(held.to(), held.to() + CROSS_S, times[i]));
        }
        return w;
    }

    /**
     * {@code hand} (pivot frame, units) toward its mirror across {@code x = plane} by {@code w}: rotation S R S
     * (palm / fingers mirrored, still a left hand), height raised toward {@code top} peaking mid-crossing.
     */
    static void cross(Matrix4f hand, float plane, float top, float w) {
        if (w <= 0) return;
        Vector3f p = hand.getTranslation(new Vector3f());
        Quaternionf r = hand.getUnnormalizedRotation(new Quaternionf()).normalize();
        Quaternionf m = new Quaternionf(r.x, -r.y, -r.z, r.w);
        Vector3f q = new Vector3f(2 * plane - p.x, p.y, p.z);
        p.lerp(q, w);
        p.y += Math.max(0, top - p.y) * 4 * w * (1 - w);
        hand.translationRotate(p, r.slerp(m, w));
    }

    /**
     * {@link #bind} result: the bound clip, plus either side's elbow pole curve if the motion authored it;
     * {@code underParts}: {@link MotionRig#UNDER} part tracks on the underbarrel's table (bound with one);
     * {@code works}: bolt / charging handle pins.
     */
    public record Bound(GltfAnimation animation, @Nullable PoleTrack rightPole, @Nullable PoleTrack leftPole,
                        @Nullable GltfAnimation underParts, List<Work> works) { }

    /** {@code hand} (0 right, 1 left, -1 none) working a bolt / charging handle ({@link #works}), clip s; {@code left}:
     * grab x < -{@link #WORK_SIDE}; {@code body}: weapon motion + held parts unmirrored too (left shoulder belt reload,
     * user 2026-12-06: mirrored roll shows the side away from the feed, support hand never reaches the tray);
     * {@code hide}: held round hidden ({@link #chamberRound} push: mirrored port = solid side). */
    public record Work(int hand, boolean left, boolean body, boolean hide, float start, float end) { }

    /**
     * Gated tube load: plain mirror on the left shoulder (hand -1, {@code GunPoser#tubeWork}). Body unmirrored REJECTED:
     * eye right of the gun => source -153 deg roll turns port + gate away, tuck pushes the gun off screen left.
     */
    public static boolean tubeLoad(@Nullable GunAction a) {
        return a != null && switch (a) {
            case LOAD_START, LOAD_START_EMPTY, LOAD_LOOP, LOAD_END -> true;
            default -> false;
        };
    }

    /** Belt-fed gun's clip worked by the left hand unmirrored on the left shoulder (charge: bolt / handle works). */
    static boolean beltWork(@Nullable GunAction a) {
        return a != null && switch (a) {
            case RELOAD_TACTICAL, RELOAD_EMPTY, RELOAD_QUICK, MAG_IN_TACTICAL, MAG_IN_EMPTY, LOAD_START, LOAD_START_EMPTY,
                 LOAD_LOOP, LOAD_END, UNLOAD, BELT_LINK, BELT_FEED, BELT_FEED_OPEN, BELT_REMOVE -> true;
            default -> false;
        };
    }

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
     * Ride weight per key: {@code hold} x off-the-seat, kept while the hand stays on it, both ways in time: hand on a
     * seated magazine it is about to pull = already on the target's. Clip ends and steps eased over {@link #MAG_RIDE_IN};
     * {@code rel[i]} null = magazine hidden.
     */
    static float[] magRide(float[] times, float[] hold, Vector3f[] off, Vector3f[] rel) {
        int n = times.length;
        float[] ride = new float[n];
        for (int step = 1; step >= -1; step -= 2) {
            boolean carrying = false;
            float last = 0;
            for (int k = 0, i = step > 0 ? 0 : n - 1; k < n; k++, i += step) {
                if (rel[i] == null) {
                    carrying = false;
                    last = 0;
                    continue;
                }
                float f = carrying && hold[i] >= 0.5F ? hold[i]
                        : hold[i] * smoothstep(MAG_SEATED, MAG_OUT, off[i].length());
                if (k > 0) f = Math.min(f, last + Math.abs(times[i] - times[i - step]) / MAG_RIDE_IN);
                last = f;
                carrying = f >= 0.5F;
                ride[i] = Math.max(ride[i], step > 0 ? f : Math.min(f, (times[i] - times[0]) / MAG_RIDE_IN));
            }
        }
        return ride;
    }

    /**
     * Hand nearest the source paddle (motion contact {@code selector}) over the {@link MotionDef#lever} window: moved
     * with the target paddle nearest the source's.
     */
    private static void work(MotionDef.Held window, Vector3f source, SemanticRig.Selector selector, Matrix4f lever,
                             Vector3f pivot, float metresPerUnit, float[] times, boolean[][] held,
                             Vector3f[][] handPositions, Vector3f[][] handShift) {
        Vector3f paddle = null;
        for (Vector3fc p : selector.paddles()) {
            Vector3f at = lever.transformPosition(p, new Vector3f()).sub(pivot).mul(metresPerUnit);
            if (paddle == null || at.distance(source) < paddle.distance(source)) paddle = at;
        }
        if (paddle == null) return;
        int n = times.length, side = -1;
        float best = Float.MAX_VALUE;
        for (int h = 0; h < handPositions.length; h++) {
            for (int i = 0; i < n; i++) {
                if (times[i] < window.from() || times[i] > window.to()) continue;
                float d = handPositions[h][i].distance(source);
                if (d >= best) continue;
                best = d;
                side = h;
            }
        }
        if (side < 0) return;
        float[] ride = new float[n];
        Vector3f[] lean = new Vector3f[n];
        for (int i = 0; i < n; i++) {
            if (times[i] < window.from() || times[i] > window.to()) continue;
            ride[i] = 1;
            lean[i] = new Vector3f(paddle).sub(source).sub(handShift[side][i]);
        }
        lean(times, held[side], ride, lean, handShift[side]);
    }

    /** Hand on {@code stock_grab} over the {@link MotionDef#stock} window, along its {@link SemanticRig#stows} path. */
    private static void fold(MotionDef definition, SemanticRig semantic, NodeTable table, Matrix4f[] base, Vector3f pivot,
                             float metresPerUnit, float[] times, boolean[] held, Vector3f[] hand, Vector3f[] shift) {
        int n = times.length;
        float[] ride = new float[n];
        Vector3f[] lean = new Vector3f[n];
        int grab = contactSlot(semantic, table, RigRole.STOCK_GRAB);
        for (int i = 0; i < n; i++) {
            if (times[i] < definition.stock().from() || times[i] > definition.stock().to()) continue;
            Vector3f at = new Vector3f();
            for (int slot = grab; slot >= 0; slot = table.parentSlots()[slot]) {
                for (SemanticRig.Stow stow : semantic.stows()) {
                    if (table.slotOfName(stow.node()) != slot) continue;
                    float share = stow.share(definition.folded(times[i]));
                    at.rotateAxis((float) Math.toRadians(stow.turn() * share), stow.axis().x(), stow.axis().y(), stow.axis().z())
                            .fma(share, stow.move());
                }
                int parent = table.parentSlots()[slot];
                Matrix4f local = parent < 0 ? base[slot] : base[parent].invertAffine(new Matrix4f()).mul(base[slot]);
                local.transformPosition(at);
            }
            ride[i] = 1;
            lean[i] = at.sub(pivot).mul(metresPerUnit).sub(hand[i]).sub(shift[i]);
        }
        lean(times, held, ride, lean, shift);
    }

    /**
     * {@code shift += lean * ride}; ride let go / taken up over at least {@code 1.5 |lean| / }{@link #EASE_SPEED}, cut
     * short by the hand's next {@code held} key off the magazine. {@code lean[i]} null = off the magazine.
     */
    static void lean(float[] times, boolean[] held, float[] ride, Vector3f[] lean, Vector3f[] shift) {
        int n = times.length;
        float[] weight = ride.clone();
        Vector3f[] by = lean.clone();
        for (int step = 1; step >= -1; step -= 2) {
            for (int a = step > 0 ? 0 : n - 1; a + step >= 0 && a + step < n; a += step) {
                if (ride[a] < 0.5F || ride[a + step] >= ride[a]) continue;
                int stop = a + step;
                while (stop >= 0 && stop < n && !(held[stop] && ride[stop] <= 0)) stop += step;
                float span = 1.5F * lean[a].length() * ride[a] / EASE_SPEED;
                if (stop >= 0 && stop < n) span = Math.min(span, Math.abs(times[stop] - times[a]));
                for (int i = a + step; i != stop && Math.abs(times[i] - times[a]) < span; i += step) {
                    float w = ride[a] * (1 - smoothstep(0, span, Math.abs(times[i] - times[a])));
                    if (w <= weight[i]) continue;
                    weight[i] = w;
                    if (lean[i] == null) by[i] = lean[a];
                }
            }
        }
        for (int i = 0; i < n; i++) if (by[i] != null) shift[i].fma(weight[i], by[i]);
    }

    /**
     * Hand {@code rel} (magazine frame, origin = lips, m) -> ride weight: smoothstep {@link #MAG_HOLD_FAR} ->
     * {@link #MAG_HOLD_NEAR} of its distance to the lips -> {@code base} segment.
     */
    static float magHold(Vector3f rel, Vector3f base) {
        float s = Math.clamp(rel.dot(base) / base.lengthSquared(), 0F, 1F);
        return smoothstep(MAG_HOLD_FAR, MAG_HOLD_NEAR, new Vector3f(base).mul(s).sub(rel).length());
    }

    /**
     * {@link SemanticRig#press} track (null => no press data or no seated magazine leaving): pressed over
     * {@link #PRESS_LEAD} before each host magazine leaves its seat, held until it is {@link #PRESS_CLEAR} out, released
     * over {@link #PRESS_OUT}; the hand nearest the release (grab) within {@link #PRESS_NEAR} nudged onto it.
     */
    @Nullable
    private static float[][] release(SemanticRig semantic, NodeTable table, Matrix4f[] base, float[] times,
                                     List<Part> parts, Vector3f[][] partS, Vector3f[][] targetT, Vector3f pivotPosition,
                                     float targetMetresPerUnit, List<MotionChannel> hands, Vector3f[][] handPositions,
                                     Vector3f[][] handShift) {
        SemanticRig.Press press = semantic.press();
        if (press == null || !semantic.has(RigRole.MAG_RELEASE)) return null;
        int n = times.length;
        float[] p = new float[n];
        List<float[]> events = new ArrayList<>();
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.MAGAZINE && part.channel != MotionChannel.MAGAZINE_DROP) continue;
            for (int i = 1; i < n; i++) {
                if (partS[c][i - 1].x <= WEIGHT_EPSILON || targetT[c][i - 1].length() > MAG_SEATED
                        || partS[c][i].x <= WEIGHT_EPSILON || targetT[c][i].length() <= MAG_SEATED) continue;
                int j = i;
                while (j < n - 1 && partS[c][j].x > WEIGHT_EPSILON && targetT[c][j].length() < PRESS_CLEAR) j++;
                events.add(new float[]{times[i - 1], times[j]});
            }
        }
        if (events.isEmpty()) return null;
        int grab = contactSlot(semantic, table, semantic.has(RigRole.MAG_RELEASE_GRAB) ? RigRole.MAG_RELEASE_GRAB
                : RigRole.MAG_RELEASE);
        Vector3f point = base[grab].getTranslation(new Vector3f()).sub(pivotPosition).mul(targetMetresPerUnit);
        for (float[] e : events) {
            int peak = 0;
            for (int i = 0; i < n; i++) {
                float f = times[i] <= e[0] ? smoothstep(e[0] - PRESS_LEAD, e[0], times[i])
                        : times[i] <= e[1] ? 1 : 1 - smoothstep(e[1], e[1] + PRESS_OUT, times[i]);
                p[i] = Math.max(p[i], f);
                if (times[i] <= e[0]) peak = i;
            }
            int side = -1;
            float nearest = PRESS_NEAR;
            for (int c = 0; c < hands.size(); c++) {
                float d = new Vector3f(handPositions[c][peak]).add(handShift[c][peak]).distance(point);
                if (d < nearest) {
                    nearest = d;
                    side = c;
                }
            }
            if (side < 0) continue;
            for (int i = 0; i < n; i++) {
                float f = times[i] <= e[0] ? smoothstep(e[0] - PRESS_LEAD, e[0], times[i])
                        : times[i] <= e[1] ? 1 : 1 - smoothstep(e[1], e[1] + PRESS_OUT, times[i]);
                if (f <= 0) continue;
                Vector3f delta = new Vector3f(point).sub(handPositions[side][i]).sub(handShift[side][i]);
                float d = delta.length();
                if (d > 1e-6F) handShift[side][i].add(delta.mul(f * Math.min(PRESS_NUDGE, PRESS_SHARE * d) / d));
            }
        }
        int slot = contactSlot(semantic, table, RigRole.MAG_RELEASE);
        if (!table.isPosable(slot)) throw new IllegalArgumentException("target part mag_release is not TRS-posable");
        int parent = table.parentSlots()[slot];
        Matrix4f parentInverse = parent < 0 ? new Matrix4f() : base[parent].invertAffine(new Matrix4f());
        float[][] values = new float[n][];
        for (int i = 0; i < n; i++) {
            Matrix4f local = new Matrix4f(parentInverse).mul(base[slot])
                    .translate(new Vector3f(press.move()).mul(p[i]))
                    .rotate((float) Math.toRadians(press.turn() * p[i]), press.axis());
            values[i] = trs(local);
        }
        return values;
    }

    /**
     * Right-side handle {@code grab} level with / behind the trigger {@code fist} (weapon-local units, -Z forward;
     * bullpup, L85): the support hand would reach across and behind it => trigger hand pulls (user 2026-12-03).
     */
    static boolean triggerPull(Vector3fc grab, Vector3fc fist, float metresPerUnit) {
        return grab.x() * metresPerUnit > WORK_SIDE && (grab.z() - fist.z()) * metresPerUnit >= -TRIGGER_PULL_AHEAD;
    }

    /**
     * Trigger-hand pull {contact, end} keys: contact {@code k0} moved to {@link #TRIGGER_PULL_REACH} into the clip; end
     * {@code peak}, or {@link #PULL_MIN} past a later contact (handle held at its peak travel until then, then
     * released: SCAR source peaks 0.22 s, before the reach lands).
     */
    static int[] triggerWindow(float[] times, int k0, int peak) {
        int last = times.length - 1;
        while (k0 < last && times[k0] < times[0] + TRIGGER_PULL_REACH) k0++;
        int end = Math.max(peak, k0);
        while (end < last && times[end] - times[k0] < PULL_MIN) end++;
        return new int[]{k0, end};
    }

    /** Target rider contact: rest {@code grab} (weapon-local units) turned {@code r} about {@code origin}, moved {@code d} m;
     * pivot-relative metres. */
    /** {@code p} carried by a part offset about {@code origin}: O + d x scale + R (p - O). */
    private static Vector3f moved(Vector3f p, Vector3f origin, Quaternionf r, Vector3f d, float scale) {
        return new Vector3f(p).sub(origin).rotate(r).add(origin).fma(scale, d);
    }

    /** Weapon-local {@code grab} moved by its part (+ that part's parent part, {@code parentOrigin} non-null) -> pivot
     * frame m. */
    private static Vector3f riderAt(Vector3f grab, @Nullable Vector3f origin, @Nullable Quaternionf r, @Nullable Vector3f d,
                                    @Nullable Vector3f parentOrigin, @Nullable Quaternionf parentR,
                                    @Nullable Vector3f parentD, Matrix4f weaponBase, Vector3f pivot, float metresPerUnit) {
        Vector3f at = origin == null ? new Vector3f(grab) : moved(grab, origin, r, d, 1 / metresPerUnit);
        if (parentOrigin != null) at = moved(at, parentOrigin, parentR, parentD, 1 / metresPerUnit);
        return weaponBase.transformPosition(at).sub(pivot).mul(metresPerUnit);
    }

    /**
     * Charge pull of a handle rider: {hand, contact key, pull end key, peak travel key}. Peak = last key of the farthest handle key's run within
     * {@link #PULL_HOLD} of it (held back; release-only clip: its back plateau); contact = first key up to
     * it with a source hand within {@link #PULL_CONTACT} of the rider, else its closest within {@link #PIN_REACH}, moved
     * back to {@link #PULL_MIN} before the peak; null => handle never back or no hand reaches it.
     */
    @Nullable
    static int[] pull(float[] times, Vector3f[] partT, Vector3f[] rider, Vector3f[][] hands) {
        int peak = 0;
        for (int i = 1; i < times.length; i++) if (partT[i].length() > partT[peak].length()) peak = i;
        if (partT[peak].length() <= PULL_BACK) return null;
        float top = partT[peak].length();
        while (peak + 1 < times.length && partT[peak + 1].length() >= PULL_HOLD * top) peak++;  // held back
        int hand = -1, contact = -1;
        first:
        for (int i = 0; i <= peak; i++) {
            for (int c = 0; c < hands.length; c++) {
                if (hands[c][i].distance(rider[i]) < PULL_CONTACT) {
                    hand = c;
                    contact = i;
                    break first;
                }
            }
        }
        if (contact < 0) {
            float best = PIN_REACH;
            for (int i = 0; i <= peak; i++) {
                for (int c = 0; c < hands.length; c++) {
                    float d = hands[c][i].distance(rider[i]);
                    if (d < best) {
                        best = d;
                        hand = c;
                        contact = i;
                    }
                }
            }
        }
        if (hand < 0) return null;
        while (contact > 0 && times[peak] - times[contact] < PULL_MIN) contact--;
        return new int[]{hand, contact, peak, peak};
    }

    /** Twist of {@code q} about unit {@code axis} (swing-twist); no turn about it => identity. */
    static Quaternionf twist(Quaternionf q, Vector3f axis) {
        float d = q.x * axis.x + q.y * axis.y + q.z * axis.z;
        Quaternionf t = new Quaternionf(axis.x * d, axis.y * d, axis.z * d, q.w);
        float n = t.lengthSquared();
        return n < WEIGHT_EPSILON ? new Quaternionf() : t.normalize();
    }

    /**
     * Front-loaded tube ({@link SemanticRig#insertDepth}): each visible ROUND key's base (seat, depth behind the socket
     * toward the breech) within {@link #INSERT_CAPTURE} of the bore line eased onto it and its swing off the bore removed
     * (roll kept) over the last {@link #INSERT_APPROACH} before the muzzle, wholly once inside; a hand carrying it takes the same rigid
     * correction. Retargeted hand goals otherwise slide a 40 mm booster into a 41 mm bore off axis.
     */
    private static void insert(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base, int weaponSlot,
                               Matrix4f weaponBaseInverse, List<Part> parts, int[] parentPart, Vector3f[][] partS,
                               Vector3f[] partOrigins, Vector3f[][] targetT, Quaternionf[][] targetR,
                               Matrix4f[][] sourceHandFrames, Vector3f[][] handPositions, Vector3f[][] handShift,
                               Quaternionf[][] handOffset, float targetMetresPerUnit, Vector3f pivotPosition) {
        float unitsPerMetre = 1F / targetMetresPerUnit;
        Vector3f socket = weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, targetTable, RigRole.LOAD_SOCKET)].getTranslation(new Vector3f()));
        Vector3f axis = weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, targetTable, RigRole.BREECH)].getTranslation(new Vector3f())).sub(socket).normalize();
        float depth = semantic.insertDepth();
        Quaternionf weaponTurn = base[weaponSlot].getUnnormalizedRotation(new Quaternionf()).normalize();
        Vector3f seat = new Vector3f(axis).mul(depth);
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.ROUND || parentPart[c] >= 0) continue;
            targetT[c] = targetT[c].clone();
            targetR[c] = targetR[c].clone();
            for (int i = 0; i < targetT[c].length; i++) {
                if (partS[c][i].x <= WEIGHT_EPSILON) continue;
                Vector3f d = targetT[c][i];
                Quaternionf r = targetR[c][i];
                Vector3f based = r.transform(new Vector3f(seat)).add(d);
                Vector3f lateral = new Vector3f(axis).mul(-based.dot(axis)).add(based);
                float w = smoothstep(-INSERT_APPROACH, 0, based.dot(axis))
                        * (1 - smoothstep(INSERT_CAPTURE, 2 * INSERT_CAPTURE, lateral.length()));
                if (w <= 0) continue;
                float along = r.x * axis.x + r.y * axis.y + r.z * axis.z;
                Quaternionf roll = new Quaternionf(axis.x * along, axis.y * along, axis.z * along, r.w);
                Quaternionf turned = roll.lengthSquared() > 1e-12F ? new Quaternionf(r).slerp(roll.normalize(), w)
                        : new Quaternionf(r);
                Vector3f moved = turned.transform(new Vector3f(seat)).negate().add(based).fma(-w, lateral);
                // x -> d' + R' R^-1 (x - d), weapon-local metres about the socket
                Quaternionf delta = new Quaternionf(turned).mul(new Quaternionf(r).conjugate());
                for (int side = 0; side < handPositions.length; side++) {
                    Vector3f hand = weaponBaseInverse.transformPosition(new Vector3f(handPositions[side][i])
                            .add(handShift[side][i]).mul(unitsPerMetre).add(pivotPosition)).sub(socket)
                            .mul(targetMetresPerUnit);
                    Vector3f toSeat = new Vector3f(hand).sub(based);
                    Vector3f span = new Vector3f(d).sub(based);
                    float t = Math.clamp(toSeat.dot(span) / Math.max(span.lengthSquared(), 1e-12F), 0F, 1F);
                    float hold = 1 - smoothstep(INSERT_HOLD, 2 * INSERT_HOLD, toSeat.fma(-t, span).length());
                    if (hold <= 0) continue;
                    Vector3f goal = delta.transform(new Vector3f(hand).sub(d)).add(moved);
                    Vector3f shift = base[weaponSlot].transformDirection(goal.sub(hand).mul(hold * unitsPerMetre))
                            .mul(targetMetresPerUnit);
                    handShift[side][i] = new Vector3f(handShift[side][i]).add(shift);
                    Quaternionf turn = new Quaternionf().slerp(delta, hold);
                    Quaternionf source = sourceHandFrames[side][i].getUnnormalizedRotation(new Quaternionf()).normalize();
                    handOffset[side][i] = new Quaternionf(source).conjugate().mul(new Quaternionf(weaponTurn).mul(turn)
                            .mul(new Quaternionf(weaponTurn).conjugate())).mul(source).mul(handOffset[side][i]);
                }
                targetT[c][i] = moved;
                targetR[c][i] = turned;
            }
        }
    }

    /** {@link #TUCK} share at clip time {@code t} of a motion spanning {@code [start, end]}. */
    static float tuck(@Nullable GunAction action, float t, float start, float end) {
        return action == null ? 0 : switch (action) {
            case LOAD_START, LOAD_START_EMPTY -> smoothstep(start, end, t);
            case LOAD_LOOP -> 1;
            case LOAD_END -> 1 - smoothstep(start, end, t);
            default -> 0;
        };
    }

    /** Twist of {@code q} about unit {@code axis}, rad in (-pi, pi]. */
    static float roll(Quaternionfc q, Vector3fc axis) {
        float phi = 2 * (float) Math.atan2(q.x() * axis.x() + q.y() * axis.y() + q.z() * axis.z(), q.w());
        return phi > Math.PI ? phi - (float) (2 * Math.PI) : phi < -Math.PI ? phi + (float) (2 * Math.PI) : phi;
    }

    /**
     * New {@code source}-relative offset of rotation {@code turn * source * offset}, forearm (hand -Y) tipped by
     * {@code weight} to leave the plane normal to unit {@code out} at >= {@link #CRADLE_LEAVE}.
     */
    static Quaternionf tipOut(Quaternionf turn, Quaternionf source, Quaternionf offset, Vector3fc out, float weight) {
        return tipOut(turn, source, offset, out, weight, CRADLE_LEAVE);
    }

    /** {@link #tipOut} leaving at >= {@code angle} rad. */
    static Quaternionf tipOut(Quaternionf turn, Quaternionf source, Quaternionf offset, Vector3fc out, float weight,
                              float angle) {
        float leave = (float) Math.sin(angle);
        Vector3f elbow = new Quaternionf(turn).mul(source).mul(offset).transform(new Vector3f(0, -1, 0));
        float lean = elbow.dot(out);
        Quaternionf total = new Quaternionf(turn);
        if (lean < leave && weight > 0) {
            Vector3f flat = new Vector3f(elbow).fma(-lean, out);
            Vector3f goal = flat.lengthSquared() > 1e-8F
                    ? flat.normalize().mul((float) Math.cos(angle)).fma(leave, out) : new Vector3f(out);
            total.premul(new Quaternionf().slerp(new Quaternionf().rotationTo(elbow, goal), weight));
        }
        return new Quaternionf(source).conjugate().mul(total).mul(source).mul(offset);
    }

    /**
     * Support (left) fist cradling a gated tube's forend: roll about the bore kept as {@code CRADLE_ROLL tanh(phi /
     * CRADLE_ROLL)}, the rest turns the fist back round the bore (under the rolled gun); forearm {@link #tipOut} with
     * that turn or a load cycle. Hand frame gun-attached.
     */
    private static void cradle(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base, Matrix4f[] sourceWeapons,
                               List<MotionChannel> hands, Matrix4f[][] sourceHandFrames, Vector3f[][] handPositions,
                               Vector3f[][] handShift, Quaternionf[][] handOffset, List<Contact> contacts,
                               Vector3f[] targetK, float targetMetresPerUnit, Vector3f pivotPosition,
                               @Nullable GunAction action, float[] times, float start, float end) {
        int side = hands.indexOf(MotionChannel.HAND_LEFT);
        if (side < 0) return;
        Vector3f bore = base[contactSlot(semantic, targetTable, RigRole.MUZZLE)].getTranslation(new Vector3f())
                .sub(base[contactSlot(semantic, targetTable, RigRole.BREECH)].getTranslation(new Vector3f())).normalize();
        Vector3f axis = base[contactSlot(semantic, targetTable, RigRole.BREECH)].getTranslation(new Vector3f())
                .sub(pivotPosition).mul(targetMetresPerUnit);
        List<Vector3f> holds = new ArrayList<>(2);
        for (int k = 0; k < contacts.size(); k++) {
            RigRole role = contacts.get(k).role;
            if (!contacts.get(k).under && (role == RigRole.GRIP_LEFT || role == RigRole.PUMP_GRAB)) holds.add(targetK[k]);
        }
        Quaternionf q = new Quaternionf();
        for (int i = 0; i < handPositions[side].length; i++) {
            float phi = roll(sourceWeapons[i].getUnnormalizedRotation(q).normalize(), bore);
            float excess = phi - CRADLE_ROLL * (float) Math.tanh(phi / CRADLE_ROLL);
            Vector3f p = new Vector3f(handPositions[side][i]).add(handShift[side][i]);
            float near = Float.MAX_VALUE;
            for (Vector3f k : holds) near = Math.min(near, p.distance(k));
            float w = 1 - smoothstep(CRADLE_NEAR, 2 * CRADLE_NEAR, near);
            float cycle = action == null ? 0 : switch (action) {
                case LOAD_START, LOAD_START_EMPTY -> smoothstep(start, start + CRADLE_EASE, times[i]);
                case LOAD_LOOP -> 1;
                case LOAD_END -> 1 - smoothstep(end - CRADLE_EASE, end, times[i]);
                default -> 0;
            };
            float tipped = w * Math.max(cycle, smoothstep(0, CRADLE_TIP, Math.abs(excess)));
            if (tipped <= 0) continue;
            Quaternionf turn = new Quaternionf().rotationAxis(-excess * w, bore);
            Vector3f moved = turn.transform(new Vector3f(p).sub(axis)).add(axis);
            Quaternionf source = sourceHandFrames[side][i].getUnnormalizedRotation(new Quaternionf()).normalize();
            Vector3f out = new Vector3f(moved).sub(axis);
            out.fma(-out.dot(bore), bore).normalize();
            handShift[side][i] = new Vector3f(handShift[side][i]).add(moved.sub(p));
            handOffset[side][i] = tipOut(turn, source, handOffset[side][i], out, tipped);
        }
    }

    /**
     * Gated tube: each shown held round run slid along the tube, deepest rim = seated rim, held there after it. Source
     * port -> seat != target's (TACZ M1014 on the M4: up through the tube 26 mm ahead of the mouth, then back 20 mm).
     */
    private static void seatRound(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base, Matrix4f weaponBaseInverse,
                                  List<Part> parts, Vector3f[][] partS, Vector3f[] partOrigins, Vector3f[][] targetT,
                                  Quaternionf[][] targetR, float targetMetresPerUnit) {
        SemanticRig.HeldRound held = semantic.heldRound();
        if (held == null) return;
        Vector3f back = weaponBaseInverse.transformPosition(base[contactSlot(semantic, targetTable, RigRole.BREECH)]
                .getTranslation(new Vector3f())).sub(weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, targetTable, RigRole.MUZZLE)].getTranslation(new Vector3f()))).normalize();
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.ROUND) continue;
            Vector3f rim = weaponBaseInverse.transformPosition(base[part.slot].transformPosition(new Vector3f(held.base())))
                    .sub(partOrigins[c]);
            float seat = rim.dot(back) * targetMetresPerUnit;  // seated rim along the tube, m from the socket
            int samples = targetT[c].length;
            targetT[c] = targetT[c].clone();
            float[] along = new float[samples];
            float first = 0;  // slide of the run shown at key 0
            for (int i = 0; i < samples; ) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {
                    i++;
                    continue;
                }
                int from = i, deepest = i;
                for (; i < samples && partS[c][i].x > WEIGHT_EPSILON; i++) {
                    along[i] = targetR[c][i].transform(new Vector3f(rim)).dot(back) * targetMetresPerUnit
                            + targetT[c][i].dot(back);
                    if (along[i] < along[deepest]) deepest = i;
                }
                // shown through the last key (loop tail: next round on its way, wraps onto key 0) => not inserted
                // here: key 0 run's slide, continuous across the wrap
                boolean wraps = i == samples && from > 0;
                float slide = wraps ? first : seat - along[deepest];
                if (from == 0) first = slide;
                for (int k = from; k < i; k++) {
                    float hold = !wraps && k > deepest ? Math.min(0, along[deepest] - along[k]) : 0;
                    targetT[c][k] = new Vector3f(back).mul(slide + hold).add(targetT[c][k]);
                }
            }
        }
    }

    /** Ejection direction (eject +X), weapon-local unit. */
    private static Vector3f ejectOut(SemanticRig semantic, NodeTable table, Matrix4f[] base, Matrix4f weaponBaseInverse) {
        return weaponBaseInverse.transformDirection(base[contactSlot(semantic, table, RigRole.EJECT)]
                .transformDirection(new Vector3f(1, 0, 0))).normalize();
    }

    /** Chambered rim ({@code chamber_seat}, else held_round {@code mineassaultChamberRim}), weapon-local units. */
    static Vector3f chamberRim(SemanticRig semantic, NodeTable table, Matrix4f[] base, Matrix4f weaponBaseInverse) {
        if (semantic.has(RigRole.CHAMBER_SEAT)) {
            return weaponBaseInverse.transformPosition(base[contactSlot(semantic, table, RigRole.CHAMBER_SEAT)]
                    .getTranslation(new Vector3f()));
        }
        Vector3fc rim = semantic.heldRound().chamber();
        if (rim == null) {
            throw new IllegalArgumentException("loadStartEmpty needs chamber_seat or held_round mineassaultChamberRim");
        }
        return weaponBaseInverse.transformPosition(base[contactSlot(semantic, table, RigRole.HELD_ROUND)]
                .transformPosition(new Vector3f(rim)));
    }

    /** Per key: bolt displacement back along {@code back}, m (>= 0; no bolt part => 0). */
    private static float[] boltOpen(List<Part> parts, Vector3f[][] targetT, Vector3f back, int samples) {
        float[] open = new float[samples];
        for (int c = 0; c < parts.size(); c++) {
            if (parts.get(c).under || parts.get(c).channel != MotionChannel.BOLT) continue;
            for (int k = 0; k < samples; k++) open[k] = Math.max(0, targetT[c][k].dot(back));
        }
        return open;
    }

    /** Bore direction muzzle -> breech, weapon-local unit. */
    private static Vector3f back(SemanticRig semantic, NodeTable table, Matrix4f[] base, Matrix4f weaponBaseInverse) {
        return weaponBaseInverse.transformPosition(base[contactSlot(semantic, table, RigRole.BREECH)]
                .getTranslation(new Vector3f())).sub(weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, table, RigRole.MUZZLE)].getTranslation(new Vector3f()))).normalize();
    }

    /** Held round {@code targetT} (m) with its rim (origin offset {@code rim}, units) on the open bolt face, seated axes. */
    private static Vector3f onBolt(Vector3f chamberRim, Vector3f back, float open, Vector3f rim, Vector3f partOrigin,
                                   float metresPerUnit) {
        return new Vector3f(chamberRim).fma(open / metresPerUnit, back).sub(rim).sub(partOrigin).mul(metresPerUnit);
    }

    /**
     * loadStartEmpty: each shown held round run eased onto {@link #CHAMBER_OFF} outside the ejection port (seated
     * alignment) by its last {@link #CHAMBER_PUSH} s, then pushed in through the port onto the open bolt's face (rim
     * = chambered rim + bolt travel); the bolt carries it home ({@link #chamberRide}). Returns push windows, clip s.
     */
    private static List<float[]> chamberRound(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base,
                                     Matrix4f weaponBaseInverse, float[] times, List<Part> parts, Vector3f[][] partS,
                                     Vector3f[] partOrigins, Vector3f[][] targetT, Quaternionf[][] targetR,
                                     float targetMetresPerUnit) {
        SemanticRig.HeldRound held = semantic.heldRound();
        List<float[]> pushes = new ArrayList<>(1);
        if (held == null) return pushes;
        Vector3f eject = ejectOut(semantic, targetTable, base, weaponBaseInverse);
        Vector3f back = back(semantic, targetTable, base, weaponBaseInverse);
        Vector3f chamber = chamberRim(semantic, targetTable, base, weaponBaseInverse);
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.ROUND) continue;
            Vector3f rim = weaponBaseInverse.transformPosition(base[part.slot].transformPosition(new Vector3f(held.base())))
                    .sub(partOrigins[c]);
            int samples = targetT[c].length;
            float[] open = boltOpen(parts, targetT, back, samples);
            targetT[c] = targetT[c].clone();
            targetR[c] = targetR[c].clone();
            for (int i = 0; i < samples; ) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {
                    i++;
                    continue;
                }
                int from = i;
                while (i < samples && partS[c][i].x > WEIGHT_EPSILON) i++;
                float end = times[i - 1], push = Math.max(times[from], end - CHAMBER_PUSH);
                int at = from;
                while (at < i - 1 && times[at] < push) at++;
                Vector3f outside = onBolt(chamber, back, open[at], rim, partOrigins[c], targetMetresPerUnit)
                        .fma(CHAMBER_OFF, eject);
                Vector3f reach = new Vector3f(outside).sub(targetT[c][at]);
                pushes.add(new float[]{push, end});
                for (int k = from; k < i; k++) {
                    if (times[k] < push) {
                        float w = smoothstep(times[from], push, times[k]);
                        targetT[c][k] = new Vector3f(targetT[c][k]).fma(w, reach);
                        targetR[c][k] = new Quaternionf(targetR[c][k]).slerp(new Quaternionf(), w);
                    } else {
                        Vector3f face = onBolt(chamber, back, open[k], rim, partOrigins[c], targetMetresPerUnit);
                        targetT[c][k] = new Vector3f(outside).lerp(face, smoothstep(push, end, times[k]));
                        targetR[c][k] = new Quaternionf();
                    }
                }
            }
        }
        return pushes;
    }

    /**
     * loadStartEmpty, after {@link #holdRound} (hand let go): a placed round stays shown on the bolt face while the
     * bolt closes, hidden once it is home ({@link #CHAMBER_SHUT}).
     */
    private static void chamberRide(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base,
                                    Matrix4f weaponBaseInverse, List<Part> parts, Vector3f[][] partS,
                                    Vector3f[] partOrigins, Vector3f[][] targetT, Quaternionf[][] targetR,
                                    float targetMetresPerUnit) {
        SemanticRig.HeldRound held = semantic.heldRound();
        if (held == null) return;
        Vector3f back = back(semantic, targetTable, base, weaponBaseInverse);
        Vector3f chamber = chamberRim(semantic, targetTable, base, weaponBaseInverse);
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.ROUND) continue;
            Vector3f rim = weaponBaseInverse.transformPosition(base[part.slot].transformPosition(new Vector3f(held.base())))
                    .sub(partOrigins[c]);
            int samples = targetT[c].length;
            float[] open = boltOpen(parts, targetT, back, samples);
            partS[c] = partS[c].clone();
            for (int i = 1; i < samples; i++) {
                if (partS[c][i].x > WEIGHT_EPSILON || partS[c][i - 1].x <= WEIGHT_EPSILON) continue;
                Vector3f shown = new Vector3f(partS[c][i - 1]);
                for (; i < samples && open[i] > CHAMBER_SHUT; i++) {
                    partS[c][i] = new Vector3f(shown);
                    targetT[c][i] = onBolt(chamber, back, open[i], rim, partOrigins[c], targetMetresPerUnit);
                    targetR[c][i] = new Quaternionf();
                }
                if (i < samples) {  // first hidden key chambered too: no slide toward the source pose between keys
                    targetT[c][i] = onBolt(chamber, back, open[i], rim, partOrigins[c], targetMetresPerUnit);
                    targetR[c][i] = new Quaternionf();
                }
            }
        }
    }

    /**
     * Gated tube: carrying hand's fist end onto the shown held round (rim inset, out of the port, sideways off the
     * eye), at the stop plane once the rim passes it (tube mouth; {@code chamber}: receiver wall off the ejection
     * port); forearm {@link #tipOut}; eased at each shown run's ends.
     */
    private static void holdRound(SemanticRig semantic, NodeTable targetTable, Matrix4f[] base, int weaponSlot,
                                  Matrix4f weaponBaseInverse, float[] times, List<Part> parts, Vector3f[][] partS,
                                  Vector3f[][] partT, Vector3f[] partOrigins, Vector3f[][] targetT,
                                  Quaternionf[][] targetR, Matrix4f[] sourceWeapons, Matrix4f[][] sourceHandFrames,
                                  Vector3f[][] handPositions, Vector3f[][] handShift, Quaternionf[][] handOffset,
                                  float targetMetresPerUnit, Vector3f pivotPosition, boolean chamber) {
        SemanticRig.HeldRound held = semantic.heldRound();
        SemanticRig.Gate gate = semantic.gate();
        if (held == null || gate == null) return;
        float unitsPerMetre = 1F / targetMetresPerUnit;
        Vector3f back = weaponBaseInverse.transformPosition(base[contactSlot(semantic, targetTable, RigRole.BREECH)]
                .getTranslation(new Vector3f())).sub(weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, targetTable, RigRole.MUZZLE)].getTranslation(new Vector3f()))).normalize();
        Vector3f mouth = weaponBaseInverse.transformPosition(base[contactSlot(semantic, targetTable, RigRole.LOAD_GATE)]
                .transformPosition(new Vector3f(gate.mouth())));
        Vector3f port = weaponBaseInverse.transformPosition(base[contactSlot(semantic, targetTable, RigRole.LOAD_SOCKET)]
                .getTranslation(new Vector3f())).sub(weaponBaseInverse.transformPosition(
                base[contactSlot(semantic, targetTable, RigRole.BREECH)].getTranslation(new Vector3f())));
        port.fma(-port.dot(back), back).normalize();
        // stop plane: tube mouth along the bore, or (chamber) the receiver wall along the ejection port normal
        Vector3f stopDir = new Vector3f(back), stop = mouth;
        if (chamber) {
            stopDir = ejectOut(semantic, targetTable, base, weaponBaseInverse);
            port = new Vector3f(stopDir);
        }
        Vector3f lateral = new Vector3f(back).cross(port).normalize();
        Matrix4f weaponAxes = new Matrix4f(weaponBaseInverse).normalize3x3();
        Vector3f bore = base[weaponSlot].transformDirection(new Vector3f(back)).negate().normalize();
        Vector3f line = base[contactSlot(semantic, targetTable, RigRole.BREECH)].getTranslation(new Vector3f())
                .sub(pivotPosition).mul(targetMetresPerUnit);
        int samples = times.length;
        for (int c = 0; c < parts.size(); c++) {
            Part part = parts.get(c);
            if (part.under || part.channel != MotionChannel.ROUND) continue;
            Vector3f rim = weaponBaseInverse.transformPosition(base[part.slot].transformPosition(new Vector3f(held.base())))
                    .sub(partOrigins[c]);
            Vector3f tip = weaponBaseInverse.transformPosition(base[part.slot].transformPosition(new Vector3f(held.nose())))
                    .sub(partOrigins[c]);
            Vector3f at = part.origin == null ? new Vector3f() : part.origin;  // source round = origin + offset
            if (chamber) {  // port wall off the round on the open bolt face
                float[] open = boltOpen(parts, targetT, back, targetT[c].length);
                float wide = 0;
                for (float o : open) wide = Math.max(wide, o);
                stop = chamberRim(semantic, targetTable, base, weaponBaseInverse).fma(wide / targetMetresPerUnit, back)
                        .fma(CHAMBER_WALL / targetMetresPerUnit, stopDir);
            }
            Vector3f[][] shift = new Vector3f[handPositions.length][samples];
            float[][] weight = new float[handPositions.length][samples];
            for (int i = 0; i < samples; ) {
                if (partS[c][i].x <= WEIGHT_EPSILON) {
                    i++;
                    continue;
                }
                int from = i;
                while (i < samples && partS[c][i].x > WEIGHT_EPSILON) i++;
                int side = -1;
                float best = HOLD_REACH;
                for (int h = 0; h < handPositions.length; h++) {
                    float sum = 0;
                    for (int k = from; k < i; k++) sum += handPositions[h][k].distance(new Vector3f(partT[c][k]).add(at));
                    if (sum / (i - from) < best) {
                        best = sum / (i - from);
                        side = h;
                    }
                }
                if (side < 0) continue;
                Vector3f[] full = new Vector3f[i - from];
                for (int k = from; k < i; k++) {
                    Vector3f origin = new Vector3f(targetT[c][k]).mul(unitsPerMetre).add(partOrigins[c]);
                    Vector3f r = targetR[c][k].transform(new Vector3f(rim)).add(origin);
                    Vector3f n = targetR[c][k].transform(new Vector3f(tip)).add(origin).sub(r).normalize();
                    float out = new Vector3f(r).sub(stop).dot(stopDir) * targetMetresPerUnit;
                    // eye direction in weapon-local axes at this key: gun motion rotation undone
                    Vector3f eye = weaponAxes.transformDirection(sourceWeapons[k].getUnnormalizedRotation(new Quaternionf())
                            .normalize().conjugate().transform(new Vector3f(HOLD_EYE)));
                    Vector3f fist = new Vector3f(r).fma(Math.max(0, -out) * unitsPerMetre, stopDir)
                            .fma(HOLD_INSET * smoothstep(0, HOLD_PUSH, out) * unitsPerMetre, n)
                            .fma((chamber ? CHAMBER_HOLD_OUT : HOLD_DROP) * unitsPerMetre, port)
                            .fma((lateral.dot(eye) > 0 ? -1 : 1) * (chamber ? CHAMBER_HOLD_SIDE : HOLD_SIDE) * unitsPerMetre,
                                    lateral);
                    Vector3f goal = base[weaponSlot].transformPosition(fist).sub(pivotPosition).mul(targetMetresPerUnit);
                    full[k - from] = goal.sub(handPositions[side][k]).sub(handShift[side][k]);
                }
                // fist on the round's spot as it appears (loop wraps onto its own end: shown at key 0 = held)
                float in = holdEase(full[0].length());
                for (int k = from - 1; k >= 0 && times[k] > times[from] - in && shift[side][k] == null; k--) {
                    weight[side][k] = smoothstep(times[from] - in, times[from], times[k]);
                    shift[side][k] = new Vector3f(full[0]).mul(weight[side][k]);
                }
                for (int k = from; k < i; k++) {
                    weight[side][k] = 1;
                    shift[side][k] = new Vector3f(full[k - from]);
                }
                Vector3f last = full[full.length - 1];
                float outEase = Math.max(holdEase(last.length()), chamber ? CHAMBER_RELEASE : 0);
                // chamber: fist backs out of the port before rejoining the source path (straight blend crossed the receiver)
                Vector3f clear = base[weaponSlot].transformDirection(new Vector3f(stopDir)).normalize()
                        .mul(chamber ? CHAMBER_BACK_OFF : 0);
                for (int k = i; k < samples && times[k] < times[i - 1] + outEase; k++) {
                    weight[side][k] = 1 - smoothstep(times[i - 1], times[i - 1] + outEase, times[k]);
                    float w = weight[side][k];
                    shift[side][k] = new Vector3f(last).mul(w).fma(4 * w * (1 - w), clear);
                }
            }
            for (int h = 0; h < handPositions.length; h++) {
                for (int k = 0; k < samples; k++) {
                    if (shift[h][k] == null) continue;
                    handShift[h][k] = new Vector3f(handShift[h][k]).add(shift[h][k]);
                    // forearm out of the gun at the fist (radial off the bore line), as the cradled support hand
                    Vector3f out = new Vector3f(handPositions[h][k]).add(handShift[h][k]).sub(line);
                    out.fma(-out.dot(bore), bore).normalize();
                    Quaternionf source = sourceHandFrames[h][k].getUnnormalizedRotation(new Quaternionf()).normalize();
                    handOffset[h][k] = tipOut(new Quaternionf(), source, handOffset[h][k], out, weight[h][k],
                            chamber ? CHAMBER_LEAVE : CRADLE_LEAVE);
                }
            }
        }
    }

    /** Carrying fist ease, s, for a {@code metres} offset. */
    static float holdEase(float metres) {
        return Math.max(HOLD_EASE, metres / HOLD_SPEED);
    }

    /** 0 at {@code a}, 1 at {@code b} (either order), smoothstep between. */
    public static float smoothstep(float a, float b, float x) {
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
     * rider (mean, {@code < }{@link #PIN_REACH}; turning rider: over the keys in reach, {@link #PIN_THROW}) keeps its offset at its nearest key to the target rider from that key
     * until the run end or the source hand's release (rider farther than {@link #PIN_REACH}, or their offset changing
     * faster than {@link #PIN_SLIP}), held. Source hands trail their bolt by up to 86 mm (TACZ kar98 cycle). -> {hand,
     * run start, pin start} per pinned run.
     */
    static int[][] pin(float[] times, Vector3f[] partT, Quaternionf[] partR, Vector3f[] partS, Vector3f[] riderSource,
                       Vector3f[] riderTarget, Vector3f[][] hands, Vector3f[][] shift, boolean[][] held) {
        return pin(times, partT, partR, partS, riderSource, riderTarget, hands, shift, held, false);
    }

    /** {@code slides}: a hand on a carried part keeps its own slide along it; frozen, it jumped back when let go. */
    static int[][] pin(float[] times, Vector3f[] partT, Quaternionf[] partR, Vector3f[] partS, Vector3f[] riderSource,
                       Vector3f[] riderTarget, Vector3f[][] hands, Vector3f[][] shift, boolean[][] held, boolean slides) {
        List<int[]> pinned = new ArrayList<>(1);
        for (int[] run : runs(times, partT, partR, partS)) {
            int[] pin = pinRun(times, run[0], run[1], partR, riderSource, riderTarget, hands, shift, held, slides);
            if (pin != null) pinned.add(pin);
        }
        return pinned.toArray(new int[0][]);
    }

    private static boolean carried(Part part) {
        return part.channel.grab() == part.channel.origin();
    }

    /** Rider runs: {first, last} key of visible keys moving +-1 key, gaps {@code <= }{@link #PIN_GAP} merged. */
    static List<int[]> runs(float[] times, Vector3f[] partT, Quaternionf[] partR, Vector3f[] partS) {
        int n = times.length;
        boolean[] moving = new boolean[n];
        for (int i = 1; i < n; i++) {
            if (partS[i].x <= WEIGHT_EPSILON || partS[i - 1].x <= WEIGHT_EPSILON) continue;
            float turn = 2 * (float) Math.acos(Math.min(1, Math.abs(partR[i].dot(partR[i - 1]))));
            if (partT[i].distance(partT[i - 1]) > PIN_STILL || turn > PIN_STILL_TURN) moving[i - 1] = moving[i] = true;
        }
        List<int[]> runs = new ArrayList<>(1);
        int a = -1, b = -1;
        for (int i = 0; i <= n; i++) {
            if (i < n && !moving[i]) continue;
            if (i < n && (a < 0 || times[i] - times[b] <= PIN_GAP)) {
                if (a < 0) a = i;
                b = i;
                continue;
            }
            if (a >= 0) runs.add(new int[]{a, b});
            a = b = i < n ? i : -1;
        }
        return runs;
    }

    /**
     * Hands working a rider: per run ({@link #runs}) and hand, each span of keys with the source hand within
     * {@link #PIN_REACH} of the source rider touching the run +-1 key. HK433 charge slaps the handle (hand 0.06 ->
     * 0.31 m as it flies) => no {@link #pin}. -> {hand, first, last key}.
     */
    static List<int[]> works(float[] times, Vector3f[] partT, Quaternionf[] partR, Vector3f[] partS,
                             Vector3f[] riderSource, Vector3f[][] hands) {
        int n = times.length;
        List<int[]> out = new ArrayList<>(1);
        for (int[] run : runs(times, partT, partR, partS)) {
            for (int c = 0; c < hands.length; c++) {
                int from = -1;
                for (int i = 0; i <= n; i++) {
                    boolean near = i < n && hands[c][i].distance(riderSource[i]) < PIN_REACH;
                    if (near && from < 0) from = i;
                    if (near || from < 0) continue;
                    if (from <= run[1] + 1 && i - 1 >= run[0] - 1) out.add(new int[]{c, from, i - 1});
                    from = -1;
                }
            }
        }
        return out;
    }

    private static int @Nullable [] pinRun(float[] times, int a, int b, Quaternionf[] partR, Vector3f[] riderSource,
                                          Vector3f[] riderTarget, Vector3f[][] hands, Vector3f[][] shift, boolean[][] held,
                                          boolean slides) {
        boolean turned = false;
        Quaternionf turn = new Quaternionf();
        for (int i = a; i <= b; i++) turned |= partR[a].conjugate(turn).mul(partR[i]).angle() > PIN_TURN;
        int best = -1;
        float nearest = PIN_REACH;
        for (int c = 0; c < hands.length; c++) {
            float sum = 0, near = 0, span = 0, moved = 0;
            int count = 0;
            for (int i = a; i <= b; i++) {
                float d = hands[c][i].distance(riderSource[i]);
                sum += d;
                moved = Math.max(moved, hands[c][i].distance(hands[c][a]));
                if (d >= PIN_REACH) continue;
                near += d;
                count++;
                if (i > a) span += times[i] - times[i - 1];
            }
            float mean = sum / (b - a + 1);
            // thrown lid falls on after the hand let go: mean over the held keys only
            if (turned && mean >= PIN_REACH && span >= PIN_THROW) mean = near / count;
            // a hand that stays put works nothing: a trigger hand beside a closing breech froze its seated round
            if (moved > PIN_STILL && mean < nearest) {
                nearest = mean;
                best = c;
            }
        }
        if (best < 0) return null;
        int start = a;
        for (int i = a; i <= b; i++) {
            if (hands[best][i].distance(riderSource[i]) < hands[best][start].distance(riderSource[start]) - PIN_TIE) start = i;
        }
        // spring-return handle runs on after the hand leaves: held past the release => hand dragged at handle speed.
        // Turning rider (turn bolt) never springs back: TACZ kar98 hand lags the lift 0.65 m/s => slip released it
        // after one key, hand 30 / 50 mm off a Mosin knob through the stroke
        int end = start;
        Vector3f was = new Vector3f(), now = new Vector3f();
        while (end < b && hands[best][end + 1].distance(riderSource[end + 1]) < PIN_REACH
                && (turned || now.set(hands[best][end + 1]).sub(riderSource[end + 1])
                .distance(was.set(hands[best][end]).sub(riderSource[end]))
                <= PIN_SLIP * (times[end + 1] - times[end]))) end++;
        Vector3f offset = new Vector3f(hands[best][start]).sub(riderSource[start]);
        int on = start;  // resting on the rider before it moves; another contact as near => blended shift is not the rider's
        while (start == a && on > 0 && now.set(hands[best][on - 1]).sub(riderSource[on - 1]).distance(offset) < PIN_TIE) on--;
        for (int i = on; i <= end; i++) {
            if (slides) shift[best][i].set(riderTarget[i]).sub(riderSource[i]);
            else shift[best][i].set(riderTarget[i]).add(offset).sub(hands[best][i]);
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
            // hidden <-> shown: stepped at the later key; lerp => part grows from nothing
            float g = hidden(x) != hidden(y) ? f >= 1 ? 1 : 0 : f;
            for (int k = 0; k < 3; k++) {
                scratch[offset + k] = x[k] + (y[k] - x[k]) * f;
                scratch[offset + NodeTable.SCALE + k] = x[7 + k] + (y[7 + k] - x[7 + k]) * g;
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

        private static boolean hidden(float[] trs) {
            return Math.max(Math.abs(trs[7]), Math.max(Math.abs(trs[8]), Math.abs(trs[9]))) <= WEIGHT_EPSILON;
        }
    }
}
