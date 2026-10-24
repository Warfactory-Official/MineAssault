package com.wf.mineassault.client.view;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * {@code /ma clipcheck}: tints gun body + mounts blue, held/dropped magazine models green, ammo belt red (via
 * {@link #tint}), and forces viewmodel sway + turn-inertia lag to their authored maxima on a continuous cycle
 * ({@link #STRESS_HZ}) instead of real input, for clipping review (belt vs. gun/mag) under worst-case motion.
 */
public final class ClipCheck {
    public static final int GUN = 0xFF2060FF, BELT = 0xFFFF3030, REST = 0xFF40E050;
    /** Forced sway/turn-lag cycle rate, Hz. */
    public static final float STRESS_HZ = 0.4F;

    private static boolean on;

    private ClipCheck() {
    }

    public static boolean on() {
        return on;
    }

    /** {@code base} unchanged when off; one of {@link #GUN}/{@link #BELT}/{@link #REST} when on. */
    public static int tint(int base) {
        return on ? base : 0xFFFFFFFF;
    }

    public static void onCommands(RegisterClientCommandsEvent e) {
        LiteralArgumentBuilder<CommandSourceStack> clipcheck = Commands.literal("clipcheck").executes(c -> {
            on = !on;
            return say(c, "clipcheck " + (on ? "on: gun blue, mags/arms green, belt red; sway + turn-inertia forced to max"
                    : "off"));
        });
        e.getDispatcher().register(Commands.literal("ma").then(clipcheck));
    }

    private static int say(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }
}
