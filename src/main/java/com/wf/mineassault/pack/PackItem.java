package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.Display;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalDouble;

/** Item registered from a pack def under the def's id. */
public interface PackItem {
    ResourceLocation defId();

    /** Content reload: def of the same id ({@code ContentReload} keeps the id set). */
    void rebind(Content content);

    Display display();

    /** Fixed unit mass, kg; empty => state-dependent or unweighed. */
    default OptionalDouble weightKg() {
        return OptionalDouble.empty();
    }

    /** {@code [pin, spoon]} model nodes; null => no live look. */
    @Nullable
    default String[] liveNodes() {
        return null;
    }

    /** Third person: both arms straight out along the look direction (a camera), not a gun hold. */
    default boolean armsForward() {
        return false;
    }

    default Look look(ItemStack stack) {
        return Look.ASSEMBLED;
    }

    /** {@code LIVE}: pin + spoon hidden; {@code SPOON}: spoon subtree alone. */
    enum Look {
        ASSEMBLED, LIVE, SPOON
    }
}
