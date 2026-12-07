package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Magazine the running reload seats (local prediction of the server's pick). {@code top}: its next round, drawn
 * chambering before the server seats the magazine; null empty / unknown.
 */
public record MagIncoming(MagazineDef def, int rounds, @Nullable ResourceLocation top) {
    public MagIncoming(MagazineDef def, int rounds) {
        this(def, rounds, null);
    }
}
