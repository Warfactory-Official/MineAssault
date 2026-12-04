package com.wf.mineassault.view;

import com.wf.ahf.hook.AhfHooks;
import com.wf.mineassault.aim.Smoothed;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.client.GunFrame;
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
public final class SpectateView {
    public static final SpectateView INSTANCE = new SpectateView();
    private static final float SPRINT_RATE = 0.15F;

    private int subject = Integer.MIN_VALUE;
    @Nullable
    private GunItem held;
    @Nullable
    private GunAnimator anim;
    private final Smoothed ads = new Smoothed(), sprint = new Smoothed(), stride = new Smoothed(),
            selector = new Smoothed();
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
            ads.set(AhfHooks.gunAimProgress(p));
            sprint.set(p.isSprinting() ? 1 : 0);
            stride.set(stride.v());
            selector.set(Math.max(0, item.def().fireModes().indexOf(s.mode())));
        }
        ads.put(AhfHooks.gunAimProgress(p));
        sprint.step(p.isSprinting() ? 1 : 0, SPRINT_RATE);
        stride.shift();
        if (p.isSprinting() && p.onGround()) {
            stride.add((p.walkDist - p.walkDistO) / 0.6F);
        }
        selector.step(item.def().fireModes().indexOf(s.mode()), GunAnimator.selectorStep(item.def()));
        anim.base(GunAnimator.base(item.def(), ads.v(), !GunLogic.tactical(item.def(), s)), now);
        anim.hints(ads.v());
        anim.stride(stride.v());
    }

    /** A step of the gun {@code e} holds started (shot, reload step, cycle ...): its clip, when {@code e} is watched. */
    public static void onAction(Entity e, GunAction a) {
        SpectateView v = INSTANCE;
        if (v.anim != null && e.getId() == v.subject) {
            v.anim.play(a == GunAction.FIRE || a == GunAction.FIRE_LAST
                    ? GunAnimator.shotAction(a == GunAction.FIRE_LAST, v.ads.v() > 0.5F) : a, v.clock(0));
        }
    }

    private float clock(float pt) {
        return (ticks + pt) / 20F;
    }

    /** The spectated player's gun at {@code pt}; null => none. */
    @Nullable
    public GunFrame frame(float pt, Player p) {
        if (held == null) {
            return null;
        }
        ItemStack stack = p.getMainHandItem();
        return new GunFrame(held, stack, Guns.state(stack), anim, null, 0, clock(pt), ads.lerp(pt), sprint.lerp(pt),
                stride.lerp(pt), 0, selector.lerp(pt), false, null, false, false, 1, new Vector3f(), 0,
                new Vector3f(), new float[2], new float[2]);
    }
}
