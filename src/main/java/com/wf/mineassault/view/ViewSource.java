package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.GunItem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.jetbrains.annotations.Nullable;

/** What the first-person gun is drawn from: the local player's gun ({@link LocalView}) or a spectated player's ({@link SpectateView}). */
public interface ViewSource {
    @Nullable GunItem held();

    @Nullable ItemStack holstered();

    ItemStack equipped(Player p);

    @Nullable GunAnimator animator();

    @Nullable GunAnimator underAnimator();

    float underHold(float now);

    /** Animation clock, s. */
    float now(float pt);

    float ads(float pt);

    float sprint(float pt);

    float stride(float pt);

    float bipod(float pt);

    float selector(float pt);

    GunState state(ItemStack stack);

    boolean triggerHeld();

    @Nullable MagDraw.Incoming incoming();

    /** Predicted-empty: an UNLOAD was pressed and its local clip ended, server state not yet synced. */
    boolean unloadPending();

    /** Predicted-seated: a swap's local clip ended, server state not yet synced => {@link #incoming} at MAG_SOCKET. */
    boolean swapPending();

    float stanceFactor();

    Vector3f kick(float pt, Vector3f out);

    /** Visual recoil roll, deg clockwise. */
    float kickRoll(float pt);

    Vector3f walkShift(float pt, Vector3f out);

    /** Weapon offset from the camera, degrees {@code [yaw, pitch]}. */
    void offset(Minecraft mc, float pt, float[] out);

    void lead(float[] out);
}
