package com.wf.mineassault.grenade;

import com.wf.mineassault.MineAssault;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Unit;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class GrenadeContent {
    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MineAssault.MOD_ID);

    /** Thrown / dropped live grenade look: pin and spoon gone. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Unit>> GRENADE_LIVE =
            COMPONENTS.registerComponentType("grenade_live",
                    b -> b.persistent(Unit.CODEC).networkSynchronized(StreamCodec.unit(Unit.INSTANCE)));

    /** Released spoon look: the spoon alone. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Unit>> GRENADE_SPOON =
            COMPONENTS.registerComponentType("grenade_spoon",
                    b -> b.persistent(Unit.CODEC).networkSynchronized(StreamCodec.unit(Unit.INSTANCE)));

    private GrenadeContent() {
    }
}
