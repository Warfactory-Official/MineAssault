package com.wf.mineassault.pack.def;

public enum Slot implements Named {
    SIGHT("sight"), BARREL("barrel"), GRIP("grip"), STOCK("stock"), LASER("laser"), FLASHLIGHT("flashlight"),
    SLIDE("slide"), CHARM("charm"), SKIN("skin"), MAGNIFIER("magnifier"), MOUNT("mount");

    private final String key;

    Slot(String key) {
        this.key = key;
    }

    @Override
    public String key() {
        return key;
    }
}
