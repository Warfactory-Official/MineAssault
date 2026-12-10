package com.wf.mineassault.gun.client;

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
    public static final KeyMapping SIGHT = key("sight", GLFW.GLFW_KEY_K);
    public static final KeyMapping ZERO_UP = key("zero_up", GLFW.GLFW_KEY_PAGE_UP);
    public static final KeyMapping ZERO_DOWN = key("zero_down", GLFW.GLFW_KEY_PAGE_DOWN);
    public static final KeyMapping MAGNIFIER = key("magnifier", GLFW.GLFW_KEY_M);
    public static final KeyMapping SENSOR = key("sight_sensor", GLFW.GLFW_KEY_PERIOD);
    public static final KeyMapping RANGEFIND = key("rangefind", GLFW.GLFW_KEY_N);
    public static final KeyMapping ATTACHMENTS = key("attachments", GLFW.GLFW_KEY_U);
    public static final KeyMapping ZOOM = key("zoom", GLFW.GLFW_KEY_O);
    public static final KeyMapping LIGHT = key("light", GLFW.GLFW_KEY_BACKSLASH);
    public static final KeyMapping UNDERBARREL = key("underbarrel", GLFW.GLFW_KEY_COMMA);
    public static final KeyMapping BARREL = key("barrel", GLFW.GLFW_KEY_Y);
    public static final KeyMapping SERVICE = key("service", GLFW.GLFW_KEY_SEMICOLON);
    public static final KeyMapping CLEAN = key("clean", GLFW.GLFW_KEY_APOSTROPHE);
    public static final KeyMapping ALT_FIRE = new KeyMapping("key.mineassault.alt_fire", KeyConflictContext.IN_GAME,
            InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_5, CATEGORY);
    public static final KeyMapping GRIP = key("grip", GLFW.GLFW_KEY_I);
    private static final KeyMapping[] ALL = {RELOAD, UNLOAD, MODE, CYCLE, INSPECT, MAG_CHECK, SIGHT, ZERO_UP,
            ZERO_DOWN, MAGNIFIER, SENSOR, RANGEFIND, ATTACHMENTS, ZOOM, LIGHT, UNDERBARREL, BARREL,
            SERVICE, CLEAN, ALT_FIRE, GRIP};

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
