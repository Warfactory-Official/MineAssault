package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.wear.PartRole;
import net.minecraft.world.item.ItemStack;
import com.wf.wflib.barrel.api.BarrelState;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Field part swap, both sides: lowest-condition non-barrel part with a better spare of its key in the inventory;
 * barrel => spare-barrel change ({@code GunActions.Kind.BARREL}). Exchange only: the slot never empties.
 */
public final class Service {
    private Service() {
    }

    /** {@code slot}: inventory index of the spare. */
    public record Pick(PartRole role, int slot, float from, float to) {
    }

    @Nullable
    public static Pick pick(GunDef def, GunState s, List<ItemStack> items) {
        Maintenance m = def.maintenance();
        Pick best = null;
        for (PartRole r : m.roles()) {
            if (r == PartRole.BARREL) {
                continue;
            }
            Parts.Key key = Parts.key(def, r);
            float c = PartWear.condition(m, s, r);
            int slot = -1;
            float to = c;
            for (int i = 0; i < items.size(); i++) {
                ItemStack st = items.get(i);
                if (st.getItem() instanceof PartItem pi && pi.entry().key().equals(key) && pi.condition(st) > to) {
                    slot = i;
                    to = pi.condition(st);
                }
            }
            if (slot >= 0 && (best == null || c < best.from())) {
                best = new Pick(r, slot, c, to);
            }
        }
        return best;
    }

    /** New gun with the wear of {@code parts}; parts of other guns ignored. */
    public static GunState built(GunDef def, GunState s, Iterable<ItemStack> parts) {
        for (ItemStack part : parts) {
            if (!(part.getItem() instanceof PartItem pi) || !pi.entry().key().equals(Parts.key(def, pi.entry().key().role()))) {
                continue;
            }
            PartRole r = pi.entry().key().role();
            float dp = def.maintenance().parts().get(r).dp(), lost = dp - Parts.dp(part, dp);
            s = r == PartRole.BARREL ? s.withBarrel(new BarrelState(BarrelState.AMBIENT, 0, lost / dp))
                    : s.withWear(s.wear().withUsed(r, lost).withDirt(r, Parts.dirt(part)));
        }
        return s;
    }

    /** Authored {@code service} clip, else the role's {@code swap}. */
    public static int ticks(GunDef def, PartRole r) {
        return ActionTimes.has(def, GunAction.SERVICE) ? ActionTimes.ticks(def, GunAction.SERVICE)
                : Math.max(1, Math.round(def.maintenance().parts().get(r).swap() * 20));
    }

    /** Spare (still in its container) takes the fitted part's dp; the gun takes the spare's. */
    public static GunState exchange(GunDef def, GunState s, PartRole r, ItemStack spare) {
        PartItem pi = (PartItem) spare.getItem();
        float dp = def.maintenance().parts().get(r).dp();
        float in = pi.dp(spare);
        float outDirt = s.wear().dirt(r), inDirt = Parts.dirt(spare);
        spare.set(Parts.DP.get(), Math.max(0, dp - s.wear().used(r)));
        spare.set(GunContent.DIRT.get(), outDirt);
        return s.withWear(s.wear().withUsed(r, dp - in).withDirt(r, inDirt));
    }
}
