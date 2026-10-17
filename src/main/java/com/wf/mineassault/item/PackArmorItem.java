package com.wf.mineassault.item;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.wflib.armor.ArmorPieceItem;
import com.wf.wflib.armor.ArmorPreset;
import com.wf.wflib.armor.ArmorProfiles;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

import java.util.function.Consumer;

/** WFLib armour piece from a pack def; client extension registered by {@code MineAssaultClient}. */
public final class PackArmorItem extends ArmorPieceItem implements PackItem {
    private volatile ArmorDef def;

    public PackArmorItem(ArmorDef def, Holder<ArmorMaterial> material) {
        super(preset(def), material, new Properties().durability(def.durability()));
        this.def = def;
    }

    public static ArmorPreset preset(ArmorDef def) {
        return new ArmorPreset(def.id(), switch (def.slot()) {
            case HEAD -> ArmorItem.Type.HELMET;
            case CHEST -> ArmorItem.Type.CHESTPLATE;
            case LEGS -> ArmorItem.Type.LEGGINGS;
            case FEET -> ArmorItem.Type.BOOTS;
        }, def.durability(), def.spec(), def.display().model(), def.nvgMount(),
                def.occupies().stream().map(o -> o.equipment).collect(java.util.stream.Collectors.toSet()));
    }

    public ArmorDef def() {
        return def;
    }

    /** Common setup + content reload: protection from the current def. */
    public void registerProfile() {
        ArmorProfiles.register(this, def.spec());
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

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
    }
}
