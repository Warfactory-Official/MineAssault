package com.wf.mineassault.attach;

import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.Content;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.PackItem;

public final class AttachmentItem extends Item implements PackItem {
    private volatile AttachmentDef def;

    public AttachmentItem(AttachmentDef def) {
        super(new Item.Properties().stacksTo(1));
        this.def = def;
    }

    public AttachmentDef def() {
        return def;
    }

    @Override
    public Display display() {
        return def().display();
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.attachments().get(def.id());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.pack(def.id(), tooltip);
    }
}
