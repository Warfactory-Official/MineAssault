package com.wf.mineassault.pack.api.feature;

import com.wf.mineassault.pack.Round;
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

    /**
     * {@link #launch} knowing the trigger ({@code alt} => the alt-fire trigger's shot) and {@code viewTick}: the server
     * tick the shooter was drawing (AHF {@code EntityHistory}), for hits against targets where the shooter saw them.
     */
    @Nullable
    default long[] launch(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir, float charge,
                          boolean alt, long viewTick) {
        return launch(p, gun, def, config, origin, dir, charge);
    }

    /** {@link #launch} knowing the {@code round} spent on the shot: {@code gun} no longer holds it. */
    @Nullable
    default long[] launch(ServerPlayer p, ItemStack gun, GunDef def, C config, Round round, Vec3 origin, Vec3 dir,
                          float charge, boolean alt, long viewTick) {
        return launch(p, gun, def, config, origin, dir, charge, alt, viewTick);
    }

    /** After a launch; {@code launched}: its entity ids. {@code charge}: trigger charge 0..1, 1 = no charge trigger. */
    default void shot(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir, float charge,
                      long[] launched) {
    }

    /** One tick of a held delivery (beam / spray); true => handled, the built-in emission skipped. */
    /** {@link #held} with the shooter's {@code viewTick} (see the long {@link #launch}). */
    default boolean held(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir, long viewTick) {
        return held(p, gun, def, config, origin, dir);
    }

    default boolean held(ServerPlayer p, ItemStack gun, GunDef def, C config, Vec3 origin, Vec3 dir) {
        return false;
    }

    /** True => this feature renders its own held delivery: the shooter's client draws no built-in beam. */
    /** {@link #launch} replaces every shot's round (no WFLib round exists): the client predicts none. */
    default boolean launchesShots() {
        return false;
    }

    default boolean drawsHeld() {
        return false;
    }

    /** True => this feature's held delivery is a burning stream: the client draws the flamer nozzle (pilot flame, jet) at the muzzle. */
    default boolean igniting() {
        return false;
    }

    /** Alt-fire key on a def whose {@code altFire.feature} is this. */
    default void alt(ServerPlayer p, ItemStack gun, GunDef def, C config) {
    }
}
