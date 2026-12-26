package com.wf.mineassault.view;

import com.wf.mineassault.anim.HoldEdits;
import com.wf.gemrender.asset.GemRenderModels;
import com.wf.gemrender.asset.ModelCache;
import com.wf.gemrender.direct.DirectStaging;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfSkeleton;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.SemanticMount;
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
    /** {@link HoldEdits#version} the cached rigs were derived at. */
    private static int rigEdits;
    private static final Map<MagazineDef, MagRig> MAG_RIGS = new IdentityHashMap<>();

    private static int misses;
    /** Inside {@link #gui}. */
    private static boolean gui;

    private GunModels() {
    }

    /** Null until loaded; never cache the result (a reload frees it). */
    @Nullable
    public static GemRenderGltfModel model(ResourceLocation asset) {
        GemRenderGltfModel m = HANDLES.computeIfAbsent(asset, GemRenderModels::handle).get();
        if (m == null) {
            missed();
        }
        return staged(m);
    }

    /** Runs a slot's draw: a model whose first draw would load on this thread is null there, and prepared off it. */
    static void gui(Runnable draw) {
        boolean outer = gui;
        gui = true;
        try {
            draw.run();
        } finally {
            gui = outer;
        }
    }

    /** {@code m}; null inside {@link #gui} until its textures and meshes are uploaded. */
    @Nullable
    static GemRenderGltfModel staged(@Nullable GemRenderGltfModel m) {
        if (!gui || m == null || DirectStaging.ready(m)) {
            return m;
        }
        missed();
        return null;
    }

    /** Models asked for before they were loaded, so far. */
    static int misses() {
        return misses;
    }

    static void missed() {
        misses++;
    }

    /** {@link #model}'s skeleton; null until loaded. */
    @Nullable
    public static GltfSkeleton skeleton(ResourceLocation asset) {
        GemRenderGltfModel m = model(asset);
        return m == null ? null : m.skeleton();
    }

    @Nullable
    static GunRig rig(GunDef def) {
        if (rigEdits != HoldEdits.version()) {
            rigEdits = HoldEdits.version();
            RIGS.clear();
        }
        GemRenderGltfModel m = model(def.display().model());
        if (m == null) {
            return null;
        }
        GunRig r = RIGS.get(def);
        if (r == null || r.model != m) {
            r = new GunRig(m, def, def.semanticRig(),
                    MineAssault.content().motionTargets().get(def.display().model()));
            RIGS.put(def, r);
            r.warm(); // asks for the clips' files: one that arrives mid-reload lets the gun sag to its base first
        }
        return r;
    }

    /** Own magazine model seated at the gun's MAG_SOCKET; null until loaded or no socket. */
    @Nullable
    static MagRig magRig(GunRig gun, MagazineDef def) {
        MagRig rig = magRig(def);
        return rig != null && SemanticMount.canSeat(gun.semantic, rig.semantic) ? rig : null;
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
            r = new MagRig(m, def, MineAssault.content().semanticRigs().get(def.id()));
            MAG_RIGS.put(def, r);
        }
        return r;
    }

    public static void onReload(EndClientResourceReloadEvent e) {
        RIGS.clear();
        MAG_RIGS.clear();
        ModelMassProperties.clear();
    }
}
