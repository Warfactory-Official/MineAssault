package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.wflib.armor.api.*;
import com.wf.wflib.armor.api.exo.ExoSpec;
import com.wf.wflib.armor.api.module.ModuleSlot;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Worn armour piece => WFLib {@code ArmorPieceItem}, {@code display.model} = armour-frame glTF; slot {@code insert} =>
 * WFLib {@code ArmorInsertItem}, flat icon; slot {@code carrier} / {@code mask} => WFLib {@code CarrierItem} /
 * {@code MaskItem}, {@code slots} with {@code filters} then {@code pouches} leading (0 elsewhere); slot {@code filter} =>
 * WFLib {@code RespiratorFilter}, flat icon, {@code rating} per threat, life = {@code durability} s at full concentration.
 * {@code nvg} = WFLib built-in goggle optics id (helmet is the goggle).
 */
public record ArmorDef(ResourceLocation id, Display display, ArmorSlot slot, int durability,
                       Map<ProtectionType, ProtectionRow> protection, double wornFloor, int insertSlots,
                       Set<ProtectionType> accepts, boolean nvgMount, Set<ArmorSlot> occupies,
                       @Nullable ExoSpec exo, boolean selfDress,
                       ArmorSounds sounds, double massKg, int slots, List<PouchDef> pouches,
                       Map<WornGear, GearDef> gear, @Nullable ViewOverlay overlay, int filters,
                       Map<ResourceLocation, Double> rating, Map<ResourceLocation, FeatureConfig> features,
                       List<ArmorBonus.Attribute> attributes, List<ArmorBonus.Effect> effects,
                       @Nullable ArmorBonus.Set set, double exposureCap, boolean unbreakable,
                       @Nullable ResourceLocation nvg, List<ModuleSlot> modules) {

    public enum ArmorSlot implements Named {
        HEAD("head", EquipmentSlot.HEAD, null), CHEST("chest", EquipmentSlot.CHEST, null),
        LEGS("legs", EquipmentSlot.LEGS, null), FEET("feet", EquipmentSlot.FEET, null),
        /** Plate / liner fitted into a garment's pockets: no worn slot, no worn model. */
        INSERT("insert", null, null),
        /** WFLib worn carrier: over the chest garment. */
        CARRIER("carrier", null, WornGear.CARRIER),
        MASK("mask", null, WornGear.MASK),
        /** Respirator filter: no worn slot, fitted into a mask's filter slots. */
        FILTER("filter", null, null);

        private final String key;
        @Nullable
        public final EquipmentSlot equipment;
        /** WFLib worn gear slot instead of an equipment slot. */
        @Nullable
        public final WornGear gear;

        ArmorSlot(String key, @Nullable EquipmentSlot equipment, @Nullable WornGear gear) {
            this.key = key;
            this.equipment = equipment;
            this.gear = gear;
        }

        @Override
        public String key() {
            return key;
        }
    }

    /** Pouch {@code accepts} resolved (own + built-in gear). */
    public ArmorDef resolved(UnaryOperator<List<PouchDef>> resolve) {
        return new ArmorDef(id, display, slot, durability, protection, wornFloor, insertSlots, accepts, nvgMount,
                occupies, exo, selfDress, sounds, massKg, slots, resolve.apply(pouches), GearDef.resolved(gear, resolve), overlay, filters,
                rating, features, attributes, effects, set, exposureCap, unbreakable, nvg, modules);
    }

    public ArmorSpec spec() {
        ArmorSpec.Builder b = ArmorSpec.builder(id.toString(), durability * ArmorUnits.POINTS_PER_DAMAGE)
                .wornFloor(wornFloor)
                .exposureCap(exposureCap)
                .unbreakable(unbreakable)
                .inserts(insertSlots, accepts.toArray(ProtectionType[]::new));
        protection.forEach(b::row);
        return b.build();
    }

    /** Fixed at item registration: a change needs a restart. */
    public record Frozen(ArmorSlot slot, int durability, ResourceLocation model, boolean nvgMount,
                         Set<ArmorSlot> occupies, List<Skinnable.Skin> skins, boolean exoBattery,
                         boolean exoBelt, boolean selfDress, ArmorSounds sounds, boolean unbreakable) {
    }

    public Frozen frozen() {
        return new Frozen(slot, durability, display.model(), nvgMount, occupies, display.skins(),
                exo != null && exo.battery(), exo != null && exo.belt(), selfDress, sounds, unbreakable);
    }
}
