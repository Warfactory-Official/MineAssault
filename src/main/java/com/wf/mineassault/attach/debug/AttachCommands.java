package com.wf.mineassault.attach.debug;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.AttachServer;
import com.wf.mineassault.attach.Fit;
import com.wf.mineassault.attach.GunTune;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Op test command (level 2): {@code tune <target> <op> <path> <a> <b>}. */
public final class AttachCommands {
    private AttachCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
                .then(Commands.literal("tune")
                        .then(Commands.argument("target", EntityArgument.player())
                                .then(Commands.argument("op", StringArgumentType.word())
                                        .then(Commands.argument("path", StringArgumentType.string())
                                                .then(Commands.argument("a", IntegerArgumentType.integer())
                                                        .then(Commands.argument("b", IntegerArgumentType.integer())
                                                                .executes(c -> tune(c.getSource(),
                                                                        EntityArgument.getPlayer(c, "target"),
                                                                        StringArgumentType.getString(c, "op"),
                                                                        StringArgumentType.getString(c, "path"),
                                                                        IntegerArgumentType.getInteger(c, "a"),
                                                                        IntegerArgumentType.getInteger(c, "b"))))))))));
    }

    /** {@code GunTune} as the target sent it; path {@code sight/sight}, {@code -} = empty. */
    private static int tune(CommandSourceStack src, ServerPlayer p, String op, String path, int a, int b) {
        List<Slot> slots = path.equals("-") ? List.of() : Arrays.stream(path.split("/"))
                .map(Slot::new).toList();
        Fit.Refusal r = AttachServer.handle(p, new GunTune(GunTune.Op.valueOf(op.toUpperCase(Locale.ROOT)), slots, a,
                b));
        src.sendSuccess(() -> Component.literal("tune " + (r == null ? "ok" : r)), false);
        return r == null ? 1 : 0;
    }
}
