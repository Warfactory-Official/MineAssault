package com.wf.mineassault.grenade;

import com.wf.mineassault.pack.def.GrenadeDef;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Another mod's thrown grenade behind MineAssault's hand handling, by the def's warhead id: its own entity replaces
 * the WFLib thrown charge. Register at mod construction.
 */
public interface LiveGrenade {
    Map<ResourceLocation, LiveGrenade> BY_WARHEAD = new ConcurrentHashMap<>();

    static void register(ResourceLocation warhead, LiveGrenade grenade) {
        BY_WARHEAD.put(warhead, grenade);
    }

    static @Nullable LiveGrenade of(GrenadeDef def) {
        return BY_WARHEAD.get(def.warhead());
    }

    /** Ticks from spoon release until it goes off in the hand; {@link Integer#MAX_VALUE} = never. */
    int fuseTicks(ItemStack stack);

    /** Throw speed, blocks/tick. */
    double throwSpeed(ItemStack stack);

    /** Sound of the pin or seal coming out; null = MineAssault's pin. */
    default @Nullable SoundEvent pinSound(ItemStack stack) {
        return null;
    }

    /**
     * Ticks the button is held until the grenade is armed; 0 = a pin. {@code > 0}: letting go before costs nothing, the
     * fuse runs once armed, there is no re-pinning and nothing comes off.
     */
    default int armTicks(ItemStack stack) {
        return 0;
    }

    /** Server, once per tick of arming: {@code tick} 0 = started, {@link #armTicks} = armed. */
    default void arming(ServerPlayer holder, ItemStack stack, int tick) {
    }

    /**
     * Thrown, dropped or cooked off. {@code cooked} = ticks the fuse has already run; {@code >= fuseTicks} must go off
     * at once.
     */
    void launch(ServerPlayer thrower, ItemStack look, Vec3 pos, Vec3 velocity, int cooked);
}
