package com.wf.mineassault.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.pack.def.MassProperties;
import java.util.HashMap;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;

/** Authored mass properties, else one cached rest-pose bounds box per model. */
final class ModelMassProperties {
    private static final Map<GemRenderGltfModel, Bounds> BOUNDS = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Map<Key, MassProperties>> RESOLVED = new IdentityHashMap<>();
    private static final float[] BOX = new float[6];
    private static final Vector3f CORNER = new Vector3f();

    private ModelMassProperties() {
    }

    static MassProperties resolve(GemRenderGltfModel model, float massKg, @Nullable MassProperties authored,
                                  float metresPerUnit) {
        if (authored != null) return authored;
        Key key = new Key(massKg, metresPerUnit);
        Map<Key, MassProperties> byConfig = RESOLVED.computeIfAbsent(model, ignored -> new HashMap<>());
        MassProperties cached = byConfig.get(key);
        if (cached != null) return cached;
        Bounds bounds = bounds(model);
        if (bounds == null) {
            cached = MassProperties.box(massKg, new Vector3f(), 0, 0, 0);
        } else {
            cached = HandlingInertia.fromBounds(massKg, bounds.minX, bounds.minY, bounds.minZ,
                    bounds.maxX, bounds.maxY, bounds.maxZ, metresPerUnit);
        }
        byConfig.put(key, cached);
        return cached;
    }

    static void clear() {
        BOUNDS.clear();
        RESOLVED.clear();
    }

    @Nullable
    private static Bounds bounds(GemRenderGltfModel model) {
        if (BOUNDS.containsKey(model)) return BOUNDS.get(model);
        SkinnedBounds bounds = model.bounds();
        Matrix4f[] rest = MountRender.rest(model);
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        int accepted = 0;
        for (int i = 0; i < bounds.size(); i++) {
            int slot = bounds.slot(i);
            bounds.box(i, BOX);
            for (int corner = 0; corner < 8; corner++) {
                rest[slot].transformPosition(BOX[(corner & 1) == 0 ? 0 : 3], BOX[(corner & 2) == 0 ? 1 : 4],
                        BOX[(corner & 4) == 0 ? 2 : 5], CORNER);
                min.min(CORNER);
                max.max(CORNER);
            }
            accepted++;
        }
        Bounds result = accepted == 0 ? null : new Bounds(min.x, min.y, min.z, max.x, max.y, max.z);
        BOUNDS.put(model, result);
        return result;
    }

    private record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
    }

    private record Key(float massKg, float metresPerUnit) {
    }
}
