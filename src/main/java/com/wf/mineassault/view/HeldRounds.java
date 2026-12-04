package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.Map;
import java.util.WeakHashMap;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.ammo.api.client.AmmoModels;

/** Round models on an internal-feed gun's round nodes and held seat. Render thread; one gun at a time. */
final class HeldRounds {
    private static final boolean[] HELD = new boolean[64];
    private static final Round[] AT = new Round[64];
    /** Rest pose per held round model; keys freed with the model (reload). */
    private static final Map<GemRenderGltfModel, Round> POSES = new WeakHashMap<>();
    private static final Matrix4f SEAT = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();

    private record Round(GemRenderGltfModel model, Matrix4f[] palette, @Nullable float[] morphs) {
        static Round of(GemRenderGltfModel model) {
            NodeTable table = model.layout().nodeTable();
            float[] a = table.newScratch();
            table.resetToRest(a);
            Matrix4f[] palette = model.newPalette();
            float[] morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
            GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, new GltfPose.Scratch());
            return new Round(model, palette, morphs);
        }
    }

    private HeldRounds() {
    }

    /**
     * Per round node: round {@code count} from the bottom of {@code internal} (+ {@code incoming} on top) has a loaded
     * {@code heldModel} (empty node: else WFLib's) => true; null => no node holds one. Valid until the next call.
     */
    @Nullable
    static boolean[] of(GunRig rig, MagContents internal, int shown, @Nullable ResourceLocation incoming) {
        boolean any = false;
        for (int i = 0; i < rig.roundSlots.length; i++) {
            int n = rig.roundCounts[i];
            ResourceLocation round = n >= shown ? null : n < internal.total() ? internal.at(n) : incoming;
            GemRenderGltfModel model = round == null ? null : model(round, rig.roundChildren[i].length == 0);
            AT[i] = model == null ? null : POSES.computeIfAbsent(model, Round::of);
            HELD[i] = model != null;
            any |= model != null;
        }
        return any ? HELD : null;
    }

    /** {@link #of}'s rounds on posed {@code rig} drawn at {@code m}, + {@code incoming} at its held seat. */
    static void draw(GunRig rig, @Nullable boolean[] held, @Nullable ResourceLocation incoming, Matrix4fc m,
                     int light, DirectPass pass) {
        if (held != null) {
            for (int i = 0; i < rig.roundSlots.length; i++) {
                Round h = AT[i];
                if (held[i] && h != null) {
                    submit(h, DRAW.set(m).mul(rig.palette[rig.roundSlots[i]]), light, pass);
                }
            }
        }
        GemRenderGltfModel seated = incoming != null && rig.heldSeat(SEAT) ? model(incoming, true) : null;
        if (seated != null) {
            submit(POSES.computeIfAbsent(seated, Round::of), DRAW.set(m).mul(SEAT), light, pass);
        }
    }

    /**
     * {@code round} at an underbarrel's posed HELD_ROUND {@code frame} (drawn at {@code m}): base on it, nose along its
     * -Z; {@code metresPerUnit}: that model's unit.
     */
    static void underbarrel(ResourceLocation round, Matrix4fc m, Matrix4fc frame, float metresPerUnit, int light,
                            DirectPass pass) {
        GemRenderGltfModel model = model(round, true);
        if (model != null) {
            submit(POSES.computeIfAbsent(model, Round::of), DRAW.set(m).mul(frame).rotateY((float) Math.PI)
                    .scale(1 / metresPerUnit), light, pass);
        }
    }

    private static void submit(Round h, Matrix4f at, int light, DirectPass pass) {
        DirectRenderer.submit(h.model, h.palette, h.morphs, at, light, OverlayTexture.NO_OVERLAY,
                ViewObservers.get().tint(ViewObserver.Part.REST), pass, VariantUv.NONE, Paint.NONE, 0, null);
    }

    /** Round's {@code heldModel}; none and {@code own} => WFLib's model of its variant (cartridge / rocket). */
    @Nullable
    private static GemRenderGltfModel model(ResourceLocation round, boolean own) {
        RoundDef def = MineAssault.content().rounds().get(round);
        if (def != null && def.heldModel() != null) return GunModels.model(def.heldModel());
        return own ? AmmoModels.cartridge(def != null ? def.variant().id() : round) : null;
    }
}
