package com.wf.mineassault.anim;

import com.wf.gemrender.gltf.*;
import com.wf.gemrender.gltf.blend.AdditiveReference;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.gemrender.gltf.morph.GltfMorphLayout;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.MountChain;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.*;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * One gun def's posing core, both sides: {@link GunAnimator.Sample} -> node state -> palette -> hand goals. Client
 * draw state on top: {@code client.view.GunRig}. Not thread-safe.
 */
public class GunPoser {
    public final GunDef def;
    public final SemanticRig semantic;
    public final GltfSkeleton skeleton;
    public final NodeTable table;
    /** Node TRS state of the last {@link #blendState}. */
    protected final float[] a;
    private final AnimationBlend blend = new AnimationBlend(6 + 2 * GunAnimator.MAX_FADES + GunAnimator.MAX_STATE_LAYERS);
    /** Additive layer bases: first frame of the {@code bipod} / {@code selector} clip; null => not authored. */
    @Nullable
    private final AdditiveReference bipodRef;
    @Nullable
    private final AdditiveReference selectorRef;
    /** First frame of each persistent additive layer's preferred motion clip. */
    private final Map<String, AdditiveReference> stateLayerRefs;
    /** {@code sprint.nodes} and its complement; null => sprint unmasked. */
    @Nullable
    private final BlendMask sprintMask;
    @Nullable
    private final BlendMask sprintRest;
    private final BlendEvaluator.Scratch blendScratch = new BlendEvaluator.Scratch();
    public final Matrix4f[] palette;
    /** {@link #palette} as hand goals read it; view GunRig's shoulder mirror: the pose before it. */
    protected Matrix4f[] handPalette;
    protected final GltfPose.Scratch scratch = new GltfPose.Scratch();
    private final Function<ResourceLocation, @Nullable GltfSkeleton> models;
    private final Map<String, GltfAnimation> clips = new HashMap<>();
    /** Per clip key: {@link MotionBinding.PoleTrack}[right, left] of a bound motion; set alongside {@link #clips}. */
    private final Map<String, MotionBinding.PoleTrack[]> poleTracks = new HashMap<>();
    /** Per clip key: {@link MotionBinding.Bound#works}; set alongside {@link #clips}. */
    private final Map<String, List<MotionBinding.Work>> works = new HashMap<>();
    private final Function<String, GltfAnimation> clipOf = this::clip;
    private final Map<String, BlendMask[]> driven = new HashMap<>();
    private final Function<String, BlendMask[]> drivenOf = this::driven;
    /** GRIP_RIGHT, GRIP_LEFT; -1 none. */
    protected final int[] grip = new int[2];
    private final int chamberGrab;
    protected final int[] animatedHandTarget = new int[2];
    /** Node motions pose as the gun body: {@code weapon} motion target, else {@link RigRole#ROOT}. */
    public final int weaponSlot;
    private final HandGoal[] handGoals = new HandGoal[2];
    protected final String[] playerArmTargetSource = {"unresolved", "unresolved"};
    protected final boolean[] playerArmExplicitTarget = new boolean[2];
    protected final float[] playerArmExplicitWeight = new float[2];
    protected final Vector3f[] playerArmHandModel = {new Vector3f(), new Vector3f()};
    protected final boolean[] playerArmOriented = new boolean[2];
    private final Vector3f hand = new Vector3f();
    /** Hand goal per side pulled to this gun-model point by {@link #touchWeight}; set per frame. */
    private final Vector3f[] touch = {new Vector3f(), new Vector3f()};
    protected final float[] touchWeight = new float[2];

    /**
     * {@code models}: motion model id -> its skeleton (bound motions); null => not loaded yet (the client loads
     * lazily).
     */
    public GunPoser(GltfSkeleton skeleton, GunDef def, SemanticRig semantic, @Nullable MotionTargetRig motionTargets,
                    Function<ResourceLocation, @Nullable GltfSkeleton> models) {
        this.skeleton = skeleton;
        this.def = def;
        this.semantic = semantic;
        this.models = models;
        table = skeleton.layout().nodeTable();
        a = table.newScratch();
        palette = skeleton.newPalette();
        handPalette = palette;
        List<PoseDriver> all = new ArrayList<>();
        skeleton.animations().forEach((name, clip) -> {
            clips.put(name, clip);
            all.addAll(clip.drivers());
        });
        float longest = 0;
        for (GltfAnimation c : skeleton.animations().values()) {
            longest = Math.max(longest, c.duration());
        }
        clips.put("*", new GltfAnimation("*", all, longest));
        bipodRef = layerRef(def, GunAction.BIPOD);
        selectorRef = layerRef(def, GunAction.SELECTOR);
        Map<String, AdditiveReference> layerReferences = new HashMap<>();
        def.layers().forEach((name, stateLayer) -> {
            GunDef.Segment reference = stateLayer.loop() != null ? stateLayer.loop()
                    : stateLayer.enter() != null ? stateLayer.enter() : stateLayer.exit();
            if (stateLayer.blend() == GunDef.LayerBlend.ADDITIVE && reference != null) {
                layerReferences.put(name, layerRef(reference));
            }
        });
        stateLayerRefs = Map.copyOf(layerReferences);
        sprintMask = def.sprint().nodes().isEmpty() ? null
                : BlendMask.nodes(table, def.sprint().nodes().toArray(String[]::new));
        sprintRest = sprintMask == null ? null : sprintMask.complement(table);
        grip[0] = roleSlot(RigRole.GRIP_RIGHT);
        grip[1] = roleSlot(RigRole.GRIP_LEFT);
        chamberGrab = roleSlot(RigRole.CHAMBER_GRAB);
        animatedHandTarget[0] = motionTargets == null || motionTargets.get(MotionChannel.HAND_RIGHT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_RIGHT).nodeSlot();
        animatedHandTarget[1] = motionTargets == null || motionTargets.get(MotionChannel.HAND_LEFT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_LEFT).nodeSlot();
        weaponSlot = motionTargets != null && motionTargets.get(MotionChannel.WEAPON) != null
                ? motionTargets.get(MotionChannel.WEAPON).nodeSlot() : roleSlot(RigRole.ROOT);
        handGoals[0] = new HandGoal(semantic, motionTargets, false);
        handGoals[1] = new HandGoal(semantic, motionTargets, true);
    }

    /**
     * Whole frame for hand goals only (no palette consumer): {@link #grip(Grip)}, {@link #under(Under)}, {@link
     * #blendState}, {@link #compose}, {@code mirror} => {@link #mirrorBody(GunAnimator.Sample)}, touches cleared,
     * {@link #resolveHands}. {@link #hand}, {@link #rightWork}, {@link #leftWork} valid after.
     */
    public void solveHands(@Nullable Grip grip, @Nullable Under under, GunAnimator.Sample sample, boolean mirror,
                           Matrix4fc viewToModel) {
        grip(grip);
        under(under);
        blendState(sample);
        compose();
        if (mirror) mirrorBody(sample);
        touch(0, ZERO_TOUCH, 0);
        touch(1, ZERO_TOUCH, 0);
        resolveHands(viewToModel, sample);
    }

    private static final Vector3fc ZERO_TOUCH = new Vector3f();

    /** Binds every clip {@code def}'s actions name now: motion binding is too slow for the first tick it plays. */
    public void warm() {
        def.animations().values().forEach(segments -> segments.forEach(seg -> clip(seg.clip())));
    }

    /** Left hand reach toward {@code at} (gun model space) by {@code weight} for the next {@link #resolveHands}. */
    public void touch(Vector3fc at, float weight) {
        touch(1, at, weight);
    }

    /** {@code side} 0 right, 1 left. */
    public void touch(int side, Vector3fc at, float weight) {
        touch[side].set(at);
        touchWeight[side] = weight;
    }

    /**
     * Hand goals of the last {@link #compose}, model units: grips or explicit hand targets (the weapon pose is
     * authoritative); {@code viewToModel} places grip-less rests. Read by {@link #hand}.
     */
    public void resolveHands(Matrix4fc viewToModel, GunAnimator.Sample sample) {
        for (int side = 0; side < 2; side++) {
            MotionChannel channel = side == 0 ? MotionChannel.HAND_RIGHT : MotionChannel.HAND_LEFT;
            float explicitWeight = handOverrideWeight(sample, side, channel);
            boolean explicitOverride = explicitWeight > 0;
            playerArmExplicitTarget[side] = explicitOverride;
            playerArmExplicitWeight[side] = explicitWeight;
            Matrix4f grip = gripFrame(side);
            playerArmTargetSource[side] = explicitOverride ? "motion_channel"
                    : grip != null ? table.nodeName(this.grip[side]) : "viewmodel_rest";
            handGoals[side].resolve(explicitWeight, animatedHandTarget[side], grip, handPalette, viewToModel, hand);
            if (touchWeight[side] > 0) {
                hand.lerp(touch[side], touchWeight[side]);
            }
            playerArmHandModel[side].set(hand);
            playerArmOriented[side] = grip != null || explicitOverride;
        }
        reachSelector(sample);
        bodyWork = tubeWork = 0;
        for (int i = 0; i < sample.baseCount(); i++) {
            bodyWork += sample.baseWeight(i) * bodyWork(sample.baseClip(i), sample.baseTime(i), true);
            tubeWork += sample.baseWeight(i) * bodyWork(sample.baseClip(i), sample.baseTime(i), false);
        }
        leftWork = leftHold = 0;
        if (grip[1] < 0 || !playerArmOriented[1]) return;
        float dGrip = handPalette[grip[1]].getTranslation(workGrip).distance(playerArmHandModel[1]) * def.metresPerUnit();
        leftWork = leftWork(sample, WORK_EASE) * smooth((dGrip - 0.01F) / 0.04F);
        leftHold = leftWork(sample, HOLD_LEAD) * smooth((dGrip - 0.001F) / 0.015F);
    }

    /** {@code side} 0 right, 1 left: goal of {@link #resolveHands}, model units; null => not oriented (no grip). */
    @Nullable
    public Vector3fc hand(int side) {
        return playerArmOriented[side] ? playerArmHandModel[side] : null;
    }

    /** Grip role frame of a hand this pose ({@link #grip(Grip)} applied); null none. */
    @Nullable
    protected Matrix4f gripFrame(int side) {
        if (grip[side] < 0) return null;
        return side == 1 && gripOverride != null ? gripScratch.set(handPalette[grip[1]]).mul(gripOverride.delta())
                : handPalette[grip[side]];
    }

    private final Matrix4f gripScratch = new Matrix4f();

    /** A sampled clip (current or fading) authors {@code channel}. */
    protected boolean keys(GunAnimator.Sample sample, MotionChannel channel) {
        for (int i = 0; i < sample.baseCount(); i++) {
            if (hasMotionChannel(sample.baseClip(i), channel)) return true;
        }
        return false;
    }

    /** Summed blend weight of sampled clips whose motion authors {@code channel}; 0 without a target channel. */
    private float handOverrideWeight(GunAnimator.Sample sample, int side, MotionChannel channel) {
        if (animatedHandTarget[side] < 0) return 0;
        float weight = 0;
        for (int i = 0; i < sample.baseCount(); i++) {
            if (hasMotionChannel(sample.baseClip(i), channel)) weight += sample.baseWeight(i);
        }
        if (sample.sprintClip != null) {
            float sprint = Math.min(1, sample.sprintWeight);
            weight = weight * (1 - sprint) + (hasMotionChannel(sample.sprintClip, channel) ? sprint : 0);
        }
        return Math.clamp(weight, 0, 1);
    }

    /** {@code s} -> node state {@link #a} ({@link #blend}, hand fades split). */
    public void blendState(GunAnimator.Sample s) {
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest, a,
                blendScratch);
        carryHands(s);
        cutHeldRound(s);
        cutIncomingMagazine(s);
        if (HoldEdits.capturing()) HoldEdits.captureClip(def, table, a);
        HoldEdits.apply(def, table, a, s);
        splitHandFades(s);
        turnSelector(s);
        engageSafety(s);
        foldStock(s);
        if (!Float.isNaN(s.sear)) holdSear(s);
        if (s.jammed && (s.action != GunAction.UNJAM || s.actionElapsed < GunAnimator.FADE_S)) holdJam();
        if (s.action == GunAction.CHARGE && s.underClip != null) holdLock(s);
    }

    private static final RigRole[] ACTION_PARTS = {RigRole.BOLT, RigRole.SLIDE, RigRole.CHARGING_HANDLE};
    @Nullable
    private float[] jam;
    private float[] rest;

    /** Action parts nearer shut than the {@code unjam} clip's first frame => on it. */
    private void holdJam() {
        List<GunDef.Segment> unjam = def.animations().get(GunAction.UNJAM);
        if (unjam == null) return;
        if (jam == null) {
            GltfAnimation clip = clip(unjam.getFirst().clip());
            if (clip == null) return;
            if (rest == null) rest = table.newScratch();
            jam = table.newScratch();
            clip.apply(unjam.getFirst().playbackStart(), jam);
        }
        for (RigRole role : ACTION_PARTS) {
            int slot = roleSlot(role);
            if (slot < 0) continue;
            int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
            if (offset(jam, rest, o) > offset(a, rest, o)) System.arraycopy(jam, o, a, o, 3);
        }
    }

    /** s: a hand leaves for the locked handle this long before it is on it. */
    private static final float LOCK_REACH = 0.25F;
    /** m: hand drift in the part's frame while it rides the part. */
    private static final float RIDE_SLACK = 0.01F;

    /** Longest pull of a part at clip time {@code far}; {@code hand} riding it from {@code grab}, -1 none. */
    private record Pull(float far, int hand, float grab) {
    }

    /** Clip key -> action part slot -> its pull. */
    private final Map<String, Map<Integer, Pull>> pulls = new HashMap<>();
    @Nullable
    private float[] lock;
    private Matrix4f[] restPalette;

    /**
     * {@code charge} on a locked-back gun: parts stay locked until the clip has pulled them furthest, the pulling hand
     * takes the handle where it is locked.
     */
    private void holdLock(GunAnimator.Sample s) {
        GltfAnimation clip = clip(s.clip), locked = clip(s.underClip);
        if (clip == null || locked == null) return;
        if (lock == null) lock = table.newScratch();
        if (rest == null) rest = table.newScratch();
        locked.apply(s.underTime, lock);
        pulls.computeIfAbsent(s.clip, key -> pulls(clip)).forEach((slot, pull) -> {
            int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
            if (s.time >= pull.far || offset(lock, rest, o) <= offset(a, rest, o)) return;
            carry(slot, pull, lock, smooth((s.time - pull.grab + LOCK_REACH) / LOCK_REACH));
            System.arraycopy(lock, o, a, o, 3);
        });
    }

    /** {@code pull}'s hand shifted by {@code weight} of what {@code slot} moves to {@code held}. */
    private void carry(int slot, Pull pull, float[] held, float weight) {
        if (pull.hand < 0 || weight <= 0) return;
        int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
        Vector3f by = new Vector3f(held[o] - a[o], held[o + 1] - a[o + 1], held[o + 2] - a[o + 2]).mul(weight);
        parentAtRest(slot).transformDirection(by);
        new Matrix4f(parentAtRest(pull.hand)).invertAffine().transformDirection(by);
        int h = pull.hand * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
        a[h] += by.x;
        a[h + 1] += by.y;
        a[h + 2] += by.z;
    }

    /** Cocked node state; {@link #reciprocating} slots valid. */
    @Nullable
    private float[] cocked;
    private Set<Integer> reciprocating = Set.of();

    /** Parts the {@code fire} clip drives, at {@code sear} of their {@code charge} pull. */
    private void holdSear(GunAnimator.Sample s) {
        if (cocked == null && !bindSear() || s.racking && s.sear == 0) return;
        Map<Integer, Pull> pulled = s.clip == null || clip(s.clip) == null ? Map.of()
                : pulls.computeIfAbsent(s.clip, key -> pulls(clip(key)));
        for (int slot : reciprocating) {
            Pull pull = pulled.get(slot);
            if (s.racking && (pull == null || s.time < pull.far)) continue;
            if (!s.racking && pull != null) {
                carry(slot, pull, cocked, s.sear * smooth((s.time - pull.grab + LOCK_REACH) / LOCK_REACH)
                        * smooth((pull.far + LOCK_REACH - s.time) / LOCK_REACH));
            }
            int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
            for (int k = o; k < o + 3; k++) a[k] = rest[k] + (cocked[k] - rest[k]) * s.sear;
        }
    }

    private boolean bindSear() {
        List<GunDef.Segment> fire = def.animations().get(GunAction.FIRE);
        GltfAnimation charge = clip(def.animations().get(GunAction.CHARGE).getFirst().clip());
        GltfAnimation shot = fire == null ? null : clip(fire.getFirst().clip());
        if (charge == null || shot == null) return false;
        if (rest == null) rest = table.newScratch();
        cocked = table.newScratch();
        Map<Integer, Pull> back = pulls(charge), kick = pulls(shot);
        reciprocating = Set.copyOf(kick.keySet());
        float[] pose = table.newScratch();
        for (int slot : reciprocating) {
            if (back.containsKey(slot)) charge.apply(back.get(slot).far, pose);
            else shot.apply(kick.get(slot).far, pose);
            System.arraycopy(pose, slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION, cocked,
                    slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION, 3);
        }
        return true;
    }

    private Matrix4f parentAtRest(int slot) {
        if (restPalette == null) {
            restPalette = skeleton.newPalette();
            GltfPose.evaluate(skeleton.layout(), rest, restPalette, GltfMorphLayout.NONE, null, scratch);
        }
        int parent = table.parentSlots()[slot];
        return parent < 0 ? new Matrix4f() : restPalette[parent];
    }

    private Map<Integer, Pull> pulls(GltfAnimation clip) {
        Map<Integer, Pull> out = new HashMap<>();
        int frames = Math.round(clip.duration() * 60) + 1;
        float[][] poses = new float[frames][];
        for (int i = 0; i < frames; i++) clip.apply(i / 60F, poses[i] = table.newScratch());
        for (RigRole role : ACTION_PARTS) {
            int slot = roleSlot(role);
            if (slot < 0) continue;
            int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION, far = 0;
            for (int i = 1; i < frames; i++) {
                if (offset(poses[i], rest, o) > Math.max(offset(poses[far], rest, o), 1e-8F)) far = i;
            }
            if (far > 0) out.put(slot, ridden(poses, slot, far));
        }
        return out;
    }

    private Pull ridden(float[][] poses, int slot, int far) {
        Matrix4f[] pose = skeleton.newPalette();
        int hand = -1, grab = far;
        for (int target : animatedHandTarget) {
            if (target < 0) continue;
            Vector3f held = null;
            int from = far;
            for (int i = far; i >= 0; from = i--) {
                GltfPose.evaluate(skeleton.layout(), poses[i], pose, GltfMorphLayout.NONE, null, scratch);
                Vector3f at = pose[target].getTranslation(new Vector3f());
                new Matrix4f(pose[slot]).invertAffine().transformPosition(at);
                if (held == null) held = at;
                else if (pose[slot].transformDirection(at.sub(held)).length() * def.metresPerUnit() > RIDE_SLACK) break;
            }
            if (from < grab) {
                hand = target;
                grab = from;
            }
        }
        int o = slot * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
        boolean pulls = hand >= 0 && offset(poses[grab], rest, o) < offset(poses[far], rest, o) / 4;
        return new Pull(far / 60F, pulls ? hand : -1, grab / 60F);
    }

    private static float offset(float[] state, float[] rest, int o) {
        return Vector3f.distanceSquared(state[o], state[o + 1], state[o + 2], rest[o], rest[o + 1], rest[o + 2]);
    }

    private static final Set<GunAction> NEXT_LOAD = EnumSet.of(GunAction.LOAD_LOOP, GunAction.LOAD_END);
    private final float[] stepPose = new float[6];

    /**
     * Next loading step fading in: a hand moves as its own clip does, only the offset between the steps fades. A plain
     * crossfade holds it back at the pouch while the round, never blended ({@link #cutHeldRound}), goes up without it.
     */
    private void carryHands(GunAnimator.Sample s) {
        if (s.fromCount == 0 || s.action == null || !NEXT_LOAD.contains(s.action) || s.clip == null) return;
        float time = s.time;
        s.time = s.stepStart;
        blendOnly(s, 0);
        s.time = time;
        for (int side = 0; side < 2; side++) {
            if (animatedHandTarget[side] >= 0) System.arraycopy(splitState, translation(animatedHandTarget[side]), stepPose, side * 3, 3);
        }
        blendOnly(s, 0);
        for (int side = 0; side < 2; side++) {
            if (animatedHandTarget[side] >= 0) carry(a, translation(animatedHandTarget[side]), stepPose, side * 3, splitState, 1 - s.weight);
        }
    }

    private static int translation(int node) {
        return node * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION;
    }

    /** {@code pose} (crossfaded, {@code share} of it outgoing) + the incoming clip's move since {@code start} the fade left out. */
    public static void carry(float[] pose, int at, float[] start, int startAt, float[] now, float share) {
        for (int k = 0; k < 3; k++) pose[at + k] += share * (now[at + k] - start[startAt + k]);
    }

    /**
     * Crossfades: an incoming clip that authors the round has it to itself, a blend with the hidden round before it would grow
     * the first one out of the gun on its way to the hand; so has any clip after a seated round, a blend would draw that back
     * out of its chamber. A round its own outgoing clip hides stays hidden, a blend with a clip that does not author it would
     * grow it to its rest.
     */
    private void cutHeldRound(GunAnimator.Sample s) {
        int node = roleSlot(RigRole.HELD_ROUND);
        if (node < 0 || s.fromCount == 0) return;
        if (s.loaded > 0 || hasMotionChannel(s.baseClip(0), MotionChannel.ROUND)) {
            cutFade(s, node);
            return;
        }
        for (int i = 1; i < s.baseCount(); i++) {
            if (!hasMotionChannel(s.baseClip(i), MotionChannel.ROUND)) continue;
            blendOnly(s, i);
            if (splitState[node * NodeTable.TRS_STRIDE + NodeTable.SCALE] <= 1e-6F) table.setScale(a, node, 0, 0, 0);
            return;
        }
    }

    /** Steps that start with the new magazine in the hand, the well empty: a crossfade would float it out of the well. */
    private static final Set<GunAction> MAG_IN_HAND = EnumSet.of(GunAction.LOAD_START, GunAction.MAG_IN_TACTICAL,
            GunAction.MAG_IN_EMPTY);

    private void cutIncomingMagazine(GunAnimator.Sample s) {
        if (s.action != null && MAG_IN_HAND.contains(s.action)) cutFade(s, roleSlot(MotionChannel.MAGAZINE.part()));
    }

    /** {@code node} takes the incoming clip only. */
    private void cutFade(GunAnimator.Sample s, int node) {
        if (node < 0 || s.fromCount == 0) return;
        blendOnly(s, 0);
        System.arraycopy(splitState, node * NodeTable.TRS_STRIDE, a, node * NodeTable.TRS_STRIDE, NodeTable.TRS_STRIDE);
    }

    /** {@link #splitState} = {@code s} with base layer {@code only} at full weight. */
    private void blendOnly(GunAnimator.Sample s, int only) {
        if (splitState == null) splitState = table.newScratch();
        for (int i = 0; i < s.baseCount(); i++) {
            savedWeights[i] = s.baseWeight(i);
            s.setBaseWeight(i, i == only ? 1 : 0);
        }
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest,
                splitState, blendScratch);
        for (int i = 0; i < s.baseCount(); i++) s.setBaseWeight(i, savedWeights[i]);
    }

    /** Mode switch share of the hand's reach to the paddle; lever turns over the drag after it. */
    static final float SWITCH_REACH = 0.35F, SWITCH_DRAG = 0.3F;
    /** m: left paddle within this of the trigger fist => thumb tap, not the left hand (AR / MP5 lever). */
    static final float THUMB_REACH = 0.08F;
    /** m: hand reach limit to a paddle (TKB-0146: support hand jolted 0.24 m in the 0.4 s switch, user 2026-12-03). */
    static final float SELECTOR_REACH = 0.15F;
    /** m: thumb tap fist travel, at most {@link #PRESS_SHARE} of the way. */
    static final float PRESS = 0.015F, PRESS_SHARE = 0.4F;
    /** m: fist end short of the paddle along the reach (fingers on it). */
    static final float FINGER = 0.03F;
    private final Quaternionf selectorTurn = new Quaternionf(), selectorState = new Quaternionf();
    private final Vector3f paddle = new Vector3f(), reachGoal = new Vector3f();
    /** Per hand side: share of its goal on the selector paddle this pose ({@link #reachSelector}). */
    private final float[] selectorReach = new float[2];

    /** Lever drag share of one mode step {@code u} in [0, 1]. */
    static float leverStep(float u) {
        return smooth((u - SWITCH_REACH) / SWITCH_DRAG);
    }

    /** {@link #leverStep}, or the own {@code modeSwitch} clip's {@link MotionDef#lever}. */
    private float modeStep(float u) {
        List<GunDef.Segment> own = def.animations().get(GunAction.MODE_SWITCH);
        MotionDef motion = own == null ? null : levered(own.getFirst().clip());
        if (motion == null) return leverStep(u);
        return leverShare(motion, motion.start() + u * (motion.end() - motion.start()));
    }

    private static float leverShare(MotionDef motion, float time) {
        MotionDef.Held w = motion.lever();
        return smooth((time - w.from()) / (w.to() - w.from()));
    }

    private final Map<String, Optional<MotionDef>> levered = new HashMap<>();

    /** {@code clip}'s motion when it has a {@link MotionDef#lever}. */
    @Nullable
    private MotionDef levered(@Nullable String clip) {
        return clip == null ? null : levered.computeIfAbsent(clip,
                key -> Optional.ofNullable(MotionResolver.byClipKey(MineAssault.content(), key))
                        .filter(m -> m.lever() != null)).orElse(null);
    }

    /** Safe share of the lever over the base clips. */
    private float safeShare(GunAnimator.Sample s) {
        float share = 0;
        for (int i = 0; i < s.baseCount(); i++) {
            MotionDef motion = levered(s.baseClip(i));
            if (motion == null || motion.action() == GunAction.MODE_SWITCH) continue;
            float u = leverShare(motion, s.baseTime(i));
            share += s.baseWeight(i) * (motion.action() == GunAction.DRAW ? 1 - u : u);
        }
        return share;
    }

    static float detent(float[] detents, float mode, float step) {
        int k = (int) mode, next = Math.min(k + 1, detents.length - 1);
        return detents[k] + (detents[next] - detents[k]) * step;
    }

    /** {@link SemanticRig#selector}: lever node turned to {@code s.selectorMode}'s detent, off it toward
     * {@code safe} by {@link #safeShare}. */
    private void turnSelector(GunAnimator.Sample s) {
        SemanticRig.Selector sel = semantic.selector();
        if (sel == null) return;
        float[] d = sel.detents();
        float f = Math.clamp(s.selectorMode, 0, d.length - 1);
        float deg = detent(d, f, modeStep(f - (int) f));
        if (sel.safe() != null) deg += (sel.safe() - deg) * safeShare(s);
        deg -= d[0];
        int o = roleSlot(RigRole.SELECTOR) * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
        selectorState.set(a[o], a[o + 1], a[o + 2], a[o + 3])
                .mul(selectorTurn.setAngleAxis((float) Math.toRadians(deg), sel.axis().x(), sel.axis().y(), sel.axis().z()));
        a[o] = selectorState.x;
        a[o + 1] = selectorState.y;
        a[o + 2] = selectorState.z;
        a[o + 3] = selectorState.w;
    }

    /** {@link SemanticRig#safety} by {@link #safeShare}. */
    private void engageSafety(GunAnimator.Sample s) {
        SemanticRig.Press safe = semantic.safety();
        if (safe == null) return;
        float share = safeShare(s);
        if (share <= 0) return;
        displace(roleSlot(RigRole.SAFETY), safe.move(), safe.turn(), safe.axis(), share);
    }

    private final Map<String, Optional<MotionDef>> folding = new HashMap<>();

    /** {@link SemanticRig#stows} by {@link MotionDef#folded} over the base clips. */
    private void foldStock(GunAnimator.Sample s) {
        if (semantic.stows().isEmpty()) return;
        float folded = 0;
        for (int i = 0; i < s.baseCount(); i++) {
            String clip = s.baseClip(i);
            if (clip == null) continue;
            MotionDef motion = folding.computeIfAbsent(clip,
                    key -> Optional.ofNullable(MotionResolver.byClipKey(MineAssault.content(), key))).orElse(null);
            if (motion != null) folded += s.baseWeight(i) * motion.folded(s.baseTime(i));
        }
        if (folded <= 0) return;
        for (SemanticRig.Stow stow : semantic.stows()) {
            float share = stow.share(folded);
            if (share > 0) displace(table.slotOfName(stow.node()), stow.move(), stow.turn(), stow.axis(), share);
        }
    }

    /** Node state {@code *= T(move * share) * R(axis, turn * share)}. */
    private void displace(int slot, Vector3fc by, float turn, Vector3fc axis, float share) {
        int o = slot * NodeTable.TRS_STRIDE, q = o + NodeTable.ROTATION, t = o + NodeTable.TRANSLATION,
                k = o + NodeTable.SCALE;
        selectorState.set(a[q], a[q + 1], a[q + 2], a[q + 3]);
        Vector3f move = selectorState.transform(new Vector3f(a[k], a[k + 1], a[k + 2]).mul(by)).mul(share);
        a[t] += move.x;
        a[t + 1] += move.y;
        a[t + 2] += move.z;
        selectorState.mul(selectorTurn.setAngleAxis((float) Math.toRadians(turn * share),
                axis.x(), axis.y(), axis.z()));
        a[q] = selectorState.x;
        a[q + 1] = selectorState.y;
        a[q + 2] = selectorState.z;
        a[q + 3] = selectorState.w;
    }

    /**
     * Mode switch ({@link SemanticRig#selector} paddles): a hand reaches the nearest paddle and rides it through the
     * drag (user 2026-12-03: tap / drag of the paddle; gun side picks the arm). Right paddle => right hand, left =>
     * left hand; left paddle within {@link #THUMB_REACH} of the trigger fist => trigger thumb tap; beyond
     * {@link #SELECTOR_REACH} of its hand => the other hand if within, else no reach. Envelope: in over
     * {@link #SWITCH_REACH}, held through {@link #SWITCH_DRAG}, out over the rest.
     */
    private void reachSelector(GunAnimator.Sample sample) {
        selectorReach[0] = selectorReach[1] = 0;
        SemanticRig.Selector sel = semantic.selector();
        if (sel == null || sel.paddles().isEmpty() || sample.action != GunAction.MODE_SWITCH
                || levered(sample.clip) != null) return;
        float seconds = ActionTimes.fallbackSeconds(def, GunAction.MODE_SWITCH);
        if (!(seconds > 0)) return;
        float e = sample.actionElapsed / seconds;
        float w = e < SWITCH_REACH ? smooth(e / SWITCH_REACH)
                : smooth((1 - e) / (1 - SWITCH_REACH - SWITCH_DRAG));
        if (w <= 0) return;
        float upm = 1 / def.metresPerUnit(), boreX = bore().x();
        Matrix4f lever = handPalette[roleSlot(RigRole.SELECTOR)];
        int side = -1;
        boolean thumb = false;
        float best = Float.MAX_VALUE;
        for (Vector3fc p : sel.paddles()) {
            lever.transformPosition(p, paddle);
            int s = paddle.x >= boreX ? 0 : 1;
            float dThumb = playerArmOriented[0] ? paddle.distance(playerArmHandModel[0]) : Float.MAX_VALUE;
            if (s == 1 && dThumb <= THUMB_REACH * upm && dThumb < best) {
                best = dThumb;
                side = 0;
                thumb = true;
                reachGoal.set(paddle);
            }
            // paddle's side hand; beyond SELECTOR_REACH the other hand when it is within (TKB-0146 / FAL: trigger hand)
            int h = playerArmOriented[s] && paddle.distance(playerArmHandModel[s]) <= SELECTOR_REACH * upm ? s
                    : playerArmOriented[1 - s] && paddle.distance(playerArmHandModel[1 - s]) <= SELECTOR_REACH * upm ? 1 - s
                    : -1;
            if (h < 0) continue;
            float d = paddle.distance(playerArmHandModel[h]);
            if (d < best) {
                best = d;
                side = h;
                thumb = false;
                reachGoal.set(paddle);
            }
        }
        if (side < 0) return;
        Vector3f hand = playerArmHandModel[side];
        float d = reachGoal.distance(hand);
        if (thumb) {
            reachGoal.sub(hand).mul(Math.min(PRESS * upm, PRESS_SHARE * d) / Math.max(d, 1e-6F)).add(hand);
        } else {
            selectorReach[side] = w;
            if (d > FINGER * upm) reachGoal.sub(paddle.set(reachGoal).sub(hand).mul(FINGER * upm / d));
        }
        hand.lerp(reachGoal, w);
    }

    /** Node state {@link #a} -> {@link #palette}, no morphs. */
    public void compose() {
        GltfPose.evaluate(skeleton.layout(), a, palette, GltfMorphLayout.NONE, null, scratch);
    }

    private final float[] savedWeights = new float[1 + GunAnimator.MAX_FADES];
    private float[] splitState;
    private int[] childCount;
    private final Map<String, BitSet> animatedNodes = new HashMap<>();

    /**
     * Fade between base clips authoring a hand channel (goal) and the rest (grip): each side rest-fills the nodes it
     * leaves unanimated => goal and grip swept toward arbitrary rests mid-fade (hand + elbow swing). Goal chain :=
     * authoring clips only, grip chain := the others, each renormalized; nodes the other side animates keep the blend.
     */
    private void splitHandFades(GunAnimator.Sample s) {
        for (int side = 0; side < 2; side++) {
            MotionChannel channel = side == 0 ? MotionChannel.HAND_RIGHT : MotionChannel.HAND_LEFT;
            float w = handOverrideWeight(s, side, channel);
            if (w <= 0 || w >= 1) continue;
            evaluateSplit(s, channel, true, w);
            copyChain(animatedHandTarget[side], s, channel, false);
            int grip = this.grip[side];
            if (grip < 0) continue;
            evaluateSplit(s, channel, false, 1 - w);
            copyChain(grip, s, channel, true);
        }
    }

    /** Full blend over the base clips whose {@code channel} authorship == {@code authoring}, weights / {@code total}. */
    private void evaluateSplit(GunAnimator.Sample s, MotionChannel channel, boolean authoring, float total) {
        if (splitState == null) splitState = table.newScratch();
        for (int i = 0; i < s.baseCount(); i++) {
            float w = s.baseWeight(i);
            savedWeights[i] = w;
            s.setBaseWeight(i, hasMotionChannel(s.baseClip(i), channel) == authoring ? w / total : 0);
        }
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest,
                splitState, blendScratch);
        for (int i = 0; i < s.baseCount(); i++) s.setBaseWeight(i, savedWeights[i]);
    }

    /**
     * {@link #splitState} -> {@link #a} for {@code leaf} and its single-child ancestors (never a node the gun shares),
     * up to the first one a base clip on the other side ({@code channel} authorship == {@code authoring}) animates.
     */
    private void copyChain(int leaf, GunAnimator.Sample s, MotionChannel channel, boolean authoring) {
        int[] parents = table.parentSlots();
        if (childCount == null) {
            childCount = new int[parents.length];
            for (int parent : parents) if (parent >= 0) childCount[parent]++;
        }
        for (int n = leaf; n >= 0 && (n == leaf || childCount[n] == 1); n = parents[n]) {
            for (int i = 0; i < s.baseCount(); i++) {
                if (animates(s.baseClip(i), s.baseWeight(i), n, channel, authoring)) return;
            }
            System.arraycopy(splitState, n * NodeTable.TRS_STRIDE, a, n * NodeTable.TRS_STRIDE, NodeTable.TRS_STRIDE);
        }
    }

    private boolean animates(@Nullable String clip, float weight, int node, MotionChannel channel, boolean authoring) {
        if (clip == null || weight <= 0 || hasMotionChannel(clip, channel) != authoring) return false;
        return animatedNodes.computeIfAbsent(clip, key -> {
            BitSet nodes = new BitSet();
            GltfAnimation c = clip(key);
            int trs = table.nodeCount() * NodeTable.TRS_STRIDE;
            if (c != null) {
                for (PoseDriver d : c.drivers()) {
                    if (d.offset() >= 0 && d.offset() < trs) nodes.set(d.offset() / NodeTable.TRS_STRIDE);
                }
            }
            return nodes;
        }).get(node);
    }

    private static final int ROUND_BIT = 1 << MotionChannel.ROUND.ordinal();
    /**
     * Per clip key: bit {@code 1 << channel.ordinal()} set => its bound motion authors that channel; {@code ROUND}: and
     * shows it at some key.
     */
    private final Map<String, Integer> motionChannels = new HashMap<>();

    public boolean hasMotionChannel(@Nullable String clip, MotionChannel channel) {
        if (clip == null) return false;
        Integer bits = motionChannels.get(clip);
        if (bits == null) {
            var content = MineAssault.content();
            var motion = MotionResolver.byClipKey(content, clip);
            var rig = motion == null ? null : content.motionRigs().get(motion.id());
            int b = 0;
            if (rig != null) for (MotionChannel c : rig.channels().keySet()) b |= 1 << c.ordinal();
            if ((b & ROUND_BIT) != 0) {
                GltfAnimation bound = clip(clip);
                int held = roleSlot(RigRole.HELD_ROUND);
                if (bound == null) return channel != MotionChannel.ROUND && (b & 1 << channel.ordinal()) != 0;
                if (held < 0 || !MotionBinding.shows(bound, held)) b &= ~ROUND_BIT;
            }
            bits = b;
            motionChannels.put(clip, bits);
        }
        return (bits & 1 << channel.ordinal()) != 0;
    }

    @Nullable
    private AdditiveReference layerRef(GunDef def, GunAction a) {
        List<GunDef.Segment> segs = def.animations().get(a);
        return segs == null ? null : AdditiveReference.frame(table, clip(segs.getFirst().clip()),
                segs.getFirst().playbackStart());
    }

    private AdditiveReference layerRef(GunDef.Segment motion) {
        return AdditiveReference.frame(table, clip(motion.clip()), motion.playbackStart());
    }

    /** Right-side (rest x >= -1 cm) bolt / charging handle grab (else part) nodes; null => not built. */
    @Nullable
    private int[] rightWorked;
    private final Vector3f workGrip = new Vector3f(), workPart = new Vector3f();

    /**
     * Left shoulder, gun unreflected: share of the grip_right hand's goal on a {@link #rightWorked} part, worked by the
     * right arm (user 2026-11-27: bolt only reachable on the right). smoothstep(d_grip; 0.01 -> 0.05 m) x
     * smoothstep(d_part; 0.25 -> 0.17 m); {@code trigger}: trigger arm's hold on the grip, d_grip 0.001 -> 0.016 m
     * (idle d_grip ~1e-9 != 0). Hand rides the knob: Hecate II d_part <= 0.15 m mid-stroke, grip-bolt node 0.085 m.
     * Max with the right hand's {@link #reachSelector} share.
     */
    public float rightWork(boolean trigger) {
        if (grip[0] < 0 || !playerArmOriented[0]) return 0;
        if (rightWorked == null) {
            GunAnimator.Sample ref = new GunAnimator.Sample();
            GunAnimator.reference(def, false, ref);
            Matrix4f[] rest = pose(ref);
            float minX = -0.01F / def.metresPerUnit();
            rightWorked = Stream.of(MotionChannel.BOLT, MotionChannel.CHARGING_HANDLE)
                    .map(c -> semantic.has(c.grab()) ? c.grab() : c.part()).filter(semantic::has)
                    .mapToInt(this::roleSlot).filter(i -> rest[i].m30() >= minX).toArray();
        }
        float mpu = def.metresPerUnit(), near = 0;
        Vector3f h = playerArmHandModel[0];
        float dGrip = handPalette[grip[0]].getTranslation(workGrip).distance(h) * mpu;
        for (int slot : rightWorked) {
            if (Math.abs(handPalette[slot].determinant3x3()) < 1e-9F) continue;
            float dPart = handPalette[slot].getTranslation(workPart).distance(h) * mpu;
            near = Math.max(near, smooth((0.25F - dPart) / 0.08F));
        }
        return Math.max(near * smooth(trigger ? (dGrip - 0.001F) / 0.015F : (dGrip - 0.01F) / 0.04F) * (1 - tubeWork),
                selectorReach[0]);
    }

    /** s: {@link #leftWork} ease into a pin (left arm's reach to the handle) and out of it. */
    private static final float WORK_EASE = 0.25F;
    /** s: {@link #leftHold} lead: right arm holds before the left leaves the grip. */
    private static final float HOLD_LEAD = 0.4F;
    private float leftWork, leftHold;

    /**
     * Left shoulder, gun unreflected: share of the grip_left hand's goal while it works a left-side bolt / charging handle
     * ({@link MotionBinding.Work}) off its grip, worked by the left (trigger) arm unmirrored (user 2026-12-03, HK433: right
     * arm reached through the receiver); d_grip smoothsteps as {@link #rightWork}. {@code hold}: right arm's hold on its
     * own goal, led by {@link #HOLD_LEAD}. Last {@link #resolveHands}.
     */
    public float leftWork(boolean hold) {
        return Math.max(hold ? leftHold : leftWork, selectorReach[1]);
    }

    private float leftWork(GunAnimator.Sample s, float lead) {
        float w = 0;
        for (int i = 0; i < s.baseCount(); i++) w += s.baseWeight(i) * leftWork(s.baseClip(i), s.baseTime(i), lead);
        return w;
    }

    private float leftWork(@Nullable String clipKey, float t, float lead) {
        if (clipKey == null) return 0;
        clip(clipKey);
        List<MotionBinding.Work> list = works.get(clipKey);
        if (list == null) return 0;
        float w = 0;
        for (MotionBinding.Work k : list) {
            if (k.hand() != 1 || !k.left()) continue;
            w = Math.max(w, Math.min(smooth((t - k.start() + lead) / lead), smooth((k.end() + WORK_EASE - t) / WORK_EASE)));
        }
        return w;
    }

    private float bodyWork;

    /** Left shoulder: share of the weapon motion + held parts left unmirrored ({@link MotionBinding.Work#body}). */
    public float bodyWork() {
        return bodyWork;
    }

    /**
     * Left shoulder: share of a handless {@link MotionBinding.Work} (gated tube load) => no {@link #rightWork}. Loading
     * hand passes < 0.25 m of the bolt => right arm loaded unmirrored onto the mirrored body (user 2026-12-06 "borked").
     */
    private float tubeWork;

    private float bodyWork(@Nullable String clipKey, float t, boolean body) {
        if (clipKey == null) return 0;
        clip(clipKey);
        List<MotionBinding.Work> list = works.get(clipKey);
        if (list == null) return 0;
        float w = 0;
        for (MotionBinding.Work k : list) {
            if (body ? !k.body() : k.hand() >= 0 || k.hide()) continue;
            w = Math.max(w, Math.min(smooth((t - k.start() + WORK_EASE) / WORK_EASE),
                    smooth((k.end() + WORK_EASE - t) / WORK_EASE)));
        }
        return w;
    }

    /** Left shoulder: dominant base clip inside a {@link MotionBinding.Work#hide} window. */
    private boolean roundHidden(GunAnimator.Sample s) {
        float hidden = 0;
        for (int i = 0; i < s.baseCount(); i++) {
            String key = s.baseClip(i);
            if (key == null) continue;
            clip(key);
            List<MotionBinding.Work> list = works.get(key);
            if (list == null) continue;
            float t = s.baseTime(i);
            for (MotionBinding.Work k : list) {
                if (k.hide() && t >= k.start() && t <= k.end()) {
                    hidden += s.baseWeight(i);
                    break;
                }
            }
        }
        return hidden > 0.5F;
    }

    /** grip_left position this pose, model units; false => none. */
    public boolean leftGrip(Vector3f out) {
        if (grip[1] < 0) return false;
        handPalette[grip[1]].getTranslation(out);
        return true;
    }

    /** {@code role}'s node position this pose, model units; false => no such role. */
    public boolean rolePoint(RigRole role, Vector3f out) {
        int slot = roleSlot(role);
        if (slot < 0) return false;
        handPalette[slot].getTranslation(out);
        return true;
    }

    /** grip_right position this pose, model units; false => none. */
    public boolean rightGrip(Vector3f out) {
        if (grip[0] < 0) return false;
        handPalette[grip[0]].getTranslation(out);
        return true;
    }

    private static float smooth(float x) {
        float t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Left shoulder: {@link #mirrorBody()} rest inverses; null => not built. */
    @Nullable
    private Matrix4f[] restInverse;
    @Nullable
    private boolean[] free;
    /** Held round subtree; null => not built. */
    @Nullable
    private boolean[] round;
    private final Matrix4f bodyMove = new Matrix4f(), bodyFix = new Matrix4f();
    private final Vector3f gripRest = new Vector3f(), pinScratch = new Vector3f();
    private static final Matrix4fc IDENTITY = new Matrix4f();
    /** {@link RigRole#BREECH} at the reference pose, model units; null => not built. */
    @Nullable
    private Vector3f bore;

    /**
     * Left-shoulder mirror plane point: breech at the reference pose, model units; plane normal = model X. Model x = 0
     * FORBIDDEN: 112 / 207 default bores > 5 mm off it (Mosin 18.8) => mirrored support hand 2|x| off the handguard.
     */
    public Vector3fc bore() {
        if (bore == null) {
            GunAnimator.Sample ref = new GunAnimator.Sample();
            GunAnimator.reference(def, false, ref);
            bore = pose(ref)[roleSlot(RigRole.BREECH)].getTranslation(new Vector3f());
        }
        return bore;
    }

    /** Last {@link #mirrorBody()}'s body fix, model space. */
    public Matrix4fc bodyFix() {
        return bodyFix;
    }

    /** Weapon node motion off its rest in {@code pose}, model space; valid after {@link #mirrorBody(GunAnimator.Sample)}. */
    protected Matrix4f weaponMove(Matrix4f[] pose, Matrix4f out) {
        return out.set(pose[weaponSlot]).mul(restInverse[weaponSlot]);
    }

    /**
     * Left shoulder ({@link #mirrorBody(Matrix4f[], int, Matrix4f[], boolean[], int, Vector3fc, float, Matrix4f,
     * Matrix4f, Vector3f)}); rest = {@link GunAnimator#reference} pose; free = barrel / magazine / dropped magazine / held round
     * subtrees; pinned by {@link #rightWork} trigger hold about grip_right rest. Unmirrored palette; resolves hands
     * ({@code sample}) for the hold.
     */
    public void mirrorBody(GunAnimator.Sample sample) {
        if (restInverse == null) {
            GunAnimator.Sample ref = new GunAnimator.Sample();
            GunAnimator.reference(def, false, ref);
            Matrix4f[] rest = pose(ref);
            if (grip[0] >= 0) rest[grip[0]].getTranslation(gripRest);
            restInverse = restInverses(rest, table.parentSlots());
            free = free(table.parentSlots(), roleSlot(MotionChannel.BARREL.part()), roleSlot(MotionChannel.MAGAZINE.part()),
                    roleSlot(MotionChannel.MAGAZINE_DROP.part()), roleSlot(MotionChannel.ROUND.part()));
            round = free(table.parentSlots(), roleSlot(MotionChannel.ROUND.part()));
        }
        resolveHands(IDENTITY, sample);
        mirrorBody(palette, weaponSlot, restInverse, free, grip[0], gripRest, rightWork(true), bodyMove, bodyFix,
                pinScratch, rightWork(false), bore().x(), bodyWork);
        if (roundHidden(sample)) {
            for (int i = 0; i < round.length; i++) if (round[i]) palette[i].scale(0);
        }
        for (GltfPaletteLayout.SkinBlock block : skeleton.layout().skins()) {
            int[] joints = block.jointSlots();
            for (int j = 0; j < joints.length; j++) {
                palette[block.base() + j].set(palette[joints[j]]).mul(block.inverseBind()[j]);
            }
        }
    }

    /**
     * Weapon-frame motion D = P_w R_w^-1 (model space) mirrored, mechanisms carried rigidly: P_i' = S D S D^-1 P_i
     * (gun unreflected => mirrored bolt / charging handle / slide motion drives it into the receiver). {@code free}
     * nodes (carried by the mirrored hands) mirrored about their rest: P_i' = S P_i R_i^-1 S R_i. {@code pin}: every
     * node translated by pin (pivotRest - fix P_pivot) => pivot held at rest while the trigger hand holds it (right
     * shoulder: gun pivots about the still support hand); free nodes too, else a seated magazine leaves the well.
     * {@code move}, {@code fix}, {@code scratch} scratch.
     */
    public static void mirrorBody(Matrix4f[] palette, int weapon, Matrix4f[] restInverse, boolean[] free, int pivot,
                                  Vector3fc pivotRest, float pin, Matrix4f move, Matrix4f fix, Vector3f scratch) {
        mirrorBody(palette, weapon, restInverse, free, pivot, pivotRest, pin, move, fix, scratch, 0, 0);
    }

    /**
     * Free nodes blended by {@code work} from mirrored toward rigid (fix): the right arm works the gun unmirrored by
     * that share ({@link #rightWork}), what its hand holds goes with it. Round only FORBIDDEN: Garand en-bloc clip
     * (magazine / magazine drop, right hand on the op rod) mirrored off the hand to the gun's left. {@code plane}:
     * mirror plane x, model units ({@link #bore}).
     */
    public static void mirrorBody(Matrix4f[] palette, int weapon, Matrix4f[] restInverse, boolean[] free, int pivot,
                                  Vector3fc pivotRest, float pin, Matrix4f move, Matrix4f fix, Vector3f scratch,
                                  float work, float plane) {
        mirrorBody(palette, weapon, restInverse, free, pivot, pivotRest, pin, move, fix, scratch, work, plane, 0);
    }

    /** {@code unmirror}: fix eased to identity + free nodes rigid by that share ({@link #bodyWork}). */
    public static void mirrorBody(Matrix4f[] palette, int weapon, Matrix4f[] restInverse, boolean[] free, int pivot,
                                  Vector3fc pivotRest, float pin, Matrix4f move, Matrix4f fix, Vector3f scratch,
                                  float work, float plane, float unmirror) {
        move.set(palette[weapon]).mul(restInverse[weapon]);
        mirrorX(fix.set(move), plane).mul(move.invertAffine());
        scratch.zero();
        if (pin > 0 && pivot >= 0) {
            fix.transformPosition(palette[pivot].getTranslation(scratch));
            pivotRest.sub(scratch, scratch).mul(pin);
            fix.translateLocal(scratch);
        }
        if (unmirror > 0) {
            Vector3f t = fix.getTranslation(new Vector3f()).mul(1 - unmirror);
            Quaternionf r = fix.getNormalizedRotation(new Quaternionf()).slerp(new Quaternionf(), unmirror);
            fix.translationRotate(t, r);
            scratch.mul(1 - unmirror);
            work = Math.max(work, unmirror);
        }
        // node slots only: skin slots (joint x inverse bind) past them
        for (int i = 0; i < free.length; i++) {
            if (free[i]) {
                // server + client threads => no shared scratch
                Matrix4f rigid = work > 0 ? new Matrix4f(palette[i]).mulLocal(fix) : null;
                mirrorX(palette[i].mul(restInverse[i]), plane).mul(move.set(restInverse[i]).invertAffine())
                        .translateLocal(scratch);
                if (rigid != null) {
                    Vector3f t = palette[i].getTranslation(new Vector3f()).lerp(rigid.getTranslation(new Vector3f()), work);
                    Quaternionf r = palette[i].getNormalizedRotation(new Quaternionf())
                            .slerp(rigid.getNormalizedRotation(new Quaternionf()), work);
                    palette[i].translationRotateScale(t, r, palette[i].getScale(new Vector3f()));
                }
            } else {
                palette[i].mulLocal(fix);
            }
        }
    }

    /** Per node rest^-1; scale-0 rest => nearest invertible ancestor's. */
    public static Matrix4f[] restInverses(Matrix4f[] rest, int[] parents) {
        Matrix4f[] out = new Matrix4f[rest.length];
        for (int i = 0; i < rest.length; i++) {
            int k = i;
            while (k >= 0 && Math.abs(rest[k].determinant3x3()) < 1e-12F) k = parents[k];
            out[i] = k < 0 ? new Matrix4f() : rest[k].invertAffine(new Matrix4f());
        }
        return out;
    }

    /** {@code roots} (-1 skipped) and their subtrees. */
    public static boolean[] free(int[] parents, int... roots) {
        boolean[] f = new boolean[parents.length];
        for (int r : roots) if (r >= 0) f[r] = true;
        for (int i = 0; i < f.length; i++) {
            for (int k = parents[i]; k >= 0 && !f[i]; k = parents[k]) f[i] = f[k];
        }
        return f;
    }

    /** S_c m S_c, S_c = reflection about model x = {@code c} = T(2c, 0, 0) S. */
    public static Matrix4f mirrorX(Matrix4f m, float c) {
        return mirrorX(m).translateLocal(2 * c, 0, 0).translate(-2 * c, 0, 0);
    }

    /** S m S, S = diag(-1, 1, 1). */
    public static Matrix4f mirrorX(Matrix4f m) {
        return m.set(m.m00(), -m.m01(), -m.m02(), -m.m03(), -m.m10(), m.m11(), m.m12(), m.m13(),
                -m.m20(), m.m21(), m.m22(), m.m23(), -m.m30(), m.m31(), m.m32(), m.m33());
    }

    /** {@code ref} (no sprint / layers) -> a new palette. */
    protected Matrix4f[] pose(GunAnimator.Sample ref) {
        Matrix4f[] out = skeleton.newPalette();
        float[] state = table.newScratch();
        // own blend: runs inside a frame's blend when a clip binds lazily; shared => that frame half idle
        blend(table, new AnimationBlend(6 + 2 * GunAnimator.MAX_FADES + GunAnimator.MAX_STATE_LAYERS), ref, clipOf,
                drivenOf, null, null, Map.of(), null, null, state, new BlendEvaluator.Scratch());
        if (HoldEdits.capturing()) HoldEdits.captureRef(def, state);
        HoldEdits.apply(def, table, state, ref);
        GltfPose.evaluate(skeleton.layout(), state, out, GltfMorphLayout.NONE, null, scratch);
        return out;
    }

    protected int require(String node) {
        int s = table.slotOfName(node);
        if (s < 0) {
            throw new IllegalStateException(def.id() + ": node " + node + " not in " + def.display().model());
        }
        return s;
    }

    @Nullable
    public GltfAnimation clip(@Nullable String name) {
        if (name == null) {
            return null;
        }
        GltfAnimation c = clips.get(name);
        if (c == null && MotionResolver.byClipKey(MineAssault.content(), name) != null) {
            c = bindMotion(name);
            if (c != null) clips.put(name, c);
            return c;
        }
        if (c == null) {
            throw new IllegalStateException(def.id() + ": clip " + name + " not in its model");
        }
        return c;
    }

    @Nullable
    private GltfAnimation bindMotion(String clipKey) {
        var content = MineAssault.content();
        var motion = MotionResolver.byClipKey(content, clipKey);
        if (motion == null) return null;
        GltfSkeleton motionModel = models.apply(motion.model());
        var sourceRig = content.motionRigs().get(motion.id());
        var targetRig = content.motionTargets().get(def.display().model());
        if (motionModel == null || sourceRig == null || targetRig == null) return null;
        if (sourceRig.under() && under == null) return null;
        try {
            GltfAnimation source = motionModel.animations().get(motion.clip());
            if (source == null) throw new IllegalArgumentException("motion clip " + motion.clip() + " missing");
            GunAnimator.Sample idle = new GunAnimator.Sample();
            GunAnimator.idle(def, idle);
            Matrix4f[] base = pose(idle);
            if (gripOverride != null && grip[1] >= 0) base[grip[1]].mul(gripOverride.delta());
            if (gripOverride != null && chamberGrab >= 0) base[chamberGrab].mul(gripOverride.delta());
            MotionBinding.Bound bound = MotionBinding.bind(motion, sourceRig, motionModel.layout(), source, targetRig,
                    semantic, table, base, def.metresPerUnit(), sourceRig.under() ? under.binding() : null);
            poleTracks.put(clipKey, new MotionBinding.PoleTrack[]{bound.rightPole(), bound.leftPole()});
            works.put(clipKey, bound.works());
            if (bound.underParts() != null) underParts.put(clipKey, bound.underParts());
            return bound.animation();
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(def.id() + ": cannot bind motion " + motion.id() + ": "
                    + error.getMessage(), error);
        }
    }

    /**
     * Armed underbarrel motions bind onto: {@code key} = attachment + mount frame (a change rebinds them). Per key the
     * bound clips are kept: several holders of one def draw in one frame (third person).
     */
    public record Under(Object key, MotionBinding.Under binding) {
    }

    private record UnderKey(ResourceLocation attachment, Matrix4f frame) {
    }

    /** Rest palette per underbarrel skeleton. */
    private static final Map<GltfSkeleton, Matrix4f[]> RESTS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * {@code host}'s underbarrel in {@code s} (fitted, armed or not: {@code switchOut} plays disarmed) whose weapon has
     * an animation family; null => none, or its model not loaded ({@code skeletons}).
     */
    @Nullable
    public static Under armed(GunDef host, GunState s, Function<ResourceLocation, @Nullable GltfSkeleton> skeletons) {
        List<Slot> path = Underbarrel.path(s.attachments());
        if (path == null) return null;
        AttachmentDef a = Tree.mount(s.attachments(), path).def();
        if (a.weapon().animationFamily() == null || a.semanticRig() == null) return null;
        GltfSkeleton skeleton = skeletons.apply(a.display().model());
        if (skeleton == null) return null;
        Matrix4f frame = MountChain.frame(host, s, path);
        Matrix4f[] rest = RESTS.computeIfAbsent(skeleton, k -> {
            NodeTable table = k.layout().nodeTable();
            float[] state = table.newScratch();
            table.resetToRest(state);
            Matrix4f[] palette = k.newPalette();
            GltfPose.evaluate(k.layout(), state, palette, GltfMorphLayout.NONE, null, new GltfPose.Scratch());
            return palette;
        });
        return new Under(new UnderKey(a.id(), frame), new MotionBinding.Under(frame, a.semanticRig(),
                skeleton.layout().nodeTable(), rest));
    }

    /**
     * Fitted attachment's {@code grip_left} replacing the gun's (vertical grip, launcher): {@code key} = attachment +
     * frame (a change rebinds the motions); {@code delta} = gun {@code grip_left} rest^-1 x its frame, unit rotation.
     */
    public record Grip(Object key, Matrix4fc delta) {
    }

    private record GripKey(ResourceLocation attachment, Matrix4f frame) {
    }

    /** First fitted attachment (slot order, depth first) with a {@code grip_left}; null => none or gun lacks one. */
    @Nullable
    public static Grip grip(GunDef host, GunState s) {
        SemanticRig rig = host.semanticRig();
        if (rig == null || !rig.has(RigRole.GRIP_LEFT)) return null;
        List<Slot> path = new ArrayList<>(2);
        if (!gripPath(s.attachments(), path)) return null;
        AttachmentDef a = Tree.mount(s.attachments(), path).def();
        Matrix4f frame = MountChain.frame(host, s, path).mul(a.semanticRig().require(RigRole.GRIP_LEFT).referenceTransform());
        Matrix4f delta = rig.require(RigRole.GRIP_LEFT).referenceTransform().invertAffine(new Matrix4f()).mul(frame);
        delta.normalize3x3();
        return new Grip(new GripKey(a.id(), frame), delta);
    }

    private static boolean gripPath(Map<Slot, Mount> level, List<Slot> path) {
        for (Map.Entry<Slot, Mount> e : level.entrySet()) {
            path.add(e.getKey());
            SemanticRig r = e.getValue().def().semanticRig();
            if (r != null && r.has(RigRole.GRIP_LEFT) || gripPath(e.getValue().children(), path)) return true;
            path.removeLast();
        }
        return false;
    }

    @Nullable
    private Grip gripOverride;

    /** Left grip override for the next samples; null => the gun's own. A change drops every bound motion. */
    public void grip(@Nullable Grip next) {
        if (next == null ? gripOverride == null : gripOverride != null && gripOverride.key.equals(next.key)) return;
        gripOverride = next;
        clips.keySet().removeIf(this::boundMotion);
        driven.keySet().removeIf(this::boundMotion);
        poleTracks.keySet().removeIf(this::boundMotion);
        works.keySet().removeIf(this::boundMotion);
        underBound.clear();
        underParts = new HashMap<>();
    }

    private boolean boundMotion(String clipKey) {
        return MotionResolver.byClipKey(MineAssault.content(), clipKey) != null;
    }

    @Nullable
    private Under under;
    /** Bound underbarrel motion clips + part tracks per {@link Under#key}. */
    private final Map<Object, Map<String, GltfAnimation>[]> underBound = new HashMap<>();
    private Map<String, GltfAnimation> underParts = new HashMap<>();

    /** Armed underbarrel for the next samples; null => none (its motions stay unbound => rest). */
    @SuppressWarnings("unchecked")
    public void under(@Nullable Under next) {
        if (next == null ? under == null : under != null && under.key.equals(next.key)) return;
        if (under != null) underBound.put(under.key, new Map[]{underClips(), underParts});
        under = next;
        clips.keySet().removeIf(this::underMotion);
        driven.keySet().removeIf(this::underMotion);
        poleTracks.keySet().removeIf(this::underMotion);
        works.keySet().removeIf(this::underMotion);
        underParts = new HashMap<>();
        if (next == null) return;
        Map<String, GltfAnimation>[] kept = underBound.get(next.key);
        if (kept != null) {
            clips.putAll(kept[0]);
            underParts = kept[1];
        }
    }

    private Map<String, GltfAnimation> underClips() {
        Map<String, GltfAnimation> out = new HashMap<>();
        clips.forEach((k, v) -> {
            if (underMotion(k)) out.put(k, v);
        });
        return out;
    }

    private boolean underMotion(String clipKey) {
        var content = MineAssault.content();
        var motion = MotionResolver.byClipKey(content, clipKey);
        var rig = motion == null ? null : content.motionRigs().get(motion.id());
        return rig != null && rig.under();
    }

    /** {@code clipKey}'s underbarrel part tracks (its table) under the current {@link #under}; null => none / unbound. */
    @Nullable
    public GltfAnimation underParts(@Nullable String clipKey) {
        if (clipKey == null || !underMotion(clipKey)) return null;
        clip(clipKey);
        return underParts.get(clipKey);
    }

    /** {@code side} 0 right, 1 left: {@link MotionBinding.PoleTrack} of the clip bound to {@code clipKey}; null for a
     * base model clip, or a motion that didn't author that side's pole. */
    @Nullable
    protected MotionBinding.PoleTrack poleTrack(@Nullable String clipKey, int side) {
        if (clipKey == null) return null;
        clip(clipKey); // lazily binds the motion (no-op once cached), the only path that populates poleTracks
        MotionBinding.PoleTrack[] tracks = poleTracks.get(clipKey);
        return tracks == null ? null : tracks[side];
    }

    /** {nodes {@code clip} drives, the rest}; clip not loaded yet (motion models load lazily) => null, uncached. */
    @Nullable
    private BlendMask[] driven(String clip) {
        BlendMask[] masks = driven.get(clip);
        if (masks == null) {
            GltfAnimation animation = clip(clip);
            if (animation == null) return null;
            driven.put(clip, masks = driven(table, animation));
        }
        return masks;
    }

    public static BlendMask[] driven(NodeTable table, GltfAnimation clip) {
        BlendMask on = BlendMask.drivenBy(table, clip);
        return new BlendMask[]{on, on.complement(table)};
    }

    public int slot(String node) {
        return table.slotOfName(node);
    }

    public int roleSlot(RigRole role) {
        return semantic.has(role) ? require(semantic.require(role).gltfNodeName()) : -1;
    }

    /**
     * {@code s} (clip + outgoing layers, sprint lerped in on {@code sprintMask}, fire overlay on the nodes its clip
     * drives, then additive bipod / selector / fire loop over them) -> node state {@code out}. Sprint: base x (1 - w)
     * everywhere + base x w on {@code sprintRest} + sprint x w on the mask.
     */
    public static void blend(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
                             Function<String, GltfAnimation> clips, Function<String, BlendMask[]> driven,
                             @Nullable AdditiveReference bipodRef,
                             @Nullable AdditiveReference selectorRef, Map<String, AdditiveReference> stateLayerRefs,
                             @Nullable BlendMask sprintMask,
                             @Nullable BlendMask sprintRest, float[] out, BlendEvaluator.Scratch scratch) {
        blend.clear();
        // Override layers sum per node with the clips under them (e_i = weight x mask) and normalise: a spinning rotor layer at
        // weight 1 over the base at weight 1 showed half of itself (half rate, snapping back each half turn). Everything under
        // a state layer is masked by 1 - w on the nodes the layer drives, so the pair sums to 1 and the layer takes its share.
        BlendMask under = stateLayerClear(table, s, clips);
        BlendMask sprintOn = sprintMask, sprintOff = sprintRest;
        if (s.sprintClip != null && sprintOn == null) {
            BlendMask[] sprintDriven = driven.apply(s.sprintClip);
            if (sprintDriven != null) {
                sprintOn = sprintDriven[0];
                sprintOff = sprintDriven[1];
            }
        }
        float w = s.sprintClip == null || sprintOn == null ? 0 : Math.min(1, s.sprintWeight);
        BlendMask[] fire = s.fireClip == null ? null : driven.apply(s.fireClip);
        if (fire == null) {
            base(table, blend, s, clips, driven, 1 - w, under);
        } else {
            base(table, blend, s, clips, driven, 1 - w, both(table, fire[1], under));
            base(table, blend, s, clips, driven, (1 - w) * (1 - s.fireWeight), both(table, fire[0], under));
        }
        if (w > 0) {
            base(table, blend, s, clips, driven, w, both(table, sprintOff, under));
            blend.override(clips.apply(s.sprintClip), s.sprintTime, w, both(table, sprintOn, under));
        }
        if (fire != null) {
            blend.override(clips.apply(s.fireClip), s.fireTime, s.fireWeight, both(table, fire[0], under));
        }
        if (s.bipodClip != null) {
            blend.additive(clips.apply(s.bipodClip), s.bipodTime, 1, BlendMask.ALL, bipodRef);
        }
        if (s.selectorClip != null) {
            blend.additive(clips.apply(s.selectorClip), s.selectorTime, 1, BlendMask.ALL, selectorRef);
        }
        for (int i = 0; i < s.stateLayerCount; i++) {
            GltfAnimation motion = clips.apply(s.stateLayerClip[i]);
            float weight = s.stateLayerWeight[i];
            if (s.stateLayerAdditive[i]) {
                AdditiveReference reference = stateLayerRefs.get(s.stateLayerName[i]);
                if (reference != null) {
                    blend.additive(motion, s.stateLayerTime[i], weight, BlendMask.ALL, reference);
                }
            } else if (motion != null) {
                blend.override(motion, s.stateLayerTime[i], weight, BlendMask.drivenBy(table, motion));
            }
        }
        BlendEvaluator.evaluate(table, blend, out, scratch);
    }

    /** {@code 1 - w d} per node over the override state layers ({@code w} weight, {@code d} 1 on nodes the clip drives); ALL if none. */
    private static BlendMask stateLayerClear(NodeTable table, GunAnimator.Sample s, Function<String, GltfAnimation> clips) {
        float[] keep = null;
        for (int i = 0; i < s.stateLayerCount; i++) {
            GltfAnimation motion = s.stateLayerAdditive[i] ? null : clips.apply(s.stateLayerClip[i]);
            if (motion == null) {
                continue;
            }
            BlendMask driven = BlendMask.drivenBy(table, motion);
            if (driven.isAll()) {
                continue;
            }
            if (keep == null) {
                keep = new float[table.nodeCount()];
                java.util.Arrays.fill(keep, 1F);
            }
            for (int n = 0; n < keep.length; n++) {
                keep[n] *= 1 - s.stateLayerWeight[i] * driven.weight(n);
            }
        }
        return keep == null ? BlendMask.ALL : BlendMask.weights(table, keep);
    }

    private static void base(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
                             Function<String, GltfAnimation> clips, Function<String, BlendMask[]> driven, float k,
                             BlendMask mask) {
        if (k <= 0) {
            return;
        }
        for (int i = 0; i < s.baseCount(); i++) {
            layer(table, blend, s, clips, driven, s.baseClip(i), s.baseTime(i), s.baseWeight(i) * k, mask);
        }
    }

    private static void layer(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
                              Function<String, GltfAnimation> clips, Function<String, BlendMask[]> driven,
                              @Nullable String clip, float time, float weight, BlendMask mask) {
        BlendMask[] split = s.underClip == null || clip == null || clip.equals(s.underClip) ? null : driven.apply(clip);
        if (split == null) {
            blend.override(clips.apply(clip), time, weight, mask);
            return;
        }
        blend.override(clips.apply(clip), time, weight, both(table, mask, split[0]));
        blend.override(clips.apply(s.underClip), s.underTime, weight, both(table, mask, split[1]));
    }

    private static final Map<BlendMask, Map<BlendMask, BlendMask>> BOTH = new HashMap<>();

    /** {@code a} x {@code b} per node; cached (masks are per-clip / per-def constants). */
    private static BlendMask both(NodeTable table, BlendMask a, BlendMask b) {
        if (a.isAll()) return b;
        if (b.isAll()) return a;
        synchronized (BOTH) {
            if (BOTH.size() > 256) BOTH.clear();
            return BOTH.computeIfAbsent(a, k -> new HashMap<>()).computeIfAbsent(b, k -> {
                float[] w = new float[table.nodeCount()];
                for (int i = 0; i < w.length; i++) w[i] = a.weight(i) * b.weight(i);
                return BlendMask.weights(table, w);
            });
        }
    }
}
