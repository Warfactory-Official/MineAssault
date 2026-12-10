package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.backpack.api.GearHost;
import com.wf.wflib.backpack.api.MaskItem;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.wflib.armor.api.ViewOverlay;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * WFLib mask from an armour def with slot {@code mask}; spec follows {@code /reload}.
 * TODO: def {@code protection} parsed, not applied (no mask hit layer, no filter mechanics yet).
 */
public final class PackMaskItem extends MaskItem implements ViewOverlay.Source, PackItem, GearHost {
    private volatile ArmorDef def;
    private volatile PackGear gear;
    private volatile BackpackSpec spec;

    public PackMaskItem(ArmorDef def) {
        super(new Properties().durability(def.durability()));
        this.def = def;
        this.gear = new PackGear(def.gear());
    }

    @Override
    public BackpackSpec builtIn(WornGear gear) {
        return this.gear.builtIn(gear);
    }

    @Override
    public boolean blocks(WornGear gear) {
        return this.gear.blocks(gear);
    }

    @Override
    public ViewOverlay viewOverlay(ItemStack stack) {
        return def.overlay();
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
            s = new BackpackSpec(def.slots(), def.massKg(), 0, 1, List.of(), Pouches.of(def.pouches(), def.filters()));
            spec = s;
        }
        return s;
    }

    @Override
    public ResourceLocation model() {
        return def.display().model();
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.armor().get(def.id());
        gear = new PackGear(def.gear());
        spec = null;
    }
}
