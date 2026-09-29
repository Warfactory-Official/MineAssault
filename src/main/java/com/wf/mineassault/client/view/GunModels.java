package com.wf.mineassault.client.view;

import com.wf.gemrender.asset.GemRenderModels;
import com.wf.gemrender.asset.ModelCache;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Model handles by asset; first-person rigs by def, dropped on a resource reload. Render thread. */
public final class GunModels {
    private static final Map<ResourceLocation, ModelCache.Handle<GemRenderGltfModel>> HANDLES = new HashMap<>();
    private static final Map<GunDef, GunRig> RIGS = new IdentityHashMap<>();
    private static final Map<MagazineDef, MagRig> MAG_RIGS = new IdentityHashMap<>();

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

    /** Model of a magazine shown in {@code gun} (drawn at its {@code ammoModel}); null: none, no node, not loaded. */
    @Nullable
    static MagRig magRig(GunRig gun, MagazineDef def) {
        return gun.hasMagNode() ? magRig(def) : null;
    }

    /** Magazine model rig (rest pose + round nodes); null: no model or not loaded. */
    @Nullable
    public static MagRig magRig(MagazineDef def) {
        if (def.display().model() == null) {
            return null;
        }
        GemRenderGltfModel m = model(def.display().model());
        if (m == null) {
            return null;
        }
        MagRig r = MAG_RIGS.get(def);
        if (r == null || r.model != m) {
            r = new MagRig(m, def);
            MAG_RIGS.put(def, r);
        }
        return r;
    }

    public static void onReload(EndClientResourceReloadEvent e) {
        RIGS.clear();
        MAG_RIGS.clear();
    }
}
