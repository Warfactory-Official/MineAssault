package com.wf.mineassault.view;

import com.wf.gemrender.gltf.*;
import com.wf.gemrender.gltf.blend.AnimationBlend;
import com.wf.gemrender.gltf.blend.BlendEvaluator;
import com.wf.gemrender.gltf.blend.BlendMask;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Underbarrel attachment model posed by a sample: its weapon's {@link GunAnimator} (first person) or the host's (third
 * person: base, outgoing and fire clips only). Motion clips = the host binding's underbarrel part tracks
 * ({@link GunPoser#underParts}); clips neither of its model nor bound => rest. {@code sight_rear} raised by the aperture
 * height along its parent's +Y; HELD_ROUND hidden unless a sampled clip keys it; SIGHT_FOLD unkeyed + unarmed =>
 * SIGHT_STOWED.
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
    private final GunAnimator.Sample own = new GunAnimator.Sample();
    /** {@code sight_rear} local translation y offset in the scratch; -1 none. */
    private final int aperture;
    /** HELD_ROUND slot; -1 none. */
    private final int heldRound;
    private boolean heldShown;
    /** CHAMBER slot (barrel swung open for loading); -1 none. */
    private final int chamber;
    /** PUMP_GRAB else CHAMBER_GRAB slot; -1 none. */
    private final int grab;
    private final Matrix4f[] rest;
    /** SIGHT_FOLD slot; -1 none. */
    private final int fold;
    /** SIGHT_STOWED rest TRS; null none. */
    @Nullable
    private final float[] stowed;
    private final Vector3f scale = new Vector3f();
    private GunPoser host;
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
        heldRound = rig.has(RigRole.HELD_ROUND) ? rig.require(RigRole.HELD_ROUND).nodeSlot() : -1;
        fold = rig.has(RigRole.SIGHT_FOLD) ? rig.require(RigRole.SIGHT_FOLD).nodeSlot() : -1;
        chamber = rig.has(RigRole.CHAMBER) ? rig.require(RigRole.CHAMBER).nodeSlot() : -1;
        grab = rig.has(RigRole.PUMP_GRAB) ? rig.require(RigRole.PUMP_GRAB).nodeSlot()
                : rig.has(RigRole.CHAMBER_GRAB) ? rig.require(RigRole.CHAMBER_GRAB).nodeSlot() : -1;
        float[] rest = table.newScratch();
        table.resetToRest(rest);
        this.rest = model.newPalette();
        GltfPose.evaluate(model.layout(), rest, this.rest, model.morphs(), morphs, scratch);
        if (fold >= 0) {
            stowed = new float[NodeTable.TRS_STRIDE];
            System.arraycopy(rest, rig.require(RigRole.SIGHT_STOWED).nodeSlot() * NodeTable.TRS_STRIDE, stowed, 0,
                    NodeTable.TRS_STRIDE);
        } else {
            stowed = null;
        }
    }

    @Nullable
    private GltfAnimation clip(@Nullable String name) {
        if (name == null) {
            return null;
        }
        return name.startsWith(MotionDef.CLIP_PREFIX) ? host.underParts(name) : model.animations().get(name);
    }

    /** Clip not bound yet => null, uncached. */
    @Nullable
    private BlendMask[] driven(String clip) {
        BlendMask[] masks = driven.get(clip);
        if (masks == null) {
            GltfAnimation c = clip(clip);
            if (c == null) return null;
            driven.put(clip, masks = GunRig.driven(table, c));
        }
        return masks;
    }

    /** {@code aperture}: model units; {@code host}: the host's poser, under context set. */
    Matrix4f[] pose(GunAnimator.Sample s, float aperture, GunPoser host, boolean armed) {
        this.host = host;
        own.clip = s.clip;
        own.time = s.time;
        own.weight = s.weight;
        own.fromCount = s.fromCount;
        for (int i = 0; i < s.fromCount; i++) {
            own.fromClip[i] = s.fromClip[i];
            own.fromTime[i] = s.fromTime[i];
            own.fromWeight[i] = s.fromWeight[i];
        }
        own.fireClip = s.fireClip;
        own.fireTime = s.fireTime;
        own.fireWeight = s.fireWeight;
        GunRig.blend(table, blend, own, clipOf, drivenOf, null, null, Map.of(), null, null, a, blendScratch);
        if (this.aperture >= 0) {
            a[this.aperture] += aperture;
        }
        if (fold >= 0 && !armed && !keys(own, fold)) {
            System.arraycopy(stowed, 0, a, fold * NodeTable.TRS_STRIDE, NodeTable.TRS_STRIDE);
        }
        heldShown = heldRound >= 0 && keys(own, heldRound);
        if (heldRound >= 0 && !heldShown) {
            table.setScale(a, heldRound, 0, 0, 0);
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
        heldShown &= palette[heldRound < 0 ? 0 : heldRound].getScale(scale).x > 1e-6F;
        return palette;
    }

    private boolean keys(GunAnimator.Sample s, int slot) {
        for (int i = 0; i < s.baseCount(); i++) {
            if (drives(s.baseClip(i), s.baseWeight(i), slot)) return true;
        }
        return false;
    }

    private boolean drives(@Nullable String clip, float weight, int slot) {
        GltfAnimation c = weight > 0 ? clip(clip) : null;
        if (c == null) return false;
        for (PoseDriver d : c.drivers()) {
            if (d.offset() / NodeTable.TRS_STRIDE == slot) return true;
        }
        return false;
    }

    /** Left shoulder: {@link ShoulderSwap#mirrorRound}; worked nodes -> {@code parts} (gun moved by before / after). */
    void mirror(Matrix4fc frame, float plane, Matrix4fc before, Matrix4fc after, ShoulderSwap.UnderParts parts,
                float unit) {
        if (grab >= 0) parts.add(before, palette[grab], after, palette[grab], 0);
        if (!heldShown) return;
        Matrix4f barrel = new Matrix4f();
        if (chamber >= 0) barrel.set(palette[chamber]).mul(new Matrix4f(rest[chamber]).invertAffine());
        Matrix4f right = new Matrix4f(palette[heldRound]);
        ShoulderSwap.mirrorRound(palette[heldRound], rest[heldRound], barrel, frame, plane, unit);
        parts.add(before, right, after, palette[heldRound], ShoulderSwap.UnderParts.ROUND_REACH);
    }

    /** Posed HELD_ROUND (model space) -> {@code out} when the last {@link #pose} shows it; false => none. */
    boolean heldRound(Matrix4f out) {
        if (!heldShown) return false;
        out.set(palette[heldRound]);
        return true;
    }
}
