package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class GunContent {
    static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MineAssault.MOD_ID);
    static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, MineAssault.MOD_ID);

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<GunState>> GUN_STATE =
            COMPONENTS.registerComponentType("gun_state",
                    b -> b.persistent(GunState.CODEC).networkSynchronized(GunState.STREAM_CODEC).cacheEncoding());
    /** Vanilla item entity sizes and tracking. */
    public static final DeferredHolder<EntityType<?>, EntityType<DroppedGear>> DROPPED_GEAR = ENTITIES.register(
            "dropped_gear", () -> EntityType.Builder.<DroppedGear>of(DroppedGear::new, MobCategory.MISC)
                    .sized(0.25F, 0.25F).eyeHeight(0.2125F).clientTrackingRange(6).updateInterval(20)
                    .build("dropped_gear"));

    private GunContent() {
    }
}
