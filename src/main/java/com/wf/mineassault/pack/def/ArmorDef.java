package com.wf.mineassault.pack.def;

import com.wf.wflib.armor.api.*;
import com.wf.wflib.armor.api.exo.ExoSpec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Worn armour piece => WFLib {@code ArmorPieceItem}, {@code display.model} = armour-frame glTF; slot {@code insert} => WFLib {@code ArmorInsertItem}, flat icon. */
public record ArmorDef(ResourceLocation id, Display display, ArmorSlot slot, int durability,
                       Map<ProtectionType, ProtectionRow> protection, double wornFloor, int insertSlots,
                       Set<ProtectionType> accepts, boolean nvgMount, Set<ArmorSlot> occupies,
                       @Nullable ExoSpec exo, boolean selfDress,
                       ArmorSounds sounds, double massKg) {

    public enum ArmorSlot implements Named {
        HEAD("head", EquipmentSlot.HEAD), CHEST("chest", EquipmentSlot.CHEST), LEGS("legs", EquipmentSlot.LEGS),
        FEET("feet", EquipmentSlot.FEET),
        /** Plate / liner fitted into a garment's pockets: no worn slot, no worn model. */
        INSERT("insert", null);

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
