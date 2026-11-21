package com.wf.mineassault.camera;

import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.def.CameraDef;
import com.wf.mineassault.pack.def.Display;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import java.util.List;
import java.util.OptionalDouble;

/** A hand-held camera; handling in {@link CameraHandling} (server) and {@code camera.client.LocalCamera} (input). */
public final class CameraItem extends Item implements PackItem {
    private volatile CameraDef def;

    public CameraItem(CameraDef def) {
        super(new Item.Properties().stacksTo(1));
        this.def = def;
    }

    public CameraDef def() {
        return def;
    }

    @Override
    public boolean armsForward() {
        return true;
    }

    @Override
    public Display display() {
        return def.display();
    }

    @Override
    public OptionalDouble weightKg() {
        return OptionalDouble.of(def.massKg());
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.cameras().get(def.id());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.pack(def.id(), tooltip);
    }
}
