package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.PlayerRounds;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Player-side magazine actions over WFLib {@link MagFill}. */
public final class MagazineActions {
    private MagazineActions() {
    }

    /**
     * {@code FillMag}: main-hand magazine (any WFLib {@link Magazine}) by {@code preset}; -1 => refused (no magazine,
     * {@link Gates#inactive}, a kind that is not a round of its calibre, mix count < 1). Else loaded.
     */
    public static int fillRequested(Player p, LoadPreset preset) {
        ItemStack mag = p.getMainHandItem();
        if (!(mag.getItem() instanceof Magazine m) || Gates.inactive(p) || !MagFill.fits(m, preset.primary())
                || preset.mix() != null && !MagFill.fits(m, preset.mix().round())) {
            return -1;
        }
        return MagFill.fill(new PlayerRounds(p), mag, preset);
    }

    /** Seated mag leaving a gun: belts split into single links, box mags whole. */
    public static List<ItemStack> ejected(@Nullable MagRef m) {
        if (m == null) {
            return List.of();
        }
        MagazineDef def = m.def();
        if (def.feed() == MagazineDef.Feed.BELT) {
            return m.contents().split(def.capacity()).stream().map(c -> m.with(c).toStack()).toList();
        }
        return List.of(m.toStack());
    }
}
