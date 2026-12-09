package com.wf.mineassault.pack.def;

import com.wf.wflib.armor.api.*;
import com.wf.wflib.armor.api.exo.ExoSpec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Worn armour piece => WFLib {@code ArmorPieceItem}, {@code display.model} = armour-frame glTF; slot {@code insert} =>
 * WFLib {@code ArmorInsertItem}, flat icon; slot {@code carrier} => WFLib {@code CarrierItem}, {@code slots} with
 * {@code pouches} leading (0 elsewhere).
 */
public record ArmorDef(ResourceLocation id, Display display, ArmorSlot slot, int durability,
                       Map<ProtectionType, ProtectionRow> protection, double wornFloor, int insertSlots,
                       Set<ProtectionType> accepts, boolean nvgMount, Set<ArmorSlot> occupies,
                       @Nullable ExoSpec exo, boolean selfDress,
                       ArmorSounds sounds, double massKg, int slots, List<PouchDef> pouches,
                       @Nullable GearDef carrierGear, @Nullable GearDef backpackGear) {

    public enum ArmorSlot implements Named {
        HEAD("head", EquipmentSlot.HEAD), CHEST("chest", EquipmentSlot.CHEST), LEGS("legs", EquipmentSlot.LEGS),
        FEET("feet", EquipmentSlot.FEET),
        /** Plate / liner fitted into a garment's pockets: no worn slot, no worn model. */
        INSERT("insert", null),
        /** WFLib worn carrier: over the chest garment, not an equipment slot. */
        CARRIER("carrier", null);

        private final String key;
        @Nullable
        public final EquipmentSlot equipment;

        ArmorSlot(String key, @Nullable EquipmentSlot equipment) {
            this.key = key;
            this.equipment = equipment;
        }

        @Override
        public String key() {
            return key;
        }
    }

    /** Pouch {@code accepts} resolved (own + built-in gear). */
    public ArmorDef resolved(UnaryOperator<List<PouchDef>> resolve) {
        return new ArmorDef(id, display, slot, durability, protection, wornFloor, insertSlots, accepts, nvgMount,
                occupies, exo, selfDress, sounds, massKg, slots, resolve.apply(pouches),
                carrierGear == null ? null : carrierGear.resolved(resolve),
                backpackGear == null ? null : backpackGear.resolved(resolve));
    }

    public ArmorSpec spec() {
        ArmorSpec.Builder b = ArmorSpec.builder(id.toString(), durability * ArmorUnits.POINTS_PER_DAMAGE)
                .wornFloor(wornFloor)
                .inserts(insertSlots, accepts.toArray(ProtectionType[]::new));
        protection.forEach(b::row);
        return b.build();
    }

    /** Fixed at item registration: a change needs a restart. */
    public record Frozen(ArmorSlot slot, int durability, ResourceLocation model, boolean nvgMount,
                         Set<ArmorSlot> occupies, List<Display.Skin> skins, boolean exoBattery,
                         boolean exoBelt, boolean selfDress, ArmorSounds sounds) {
    }

    public Frozen frozen() {
        return new Frozen(slot, durability, display.model(), nvgMount, occupies, display.skins(),
                exo != null && exo.battery(), exo != null && exo.belt(), selfDress, sounds);
    }
}
