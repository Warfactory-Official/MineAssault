package com.wf.mineassault.craft;

import net.minecraft.util.StringRepresentable;

/** {@link #id}: block, item, menu and recipe type path alike. */
public enum Station implements StringRepresentable {
    GUNSMITH("gunsmith_table"), PRESS("ammo_press"), ARMOR("armor_smithing_table");

    public final String id;

    Station(String id) {
        this.id = id;
    }

    @Override
    public String getSerializedName() {
        return id;
    }
}
