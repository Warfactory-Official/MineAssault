package com.wf.mineassault.grenade;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.wflib.grenade.api.ChargeItem;
import com.wf.wflib.grenade.api.ChargeSpec;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.OptionalDouble;

/** Hand grenade; handling in {@code grenade.GrenadeHandling} (input owns attack/use while held). */
public final class GrenadeItem extends Item implements PackItem, ChargeItem {
    private volatile GrenadeDef def;

    public GrenadeItem(GrenadeDef def) {
        super(new Item.Properties().stacksTo(def.stack()));
        this.def = def;
    }

    public GrenadeDef def() {
        return def;
    }

    @Override
    public Display display() {
        return def().display();
    }

    @Override
    public OptionalDouble weightKg() {
        return OptionalDouble.of(def.weightKg());
    }

    @Nullable
    @Override
    public String[] liveNodes() {
        SemanticRig rig = MineAssault.content().semanticRigs().get(def.id());
        return rig == null ? null : new String[]{rig.require(RigRole.PIN).gltfNodeName(),
                rig.has(RigRole.SPOON) ? rig.require(RigRole.SPOON).gltfNodeName() : null};
    }

    @Override
    public Look look(ItemStack stack) {
        return stack.has(GrenadeContent.GRENADE_LIVE.get()) ? Look.LIVE
                : stack.has(GrenadeContent.GRENADE_SPOON.get()) ? Look.SPOON : Look.ASSEMBLED;
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.grenades().get(def.id());
    }

    @Override
    public ChargeSpec charge(ItemStack stack) {
        return def.charge();
    }

    @Override
    public float massKg(ItemStack stack) {
        return def.weightKg();
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.pack(def.id(), tooltip);
    }
}
