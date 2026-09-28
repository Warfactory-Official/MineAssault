package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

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

    final GemRenderGltfModel model;
    final GunDef def;
    final NodeTable table;
    private final float[] a;
    private final AnimationBlend blend = new AnimationBlend(1 + GunAnimator.MAX_FADES);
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
    final int rightArm;
    final int leftArm;
    final int rightArmSlim;
    final int leftArmSlim;
    final int aim;
    final int muzzle;
    final int eject;
    /** {@code parts.camera} node; -1 none. */
    final int camera;
    /** Inverse rest rotation (model space) of {@link #camera}. */
    final Quaternionf cameraRestInv = new Quaternionf();
    /** {@code parts.magazineRender} hide / show slots by magazine. */
    final Map<ResourceLocation, MagNodes> magNodes;
    /** Model has player-skin texture slots => its arm meshes replace vanilla arm cubes. */
    final boolean skinnedArms;
    final boolean slimArms;
    /** {@code parts.roundNodes} / {@code shellNodes}: slots + counts, pack order. */
    final int[] roundSlots;
    final int[] roundCounts;
    final int[] shellSlots;
    final int[] shellCounts;
    private final int flash;
    private final int mag;
    private final int[] hidden;

    GunRig(GemRenderGltfModel model, GunDef def) {
        this.model = model;
        this.def = def;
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
        rightArm = table.slotOfName("rightArmModel");
        leftArm = table.slotOfName("leftArmModel");
        rightArmSlim = table.slotOfName("rightArmSlimModel");
        leftArmSlim = table.slotOfName("leftArmSlimModel");
        aim = def.ads().aimNode() == null ? -1 : require(def.ads().aimNode());
        muzzle = table.slotOfName(MUZZLE);
        eject = table.slotOfName(EJECT);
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
        skinnedArms = !model.slotMeshes().isEmpty();
        slimArms = model.slots().contains("player_arm_slim");
        roundSlots = def.parts().roundNodes().keySet().stream().mapToInt(this::require).toArray();
        roundCounts = def.parts().roundNodes().values().stream().mapToInt(Integer::intValue).toArray();
        shellSlots = def.parts().shellNodes().keySet().stream().mapToInt(this::require).toArray();
        shellCounts = def.parts().shellNodes().values().stream().mapToInt(Integer::intValue).toArray();
        reference = reference(false);
        referenceEmpty = reference(true);
    }

    private Matrix4f[] reference(boolean empty) {
        Matrix4f[] out = model.newPalette();
        GunAnimator.Sample ref = new GunAnimator.Sample();
        GunAnimator.reference(def, empty, ref);
        blend(table, blend, ref, clipOf, a, blendScratch);
        GltfPose.evaluate(model.layout(), a, out, model.morphs(), morphs == null ? null : new float[morphs.length],
                scratch);
        return out;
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
        if (c == null) {
            throw new IllegalStateException(def.id() + ": clip " + name + " not in its model");
        }
        return c;
    }

    int slot(String node) {
        return table.slotOfName(node);
    }

    /** {@code s} (clip + outgoing layers) -> node state {@code out}. */
    static void blend(NodeTable table, AnimationBlend blend, GunAnimator.Sample s,
                      Function<String, GltfAnimation> clips, float[] out, BlendEvaluator.Scratch scratch) {
        blend.clear();
        blend.override(clips.apply(s.clip), s.time, s.weight);
        for (int i = 0; i < s.fromCount; i++) {
            blend.override(clips.apply(s.fromClip[i]), s.fromTime[i], s.fromWeight[i]);
        }
        BlendEvaluator.evaluate(table, blend, out, scratch);
    }

    boolean hasMagNode() {
        return mag >= 0;
    }

    record MagNodes(int[] hide, int[] show) {
    }

    /**
     * Pose -> {@link #palette}; the MW flash mesh never drawn (muzzle FX at {@link #muzzle}).
     * {@code extraHide}: slots, first {@code extraCount} used; {@code mag}: seated magazine's {@code show} beats
     * {@code def.hide}. {@code rounds} / {@code spent}: feed counts for round / shell nodes. {@code magPose} non-null
     * (needs {@link #hasMagNode}, {@code showMag}): the magazine node's pose (a magazine model sits there, the gun's own
     * mesh hidden).
     */
    void pose(GunAnimator.Sample s, boolean showMag, int[] extraHide, int extraCount, @Nullable MagNodes magNodes,
              int rounds, int spent, @Nullable Matrix4f magPose) {
        blend(table, blend, s, clipOf, a, blendScratch);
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
        if (magPose != null) {
            table.localTransform(a, mag, MAG_LOCAL);
        }
        if (mag >= 0 && (!showMag || magPose != null)) {
            table.setScale(a, mag, 0, 0, 0);
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        if (flash >= 0) {
            palette[flash].zero();
        }
        if (magPose != null) {
            int parent = table.parentSlots()[mag];
            (parent < 0 ? magPose.identity() : magPose.set(palette[parent])).mul(MAG_LOCAL);
        }
    }

    private static final Matrix4f MAG_LOCAL = new Matrix4f();
    private static final int[] NONE = {};
}
