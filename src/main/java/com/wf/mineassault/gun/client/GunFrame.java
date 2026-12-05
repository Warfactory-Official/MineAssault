package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.Smoothed;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagIncoming;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.function.Function;

/**
 * First-person gun at one frame: local prediction ({@link LocalGun#frame}) or a spectated player's replicated state.
 * Scalars are lerped at the frame's partial tick, un-eased. {@code stack}: the drawn stack, a holstered one while its
 * takedown plays; {@code state} null unless {@code stack} is {@code held}. {@code offset}, {@code lead}: degrees {@code [yaw, pitch]}. {@code kickRoll}: deg clockwise. {@code kickTilt}: deg muzzle up.
 * {@code unloadPending}: UNLOAD pressed, its local clip ended, server mag clear not synced. {@code swapPending}: swap
 * clip ended, server not synced => {@code incoming} at MAG_SOCKET. Arrays and vectors are the frame's own.
 */
public record GunFrame(GunItem held, ItemStack stack, @Nullable GunState state, @Nullable GunAnimator animator,
                       @Nullable GunAnimator underAnimator, float underHold, float now, float ads, float sprint,
                       float stride, float bipod, float selector, boolean triggerHeld,
                       @Nullable MagIncoming incoming, boolean unloadPending, boolean swapPending,
                       float stanceFactor, Vector3f kick, float kickRoll, float kickTilt, Vector3f walkShift,
                       float[] offset, float[] lead) {

    /**
     * Assembles a frame at {@code pt}. Drawn stack: {@code holstered} else {@code equipped}; {@code state} only when
     * that stack is {@code held} ({@code stateOf} is never called otherwise: a swapped-out stack has no gun state).
     * {@code kick}, {@code walkShift}, {@code offset}, {@code lead} are copied.
     */
    public static GunFrame assemble(float pt, GunItem held, @Nullable ItemStack holstered, ItemStack equipped,
                                    Function<ItemStack, GunState> stateOf, @Nullable GunAnimator animator,
                                    @Nullable GunAnimator underAnimator, float underHold, float now, Smoothed ads,
                                    Smoothed sprint, Smoothed stride, float bipod, Smoothed selector,
                                    boolean triggerHeld, @Nullable MagIncoming incoming, boolean unloadPending,
                                    boolean swapPending, float stanceFactor, Vector3f kick, float kickRoll,
                                    float kickTilt, Vector3f walkShift, float[] offset, float[] lead) {
        ItemStack stack = holstered != null ? holstered : equipped;
        return new GunFrame(held, stack, stack.getItem() == held ? stateOf.apply(stack) : null, animator,
                underAnimator, underHold, now, ads.lerp(pt), sprint.lerp(pt), stride.lerp(pt), bipod,
                selector.lerp(pt), triggerHeld, incoming, unloadPending, swapPending, stanceFactor,
                new Vector3f(kick), kickRoll, kickTilt, new Vector3f(walkShift), offset.clone(), lead.clone());
    }
}
