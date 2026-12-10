package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.armor.api.ArmorPieceItem;
import com.wf.wflib.armor.api.ArmorPreset;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.backpack.api.GearHost;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.wflib.armor.api.exo.ExoProfiles;
import com.wf.wflib.armor.api.module.ModuleSlots;
import com.wf.wflib.nvg.api.NvgBuiltIn;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.core.Holder;
import com.wf.wflib.armor.api.ViewOverlay;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;

import java.util.List;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

/**
 * WFLib armour piece from a pack def; client extension registered by {@code ItemExtensions}. Def {@code skins} =>
 * choosable looks ({@link Skinnable}); none => not skinnable.
 */
public final class PackArmorItem extends ArmorPieceItem implements ViewOverlay.Source, PackItem, Skinnable, GearHost {
    private volatile ArmorDef def;
    private volatile PackGear gear;
    /** Frozen with the registration (ContentReload). */
    private final List<Skin> skins;

    public PackArmorItem(ArmorDef def, Holder<ArmorMaterial> material) {
        super(preset(def), material, properties(def));
        this.def = def;
        this.gear = new PackGear(def.gear());
        this.skins = skins(def);
    }

    @Override
    public BackpackSpec builtIn(WornGear gear) {
        return this.gear.builtIn(gear);
    }

    @Override
    public boolean blocks(WornGear gear) {
        return this.gear.blocks(gear);
    }


    /** {@code unbreakable}: vanilla component too => no durability bar, no vanilla wear. */
    private static Properties properties(ArmorDef def) {
        Properties p = new Properties().durability(def.durability());
        return def.unbreakable() ? p.component(DataComponents.UNBREAKABLE, new Unbreakable(false)) : p;
    }

    private static List<Skin> skins(ArmorDef def) {
        return def.display().skins().stream().map(s -> new Skin(s.name(), s.texture(), s.glow())).toList();
    }

    @Override
    public List<Skin> skins() {
        return skins;
    }

    public static ArmorPreset preset(ArmorDef def) {
        return new ArmorPreset(def.id(), switch (def.slot()) {
            case HEAD -> ArmorItem.Type.HELMET;
            case CHEST -> ArmorItem.Type.CHESTPLATE;
            case LEGS -> ArmorItem.Type.LEGGINGS;
            case FEET -> ArmorItem.Type.BOOTS;
            case INSERT -> null;
            case CARRIER, MASK, FILTER -> throw new IllegalArgumentException(def.slot().key() + " is not an ArmorPreset: " + def.id());
        }, def.durability(), def.spec(), def.display().model(), def.nvgMount(),
                def.occupies().stream().map(o -> o.equipment).collect(Collectors.toSet()), def.exo(), def.selfDress(), def.sounds());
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
        return def().display();
    }

    @Override
    public OptionalDouble weightKg() {
        return def.massKg() > 0 ? OptionalDouble.of(def.massKg()) : OptionalDouble.empty();
    }

    /** Common setup + content reload: protection from the current def. */
    public void registerProfile() {
        ArmorProfiles.author(def.id(), def.spec());
        ExoProfiles.author(def.id(), def.exo());
        NvgBuiltIn.author(def.id(), def.nvg());
        ModuleSlots.author(def.id(), def.modules());
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.armor().get(def.id());
        gear = new PackGear(def.gear());
        registerProfile();
    }
}
