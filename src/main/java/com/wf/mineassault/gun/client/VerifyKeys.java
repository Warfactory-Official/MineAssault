package com.wf.mineassault.gun.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.wf.mineassault.MineAssault;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/** {@link com.wf.mineassault.gun.debug.GunVerify} keys -> its command; registered only while it is enabled. */
final class VerifyKeys {
    private static final KeyMapping NEXT = key("verify_next", GLFW.GLFW_KEY_RIGHT_BRACKET);
    private static final KeyMapping PREV = key("verify_prev", GLFW.GLFW_KEY_LEFT_BRACKET);

    private VerifyKeys() {
    }

    private static KeyMapping key(String name, int key) {
        return new KeyMapping("key.mineassault." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key,
                "key.categories.mineassault");
    }

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterKeyMappingsEvent.class, e -> {
            e.register(NEXT);
            e.register(PREV);
        });
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> {
            send(NEXT, "next");
            send(PREV, "prev");
        });
    }

    private static void send(KeyMapping k, String dir) {
        while (k.consumeClick()) {
            var p = Minecraft.getInstance().player;
            if (p != null) {
                p.connection.sendCommand(MineAssault.MOD_ID + " verify " + dir);
            }
        }
    }
}
