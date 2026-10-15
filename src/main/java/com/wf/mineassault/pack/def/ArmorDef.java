package com.wf.mineassault.pack.def;

import com.wf.wflib.armor.ArmorSpec;
import com.wf.wflib.armor.ArmorUnits;
import com.wf.wflib.armor.ProtectionRow;
import com.wf.wflib.armor.ProtectionType;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.Set;

/** Worn armour piece => WFLib {@code ArmorPieceItem}; {@code display.model} = armour-frame glTF. */
public record ArmorDef(ResourceLocation id, Display display, ArmorSlot slot, int durability,
                       Map<ProtectionType, ProtectionRow> protection, double wornFloor, int insertSlots,
                       Set<ProtectionType> accepts, boolean nvgMount) {

    public enum ArmorSlot implements Named {
        HEAD("head"), CHEST("chest"), LEGS("legs"), FEET("feet");

        private final String key;

        ArmorSlot(String key) {
            this.key = key;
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
    public record Frozen(ArmorSlot slot, int durability, ResourceLocation model, boolean nvgMount) {
    }

    public Frozen frozen() {
        return new Frozen(slot, durability, display.model(), nvgMount);
    }
}
