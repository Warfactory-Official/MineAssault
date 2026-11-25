package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Field cleaning, both sides: a timed two-handed action with a {@link Kit}; every part and suppressor cleaned down to
 * its wear ({@link PartWear#cleaned}). One kit use per cleaning.
 */
public final class Cleaning {
    public static final int TICKS = 160, KIT_USES = 24;

    private Cleaning() {
    }

    /** Cleaning kit item: durability = uses. */
    public static final class Kit extends Item {
        public Kit() {
            super(new Item.Properties().durability(KIT_USES));
        }
    }

    /** Inventory index of a kit, else -1. */
    public static int kit(List<ItemStack> items) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).getItem() instanceof Kit) {
                return i;
            }
        }
        return -1;
    }

    /** Some part or suppressor can be cleaner. */
    public static boolean needed(GunDef def, GunState s) {
        Maintenance m = def.maintenance();
        return PartWear.dirty(m, s) || Durability.suppressorDirty(s.attachments());
    }

    public static GunState clean(GunDef def, GunState s) {
        GunState c = PartWear.cleaned(def.maintenance(), s);
        return c.withTree(Durability.cleanSuppressors(c.attachments()));
    }

    /** One use; the kit breaks at the last. */
    public static void use(ItemStack kit) {
        kit.setDamageValue(kit.getDamageValue() + 1);
        if (kit.getDamageValue() >= kit.getMaxDamage()) {
            kit.shrink(1);
        }
    }
}
