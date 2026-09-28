package com.wf.mineassault.gun;

import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;

/** Attachment-modified gun stats; both sides. */
public final class Stats {
    private Stats() {
    }

    /** {@code (base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)} over fitted attachments. */
    public static float eval(GunState s, AttachmentDef.Stat stat, float base) {
        if (s.attachments().isEmpty()) {
            return base;
        }
        float add = 0;
        float pct = 0;
        float mul = 1;
        for (Holder<Item> a : s.attachments().values()) {
            AttachmentDef.Modifier m = ((AttachmentItem) a.value()).def().modifiers().get(stat);
            if (m != null) {
                add += m.addend();
                pct += m.percent();
                mul *= Math.max(m.multiplier(), 0);
            }
        }
        return (base + add) * Math.max(1 + pct, 0) * mul;
    }
}
