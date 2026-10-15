package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Underbarrel attachment model posed by its weapon's {@link GunAnimator} (first person); {@code sight_rear} raised by
 * the aperture height along its parent's +Y.
 */
final class UnderbarrelRig {
    final GemRenderGltfModel model;
    final GunDef weapon;
    private final NodeTable table;
    private final float[] a;
    private final Matrix4f[] palette;
    @Nullable
    private final float[] morphs;
    private final AnimationBlend blend = new AnimationBlend(3 + 2 * GunAnimator.MAX_FADES);
    private final BlendEvaluator.Scratch blendScratch = new BlendEvaluator.Scratch();
    private final GltfPose.Scratch scratch = new GltfPose.Scratch();
    private final Map<String, BlendMask[]> driven = new HashMap<>();
    /** {@code sight_rear} local translation y offset in the scratch; -1 none. */
    private final int aperture;
    private final Function<String, GltfAnimation> clipOf = this::clip;
    private final Function<String, BlendMask[]> drivenOf = this::driven;

    UnderbarrelRig(GemRenderGltfModel model, GunDef weapon, SemanticRig rig) {
        this.model = model;
        this.weapon = weapon;
        table = model.layout().nodeTable();
        a = table.newScratch();
        palette = model.newPalette();
        morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
        aperture = rig.has(RigRole.SIGHT_REAR) ? rig.require(RigRole.SIGHT_REAR).nodeSlot() * NodeTable.TRS_STRIDE
                + NodeTable.TRANSLATION + 1 : -1;
    }

    @Nullable
    private GltfAnimation clip(@Nullable String name) {
        if (name == null) {
            return null;
        }
        GltfAnimation c = model.animations().get(name);
        if (c == null) {
            throw new IllegalStateException(weapon.id() + ": clip " + name + " not in its model");
        }
        return c;
    }

    private BlendMask[] driven(String clip) {
        return driven.computeIfAbsent(clip, c -> GunRig.driven(table, clip(c)));
    }

    /** {@code aperture}: model units. */
    Matrix4f[] pose(GunAnimator.Sample s, float aperture) {
        GunRig.blend(table, blend, s, clipOf, drivenOf, null, null, Map.of(), null, null, a, blendScratch);
        if (this.aperture >= 0) {
            a[this.aperture] += aperture;
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        return palette;
    }
}
