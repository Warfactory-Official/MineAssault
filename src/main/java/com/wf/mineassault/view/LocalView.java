package com.wf.mineassault.view;

import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.GunItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;

/** The local player's own gun, as {@link LocalGun} predicts it. */
final class LocalView implements ViewSource {
    static final LocalView INSTANCE = new LocalView();

    private LocalView() {
    }

    @Override
    public GunItem held() {
        return LocalGun.held();
    }

    @Override
    public ItemStack holstered() {
        return LocalGun.holstered();
    }

    @Override
    public ItemStack equipped(Player p) {
        return LocalGun.equipped((LocalPlayer) p);
    }

    @Override
    public GunAnimator animator() {
        return LocalGun.animator();
    }

    @Override
    public GunAnimator underAnimator() {
        return LocalGun.underAnimator();
    }

    @Override
    public float underHold(float now) {
        return LocalGun.underHold(now);
    }

    @Override
    public float now(float pt) {
        return LocalGun.now(pt);
    }

    @Override
    public float ads(float pt) {
        return LocalGun.ads(pt);
    }

    @Override
    public float sprint(float pt) {
        return LocalGun.sprint(pt);
    }

    @Override
    public float stride(float pt) {
        return LocalGun.stride(pt);
    }

    @Override
    public float bipod(float pt) {
        return LocalGun.bipod(pt);
    }

    @Override
    public float selector(float pt) {
        return LocalGun.selector(pt);
    }

    @Override
    public GunState state(ItemStack stack) {
        return LocalGun.state(stack);
    }

    @Override
    public boolean triggerHeld() {
        return LocalGun.triggerHeld();
    }

    @Override
    public MagDraw.Incoming incoming() {
        return LocalGun.incoming();
    }

    @Override
    public boolean unloadPending() {
        return LocalGun.unloadPending();
    }

    @Override
    public boolean swapPending() {
        return LocalGun.swapPending();
    }

    @Override
    public float stanceFactor() {
        return LocalGun.stanceFactor();
    }

    @Override
    public Vector3f kick(float pt, Vector3f out) {
        return LocalGun.kick(pt, out);
    }

    @Override
    public float kickRoll(float pt) {
        return LocalGun.kickRoll(pt);
    }

    @Override
    public Vector3f walkShift(float pt, Vector3f out) {
        return LocalGun.walkShift(pt, out);
    }

    @Override
    public void offset(Minecraft mc, float pt, float[] out) {
        LocalGun.offset(mc, pt, out);
    }

    @Override
    public void lead(float[] out) {
        LocalGun.lead(out);
    }
}
