package com.wf.mineassault.gun.client;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagIncoming;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import net.minecraft.world.item.ItemStack;

/**
 * First-person gun at one frame: local prediction ({@link LocalGun#frame}) or a spectated player's replicated state.
 * Scalars are lerped at the frame's partial tick, un-eased. {@code stack}: the drawn stack, a holstered one while its
 * takedown plays. {@code offset}, {@code lead}: degrees {@code [yaw, pitch]}. {@code kickRoll}: deg clockwise.
 * {@code unloadPending}: UNLOAD pressed, its local clip ended, server mag clear not synced. {@code swapPending}: swap
 * clip ended, server not synced => {@code incoming} at MAG_SOCKET. Arrays and vectors are the frame's own.
 */
public record GunFrame(GunItem held, ItemStack stack, GunState state, @Nullable GunAnimator animator,
                       @Nullable GunAnimator underAnimator, float underHold, float now, float ads, float sprint,
                       float stride, float bipod, float selector, boolean triggerHeld,
                       @Nullable MagIncoming incoming, boolean unloadPending, boolean swapPending,
                       float stanceFactor, Vector3f kick, float kickRoll, Vector3f walkShift, float[] offset,
                       float[] lead) {
}
