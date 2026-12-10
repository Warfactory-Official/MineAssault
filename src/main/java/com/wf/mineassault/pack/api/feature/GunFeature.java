package com.wf.mineassault.pack.api.feature;

import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Server-side gun hooks; {@code gun}: the held stack. */
public interface GunFeature<C> extends PackFeature<C> {
    /** Replaces the delivery's launch; launched entity ids, null => not handled. First non-null wins. */
    @Nullable
    default long[] launch(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir, float charge) {
        return null;
    }

    /** After a launch; {@code launched}: its entity ids. {@code charge}: trigger charge 0..1, 1 = no charge trigger. */
    default void shot(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir, float charge,
                      long[] launched) {
    }

    /** One tick of a held delivery (beam / spray); true => handled, the built-in emission skipped. */
    default boolean held(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir) {
        return false;
    }

    /** Alt-fire key on a def whose {@code altFire.feature} is this. */
    default void alt(ServerPlayer p, ItemStack gun, GunDef def, C config) {
    }
}
