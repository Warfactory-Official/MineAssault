package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.RigRole;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Magazine model at rest, its {@code roundNodes} drawn by the rounds each coupled half holds. */
public final class MagRig {
    public final GemRenderGltfModel model;
    final MagazineDef def;
    @Nullable
    public final SemanticRig semantic;
    @Nullable
    private final Matrix4f mountFrame;
    public final Matrix4f[] palette;
    private final NodeTable table;
    private final float[] a;
    private final int[] slots;
    private final int[] counts;
    private final GltfPose.Scratch scratch = new GltfPose.Scratch();
    public final float[] morphs;

    MagRig(GemRenderGltfModel model, MagazineDef def) {
        this(model, def, null);
    }

    MagRig(GemRenderGltfModel model, MagazineDef def, @Nullable SemanticRig semantic) {
        this.model = model;
        this.def = def;
        this.semantic = semantic;
        this.mountFrame = semantic == null || !semantic.has(RigRole.MOUNT) ? null
                : semantic.require(RigRole.MOUNT).referenceTransform();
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
    }

    @Nullable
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

    public void pose(int total) {
        table.resetToRest(a);
        for (int i = 0; i < slots.length; i++) {
            if (!drawn(total, def.capacity(), def.coupled(), counts[i])) {
                table.setScale(a, slots[i], 0, 0, 0);
            }
        }
        GltfPose.evaluate(model.layout(), a, palette, model.morphs(), morphs, scratch);
    }
}
