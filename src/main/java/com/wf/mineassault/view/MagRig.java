package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.carry.api.client.CarryLook;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.stream.IntStream;

/** Magazine model at rest, its {@code roundNodes} drawn by the rounds each coupled half holds. */
public final class MagRig {
    public final GemRenderGltfModel model;
    final MagazineDef def;
    public final SemanticRig semantic;
    private static final float PAN_WIDTH = 0.12F;
    /** Third-person arm, blocks: its end, half its width; hang point inside it. */
    private static final float FIST_END = 10 / 16F, FIST_HALF = 2 / 16F, SUNK = 0.03F;
    private final Matrix4f mountFrame;
    @Nullable final Matrix4fc beltMouth;
    @Nullable private Matrix4f loadInverse;
    /** Body box in the mouth frame, model units; after {@link #loadFrame}. */
    final Vector3f lo = new Vector3f(Float.POSITIVE_INFINITY), hi = new Vector3f(Float.NEGATIVE_INFINITY);
    private final Vector3f body = new Vector3f();
    public final Matrix4f[] palette;
    private final NodeTable table;
    private final float[] a;
    private final int[] slots;
    private final int[] counts;
    /** Rounds and their strip, nothing else; strip = second node of a count. */
    final boolean clip;
    private final GltfPose.Scratch scratch = new GltfPose.Scratch();
    public final float[] morphs;

    MagRig(GemRenderGltfModel model, MagazineDef def, SemanticRig semantic) {
        this.model = model;
        this.def = def;
        this.semantic = semantic;
        this.mountFrame = semantic.require(RigRole.MOUNT).referenceTransform();
        beltMouth = semantic.has(RigRole.BELT_MOUTH) ? semantic.require(RigRole.BELT_MOUTH).referenceTransform() : null;
        table = model.layout().nodeTable();
        a = table.newScratch();
        palette = model.newPalette();
        morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
        slots = new int[def.roundNodes().size()];
        counts = new int[slots.length];
        int i = 0;
        for (var en : def.roundNodes().entrySet()) {
            slots[i] = table.slotOfName(en.getKey());
            if (slots[i] < 0) {
                throw new IllegalStateException(def.id() + ": node " + en.getKey() + " not in " + model.atlas());
            }
            counts[i++] = en.getValue();
        }
        boolean body = false;
        for (int k = 0; k < model.bounds().size(); k++) {
            int slot = model.bounds().slot(k);
            body |= IntStream.of(slots).noneMatch(s -> s == slot);
        }
        clip = !body;
    }

    /** Flat, wide => held level from underneath / by its rim. */
    boolean pan() {
        loadFrame(new Matrix4f());
        float wide = hi.x - lo.x;
        return beltMouth == null && wide * def.metresPerUnit() > PAN_WIDTH && wide > 1.5F * -lo.y;
    }

    /** {@code m} (third-person arm, blocks, y down) -> model space: box hangs from the fist, pan by its rim, others stand in it. */
    void inFist(boolean left, float scale, Matrix4f m) {
        float side = left ? 1 : -1;
        Vector3f x = new Vector3f(), y = new Vector3f(), z = new Vector3f(), grip = new Vector3f(), at = new Vector3f(side / 16, 0, 0);
        boolean pan = pan();
        if (pan) {
            y.set(side, 0, 0);
            z.set(0, 1, 0);
            grip.set((lo.x + hi.x) / 2, (lo.y + hi.y) / 2, lo.z);
            at.y = FIST_END - SUNK;
        } else if (beltMouth != null) {
            y.set(0, -1, 0);
            z.set(1, 0, 0);
            grip.set((lo.x + hi.x) / 2, hi.y, (lo.z + hi.z) / 2);
            at.y = FIST_END - SUNK;
        } else {
            y.set(0, -0.25F, -0.97F).normalize();
            z.set(0, 0.97F, -0.25F).normalize();
            grip.set((lo.x + hi.x) / 2, 0.65F * lo.y, (lo.z + hi.z) / 2);
            at.y = FIST_END - FIST_HALF;
            at.z = -FIST_HALF;
        }
        x.set(y).cross(z);
        m.translate(at).mul(new Matrix4f(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, 0, 0, 0, 1)).scale(scale)
                .translate(grip.negate()).mul(loadInverse);
    }

    /** Origin = mouth. */
    CarryLook.Load carried(int total) {
        loadFrame(new Matrix4f());
        float scale = def.metresPerUnit(), middle = (lo.y + hi.y) / 2 * scale;
        return new CarryLook.Load(new Vector3f(0, middle, -lo.z * scale), new Vector3f(0, middle, -hi.z * scale), (pose, buffers, light, hand) -> {
            Matrix4f at = new Matrix4f(pose.last().pose()).rotateY((float) Math.PI).scale(scale);
            loadFrame(at);
            pose(total);
            DirectRenderer.submitPalette(model, palette, morphs, at, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                    hand ? DirectPass.HAND : DirectPass.LEVEL, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        });
    }

    /** {@code m} (mouth frame, model units) -> model space; returns the body's bottom centre from the mouth, model units. */
    Vector3fc loadFrame(Matrix4f m) {
        if (loadInverse == null) {
            MagazineDef.Load l = def.load();
            Vector3f at = l != null ? new Vector3f(l.at())
                    : (beltMouth != null ? beltMouth : mountFrame).getTranslation(new Vector3f());
            Vector3f y = l == null ? new Vector3f(0, 1, 0) : new Vector3f(l.up()).normalize();
            Vector3f z = l == null ? new Vector3f(0, 0, 1) : new Vector3f(l.nose()).normalize().negate();
            Vector3f x = new Vector3f(y).cross(z);
            loadInverse = new Matrix4f(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, at.x, at.y, at.z, 1).invertAffine();
            pose(clip ? def.capacity() : 0);
            float[] box = new float[6];
            Matrix4f to = new Matrix4f();
            for (int i = 0; i < model.bounds().size(); i++) {
                model.bounds().box(i, box);
                to.set(loadInverse).mul(palette[model.bounds().slot(i)]);
                for (int k = 0; k < 8; k++) {
                    to.transformPosition(at.set(box[(k & 1) * 3], box[1 + (k >> 1 & 1) * 3], box[2 + (k >> 2 & 1) * 3]));
                    lo.min(at);
                    hi.max(at);
                }
            }
            body.set((lo.x + hi.x) / 2, lo.y, (lo.z + hi.z) / 2);
        }
        m.mul(loadInverse);
        return body;
    }

    public Matrix4fc mountFrame() {
        return mountFrame;
    }

    /**
     * Round node of count {@code n}, {@code total} rounds bottom-up: coupled => half {@code n / capacity} (fed order),
     * drawn while it holds more than {@code n % capacity}; else while {@code total > n} (MW {@code bulletModel_}).
     */
    static boolean drawn(int total, int capacity, int coupled, int n) {
        if (coupled <= 1) {
            return total > n;
        }
        int h = n / capacity;
        return Math.clamp(total - capacity * (coupled - 1 - h), 0, capacity) > n % capacity;
    }

    /** In the hand: loose rounds are {@link MagViewmodel}'s, a clip's its own. */
    void held(int total) {
        if (clip) pose(total, true);
        else pose(slots.length == 0 ? total : 0);
    }

    /** Clip place {@code n} below its last one, m, mouth frame. */
    float below(int n) {
        Vector3f at = place(n).sub(place(def.capacity() - 1));
        return loadInverse.transformDirection(at).y * def.metresPerUnit();
    }

    private Vector3f place(int n) {
        for (int i = 0; ; i++) {
            if (counts[i] == n) return palette[slots[i]].getTranslation(new Vector3f());
        }
    }

    public void pose(int total) {
        pose(total, false);
    }

    private void pose(int total, boolean strip) {
        table.resetToRest(a);
        for (int i = 0; i < slots.length; i++) {
            if (!(strip && i > 0 && counts[i] == counts[i - 1]) && !drawn(total, def.capacity(), def.coupled(), counts[i])) {
                table.setScale(a, slots[i], 0, 0, 0);
            }
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
    }
}
