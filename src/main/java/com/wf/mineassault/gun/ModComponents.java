package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Unit;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModComponents {
    public static final DeferredRegister.DataComponents REGISTER =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MineAssault.MOD_ID);

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<GunState>> GUN_STATE =
            REGISTER.registerComponentType("gun_state",
                    b -> b.persistent(GunState.CODEC).networkSynchronized(GunState.STREAM_CODEC).cacheEncoding());

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<MagContents>> MAG_CONTENTS =
            REGISTER.registerComponentType("mag_contents",
                    b -> b.persistent(MagContents.CODEC).networkSynchronized(MagContents.STREAM_CODEC)
                            .cacheEncoding());

    /** Thrown / dropped live grenade look: pin and spoon gone. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Unit>> GRENADE_LIVE =
            REGISTER.registerComponentType("grenade_live",
                    b -> b.persistent(Unit.CODEC).networkSynchronized(StreamCodec.unit(Unit.INSTANCE)));

    /** Released spoon look: the spoon alone. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Unit>> GRENADE_SPOON =
            REGISTER.registerComponentType("grenade_spoon",
                    b -> b.persistent(Unit.CODEC).networkSynchronized(StreamCodec.unit(Unit.INSTANCE)));

    private ModComponents() {
    }
}
