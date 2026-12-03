package com.wf.mineassault.gun.debug;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunActions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Collection;
import java.util.Locale;

/**
 * Op test commands (level 2): {@code action <targets> <kind>} starts a gun action as the targets would;
 * {@link GunVerify}.
 */
public final class GunCommands {
    private GunCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        var root = Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2));
        if (GunVerify.ENABLED) {
            root.then(GunVerify.node());
        }
        e.getDispatcher().register(root
                .then(Commands.literal("action")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .executes(c -> action(c.getSource(),
                                                EntityArgument.getPlayers(c, "targets"),
                                                StringArgumentType.getString(c, "kind")))))));
    }

    private static int action(CommandSourceStack src, Collection<ServerPlayer> ps, String kind) {
        GunActions.Kind k = GunActions.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
        int ok = 0;
        for (ServerPlayer p : ps) {
            GunActions.Result r = GunActions.start(p, k, -1);
            if (r == GunActions.Result.STARTED || r == GunActions.Result.DONE) {
                ok++;
            }
        }
        int n = ok;
        src.sendSuccess(() -> Component.literal("action " + n + "/" + ps.size()), false);
        return ok;
    }
}
