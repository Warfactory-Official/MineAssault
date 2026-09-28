package com.wf.mineassault.gun;

import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/** Component access on stacks. */
public final class Guns {
    private Guns() {
    }

    public static GunState state(ItemStack gun) {
        return Objects.requireNonNull(gun.get(ModComponents.GUN_STATE.get()), "gun_state");
    }

    public static void set(ItemStack gun, GunState s) {
        gun.set(ModComponents.GUN_STATE.get(), s);
    }

    public static MagContents contents(ItemStack mag) {
        return Objects.requireNonNull(mag.get(ModComponents.MAG_CONTENTS.get()), "mag_contents");
    }

    public static MagRef magRef(ItemStack mag) {
        return new MagRef(mag.getItemHolder(), contents(mag));
    }

    public static boolean isMagazine(ItemStack s) {
        return s.getItem() instanceof MagazineItem;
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
