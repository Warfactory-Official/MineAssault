package com.wf.mineassault.gun;

import com.wf.mineassault.aim.Recoil;
import com.wf.wflib.armor.api.shield.ShieldItem;
import com.wf.wflib.armor.api.shield.ShieldPose;
import com.wf.wflib.armor.api.shield.Shields;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingSwapItemsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Off hand beside a main-hand gun. Two-handed gun => item slung: stays in its slot, not drawn, not usable. Gun held in
 * one hand ({@link Recoil#pistolBrace}, or the grip toggle) => item kept in the hand.
 */
public final class OffHand {
    /** Wrist off the shoulder with a plain item, body model space (blocks, y down, -z ahead). */
    private static final float ITEM_DOWN = 0.42F, ITEM_AHEAD = 0.42F;

    private OffHand() {
    }

    public static boolean twoHanded(ItemStack stack) {
        return stack.getItem() instanceof GunItem g && !Recoil.pistolBrace(g.def())
                && !(Guns.state(stack).oneHand() && Recoil.oneHandAllowed(g.def()));
    }

    public static boolean slung(LivingEntity e) {
        return twoHanded(e.getMainHandItem());
    }

    /** Support hand taken by an item it holds. */
    public static boolean busy(LivingEntity e) {
        return !e.getOffhandItem().isEmpty() && e.getMainHandItem().getItem() instanceof GunItem && !slung(e);
    }

    /** Shield on the off arm beside a gun, free to be raised. */
    public static boolean shield(Player p) {
        return busy(p) && p.getOffhandItem().getItem() instanceof ShieldItem && !Shields.stowed(p);
    }

    /**
     * Wrist of a {@link #busy} arm, body model space; {@code wrist} in: its shoulder. {@code headYaw} off the body,
     * {@code up} shield raise 0..1.
     */
    public static void wrist(LivingEntity e, float headYaw, float headPitch, float up, Vector3f wrist) {
        if (e.getOffhandItem().getItem() instanceof ShieldItem item && !Shields.stowed(e)) {
            ShieldPose.body(e, item, headYaw, headPitch, up, new Matrix4f()).transformPosition(ShieldPose.GRIP, wrist);
        } else {
            wrist.add(0, ITEM_DOWN, -ITEM_AHEAD);
        }
    }

    static void onRightClickItem(PlayerInteractEvent.RightClickItem e) {
        if (e.getHand() == InteractionHand.OFF_HAND && (slung(e.getEntity())
                || e.getEntity() instanceof ServerPlayer p && GunActions.busy(p) && e.getItemStack().getItem() instanceof ShieldItem)) {
            e.setCanceled(true);
        }
    }

    static void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) {
        if (e.getHand() == InteractionHand.OFF_HAND && slung(e.getEntity())) {
            e.setCanceled(true);
        }
    }

    static void onSwap(LivingSwapItemsEvent.Hands e) {
        if (twoHanded(e.getItemSwappedToOffHand())) {
            e.setCanceled(true);
        }
    }
}
