package com.wf.mineassault.stance.debug;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.MineAssault;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Collection;
import java.util.Locale;

/** Op test commands (level 2), harness bots have no client: {@code stance <targets> <posture> <lean> <ads> [level] [side]}, {@code downed <targets> <bool>}. */
public final class StanceCommands {
    private StanceCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
                .then(Commands.literal("stance")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("posture", StringArgumentType.word())
                                        .then(Commands.argument("lean", FloatArgumentType.floatArg(-1, 1))
                                                .then(Commands.argument("ads", BoolArgumentType.bool())
                                                        .executes(c -> stance(c.getSource(),
                                                                EntityArgument.getPlayers(c, "targets"),
                                                                StringArgumentType.getString(c, "posture"),
                                                                FloatArgumentType.getFloat(c, "lean"),
                                                                BoolArgumentType.getBool(c, "ads"), 0, 0))
                                                        .then(Commands.argument("level", IntegerArgumentType.integer(-2, 1))
                                                                .executes(c -> stance(c.getSource(),
                                                                        EntityArgument.getPlayers(c, "targets"),
                                                                        StringArgumentType.getString(c, "posture"),
                                                                        FloatArgumentType.getFloat(c, "lean"),
                                                                        BoolArgumentType.getBool(c, "ads"),
                                                                        IntegerArgumentType.getInteger(c, "level"), 0))
                                                                .then(Commands.argument("side", IntegerArgumentType.integer(-1, 1))
                                                                        .executes(c -> stance(c.getSource(),
                                                                                EntityArgument.getPlayers(c, "targets"),
                                                                                StringArgumentType.getString(c, "posture"),
                                                                                FloatArgumentType.getFloat(c, "lean"),
                                                                                BoolArgumentType.getBool(c, "ads"),
                                                                                IntegerArgumentType.getInteger(c, "level"),
                                                                                IntegerArgumentType.getInteger(c, "side"))))))))))
                .then(Commands.literal("downed")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("downed", BoolArgumentType.bool())
                                        .executes(c -> downed(c.getSource(), EntityArgument.getPlayers(c, "targets"),
                                                BoolArgumentType.getBool(c, "downed")))))));
    }

    private static int stance(CommandSourceStack src, Collection<ServerPlayer> ps, String posture, float lean,
                              boolean ads, int level, int side) {
        Posture pos = Posture.valueOf(posture.toUpperCase(Locale.ROOT));
        int ok = 0;
        for (ServerPlayer p : ps) {
            if (AhfStance.request(p, StanceRequest.STAND.withPosture(pos).withLevel(level).withSide(side).withLean(lean).withAds(ads, 0, 0))) {
                ok++;
            }
        }
        int n = ok;
        src.sendSuccess(() -> Component.literal("stance " + n + "/" + ps.size()), false);
        return ok;
    }

    private static int downed(CommandSourceStack src, Collection<ServerPlayer> ps, boolean downed) {
        ps.forEach(p -> AhfStance.setDowned(p, downed));
        src.sendSuccess(() -> Component.literal("downed " + downed + " x" + ps.size()), false);
        return ps.size();
    }
}
