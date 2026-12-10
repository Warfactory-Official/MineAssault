package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.api.feature.ArmorFeature;
import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.wflib.backpack.api.WornGear;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/** {@link ArmorFeature} hooks over worn pack armour: armour slots + worn carrier / mask gear. Server. */
public final class ArmorFeatures {
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET};
    private static final WornGear[] GEAR = {WornGear.CARRIER, WornGear.MASK};
    @Nullable
    private static Content seen;
    private static boolean any;

    private ArmorFeatures() {
    }

    /** Some armour def has features (recomputed per content swap). */
    private static boolean any() {
        Content c = MineAssault.content();
        if (c != seen) {
            seen = c;
            any = c.armor().values().stream().anyMatch(d -> !d.features().isEmpty());
        }
        return any;
    }

    @Nullable
    static ArmorDef def(ItemStack s) {
        return switch (s.getItem()) {
            case PackArmorItem a -> a.def();
            case PackCarrierItem c -> c.def();
            case PackMaskItem m -> m.def();
            default -> null;
        };
    }

    private static void worn(LivingEntity e, BiConsumer<ItemStack, ArmorDef> visit) {
        for (EquipmentSlot slot : ARMOR) {
            ItemStack s = e.getItemBySlot(slot);
            ArmorDef d = def(s);
            if (d != null && !d.features().isEmpty()) {
                visit.accept(s, d);
            }
        }
        for (WornGear g : GEAR) {
            ItemStack s = g.worn(e);
            ArmorDef d = def(s);
            if (d != null && !d.features().isEmpty()) {
                visit.accept(s, d);
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void onEntityTick(EntityTickEvent.Post e) {
        if (!(e.getEntity() instanceof LivingEntity living) || living.level().isClientSide() || !any()) {
            return;
        }
        worn(living, (stack, def) -> {
            for (FeatureConfig c : def.features().values()) {
                ((ArmorFeature) c.feature()).tick(living, stack, def, c.config());
            }
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void onIncomingDamage(LivingIncomingDamageEvent e) {
        LivingEntity living = e.getEntity();
        if (living.level().isClientSide() || !any()) {
            return;
        }
        worn(living, (stack, def) -> {
            for (FeatureConfig c : def.features().values()) {
                e.setAmount(((ArmorFeature) c.feature()).hurt(living, stack, def, c.config(), e.getSource(),
                        e.getAmount()));
            }
        });
    }
}
