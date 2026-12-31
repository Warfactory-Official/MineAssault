package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.wf.mineassault.MineAssault;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.component.ItemContainerContents;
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
    /** Part / suppressor dp left ({@link Parts}). */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Float>> DP =
            COMPONENTS.registerComponentType("dp", b -> b.persistent(Codec.floatRange(0, Float.MAX_VALUE))
                    .networkSynchronized(ByteBufCodecs.FLOAT));
    /** Part / suppressor fouling in {@code [0, 1]}, absent = clean ({@link Parts}). */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Float>> DIRT =
            COMPONENTS.registerComponentType("dirt", b -> b.persistent(Codec.floatRange(0, 1))
                    .networkSynchronized(ByteBufCodecs.FLOAT));
    /** Part stacks a new gun was built from; fitted (and removed) on its first inventory tick. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ItemContainerContents>> BUILT_FROM =
            COMPONENTS.registerComponentType("built_from", b -> b.persistent(ItemContainerContents.CODEC)
                    .networkSynchronized(ItemContainerContents.STREAM_CODEC));
    /** Display: carried gun drawn pulled apart, each piece moved by this share of its distance from the receiver. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Float>> APART =
            COMPONENTS.registerComponentType("apart", b -> b.persistent(Codec.floatRange(0, 4))
                    .networkSynchronized(ByteBufCodecs.FLOAT));
    /** Vanilla item entity sizes and tracking. */
    public static final DeferredHolder<EntityType<?>, EntityType<DroppedGear>> DROPPED_GEAR = ENTITIES.register(
            "dropped_gear", () -> EntityType.Builder.<DroppedGear>of(DroppedGear::new, MobCategory.MISC)
                    .sized(0.25F, 0.25F).eyeHeight(0.2125F).clientTrackingRange(6).updateInterval(20)
                    .build("dropped_gear"));

    private GunContent() {
    }
}
