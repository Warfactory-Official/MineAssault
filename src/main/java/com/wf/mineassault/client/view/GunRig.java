package com.wf.mineassault.client.view;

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
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Per-model posing state for one gun def: blended NodeTable states -> palette, once per frame. */
public final class GunRig {
    /** MW node conventions (converter keeps names): muzzle flash mesh, seated magazine mesh. */
    static final String FLASH = "flashModel";
    static final String MAG = "ammoModel";
    static final String MUZZLE = "socket_muzzle";
    static final String EJECT = "socket_eject";
    static final String BUTT = "socket_butt";
    /** Converter node of MW basic models (arm cube frame). */
    static final String MW_BASIC = "mwArmStatic";
    /** Bounds left out of the derived butt: arms, hands, sockets, magazines, rounds, effects, rig controllers. */
    static final java.util.regex.Pattern NOT_BODY = java.util.regex.Pattern.compile(
            "(?i).*(arm|hand|finger|sleeve|socket_|flash|shell|bullet|ammo|camera|controller|sprint).*");
    /** Butt corners within this fraction of the gun length of the rearmost one. */
    static final float BUTT_BAND = 0.03F;

    final GemRenderGltfModel model;
    final GunDef def;
    @Nullable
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
    private final Function<String, GltfAnimation> clipOf = this::clip;
    final int aim;
    final int front;
    /** Eye depth is projected onto the iron line from this authored cheek contact. */
    final int cheek;
    final int muzzle;
    final int eject;
    /** {@code socket_butt}; -1 => {@link #butt} derived. */
    final int buttNode;
    /** Metres per model unit: {@code display.thirdPerson} scale in the arm frame (converters: real length). */
    final float metres;
    /** Authored hand contacts (right, left), usable before a whole pack opts into baked sight geometry. */
    private final int[] grip = new int[2];
    /** Resolved player hand anchors and optional animation-owned target frames. */
    private final int[] armGrip = new int[2];
    private final int[] animatedHandTarget = new int[2];
    /** Viewmodel-space wrist goals; vanilla player geometry renders backward from each wrist. */
    private final Vector3f[] playerArmHandView = {new Vector3f(), new Vector3f()};
    private final String[] playerArmTargetSource = {"unresolved", "unresolved"};
    private final boolean[] playerArmExplicitTarget = new boolean[2];
    private final Matrix4f handBaseView = new Matrix4f();
    private final Matrix4f handTargetView = new Matrix4f();
    private float playerArmDepthCorrection;
    private final int[] hiddenArmNodes;
    private final Matrix4f inv = new Matrix4f();
    private final Vector3f hand = new Vector3f();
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
    final int[] shellSlots;
    final int[] shellCounts;
    private final int flash;
    private final int mag;
    final int[] hidden;

    GunRig(GemRenderGltfModel model, GunDef def) {
        this(model, def, null);
    }

    GunRig(GemRenderGltfModel model, GunDef def, @Nullable SemanticRig semantic) {
        this(model, def, semantic, null);
    }

    GunRig(GemRenderGltfModel model, GunDef def, @Nullable SemanticRig semantic,
           @Nullable MotionTargetRig motionTargets) {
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
        aim = def.anchors() != null ? require("sight_rear")
                : def.ads().aimNode() == null ? -1 : require(def.ads().aimNode());
        front = def.anchors() == null ? -1 : require("sight_front");
        cheek = def.anchors() == null ? -1 : require("socket_cheek");
        grip[0] = semanticOrLegacy(RigRole.GRIP_RIGHT, "grip_r");
        grip[1] = semanticOrLegacy(RigRole.GRIP_LEFT, "grip_l");
        armGrip[0] = grip[0] >= 0 ? grip[0] : firstNode("grip_r", "righthand", "socket_righthand_pos", "gun_hand2");
        armGrip[1] = grip[1] >= 0 ? grip[1] : firstNode("grip_l", "lefthand", "socket_lefthand_pos", "gun_hand");
        animatedHandTarget[0] = motionTargets == null || motionTargets.get(MotionChannel.HAND_RIGHT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_RIGHT).nodeSlot();
        animatedHandTarget[1] = motionTargets == null || motionTargets.get(MotionChannel.HAND_LEFT) == null ? -1
                : motionTargets.get(MotionChannel.HAND_LEFT).nodeSlot();
        hiddenArmNodes = java.util.Arrays.stream(new String[]{"rightArmModel", "leftArmModel", "rightArmSlimModel",
                        "leftArmSlimModel"})
                .mapToInt(table::slotOfName).filter(slot -> slot >= 0).distinct().sorted().toArray();
        muzzle = semanticOrLegacy(RigRole.MUZZLE, MUZZLE);
        eject = semanticOrLegacy(RigRole.EJECT, EJECT);
        buttNode = semanticOrLegacy(RigRole.BUTT, BUTT);
        metres = def.metresPerUnit();
        flash = table.slotOfName(FLASH);
        mag = table.slotOfName(MAG);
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
        shellSlots = def.parts().shellNodes().keySet().stream().mapToInt(this::require).toArray();
        shellCounts = def.parts().shellNodes().values().stream().mapToInt(Integer::intValue).toArray();
        reference = reference(false);
        referenceEmpty = reference(true);
    }

    /** The weapon pose is authoritative; resolve wrists from grips or explicit hand targets. */
    void resolveArmTargets(Matrix4fc x, GunAnimator.Sample sample) {
        x.invertAffine(inv);
        for (int side = 0; side < 2; side++) {
            MotionChannel channel = side == 0 ? MotionChannel.HAND_RIGHT : MotionChannel.HAND_LEFT;
            boolean explicitOverride = activeHandOverride(sample, channel);
            playerArmExplicitTarget[side] = explicitOverride;
            playerArmTargetSource[side] = explicitOverride ? "motion_channel"
                    : armGrip[side] >= 0 ? table.nodeName(armGrip[side]) : "viewmodel_rest";
            ArmTargets.resolve(explicitOverride, animatedHandTarget[side], armGrip[side], palette, reference,
                    x, inv, side == 1, hand, handBaseView, handTargetView);
            x.transformPosition(hand, playerArmHandView[side]);
        }
    }

    Vector3f playerArmWristView(int side, Matrix4fc viewToWorld, Matrix4fc renderMatrix, Vector3f out) {
        if (playerArmExplicitTarget[side] || armGrip[side] < 0) {
            return out.set(playerArmHandView[side]);
        }
        renderMatrix.transformPosition(palette[armGrip[side]].getTranslation(renderWrist), renderWrist);
        return viewToWorld.transformPosition(renderWrist, out);
    }

    float playerArmDepthCorrection() { return playerArmDepthCorrection; }
    void playerArmDepthCorrection(float correction) { playerArmDepthCorrection = correction; }
    String playerArmTargetSource(int side) { return playerArmTargetSource[side]; }
    boolean playerArmExplicitTarget(int side) { return playerArmExplicitTarget[side]; }
    int playerArmGripSlot(int side) { return armGrip[side]; }
    int playerArmMotionTargetSlot(int side) { return animatedHandTarget[side]; }
    Vector3f playerArmHandView(int side) { return playerArmHandView[side]; }

    private boolean activeHandOverride(GunAnimator.Sample sample, MotionChannel channel) {
        if (animatedHandTarget[channel == MotionChannel.HAND_RIGHT ? 0 : 1] < 0) return false;
        if (hasMotionChannel(sample.clip, channel)) return true;
        for (int i = 0; i < sample.fromCount; i++) {
            if (sample.fromWeight[i] > 0 && hasMotionChannel(sample.fromClip[i], channel)) return true;
        }
        return false;
    }

    private static boolean hasMotionChannel(@Nullable String clip, MotionChannel channel) {
        var content = MineAssault.content();
        var motion = MotionResolver.byClipKey(content, clip);
        if (motion == null) return false;
        var rig = content.motionRigs().get(motion.id());
        return rig != null && rig.channels().containsKey(channel);
    }

    /** Arm model parts belong to the player renderer, not the weapon hierarchy. */
    boolean hiddenArmNode(int slot) { return java.util.Arrays.binarySearch(hiddenArmNodes, slot) >= 0; }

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
        Matrix4f[] out = model.newPalette();
        GunAnimator.Sample ref = new GunAnimator.Sample();
        GunAnimator.reference(def, empty, ref);
        blend(table, blend, ref, clipOf, null, null, Map.of(), null, null, a, blendScratch);
        GltfPose.evaluate(model.layout(), a, out, model.morphs(), morphs == null ? null : new float[morphs.length],
                scratch);
        return out;
    }

    /**
     * {@link #butt}, {@link #length} ({@link #deriveButt(SkinnedBounds, NodeTable, Matrix4fc[], int[], int, Matrix4fc,
     * float, Vector3f, String)}). Throws => rederived next frame.
     */
    void deriveButt(Matrix4fc aligned) {
        length = deriveButt(model.bounds(), table, reference, hidden, buttNode, aligned, metres, butt,
                def.id() + " in " + model.atlas());
        buttSet = true;
    }

    /**
     * Butt -> {@code butt}: {@code buttNode} ({@code socket_butt}, -1 none) on {@code reference}, else rear of the gun
     * body along +Z of {@code aligned} (model -> view, line of sight -Z): mean of the body box corners within
     * {@link #BUTT_BAND} of the gun length of the rearmost ({@link #NOT_BODY} and {@code hidden} nodes left out).
     * Returns body length along that axis, m. No body bounds => throws, {@code socket_butt} too (length needs them).
     */
    static float deriveButt(SkinnedBounds b, NodeTable table, Matrix4fc[] reference, int[] hidden, int buttNode,
                            Matrix4fc aligned, float metres, Vector3f butt, String what) {
        float[] box = new float[6];
        int n = 0;
        float[] pts = new float[b.size() * 24];
        Vector3f c = new Vector3f();
        float zMin = Float.POSITIVE_INFINITY, zMax = Float.NEGATIVE_INFINITY;
        boxes:
        for (int i = 0; i < b.size(); i++) {
            int slot = b.slot(i);
            if (NOT_BODY.matcher(table.nodeName(slot)).matches()) {
                continue;
            }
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
            return MotionBinding.bind(motion, sourceRig, motionModel, targetRig, model, def.metresPerUnit());
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(def.id() + ": cannot bind motion " + motion.id() + ": "
                    + error.getMessage(), error);
        }
    }

    int slot(String node) {
        return table.slotOfName(node);
    }

    int roleSlot(RigRole role) {
        if (semantic == null || !semantic.has(role)) {
            return -1;
        }
        return require(semantic.require(role).gltfNodeName());
    }

    /** Average of available held contact points in model units; rifles add the authored/derived shoulder contact. */
    boolean handlingPivot(boolean oneHanded, Vector3f out) {
        out.zero();
        int contacts = 0;
        // TODO(stage 11): retire TACZ hand-socket name fallbacks when all guns author GRIP_RIGHT/GRIP_LEFT roles.
        int right = grip[0] >= 0 ? grip[0] : firstNode("grip_r", "socket_righthand_pos", "gun_hand2");
        int left = grip[1] >= 0 ? grip[1] : firstNode("grip_l", "socket_lefthand_pos", "gun_hand");
        if (right < 0) return false;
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

    private int firstNode(String... candidates) {
        for (String candidate : candidates) {
            int slot = table.slotOfName(candidate);
            if (slot >= 0) return slot;
        }
        return -1;
    }

    private int semanticOrLegacy(RigRole role, String legacyName) {
        return semantic == null ? table.slotOfName(legacyName) : roleSlot(role);
    }

    /**
     * {@code s} (clip + outgoing layers, sprint lerped in on {@code sprintMask}, then additive bipod / selector / fire
     * loop over them) -> node state {@code out}. Sprint: base x (1 - w) everywhere + base x w on {@code sprintRest} +
     * sprint x w on the mask.
     */
    static void blend(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
                      Function<String, GltfAnimation> clips, @Nullable AdditiveReference bipodRef,
                      @Nullable AdditiveReference selectorRef, Map<String, AdditiveReference> stateLayerRefs,
                      @Nullable BlendMask sprintMask,
                      @Nullable BlendMask sprintRest, float[] out, BlendEvaluator.Scratch scratch) {
        blend.clear();
        float w = s.sprintClip == null || sprintMask == null ? 0 : Math.min(1, s.sprintWeight);
        base(blend, s, clips, 1 - w, BlendMask.ALL);
        if (w > 0) {
            base(blend, s, clips, w, sprintRest);
            blend.override(clips.apply(s.sprintClip), s.sprintTime, w, sprintMask);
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

    boolean hasMagNode() {
        return mag >= 0;
    }

    /**
     * First time {@code clip} hides the magazine node (scale 0): a reload swaps the drawn magazine there; never =>
     * {@code +inf}. Sampled at {@link #SWAP_HZ}, cached per clip.
     */
    float swapAt(@Nullable String clip) {
        if (clip == null || mag < 0) {
            return Float.POSITIVE_INFINITY;
        }
        Float t = swapAt.get(clip);
        if (t == null) {
            GltfAnimation c = clip(clip);
            t = c == null ? Float.POSITIVE_INFINITY : firstHidden(table, c, mag);
            swapAt.put(clip, t);
        }
        return t;
    }

    /** First {@link #SWAP_HZ} sample of {@code c} scaling {@code slot} to 0; never => {@code +inf}. */
    static float firstHidden(NodeTable table, GltfAnimation c, int slot) {
        float[] s = table.newScratch();
        int off = slot * NodeTable.TRS_STRIDE + NodeTable.SCALE;
        for (int i = 0; i <= c.duration() * SWAP_HZ; i++) {
            table.resetToRest(s);
            c.apply(i / SWAP_HZ, s);
            if (Math.abs(s[off]) < 1e-4F) {
                return i / SWAP_HZ;
            }
        }
        return Float.POSITIVE_INFINITY;
    }

    private final Map<String, Float> swapAt = new HashMap<>();
    static final float SWAP_HZ = 240;

    record MagNodes(int[] hide, int[] show) {
    }

    /**
     * Pose -> {@link #palette}; the MW flash mesh never drawn (muzzle FX at {@link #muzzle}).
     * {@code extraHide}: slots, first {@code extraCount} used; {@code mag}: seated magazine's {@code show} beats
     * {@code def.hide}. {@code rounds} / {@code spent}: feed counts for round / shell nodes. {@code magPose} non-null
     * (needs {@link #hasMagNode}, {@code showMag}): the magazine node's pose (a magazine model sits there, the gun's own
     * mesh hidden). A semantic magazine may omit {@code ammoModel}; its pose is calculated from MAG_SOCKET later.
     */
    void pose(GunAnimator.Sample s, boolean showMag, int[] extraHide, int extraCount, @Nullable MagNodes magNodes,
              int rounds, int spent, @Nullable Matrix4f magPose) {
        blend(table, blend, s, clipOf, bipodRef, selectorRef, stateLayerRefs, sprintMask, sprintRest, a, blendScratch);
        int[] show = magNodes == null ? NONE : magNodes.show;
        hidden:
        for (int h : hidden) {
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
            }
        }
        for (int i = 0; i < shellSlots.length; i++) {
            if (spent <= shellCounts[i]) {
                table.setScale(a, shellSlots[i], 0, 0, 0);
            }
        }
        for (int i = 0; i < extraCount; i++) {
            table.setScale(a, extraHide[i], 0, 0, 0);
        }
        for (int armNode : hiddenArmNodes) table.setScale(a, armNode, 0, 0, 0);
        if (magPose != null && mag >= 0) {
            table.localTransform(a, mag, MAG_LOCAL);
        }
        if (mag >= 0 && (!showMag || magPose != null)) {
            table.setScale(a, mag, 0, 0, 0);
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        if (flash >= 0) {
            palette[flash].zero();
        }
        if (magPose != null && mag >= 0) {
            int parent = table.parentSlots()[mag];
            (parent < 0 ? magPose.identity() : magPose.set(palette[parent])).mul(MAG_LOCAL);
        }
    }

    private static final Matrix4f MAG_LOCAL = new Matrix4f();
    private static final int[] NONE = {};
}
