package com.wf.mineassault.soldier;

import com.wf.wflib.soldier.api.SoldierServices;
import com.wf.wflib.soldier.api.SoldierSpec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** The two sides of an egg and what each is issued: the first installed preferred gun, grenades and pack armour. */
public final class SoldierSides {
    private static final ResourceLocation FRAG = ResourceLocation.parse("ma_grenades:m67");
    private static final ResourceLocation SMOKE = ResourceLocation.parse("ma_grenades:m18_white");
    private static final EquipmentSlot[] ARMOUR_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** Friendlies follow whoever placed them; enemies shoot every real player. */
    public enum Side {
        FRIENDLY("friendly", "Ally", false,
                List.of("ma_rifles:m4a1", "ma_rifles:mk18", "ma_assault:hk416", "ma_scar:mk16"),
                List.of("mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ach",
                        "mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ucp_uniform",
                        "mwarchive:militarypack-1.0.2__militarypack-1.0.2/armor/ucp_uniform_legs",
                        "mwarchive:bundeswehr/armor/bwuniformdesert_feet")),
        ENEMY("enemy", "Hostile", true,
                List.of("ma_rifles:akm", "ma_rifles:aks_74", "ma_assault:ak_12", "ma_rifles:ak_74m"),
                List.of("mwarchive:armed_forces_of_the_russian_federation/armor/6b47",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_chest",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_legs",
                        "mwarchive:armed_forces_of_the_russian_federation/armor/emruniform_feet"));

        public final String team, prefix;
        private final boolean huntsPlayers;
        private final List<String> guns, armour;

        Side(String team, String prefix, boolean huntsPlayers, List<String> guns, List<String> armour) {
            this.team = team;
            this.prefix = prefix;
            this.huntsPlayers = huntsPlayers;
            this.guns = guns;
            this.armour = armour;
        }

        public boolean huntsPlayers() {
            return huntsPlayers;
        }

        /** What a soldier of this side is issued from the installed packs; null when no usable gun is installed. */
        public SoldierSpec spec() {
            ResourceLocation gun = pick(guns.stream().map(ResourceLocation::tryParse).toList(),
                    SoldierServices.weapon().guns());
            if (gun == null) return null;
            Map<EquipmentSlot, ResourceLocation> worn = new EnumMap<>(EquipmentSlot.class);
            for (int i = 0; i < ARMOUR_SLOTS.length; i++) {
                ResourceLocation id = ResourceLocation.tryParse(armour.get(i));
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) worn.put(ARMOUR_SLOTS[i], id);
            }
            return new SoldierSpec(team, prefix, huntsPlayers, gun, grenades(), worn, 4);
        }
    }

    private SoldierSides() {
    }

    /** One frag and one smoke grenade, for whichever are installed. */
    private static List<ResourceLocation> grenades() {
        return Stream.of(FRAG, SMOKE).filter(BuiltInRegistries.ITEM::containsKey).toList();
    }

    /** The first installed preferred gun, else any installed gun the AI can load; null if there is none. */
    static ResourceLocation pick(List<ResourceLocation> preferred, Iterable<ResourceLocation> installed) {
        var weapon = SoldierServices.weapon();
        for (ResourceLocation id : preferred) if (id != null && weapon.usable(id)) return id;
        for (ResourceLocation id : installed) if (weapon.usable(id)) return id;
        return null;
    }
}
