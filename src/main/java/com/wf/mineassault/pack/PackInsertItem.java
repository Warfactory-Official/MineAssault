package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.armor.api.ArmorInsertItem;
import com.wf.wflib.armor.api.ArmorProfiles;
import net.minecraft.resources.ResourceLocation;

import java.util.OptionalDouble;

/** WFLib armour insert (plate / liner) from a pack def with slot {@code insert}. */
public final class PackInsertItem extends ArmorInsertItem implements PackItem {
    private volatile ArmorDef def;

    public PackInsertItem(ArmorDef def) {
        super(PackArmorItem.preset(def), new Properties().stacksTo(1).durability(def.durability()));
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
    public OptionalDouble weightKg() {
        return def.massKg() > 0 ? OptionalDouble.of(def.massKg()) : OptionalDouble.empty();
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
        registerProfile();
    }
}
