package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class MagazineActions {
    private MagazineActions() {
    }

    /** Seated mag leaving a gun: belts split into single links; box mags and empty belt boxes whole. */
    public static List<ItemStack> ejected(@Nullable MagRef m) {
        if (m == null) {
            return List.of();
        }
        MagazineDef def = m.def();
        if (def.feed() == MagazineDef.Feed.BELT && (m.loose() || !m.contents().isEmpty())) {
            return m.contents().split(def.capacity()).stream().map(c -> m.with(c).toStack()).toList();
        }
        return List.of(m.toStack());
    }
}
