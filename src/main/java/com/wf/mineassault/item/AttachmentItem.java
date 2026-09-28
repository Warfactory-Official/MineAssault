package com.wf.mineassault.item;

import com.wf.mineassault.pack.def.AttachmentDef;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

public final class AttachmentItem extends Item implements PackItem {
    private final AttachmentDef def;

    public AttachmentItem(AttachmentDef def) {
        super(new Item.Properties().stacksTo(1));
        this.def = def;
    }

    public AttachmentDef def() {
        return def;
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }
}
