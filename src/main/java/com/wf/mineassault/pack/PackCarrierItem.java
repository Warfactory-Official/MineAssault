package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.backpack.api.CarrierItem;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * WFLib carrier from an armour def with slot {@code carrier}; protection + pouches follow {@code /reload}. Pouch items
 * resolve on first use: pack items register in def order, a pouch may name a later one.
 */
public final class PackCarrierItem extends CarrierItem implements PackItem {
    private volatile ArmorDef def;
    private volatile BackpackSpec spec;

    public PackCarrierItem(ArmorDef def) {
        super(new Properties().durability(def.durability()));
        this.def = def;
    }

    public ArmorDef def() {
        return def;
    }

    @Override
    public Display display() {
        return def.display();
    }

    @Override
    public BackpackSpec spec() {
        BackpackSpec s = spec;
        if (s == null) {
            s = new BackpackSpec(def.slots(), def.massKg(), 0, 1, List.of(), Pouches.of(def.pouches()));
            spec = s;
        }
        return s;
    }

    @Override
    public ResourceLocation model() {
        return def.display().model();
    }

    public void registerProfile() {
        ArmorProfiles.author(def.id(), def.spec());
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.armor().get(def.id());
        spec = null;
        registerProfile();
    }
}
