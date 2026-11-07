package com.wf.mineassault.labs;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.round.api.KineticPresets;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Gun x round x single stat-changing attachment, from the loaded content. */
final class GunConfigs {

    private static final Set<AttachmentDef.Stat> BALLISTIC = EnumSet.of(AttachmentDef.Stat.VELOCITY,
            AttachmentDef.Stat.DAMAGE, AttachmentDef.Stat.SPREAD, AttachmentDef.Stat.RECOIL_PITCH,
            AttachmentDef.Stat.RECOIL_YAW, AttachmentDef.Stat.RPM);

    /** @param attachment null = the gun as its default state ships */
    record Config(GunDef gun, ResourceLocation round, ResourceLocation attachment, Slot slot) {
        String launcherId() {
            String r = round.getPath().replace('/', '_');
            String base = gun.id().toString().replace(':', '.') + "." + r;
            return MineAssault.MOD_ID + ":" + (attachment == null ? base : base + "." + slot.key() + "." + attachment.getPath());
        }
    }

    private GunConfigs() {
    }

    static List<ResourceLocation> rounds(GunDef gun) {
        List<ResourceLocation> calibres = new ArrayList<>();
        if (gun.feed() instanceof GunDef.Feed.Internal in) {
            calibres.addAll(in.calibres());
        } else {
            for (ResourceLocation id : gun.magazines()) {
                ResourceLocation c = MineAssault.content().magazines().get(id).calibre();
                if (!calibres.contains(c)) {
                    calibres.add(c);
                }
            }
        }
        List<ResourceLocation> out = new ArrayList<>();
        for (ResourceLocation c : calibres) {
            for (AmmoVariant v : Ammo.variantsOf(c)) {
                if (KineticPresets.exists(v.id()) && !out.contains(v.id())) {
                    out.add(v.id());
                }
            }
        }
        return out;
    }

    static List<Config> all() {
        List<Config> out = new ArrayList<>();
        for (GunDef gun : new TreeMap<>(MineAssault.content().guns()).values()) {
            if (gun.guided() != null) {
                continue;
            }
            List<ResourceLocation> rounds = rounds(gun);
            for (ResourceLocation round : rounds) {
                out.add(new Config(gun, round, null, null));
                for (Map.Entry<Slot, GunDef.SlotDef> e : gun.slots().entrySet()) {
                    for (ResourceLocation id : e.getValue().accepts()) {
                        AttachmentDef a = MineAssault.content().attachments().get(id);
                        if (a != null && a.modifiers().keySet().stream().anyMatch(BALLISTIC::contains)) {
                            out.add(new Config(gun, round, id, e.getKey()));
                        }
                    }
                }
            }
        }
        return out;
    }

    static GunState state(Config c) {
        GunState base = PackItems.initial(MineAssault.content(), c.gun());
        if (c.attachment() == null) {
            return base;
        }
        Map<Slot, Mount> att = new TreeMap<>(base.attachments());
        att.put(c.slot(), Mount.of(BuiltInRegistries.ITEM.getHolder(c.attachment()).orElseThrow(), 0));
        return base.withAttachments(att);
    }

    static Round round(Config c) {
        return Round.of(c.round());
    }

    /** Test fixtures only; packs the internal build ships as directory packs are content. */
    static boolean dev(ContentPack pack) {
        return pack != null && pack.id().startsWith("matest");
    }

    static ContentPack packOf(ResourceLocation id) {
        for (ContentPack p : MineAssault.content().packs()) {
            if (p.defs().contains(id)) {
                return p;
            }
        }
        return null;
    }
}
