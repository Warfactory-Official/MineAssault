package com.wf.mineassault.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

public final class GunKeys {
    private static final String CATEGORY = "key.categories.mineassault";

    public static final KeyMapping RELOAD = key("reload", GLFW.GLFW_KEY_R);
    public static final KeyMapping UNLOAD = key("unload", GLFW.GLFW_KEY_J);
    public static final KeyMapping MODE = key("fire_mode", GLFW.GLFW_KEY_V);
    public static final KeyMapping CYCLE = key("cycle", GLFW.GLFW_KEY_B);
    public static final KeyMapping INSPECT = key("inspect", GLFW.GLFW_KEY_H);
    public static final KeyMapping MAG_CHECK = key("mag_check", GLFW.GLFW_KEY_G);
    public static final KeyMapping ZOOM = key("zoom", GLFW.GLFW_KEY_O);
    private static final KeyMapping[] ALL = {RELOAD, UNLOAD, MODE, CYCLE, INSPECT, MAG_CHECK, ZOOM};

    private GunKeys() {
    }

    private static KeyMapping key(String name, int key) {
        return new KeyMapping("key.mineassault." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key,
                CATEGORY);
    }

    /** Drops queued presses: a press without a gun must not replay on equip. */
    static void drain() {
        for (KeyMapping k : ALL) {
            while (k.consumeClick()) {
                // discard
            }
        }
    }

    static void register(RegisterKeyMappingsEvent e) {
        for (KeyMapping k : ALL) {
            e.register(k);
        }
    }
}
