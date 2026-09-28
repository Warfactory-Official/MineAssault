package com.wf.mineassault.client.view;

import com.wf.gemrender.asset.GemRenderModels;
import com.wf.gemrender.asset.ModelCache;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Model handles by asset; first-person rigs by gun def, rebuilt when a reload swaps the model. Render thread. */
public final class GunModels {
    private static final Map<ResourceLocation, ModelCache.Handle<GemRenderGltfModel>> HANDLES = new HashMap<>();
    private static final Map<GunDef, GunRig> RIGS = new IdentityHashMap<>();

    private GunModels() {
    }

    /** Null until loaded; never cache the result (a reload frees it). */
    @Nullable
    public static GemRenderGltfModel model(ResourceLocation asset) {
        return HANDLES.computeIfAbsent(asset, GemRenderModels::handle).get();
    }

    @Nullable
    static GunRig rig(GunDef def) {
        if (def.display().model() == null) {
            return null;
        }
        GemRenderGltfModel m = model(def.display().model());
        if (m == null) {
            return null;
        }
        GunRig r = RIGS.get(def);
        if (r == null || r.model != m) {
            r = new GunRig(m, def);
            RIGS.put(def, r);
        }
        return r;
    }
}
