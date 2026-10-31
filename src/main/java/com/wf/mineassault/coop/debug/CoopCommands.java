package com.wf.mineassault.coop.debug;

import com.wf.mineassault.MineAssault;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Op test command (level 2): {@code coop <assistant> <gunner> [barrel]} co-op reload / barrel probe action. */
public final class CoopCommands {
    private CoopCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
                .then(Commands.literal("coop")
                        .then(Commands.argument("assistant", EntityArgument.player())
                                .then(Commands.argument("gunner", EntityArgument.player())
                                        .executes(c -> coop(c.getSource(), EntityArgument.getPlayer(c, "assistant"),
                                                EntityArgument.getPlayer(c, "gunner"), com.wf.mineassault.coop.CoopReload.ACTION))
                                        .then(Commands.literal("barrel")
                                                .executes(c -> coop(c.getSource(), EntityArgument.getPlayer(c, "assistant"),
                                                        EntityArgument.getPlayer(c, "gunner"),
                                                        com.wf.mineassault.coop.CoopBarrel.ACTION)))))));
    }

    /** Assistant starts a co-op probe action (reload / barrel change) on the gunner, as from the probe UI. */
    private static int coop(CommandSourceStack src, ServerPlayer assistant, ServerPlayer gunner,
                            net.minecraft.resources.ResourceLocation action) {
        com.wf.wflib.probe.api.ProbeActions.performEntity(assistant, gunner, action, 0);
        boolean started = com.wf.wflib.probe.api.ProbeJobs.busy(assistant);
        src.sendSuccess(() -> Component.literal("coop " + (started ? "started" : "refused")), false);
        return started ? 1 : 0;
    }
}
