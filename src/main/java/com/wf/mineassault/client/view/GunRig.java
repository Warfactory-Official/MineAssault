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
import org.joml.Matrix4f;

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

    /**
     * Pose -> {@link #palette}; the MW flash mesh never drawn (muzzle FX at {@link #muzzle}).
     * {@code extraHide}: slots, first {@code extraCount} used.
     */
    void pose(GunAnimator.Sample s, boolean showMag, int[] extraHide, int extraCount) {
        blend(table, blend, s, clipOf, a, blendScratch);
        for (int h : hidden) {
            table.setScale(a, h, 0, 0, 0);
        }
        for (int i = 0; i < extraCount; i++) {
            table.setScale(a, extraHide[i], 0, 0, 0);
        }
        if (mag >= 0 && !showMag) {
            table.setScale(a, mag, 0, 0, 0);
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        if (flash >= 0) {
            palette[flash].zero();
        }
    }
}
