package com.wf.mineassault.grenade.debug;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.grenade.GrenadeHandling;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Collection;
import java.util.Locale;

/** Op test command (level 2): {@code grenade <targets> <command>}. */
public final class GrenadeCommands {
    private GrenadeCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
                .then(Commands.literal("grenade")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("command", StringArgumentType.word())
                                        .executes(c -> grenade(c.getSource(),
                                                EntityArgument.getPlayers(c, "targets"),
                                                StringArgumentType.getString(c, "command")))))));
    }

    /** {@code GrenadeNet.Command} payload as the targets sent it. */
    private static int grenade(CommandSourceStack src, Collection<ServerPlayer> ps, String command) {
        GrenadeHandling.Command c = GrenadeHandling.Command.valueOf(command.toUpperCase(Locale.ROOT));
        ps.forEach(p -> GrenadeHandling.command(p, c));
        src.sendSuccess(() -> Component.literal("grenade " + c + " x" + ps.size()), false);
        return ps.size();
    }
}
