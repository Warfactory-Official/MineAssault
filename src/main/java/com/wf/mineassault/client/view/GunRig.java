package com.wf.mineassault.client.view;

import com.wf.wflib.client.view.ArmViewPose;
import com.wf.mineassault.client.item.PackItemAppearance;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.blend.AdditiveReference;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.client.anim.MotionBinding;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.RigNode;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.pack.MotionResolver;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import net.minecraft.resources.ResourceLocation;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Per-model posing state for one gun def: blended NodeTable states -> palette, once per frame. */
public final class GunRig {
    /** Butt corners within this fraction of the gun length of the rearmost one. */
    static final float BUTT_BAND = 0.03F;

    final GemRenderGltfModel model;
    final GunDef def;
    final SemanticRig semantic;
    final NodeTable table;
    private final float[] a;
    private final AnimationBlend blend = new AnimationBlend(6 + 2 * GunAnimator.MAX_FADES + GunAnimator.MAX_STATE_LAYERS);
    /** Additive layer bases: first frame of the {@code bipod} / {@code selector} clip; null => not authored. */
    @Nullable
    final AdditiveReference bipodRef;
    @Nullable
    final AdditiveReference selectorRef;
    /** First frame of each persistent additive layer's preferred motion clip. */
    final Map<String, AdditiveReference> stateLayerRefs;
    /** {@code sprint.nodes} and its complement; null => sprint unmasked. */
    @Nullable
    final BlendMask sprintMask;
    @Nullable
    final BlendMask sprintRest;
    private final BlendEvaluator.Scratch blendScratch = new BlendEvaluator.Scratch();
    final Matrix4f[] palette;
    /** Posed at {@link GunAnimator#reference}, loaded / empty: sight alignment (animations move the gun off it). */
    final Matrix4f[] reference;
    final Matrix4f[] referenceEmpty;
    @Nullable
    final float[] morphs;
    private final GltfPose.Scratch scratch = new GltfPose.Scratch();
    private final Map<String, GltfAnimation> clips = new HashMap<>();
    /** Per clip key: {@link MotionBinding.PoleTrack}[right, left] of a bound motion; set alongside {@link #clips}. */
    private final Map<String, MotionBinding.PoleTrack[]> poleTracks = new HashMap<>();
    private final Function<String, GltfAnimation> clipOf = this::clip;
    private final Map<String, BlendMask[]> driven = new HashMap<>();
    private final Function<String, BlendMask[]> drivenOf = this::driven;
    final int aim;
    /** Parent of {@link #aim}: its +Y = aperture travel. */
    final int aimTravel;
    /** Ladder irons' aperture along {@link #aimTravel} +Y, its units; set by the last sight solve. */
    float aperture;
    /** SIGHT_LEAF; -1 => ladder slides {@link #aim}. */
    final int leaf;
    /** {@link #leaf} turn about its X, rad; set by the last sight solve. */
    float leafAngle;
    private final Quaternionf leafTurn = new Quaternionf();
    final int front;
    /** Eye depth is projected onto the iron line from this authored cheek contact. */
    final int cheek;
    /** CHEEK_END; -1 => eye at CHEEK. */
    final int cheekEnd;
    /** HELD_ROUND slot (hidden unless a sampled clip keys {@code round}); -1 none. */
    private final int heldRound;
    /** {@link #heldSeat} round node slot; -1 none. */
    private final int heldSeat;
    @Nullable
    private final Matrix4f heldSeatRest;
    final int muzzle;
    final int eject;
    /** BUTT; -1 => {@link #butt} derived. */
    final int buttNode;
    /** Metres per model unit: {@code display.thirdPerson} scale in the arm frame (converters: real length). */
    final float metres;
    /** GRIP_RIGHT, GRIP_LEFT; -1 none. */
    private final int[] grip = new int[2];
    private final int[] animatedHandTarget = new int[2];
    private final ArmTargets.ConstraintBinding[] handConstraints = new ArmTargets.ConstraintBinding[2];
    /** Viewmodel-space wrist goals. */
    private final Vector3f[] playerArmHandView = {new Vector3f(), new Vector3f()};
    private final String[] playerArmTargetSource = {"unresolved", "unresolved"};
    private final boolean[] playerArmExplicitTarget = new boolean[2];
    private final Vector3f[] playerArmHandModel = {new Vector3f(), new Vector3f()};
    /** Elbow pole direction (weapon base axes) sampled from the active clip's pole channel; valid when set. */
    private final Vector3f[] playerArmPole = {new Vector3f(), new Vector3f()};
    private final boolean[] playerArmPoleSet = new boolean[2];
    /** Hand frame rotation in the space of the last {@link #resolveArmTargets} {@code x}; valid when oriented. */
    private final Quaternionf[] playerArmRotationView = {new Quaternionf(), new Quaternionf()};
    private final boolean[] playerArmOriented = new boolean[2];
    private final Quaternionf resolvedX = new Quaternionf();
    private final Quaternionf motionRotation = new Quaternionf();
    private final Vector3f body = new Vector3f();
    private final Matrix4f inv = new Matrix4f();
    private final Vector3f hand = new Vector3f();
    /** Hand goal per side pulled to this gun-model point by {@link #touchWeight}; set per frame. */
    private final Vector3f[] touch = {new Vector3f(), new Vector3f()};
    private final float[] touchWeight = new float[2];
    private final Quaternionf touchRotation = new Quaternionf();
    private final Vector3f renderWrist = new Vector3f();
    /** Butt, model space; body length along the line of sight, m; valid once {@link #buttSet}. */
    final Vector3f butt = new Vector3f();
    float length;
    boolean buttSet;
    /** {@code parts.camera} node; -1 none. */
    final int camera;
    /** Inverse rest rotation (model space) of {@link #camera}. */
    final Quaternionf cameraRestInv = new Quaternionf();
    /** {@code parts.magazineRender} hide / show slots by magazine. */
    final Map<ResourceLocation, MagNodes> magNodes;
    /** {@code parts.roundNodes} / {@code shellNodes}: slots + counts, pack order. */
    final int[] roundSlots;
    final int[] roundCounts;
    /** Children of each round node: hidden while a held round model is drawn there ({@link #pose}). */
    final int[][] roundChildren;
    final int[] shellSlots;
    final int[] shellCounts;
    final int[] hidden;

    GunRig(GemRenderGltfModel model, GunDef def, SemanticRig semantic, @Nullable MotionTargetRig motionTargets) {
        this.model = model;
        this.def = def;
        this.semantic = semantic;
        table = model.layout().nodeTable();
        a = table.newScratch();
        palette = model.newPalette();
        morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
        List<PoseDriver> all = new ArrayList<>();
        model.animations().forEach((name, clip) -> {
            clips.put(name, clip);
            all.addAll(clip.drivers());
        });
        float longest = 0;
        for (GltfAnimation c : model.animations().values()) {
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
        aim = roleSlot(RigRole.SIGHT_REAR);
        aimTravel = aim < 0 ? -1 : table.parentSlots()[aim];
        front = roleSlot(RigRole.SIGHT_FRONT);
        leaf = roleSlot(RigRole.SIGHT_LEAF);
        cheek = roleSlot(RigRole.CHEEK);
        cheekEnd = roleSlot(RigRole.CHEEK_END);
        heldRound = roleSlot(RigRole.HELD_ROUND);
        grip[0] = roleSlot(RigRole.GRIP_RIGHT);
        grip[1] = roleSlot(RigRole.GRIP_LEFT);
        animatedHandTarget[0] = motionTargets == null || motionTargets.get(MotionChannel.HAND_RIGHT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_RIGHT).nodeSlot();
        animatedHandTarget[1] = motionTargets == null || motionTargets.get(MotionChannel.HAND_LEFT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_LEFT).nodeSlot();
        String component = def.id().toString();
        handConstraints[0] = ArmTargets.constraints(component, semantic, motionTargets, false);
        handConstraints[1] = ArmTargets.constraints(component, semantic, motionTargets, true);
        muzzle = roleSlot(RigRole.MUZZLE);
        eject = roleSlot(RigRole.EJECT);
        buttNode = roleSlot(RigRole.BUTT);
        metres = def.metresPerUnit();
        hidden = def.hide().stream().mapToInt(this::require).toArray();
        camera = def.parts().camera() == null ? -1 : require(def.parts().camera().node());
        if (camera >= 0) {
            MountRender.rest(model)[camera].getNormalizedRotation(cameraRestInv).conjugate();
        }
        Map<ResourceLocation, MagNodes> mn = new HashMap<>();
        def.parts().magazineRender().forEach((id, r) -> mn.put(id, new MagNodes(
                r.hide().stream().mapToInt(this::require).toArray(), r.show().stream().mapToInt(this::require).toArray())));
        magNodes = Map.copyOf(mn);
        roundSlots = def.parts().roundNodes().keySet().stream().mapToInt(this::require).toArray();
        roundCounts = def.parts().roundNodes().values().stream().mapToInt(Integer::intValue).toArray();
        int[] parents = table.parentSlots();
        roundChildren = new int[roundSlots.length][];
        for (int i = 0; i < roundSlots.length; i++) {
            int node = roundSlots[i];
            roundChildren[i] = java.util.stream.IntStream.range(0, parents.length).filter(c -> parents[c] == node)
                    .toArray();
        }
        shellSlots = def.parts().shellNodes().keySet().stream().mapToInt(this::require).toArray();
        shellCounts = def.parts().shellNodes().values().stream().mapToInt(Integer::intValue).toArray();
        reference = reference(false);
        referenceEmpty = reference(true);
        int seat = -1, held = heldRound;
        if (held >= 0 && java.util.Arrays.stream(parents).noneMatch(c -> c == held)) {
            for (int i = 0; i < roundSlots.length && seat < 0; i++) {
                if (roundChildren[i].length == 0) seat = roundSlots[i];
            }
        }
        heldSeat = seat;
        heldSeatRest = seat < 0 ? null : new Matrix4f(reference[heldRound]).invertAffine().mul(reference[seat]);
    }

    /**
     * Empty HELD_ROUND + an empty round node: the incoming round's model drawn there, carried by HELD_ROUND's offset
     * from its rest -> {@code out} (model space); false => none.
     */
    boolean heldSeat(Matrix4f out) {
        if (heldSeat < 0) return false;
        out.set(palette[heldRound]).mul(heldSeatRest);
        return true;
    }

    /** Left hand reach toward {@code at} (gun model space) by {@code weight} for the next {@link #resolveArmTargets}. */
    void touch(Vector3fc at, float weight) {
        touch(1, at, weight);
    }

    /** {@code side} 0 right, 1 left. */
    void touch(int side, Vector3fc at, float weight) {
        touch[side].set(at);
        touchWeight[side] = weight;
    }

    /** The weapon pose is authoritative; resolve wrists from grips or explicit hand targets. */
    void resolveArmTargets(Matrix4fc x, GunAnimator.Sample sample) {
        x.invertAffine(inv);
        x.getUnnormalizedRotation(resolvedX).normalize();
        for (int side = 0; side < 2; side++) {
            MotionChannel channel = side == 0 ? MotionChannel.HAND_RIGHT : MotionChannel.HAND_LEFT;
            float explicitWeight = handOverrideWeight(sample, side, channel);
            boolean explicitOverride = explicitWeight > 0;
            playerArmExplicitTarget[side] = explicitOverride;
            Matrix4f grip = gripFrame(side);
            playerArmTargetSource[side] = explicitOverride ? "motion_channel"
                    : grip != null ? table.nodeName(this.grip[side]) : "viewmodel_rest";
            handConstraints[side].resolve(explicitWeight, animatedHandTarget[side], grip, palette, inv, side == 1,
                    hand);
            boolean touching = touchWeight[side] > 0;
            if (touching) {
                hand.lerp(touch[side], touchWeight[side]);
            }
            playerArmHandModel[side].set(hand);
            x.transformPosition(hand, playerArmHandView[side]);
            playerArmOriented[side] = grip != null || explicitOverride;
            if (!playerArmOriented[side]) continue;
            Quaternionf rotation = playerArmRotationView[side];
            if (grip != null) {
                grip.getUnnormalizedRotation(rotation).normalize().premul(resolvedX);
            } else {
                ArmViewPose.towardWrist(playerArmHandView[side], ArmViewPose.shoulder(side == 1, body), rotation);
            }
            if (explicitOverride) {
                palette[animatedHandTarget[side]].getUnnormalizedRotation(motionRotation).normalize()
                        .premul(resolvedX);
                rotation.slerp(motionRotation, explicitWeight);
            }
            if (touching) {
                ArmViewPose.towardWrist(playerArmHandView[side], ArmViewPose.shoulder(side == 1, body),
                        touchRotation);
                rotation.slerp(touchRotation, touchWeight[side]);
            }
            playerArmPoleSet[side] = resolvePole(sample, side, playerArmPole[side]);
        }
    }

    /** {@code sample.clip}'s pole channel at {@code sample.time}; ignores fades (brief, static pole already an
     * approximation). False, {@code out} untouched => keep the caller's static pole. */
    private boolean resolvePole(GunAnimator.Sample sample, int side, Vector3f out) {
        MotionBinding.PoleTrack track = poleTrack(sample.clip, side);
        if (track == null) return false;
        track.sample(sample.time, out);
        return true;
    }

    /** Wrist goal through the drawn gun ({@code renderMatrix}); viewmodel rest stays in view space. */
    Vector3f playerArmWristView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (!playerArmExplicitTarget[side] && gripFrame(side) == null) {
            return out.set(playerArmHandView[side]);
        }
        renderMatrix.transformPosition(playerArmHandModel[side], renderWrist);
        return viewToWorld.transformPosition(renderWrist, out);
    }

    boolean playerArmOriented(int side) { return playerArmOriented[side]; }

    /** {@link #playerArmPole} rotated into view space through the drawn gun ({@code renderMatrix}); null => no
     * authored pole this frame, caller keeps its static constant. */
    @Nullable
    Vector3f playerArmPoleView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (!playerArmPoleSet[side]) return null;
        renderMatrix.transformDirection(playerArmPole[side], out);
        viewToWorld.transformDirection(out);
        return out;
    }

    /** Hand frame rotation re-expressed through {@code drawnRotation} (the drawn gun's model -> base rotation). */
    Quaternionf playerArmRotation(int side, Quaternionfc drawnRotation, Quaternionf out) {
        return out.set(resolvedX).conjugate().premul(drawnRotation).mul(playerArmRotationView[side]);
    }

    String playerArmTargetSource(int side) { return playerArmTargetSource[side]; }
    boolean playerArmExplicitTarget(int side) { return playerArmExplicitTarget[side]; }
    int playerArmGripSlot(int side) { return grip[side]; }

    /** Grip role frame of a hand this pose; null none. */
    @Nullable
    private Matrix4f gripFrame(int side) {
        return grip[side] >= 0 ? palette[grip[side]] : null;
    }

    /** {@link #gripFrame} in the reference pose, model units; false none. */
    boolean referenceGrip(int side, Matrix4f out) {
        if (grip[side] < 0) return false;
        out.set(reference[grip[side]]);
        return true;
    }

    int playerArmMotionTargetSlot(int side) { return animatedHandTarget[side]; }
    Vector3f playerArmHandView(int side) { return playerArmHandView[side]; }

    /** A sampled clip (current or fading) authors {@code channel}. */
    private boolean keys(GunAnimator.Sample sample, MotionChannel channel) {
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

    boolean hasMotionChannel(@Nullable String clip, MotionChannel channel) {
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

    private Matrix4f[] reference(boolean empty) {
        GunAnimator.Sample ref = new GunAnimator.Sample();
        GunAnimator.reference(def, empty, ref);
        return pose(ref);
    }

    private Matrix4f[] pose(GunAnimator.Sample ref) {
        Matrix4f[] out = model.newPalette();
        blend(table, blend, ref, clipOf, drivenOf, null, null, Map.of(), null, null, a, blendScratch);
        GltfPose.evaluate(model.layout(), a, out, model.morphs(), morphs == null ? null : new float[morphs.length],
                scratch);
        return out;
    }

    /**
     * {@link #butt}, {@link #length} ({@link #deriveButt(SkinnedBounds, NodeTable, Matrix4fc[], int[], int, Matrix4fc,
     * float, Vector3f, String)}); {@code hide} + parked parts ({@link PackItemAppearance#body}: spare MW magazines
     * stowed metres away read as a stocked body) left out. Throws => rederived next frame.
     */
    void deriveButt(Matrix4fc aligned) {
        int[] skip = java.util.stream.IntStream.concat(java.util.Arrays.stream(hidden),
                PackItemAppearance.body(model.bounds(), reference, table, new float[6]).stream()
                        .mapToInt(Integer::intValue)).toArray();
        length = deriveButt(model.bounds(), reference, skip, buttNode, aligned, metres, butt,
                def.id() + " in " + model.atlas());
        buttSet = true;
    }

    /**
     * Butt -> {@code butt}: {@code buttNode} (BUTT, -1 none) on {@code reference}, else rear of the gun body along +Z of
     * {@code aligned} (model -> view, line of sight -Z): mean of the body box corners within {@link #BUTT_BAND} of the
     * gun length of the rearmost ({@code hidden} nodes left out). Returns body length along that axis, m. No body
     * bounds => throws, BUTT too (length needs them).
     */
    static float deriveButt(SkinnedBounds b, Matrix4fc[] reference, int[] hidden, int buttNode, Matrix4fc aligned,
                            float metres, Vector3f butt, String what) {
        float[] box = new float[6];
        int n = 0;
        float[] pts = new float[b.size() * 24];
        Vector3f c = new Vector3f();
        float zMin = Float.POSITIVE_INFINITY, zMax = Float.NEGATIVE_INFINITY;
        boxes:
        for (int i = 0; i < b.size(); i++) {
            int slot = b.slot(i);
            for (int h : hidden) {
                if (h == slot) {
                    continue boxes;
                }
            }
            b.box(i, box);
            for (int k = 0; k < 8; k++) {
                reference[slot].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                        box[(k & 4) != 0 ? 5 : 2], c);
                aligned.transformPosition(c);
                pts[n++] = c.x;
                pts[n++] = c.y;
                pts[n++] = c.z;
                zMin = Math.min(zMin, c.z);
                zMax = Math.max(zMax, c.z);
            }
        }
        if (n == 0) {
            throw new IllegalStateException(what + ": no body bounds for the butt");
        }
        float length = (zMax - zMin) / (float) Math.cbrt(Math.abs(aligned.determinant3x3())) * metres;
        if (buttNode >= 0) {
            reference[buttNode].getTranslation(butt);
            return length;
        }
        float band = zMax - BUTT_BAND * (zMax - zMin);
        float x = 0, y = 0;
        int k = 0;
        for (int i = 0; i < n; i += 3) {
            if (pts[i + 2] >= band) {
                x += pts[i];
                y += pts[i + 1];
                k++;
            }
        }
        aligned.invert(new Matrix4f()).transformPosition(butt.set(x / k, y / k, zMax));
        return length;
    }

    private int require(String node) {
        int s = table.slotOfName(node);
        if (s < 0) {
            throw new IllegalStateException(def.id() + ": node " + node + " not in " + model.atlas());
        }
        return s;
    }

    @Nullable
    GltfAnimation clip(@Nullable String name) {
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
        var motionModel = GunModels.model(motion.model());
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
    private MotionBinding.PoleTrack poleTrack(@Nullable String clipKey, int side) {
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

    static BlendMask[] driven(NodeTable table, GltfAnimation clip) {
        BlendMask on = BlendMask.drivenBy(table, clip);
        return new BlendMask[]{on, on.complement(table)};
    }

    int slot(String node) {
        return table.slotOfName(node);
    }

    int roleSlot(RigRole role) {
        return semantic.has(role) ? require(semantic.require(role).gltfNodeName()) : -1;
    }

    /** Average of available held contact points in model units; rifles add the authored/derived shoulder contact. */
    boolean handlingPivot(boolean oneHanded, Vector3f out) {
        out.zero();
        int contacts = 0;
        int right = grip[0], left = grip[1];
        reference[right].getTranslation(out);
        contacts++;
        if (!oneHanded && left >= 0) {
            reference[left].getTranslation(hand);
            out.add(hand);
            contacts++;
        }
        if (!oneHanded && buttSet) {
            if (buttNode >= 0) reference[buttNode].getTranslation(hand);
            else hand.set(butt);
            out.add(hand);
            contacts++;
        }
        out.div(contacts);
        return true;
    }

    /**
     * {@code s} (clip + outgoing layers, sprint lerped in on {@code sprintMask}, fire overlay on the nodes its clip
     * drives, then additive bipod / selector / fire loop over them) -> node state {@code out}. Sprint: base x (1 - w)
     * everywhere + base x w on {@code sprintRest} + sprint x w on the mask.
     */
    static void blend(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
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

    record MagNodes(int[] hide, int[] show) {
    }

    /**
     * Pose -> {@link #palette}. {@code magNodes}: seated magazine's {@code show} beats {@code def.hide}. {@code rounds} /
     * {@code spent}: feed counts for round / shell nodes. {@code held}: per round node, a held round model drawn there
     * => its children hidden; null => none.
     */
    void pose(GunAnimator.Sample s, PlacementNodes placed, @Nullable MagNodes magNodes, int rounds, int spent,
              @Nullable boolean[] held) {
        blend(table, blend, s, clipOf, drivenOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest, a,
                blendScratch);
        splitHandFades(s);
        int[] show = magNodes == null ? NONE : magNodes.show;
        hidden:
        for (int h : hidden) {
            if (placed.shows(h)) {
                continue;
            }
            for (int v : show) {
                if (v == h) {
                    continue hidden;
                }
            }
            table.setScale(a, h, 0, 0, 0);
        }
        if (magNodes != null) {
            for (int h : magNodes.hide) {
                table.setScale(a, h, 0, 0, 0);
            }
        }
        for (int i = 0; i < roundSlots.length; i++) {
            if (rounds <= roundCounts[i]) {
                table.setScale(a, roundSlots[i], 0, 0, 0);
            } else if (held != null && held[i]) {
                for (int c : roundChildren[i]) {
                    table.setScale(a, c, 0, 0, 0);
                }
            }
        }
        for (int i = 0; i < shellSlots.length; i++) {
            if (spent <= shellCounts[i]) {
                table.setScale(a, shellSlots[i], 0, 0, 0);
            }
        }
        for (int h : placed.hide()) {
            table.setScale(a, h, 0, 0, 0);
        }
        if (heldRound >= 0 && !keys(s, MotionChannel.ROUND)) {
            table.setScale(a, heldRound, 0, 0, 0);
        }
        if (leaf >= 0) {
            int q = leaf * NodeTable.TRS_STRIDE + NodeTable.ROTATION;
            leafTurn.set(a[q], a[q + 1], a[q + 2], a[q + 3]).rotateX(leafAngle);
            a[q] = leafTurn.x;
            a[q + 1] = leafTurn.y;
            a[q + 2] = leafTurn.z;
            a[q + 3] = leafTurn.w;
        } else if (aim >= 0) {
            a[aim * NodeTable.TRS_STRIDE + NodeTable.TRANSLATION + 1] += aperture;
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
    }

    private static final int[] NONE = {};
}
