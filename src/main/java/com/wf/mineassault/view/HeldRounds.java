package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.ammo.api.client.AmmoModels;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntFunction;

/** Round and case models on a gun's round nodes, held seat and chamber seat. Render thread; one gun at a time. */
final class HeldRounds {
    private static final boolean[] HELD = new boolean[64];
    private static final Round[] AT = new Round[64];
    /** Rest pose per held round model; keys freed with the model (reload). */
    private static final Map<GemRenderGltfModel, Round> POSES = new WeakHashMap<>();
    private static final Matrix4f SEAT = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();

    /** Weak {@code model}: a strong one in a {@link #POSES} value would pin its own key. */
    private record Round(WeakReference<GemRenderGltfModel> model, Matrix4f[] palette, @Nullable float[] morphs) {
        static Round of(GemRenderGltfModel model) {
            NodeTable table = model.layout().nodeTable();
            float[] a = table.newScratch();
            table.resetToRest(a);
            Matrix4f[] palette = model.newPalette();
            float[] morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
            GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, new GltfPose.Scratch());
            return new Round(new WeakReference<>(model), palette, morphs);
        }
    }

    private HeldRounds() {
    }

    /**
     * Per round node: round {@code count} from the bottom of {@code internal} (+ {@code incoming} on top) has a loaded
     * {@code heldModel} (empty node: else WFLib's) => true; the {@code cases} nodes past {@code shown}: empty node =>
     * WFLib's case of {@code spent}(i), i = 0 the latest fired. null => no node holds one. Valid until the next call.
     */
    @Nullable
    static boolean[] of(GunRig rig, MagContents internal, int shown, int cases, @Nullable ResourceLocation incoming,
                        IntFunction<ResourceLocation> spent) {
        boolean any = false;
        for (int i = 0; i < rig.roundSlots.length; i++) {
            int n = rig.roundCounts[i];
            boolean empty = rig.roundChildren[i].length == 0;
            GemRenderGltfModel model;
            if (n >= shown && n < shown + cases) {
                model = empty ? casing(spent.apply(n - shown)) : null;
            } else {
                ResourceLocation round = n >= shown ? null : n < internal.total() ? internal.at(n) : incoming;
                model = round == null ? null : model(round, empty);
            }
            AT[i] = model == null ? null : POSES.computeIfAbsent(model, Round::of);
            HELD[i] = model != null;
            any |= model != null;
        }
        return any ? HELD : null;
    }

    /** {@link #of}'s rounds on posed {@code rig} drawn at {@code m}, + {@code carried} at its held seat. */
    static void draw(GunRig rig, @Nullable boolean[] held, @Nullable ResourceLocation carried, Matrix4fc m,
                     int light, DirectPass pass) {
        if (held != null) {
            for (int i = 0; i < rig.roundSlots.length; i++) {
                Round h = AT[i];
                if (held[i] && h != null) {
                    submit(h, DRAW.set(m).mul(rig.palette[rig.roundSlots[i]]), light, pass);
                }
            }
        }
        GemRenderGltfModel seated = carried == null || !rig.heldSeat(SEAT) ? null
                : rig.heldInMetres() ? cartridge(carried) : model(carried, true);
        if (seated != null) {
            submit(POSES.computeIfAbsent(seated, Round::of), DRAW.set(m).mul(SEAT), light, pass);
        }
    }

    /** What a round node holds: a live round, or ({@code spent}) a fired case of it. */
    record Seated(ResourceLocation round, boolean spent) {
    }

    /**
     * Node counting {@code n} of a still gun: {@code internal}'s n-th round, past them {@code cases} fired cases of
     * {@code spent}, else null.
     */
    @Nullable
    static Seated seated(int n, MagContents internal, int cases, @Nullable ResourceLocation spent) {
        if (n < internal.total()) return new Seated(internal.at(n), false);
        return n < internal.total() + cases && spent != null ? new Seated(spent, true) : null;
    }

    /**
     * Item renders: {@link #seated} on the empty round nodes ({@code slots}, counting {@code counts}) of the idle gun
     * posed {@code palette}, drawn at {@code m}.
     */
    static void idle(int[] slots, int[] counts, Matrix4f[] palette, MagContents internal, int cases,
                     @Nullable ResourceLocation spent, Matrix4fc m, int light, DirectPass pass) {
        for (int i = 0; i < slots.length; i++) {
            Seated s = seated(counts[i], internal, cases, spent);
            if (s == null) continue;
            GemRenderGltfModel model = s.spent ? casing(s.round) : model(s.round, true);
            if (model != null) {
                submit(POSES.computeIfAbsent(model, Round::of), DRAW.set(m).mul(palette[slots[i]]), light, pass);
            }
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

    /** {@link #cartridge} can be drawn now. */
    static boolean built(ResourceLocation round) {
        return cartridge(round) != null;
    }

    /** WFLib's cartridge of {@code round}'s variant, metres; null: unknown, building. */
    @Nullable
    private static GemRenderGltfModel cartridge(ResourceLocation round) {
        RoundDef def = MineAssault.content().rounds().get(round);
        return AmmoModels.cartridge(def != null ? def.variant().id() : round);
    }

    /** Chambered {@code round}, or ({@code spent}) its case, at {@code at} (base at origin, nose +Z, m). */
    static void chamber(ResourceLocation round, boolean spent, Matrix4f at, int light, DirectPass pass) {
        GemRenderGltfModel model = spent ? casing(round) : cartridge(round);
        if (model != null) {
            submit(POSES.computeIfAbsent(model, Round::of), at, light, pass);
        }
    }

    /** WFLib's fired case of {@code round}'s variant; null: unknown, caseless, building. */
    @Nullable
    private static GemRenderGltfModel casing(@Nullable ResourceLocation round) {
        if (round == null) return null;
        RoundDef def = MineAssault.content().rounds().get(round);
        return AmmoModels.casing(def != null ? def.variant().id() : round);
    }

    private static void submit(Round h, Matrix4f at, int light, DirectPass pass) {
        GemRenderGltfModel model = h.model.get();
        if (model == null) return;
        DirectRenderer.submitPalette(model, h.palette, h.morphs, at, light, OverlayTexture.NO_OVERLAY,
                ViewObservers.get().tint(ViewObserver.Part.REST), pass, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
    }

    /** Round's {@code heldModel}; none and {@code own} => WFLib's model of its variant (cartridge / rocket). */
    @Nullable
    private static GemRenderGltfModel model(ResourceLocation round, boolean own) {
        RoundDef def = MineAssault.content().rounds().get(round);
        if (def != null && def.heldModel() != null) return GunModels.model(def.heldModel());
        return own ? AmmoModels.cartridge(def != null ? def.variant().id() : round) : null;
    }
}
