package com.wf.mineassault.pack;

import com.google.gson.JsonObject;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.ammo.Calibre;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;

/**
 * Every installed pack's defs; read once per launch, never reloaded. Maps iterate in registration order.
 * {@code calibres} / {@code rounds}: pack-added WFLib ammo ({@link PackLoader#registerAmmo}) + references;
 * {@code roundSounds}: variant id -> merged round sounds. {@code poseSets}:
 * {@code assets/<ns>/player_animator/<path>.json} player-animator files, validated.
 */
public record Content(List<ContentPack> packs, Map<ResourceLocation, Calibre> calibres,
                      Map<ResourceLocation, RoundDef> rounds,
                      Map<ResourceLocation, Map<String, GunDef.Sound>> roundSounds,
                      Map<ResourceLocation, MagazineDef> magazines,
                      Map<ResourceLocation, GunDef> guns, Map<ResourceLocation, AttachmentDef> attachments,
                      Map<ResourceLocation, JsonObject> poseSets) {

    public static final Content EMPTY = new Content(List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
            Map.of(), Map.of());

    /** Item-registering defs. */
    public int defCount() {
        return magazines.size() + guns.size() + attachments.size();
    }
}
