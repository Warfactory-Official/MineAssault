package com.wf.mineassault.craft;

import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** Hidden main inventory slots: the server syncs only the open menu's slots. */
public final class CraftMenu extends AbstractContainerMenu {
    private final Station station;
    private final ContainerLevelAccess access;

    CraftMenu(Station station, int id, Inventory inventory) {
        this(station, id, inventory, ContainerLevelAccess.NULL);
    }

    CraftMenu(Station station, int id, Inventory inventory, ContainerLevelAccess access) {
        super(CraftContent.menu(station), id);
        this.station = station;
        this.access = access;
        for (int i = 0; i < inventory.items.size(); i++) {
            addSlot(new Slot(inventory, i, 0, 0) {
                @Override
                public boolean isActive() {
                    return false;
                }
            });
        }
    }

    public Station station() {
        return station;
    }

    void playSound() {
        access.execute((level, pos) -> level.playSound(null, pos, CraftContent.sound(station), SoundSource.BLOCKS,
                0.7F, 1.1F));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(access, player, CraftContent.block(station));
    }
}
