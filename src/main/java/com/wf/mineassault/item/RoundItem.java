package com.wf.mineassault.item;

import com.wf.mineassault.pack.def.RoundDef;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

public final class RoundItem extends Item implements PackItem {
    private final RoundDef def;

    public RoundItem(RoundDef def) {
        super(new Item.Properties().stacksTo(64));
        this.def = def;
    }

    public RoundDef def() {
        return def;
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }
}
