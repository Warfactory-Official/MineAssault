package com.wf.mineassault.entity;

import com.wf.mineassault.MineAssault;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> REGISTER =
            DeferredRegister.create(Registries.ENTITY_TYPE, MineAssault.MOD_ID);
    /** Vanilla item entity sizes and tracking. */
    public static final DeferredHolder<EntityType<?>, EntityType<DroppedGear>> DROPPED_GEAR = REGISTER.register(
            "dropped_gear", () -> EntityType.Builder.<DroppedGear>of(DroppedGear::new, MobCategory.MISC)
                    .sized(0.25F, 0.25F).eyeHeight(0.2125F).clientTrackingRange(6).updateInterval(20)
                    .build("dropped_gear"));

    private ModEntities() {
    }
}
