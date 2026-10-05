package com.wf.mineassault.item;

import com.wf.mineassault.pack.Content;
import net.minecraft.resources.ResourceLocation;

/** Item registered from a pack def under the def's id. */
public interface PackItem {
    ResourceLocation defId();

    /** Content reload: def of the same id ({@code ContentReload} keeps the id set). */
    void rebind(Content content);
}
