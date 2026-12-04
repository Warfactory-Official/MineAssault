package com.wf.mineassault.view.debug;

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
public final class ClipCheck implements ViewObserver {
    public static final ClipCheck INSTANCE = new ClipCheck();
    public static final int GUN = 0xFF2060FF, BELT = 0xFFFF3030, REST = 0xFF40E050;
    /** Forced sway/turn-lag cycle rate, Hz. */
    public static final float STRESS_HZ = 0.4F;

    private static boolean on;

    private ClipCheck() {
    }

    @Override
    public float stressHz() {
        return on ? STRESS_HZ : 0;
    }

    @Override
    public int tint(Part part) {
        return !on ? NO_TINT : switch (part) {
            case GUN -> GUN;
            case BELT -> BELT;
            case REST -> REST;
        };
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
