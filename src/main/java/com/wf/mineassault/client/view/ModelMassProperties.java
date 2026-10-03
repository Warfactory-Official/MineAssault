package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.pack.def.MassProperties;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Resolves canonical authored properties or one cached geometry-box default for legacy models. */
final class ModelMassProperties {
    private static final Pattern GUN_RIG = Pattern.compile(
            "(?i).*(?:^|[^a-z])(arm|arms|hand|hands|finger|sleeve)(?:[^a-z]|$)|.*(socket_|flash|shell|bullet|ammo|camera|controller|sprint).*");
    private static final Map<GemRenderGltfModel, Bounds[]> BOUNDS = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Map<Key, MassProperties>> RESOLVED = new IdentityHashMap<>();
    private static final float[] BOX = new float[6];
    private static final Vector3f CORNER = new Vector3f();

    private ModelMassProperties() {
    }

    static MassProperties resolve(GemRenderGltfModel model, float massKg, @Nullable MassProperties authored,
                                  float metresPerUnit, boolean gunBody) {
        if (authored != null) return authored;
        Key key = new Key(massKg, metresPerUnit, gunBody);
        Map<Key, MassProperties> byConfig = RESOLVED.computeIfAbsent(model, ignored -> new java.util.HashMap<>());
        MassProperties cached = byConfig.get(key);
        if (cached != null) return cached;
        Bounds bounds = bounds(model, gunBody);
        if (bounds == null) {
            cached = MassProperties.box(massKg, new Vector3f(), 0, 0, 0);
        } else {
            cached = HandlingInertia.fromBounds(massKg, bounds.minX, bounds.minY, bounds.minZ,
                    bounds.maxX, bounds.maxY, bounds.maxZ, metresPerUnit, bounds.massCenter);
        }
        byConfig.put(key, cached);
        return cached;
    }

    static void clear() {
        BOUNDS.clear();
        RESOLVED.clear();
    }

    private static Bounds bounds(GemRenderGltfModel model, boolean gunBody) {
        Bounds[] pair = BOUNDS.computeIfAbsent(model, ignored -> new Bounds[2]);
        int index = gunBody ? 1 : 0;
        if (pair[index] != null) return pair[index];
        SkinnedBounds bounds = model.bounds();
        NodeTable table = model.layout().nodeTable();
        Matrix4f[] rest = MountRender.rest(model);
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        int accepted = 0;
        for (int i = 0; i < bounds.size(); i++) {
            int slot = bounds.slot(i);
            if (gunBody && GUN_RIG.matcher(table.nodeName(slot)).matches()) continue;
            bounds.box(i, BOX);
            for (int corner = 0; corner < 8; corner++) {
                rest[slot].transformPosition(BOX[(corner & 1) == 0 ? 0 : 3], BOX[(corner & 2) == 0 ? 1 : 4],
                        BOX[(corner & 4) == 0 ? 2 : 5], CORNER);
                min.min(CORNER);
                max.max(CORNER);
            }
            accepted++;
        }
        if (accepted == 0) {
            return null;
        }
        int centerSlot = table.slotOfName("mass_center");
        Vector3f massCenter = centerSlot < 0 ? null : rest[centerSlot].getTranslation(new Vector3f());
        Bounds result = new Bounds(min.x, min.y, min.z, max.x, max.y, max.z, massCenter);
        pair[index] = result;
        return result;
    }

    private record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                          @Nullable Vector3fc massCenter) {
        private Bounds {
            massCenter = massCenter == null ? null : new Vector3f(massCenter);
        }
    }

    private record Key(float massKg, float metresPerUnit, boolean gunBody) {
    }
}
