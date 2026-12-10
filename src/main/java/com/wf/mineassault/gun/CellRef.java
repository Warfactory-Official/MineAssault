package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/** Energy cell / fluid canister seated in a cell-fed gun; equality = {@link ItemStack#matches}. */
public record CellRef(ItemStack stack) {
    public static final Codec<CellRef> CODEC = ItemStack.CODEC.xmap(CellRef::new, CellRef::stack);
    public static final StreamCodec<RegistryFriendlyByteBuf, CellRef> STREAM_CODEC =
            ItemStack.STREAM_CODEC.map(CellRef::new, CellRef::stack);

    public CellRef {
        if (stack.isEmpty()) {
            throw new IllegalArgumentException("empty cell");
        }
        stack = stack.copy();
    }

    @Override
    public ItemStack stack() {
        return stack.copy();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CellRef c && ItemStack.matches(c.stack, stack);
    }

    @Override
    public int hashCode() {
        return ItemStack.hashItemAndComponents(stack);
    }
}
