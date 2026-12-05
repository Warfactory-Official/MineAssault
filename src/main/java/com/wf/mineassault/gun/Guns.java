package com.wf.mineassault.gun;

import com.wf.wflib.magazine.api.MagFill;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Component access on stacks. */
public final class Guns {
    private Guns() {
    }

    /** Main hand gun, else off hand gun (as the drawn arms); null none. */
    @Nullable
    public static ItemStack held(LivingEntity e) {
        ItemStack stack = e.getMainHandItem();
        if (stack.getItem() instanceof GunItem) return stack;
        stack = e.getOffhandItem();
        return stack.getItem() instanceof GunItem ? stack : null;
    }

    public static GunState state(ItemStack gun) {
        return Objects.requireNonNull(gun.get(GunContent.GUN_STATE.get()), "gun_state");
    }

    public static void set(ItemStack gun, GunState s) {
        gun.set(GunContent.GUN_STATE.get(), s);
    }

    public static MagRef magRef(ItemStack mag) {
        return new MagRef(mag.getItemHolder(), MagFill.contents(mag));
    }

    public static boolean isMagazine(ItemStack s) {
        return s.getItem() instanceof PackMagazineItem;
    }

    /** Fire-path API: pops the next round, writes the state. Null => cannot fire. */
    @Nullable
    public static ResourceLocation consumeNextRound(ItemStack gun) {
        GunLogic.Shot shot = GunLogic.consume(((GunItem) gun.getItem()).def(), state(gun));
        if (shot == null) {
            return null;
        }
        set(gun, shot.after());
        return shot.round();
    }
}
