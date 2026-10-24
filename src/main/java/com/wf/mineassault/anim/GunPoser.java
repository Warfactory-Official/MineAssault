package com.wf.mineassault.anim;

import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.GltfSkeleton;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.blend.AdditiveReference;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.gemrender.gltf.morph.GltfMorphLayout;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.constraint.ArmTargets;
import com.wf.mineassault.pack.MotionResolver;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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
    protected final GltfPose.Scratch scratch = new GltfPose.Scratch();
    private final Function<ResourceLocation, @Nullable GltfSkeleton> models;
    private final Map<String, GltfAnimation> clips = new HashMap<>();
    /** Per clip key: {@link MotionBinding.PoleTrack}[right, left] of a bound motion; set alongside {@link #clips}. */
    private final Map<String, MotionBinding.PoleTrack[]> poleTracks = new HashMap<>();
    private final Function<String, GltfAnimation> clipOf = this::clip;
    private final Map<String, BlendMask[]> driven = new HashMap<>();
    private final Function<String, BlendMask[]> drivenOf = this::driven;
    /** GRIP_RIGHT, GRIP_LEFT; -1 none. */
    protected final int[] grip = new int[2];
    protected final int[] animatedHandTarget = new int[2];
    private final ArmTargets.ConstraintBinding[] handConstraints = new ArmTargets.ConstraintBinding[2];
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
        sprintMask = def.sprint().masked() ? BlendMask.nodes(table, def.sprint().nodes().toArray(String[]::new)) : null;
        sprintRest = sprintMask == null ? null : sprintMask.complement(table);
        grip[0] = roleSlot(RigRole.GRIP_RIGHT);
        grip[1] = roleSlot(RigRole.GRIP_LEFT);
        animatedHandTarget[0] = motionTargets == null || motionTargets.get(MotionChannel.HAND_RIGHT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_RIGHT).nodeSlot();
        animatedHandTarget[1] = motionTargets == null || motionTargets.get(MotionChannel.HAND_LEFT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_LEFT).nodeSlot();
        String component = def.id().toString();
        handConstraints[0] = ArmTargets.constraints(component, semantic, motionTargets, false);
        handConstraints[1] = ArmTargets.constraints(component, semantic, motionTargets, true);
    }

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
            handConstraints[side].resolve(explicitWeight, animatedHandTarget[side], grip, palette, viewToModel,
                    side == 1, hand);
            if (touchWeight[side] > 0) {
                hand.lerp(touch[side], touchWeight[side]);
            }
            playerArmHandModel[side].set(hand);
            playerArmOriented[side] = grip != null || explicitOverride;
        }
    }

    /** {@code side} 0 right, 1 left: goal of {@link #resolveHands}, model units; null => not oriented (no grip). */
    @Nullable
    public Vector3fc hand(int side) {
        return playerArmOriented[side] ? playerArmHandModel[side] : null;
    }

    /** Grip role frame of a hand this pose; null none. */
    @Nullable
    protected Matrix4f gripFrame(int side) {
        return grip[side] >= 0 ? palette[grip[side]] : null;
    }

    /** A sampled clip (current or fading) authors {@code channel}. */
    protected boolean keys(GunAnimator.Sample sample, MotionChannel channel) {
        if (hasMotionChannel(sample.clip, channel)) return true;
        for (int i = 0; i < sample.fromCount; i++) {
            if (hasMotionChannel(sample.fromClip[i], channel)) return true;
        }
        return false;
    }

    /** Summed blend weight of sampled clips whose motion authors {@code channel}; 0 without a target channel. */
    private float handOverrideWeight(GunAnimator.Sample sample, int side, MotionChannel channel) {
        if (animatedHandTarget[side] < 0) return 0;
        float weight = hasMotionChannel(sample.clip, channel) ? sample.weight : 0;
        for (int i = 0; i < sample.fromCount; i++) {
            if (hasMotionChannel(sample.fromClip[i], channel)) weight += sample.fromWeight[i];
        }
        return Math.clamp(weight, 0, 1);
    }

    /** {@code s} -> node state {@link #a} ({@link #blend}, hand fades split). */
    public void blendState(GunAnimator.Sample s) {
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest, a,
                blendScratch);
        splitHandFades(s);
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
        savedWeights[0] = s.weight;
        s.weight = hasMotionChannel(s.clip, channel) == authoring ? s.weight / total : 0;
        for (int i = 0; i < s.fromCount; i++) {
            savedWeights[i + 1] = s.fromWeight[i];
            s.fromWeight[i] = hasMotionChannel(s.fromClip[i], channel) == authoring ? s.fromWeight[i] / total : 0;
        }
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest,
                splitState, blendScratch);
        s.weight = savedWeights[0];
        for (int i = 0; i < s.fromCount; i++) s.fromWeight[i] = savedWeights[i + 1];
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
            if (animates(s.clip, s.weight, n, channel, authoring)) return;
            for (int i = 0; i < s.fromCount; i++) {
                if (animates(s.fromClip[i], s.fromWeight[i], n, channel, authoring)) return;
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

    /** Per clip key: bit {@code 1 << channel.ordinal()} set => its bound motion authors that channel. */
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

    /** {@code ref} (no sprint / layers) -> a new palette. */
    protected Matrix4f[] pose(GunAnimator.Sample ref) {
        Matrix4f[] out = skeleton.newPalette();
        float[] state = table.newScratch();
        blend(table, blend, ref, clipOf, drivenOf, null, null, Map.of(), null, null, state, blendScratch);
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
        try {
            GltfAnimation source = motionModel.animations().get(motion.clip());
            if (source == null) throw new IllegalArgumentException("motion clip " + motion.clip() + " missing");
            GunAnimator.Sample idle = new GunAnimator.Sample();
            GunAnimator.idle(def, idle);
            MotionBinding.Bound bound = MotionBinding.bind(motion, sourceRig, motionModel.layout(), source, targetRig,
                    semantic, table, pose(idle), def.metresPerUnit());
            poleTracks.put(clipKey, new MotionBinding.PoleTrack[]{bound.rightPole(), bound.leftPole()});
            return bound.animation();
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(def.id() + ": cannot bind motion " + motion.id() + ": "
                    + error.getMessage(), error);
        }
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
        float w = s.sprintClip == null || sprintMask == null ? 0 : Math.min(1, s.sprintWeight);
        BlendMask[] fire = s.fireClip == null ? null : driven.apply(s.fireClip);
        if (fire == null) {
            base(blend, s, clips, 1 - w, BlendMask.ALL);
        } else {
            base(blend, s, clips, 1 - w, fire[1]);
            base(blend, s, clips, (1 - w) * (1 - s.fireWeight), fire[0]);
        }
        if (w > 0) {
            base(blend, s, clips, w, sprintRest);
            blend.override(clips.apply(s.sprintClip), s.sprintTime, w, sprintMask);
        }
        if (fire != null) {
            blend.override(clips.apply(s.fireClip), s.fireTime, s.fireWeight, fire[0]);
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
            } else {
                blend.override(motion, s.stateLayerTime[i], weight, BlendMask.ALL);
            }
        }
        BlendEvaluator.evaluate(table, blend, out, scratch);
    }

    private static void base(AnimationBlend blend, GunAnimator.Sample s, Function<String, GltfAnimation> clips, float k,
                             BlendMask mask) {
        if (k <= 0) {
            return;
        }
        blend.override(clips.apply(s.clip), s.time, s.weight * k, mask);
        for (int i = 0; i < s.fromCount; i++) {
            blend.override(clips.apply(s.fromClip[i]), s.fromTime[i], s.fromWeight[i] * k, mask);
        }
    }
}
