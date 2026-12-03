package com.wf.mineassault.view;

import com.norwood.ahf.hook.AhfHooks;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * First-person view of a spectated player's gun (vanilla draws no hand for a spectator, so there was no gun at all).
 * What the spectated player does reaches the client as {@link com.wf.mineassault.fx.GunEvent}s (shots, each step of
 * a reload or cycle) and as replicated state (item, aim, sprint): an animator driven from those stands in for the
 * prediction {@link com.wf.mineassault.gun.client.LocalGun} runs for the local player.
 */
public final class SpectateView implements ViewSource {
    public static final SpectateView INSTANCE = new SpectateView();
    private static final float SPRINT_RATE = 0.15F;

    private int subject = Integer.MIN_VALUE;
    @Nullable
    private GunItem held;
    @Nullable
    private GunAnimator anim;
    private float adsO, ads, sprintO, sprint, strideO, stride, selectorO, selector;
    private int ticks;

    private SpectateView() {
    }

    /** The player the camera sits on, when it is not the local player and holds a gun. */
    @Nullable
    public static AbstractClientPlayer target() {
        Minecraft mc = Minecraft.getInstance();
        Entity cam = mc.getCameraEntity();
        return cam instanceof AbstractClientPlayer p && p != mc.player && mc.options.getCameraType().isFirstPerson()
                && p.getMainHandItem().getItem() instanceof GunItem ? p : null;
    }

    public static void onTick(ClientTickEvent.Post e) {
        INSTANCE.tick(target());
    }

    private void tick(@Nullable AbstractClientPlayer p) {
        if (p == null) {
            held = null;
            anim = null;
            subject = Integer.MIN_VALUE;
            return;
        }
        ticks++;
        float now = clock(0);
        ItemStack stack = p.getMainHandItem();
        GunItem item = (GunItem) stack.getItem();
        GunState s = Guns.state(stack);
        if (p.getId() != subject || item != held || anim == null) {
            subject = p.getId();
            held = item;
            anim = new GunAnimator(item.def());
            anim.equip(!GunLogic.tactical(item.def(), s), now);
            adsO = ads = AhfHooks.gunAimProgress(p);
            sprintO = sprint = p.isSprinting() ? 1 : 0;
            strideO = stride;
            selectorO = selector = Math.max(0, item.def().fireModes().indexOf(s.mode()));
        }
        adsO = ads;
        ads = AhfHooks.gunAimProgress(p);
        sprintO = sprint;
        sprint = approach(sprint, p.isSprinting() ? 1 : 0, SPRINT_RATE);
        strideO = stride;
        if (p.isSprinting() && p.onGround()) {
            stride += (p.walkDist - p.walkDistO) / 0.6F;
        }
        selectorO = selector;
        selector = approach(selector, item.def().fireModes().indexOf(s.mode()), GunAnimator.selectorStep(item.def()));
        anim.base(GunAnimator.base(item.def(), ads, !GunLogic.tactical(item.def(), s)), now);
        anim.hints(ads);
        anim.stride(stride);
    }

    /** A step of the gun {@code e} holds started (shot, reload step, cycle ...): its clip, when {@code e} is watched. */
    public static void onAction(Entity e, GunAction a) {
        SpectateView v = INSTANCE;
        if (v.anim != null && e.getId() == v.subject) {
            v.anim.play(a == GunAction.FIRE || a == GunAction.FIRE_LAST
                    ? GunAnimator.shotAction(a == GunAction.FIRE_LAST, v.ads > 0.5F) : a, v.clock(0));
        }
    }

    private float clock(float pt) {
        return (ticks + pt) / 20F;
    }

    private static float approach(float v, float to, float step) {
        return v < to ? Math.min(to, v + step) : Math.max(to, v - step);
    }

    @Override
    public GunItem held() {
        return held;
    }

    @Override
    @Nullable
    public ItemStack holstered() {
        return null;
    }

    @Override
    public ItemStack equipped(Player p) {
        return p.getMainHandItem();
    }

    @Override
    public GunAnimator animator() {
        return anim;
    }

    @Override
    @Nullable
    public GunAnimator underAnimator() {
        return null;
    }

    @Override
    public float underHold(float now) {
        return 0;
    }

    @Override
    public float now(float pt) {
        return clock(pt);
    }

    @Override
    public float ads(float pt) {
        return Mth.lerp(pt, adsO, ads);
    }

    @Override
    public float sprint(float pt) {
        return Mth.lerp(pt, sprintO, sprint);
    }

    @Override
    public float stride(float pt) {
        return Mth.lerp(pt, strideO, stride);
    }

    @Override
    public float bipod(float pt) {
        return 0;
    }

    @Override
    public float selector(float pt) {
        return Mth.lerp(pt, selectorO, selector);
    }

    @Override
    public GunState state(ItemStack stack) {
        return Guns.state(stack);
    }

    @Override
    public boolean triggerHeld() {
        return false;
    }

    @Override
    @Nullable
    public MagDraw.Incoming incoming() {
        return null;
    }

    @Override
    public boolean unloadPending() {
        return false;
    }

    @Override
    public boolean swapPending() {
        return false;
    }

    @Override
    public float stanceFactor() {
        return 1;
    }

    @Override
    public Vector3f kick(float pt, Vector3f out) {
        return out.zero();
    }

    @Override
    public float kickRoll(float pt) {
        return 0;
    }

    @Override
    public Vector3f walkShift(float pt, Vector3f out) {
        return out.zero();
    }

    @Override
    public void offset(Minecraft mc, float pt, float[] out) {
        Arrays.fill(out, 0);
    }

    @Override
    public void lead(float[] out) {
        Arrays.fill(out, 0);
    }
}
