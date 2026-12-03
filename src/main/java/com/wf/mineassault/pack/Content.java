package com.wf.mineassault.pack;

import com.wf.wflib.audio.api.SoundSpec;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.BackpackDef;
import com.wf.mineassault.pack.def.FamilyDef;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.RecoilDef;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.ammo.api.Calibre;
import net.minecraft.resources.ResourceLocation;
import com.wf.gemrender.gltf.GltfSkeleton;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every installed pack's defs; read at mod construction, replaced whole by a content reload. Maps iterate in
 * registration order.
 * {@code calibres} / {@code rounds}: pack-added WFLib ammo ({@link PackLoader#registerAmmo}) + references;
 * {@code roundSounds}: variant id -> merged round sounds. {@code semanticRigs}: model role frames by definition id
 * (guns, attachments, modelled magazines). {@code poseSets}:
 * {@code assets/<ns>/player_animator/<path>.json} player-animator files, validated. {@code unlinked}: non-null
 * until {@link PackLoader#link} (WFLib ammo final); unlinked guns' default {@code coopReload} is false.
 * {@code skeletons}: gun + motion model nodes and clips by model id (server gun posing).
 * {@code families}: part-sharing groups ({@code GunDef.maintenance} already resolved against them).
 */
public record Content(List<ContentPack> packs, Map<ResourceLocation, Calibre> calibres,
                      Map<ResourceLocation, RoundDef> rounds,
                      Map<ResourceLocation, Map<String, SoundSpec>> roundSounds,
                      Map<ResourceLocation, MagazineDef> magazines,
                      Map<ResourceLocation, GunDef> guns, Map<ResourceLocation, AttachmentDef> attachments,
                      Map<ResourceLocation, GrenadeDef> grenades, Map<ResourceLocation, ArmorDef> armor,
                      Map<ResourceLocation, BackpackDef> backpacks, Map<ResourceLocation, FamilyDef> families,
                      Map<ResourceLocation, JsonObject> poseSets, Map<ResourceLocation, SemanticRig> semanticRigs,
                      Map<ResourceLocation, MotionDef> motions, Map<ResourceLocation, MotionRig> motionRigs,
                      Map<ResourceLocation, MotionTargetRig> motionTargets,
                      Map<ResourceLocation, GltfSkeleton> skeletons,
                      @Nullable Unlinked unlinked) {

    public static final Content EMPTY = new Content(List.of(),
            Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
            Map.of(), Map.of(), Map.of(), Map.of(),
            new Unlinked(List.of(), Set.of(), Map.of()));

    /** Reference to WFLib ammo registered outside the packs; {@code problem}: load error text if absent. */
    public record WflibRef(String problem, ResourceLocation id, boolean calibre) {
    }

    /** {@code defaultCoop}: guns without an explicit {@code coopReload}; {@code recoils}: characters, read at link. */
    public record Unlinked(List<WflibRef> refs, Set<ResourceLocation> defaultCoop,
                           Map<ResourceLocation, RecoilDef> recoils) {
    }

    /** Item-registering defs. */
    public int defCount() {
        return magazines.size() + guns.size() + attachments.size() + grenades.size() + armor.size() + backpacks.size();
    }
}
