package com.wf.mineassault.soldier;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.wf.wflib.soldier.api.SoldierControl;
import com.wf.wflib.soldier.api.Soldiers;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Locale;
import java.util.Random;

/** {@code /soldiers spawn <side> <count> [radius]}, {@code /soldiers clear}, {@code /soldiers profile [reset]}: bench and debug. */
final class SoldierCommands {
    private SoldierCommands() {
    }

    static void onRegister(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("soldiers").requires(s -> s.hasPermission(2))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("side", StringArgumentType.word())
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, Soldiers.CAP))
                                        .executes(c -> spawn(c.getSource(), StringArgumentType.getString(c, "side"),
                                                IntegerArgumentType.getInteger(c, "count"), 12))
                                        .then(Commands.argument("radius", IntegerArgumentType.integer(2, 64))
                                                .executes(c -> spawn(c.getSource(), StringArgumentType.getString(c, "side"),
                                                        IntegerArgumentType.getInteger(c, "count"),
                                                        IntegerArgumentType.getInteger(c, "radius")))))))
                .then(Commands.literal("clear").executes(c -> {
                    Soldiers.removeAll(c.getSource().getServer());
                    c.getSource().sendSuccess(() -> Component.literal("soldiers removed"), false);
                    return 1;
                }))
                .then(Commands.literal("profile")
                        .executes(c -> profile(c.getSource(), false))
                        .then(Commands.literal("reset").executes(c -> profile(c.getSource(), true)))));
    }

    private static int spawn(CommandSourceStack source, String sideName, int count, int radius) {
        SoldierSides.Side side;
        try {
            side = SoldierSides.Side.valueOf(sideName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("side is friendly or enemy"));
            return 0;
        }
        var spec = side.spec();
        if (spec == null) {
            source.sendFailure(Component.literal("no usable gun installed"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        Vec3 centre = source.getPosition();
        ServerPlayer owner = source.getEntity() instanceof ServerPlayer p ? p : null;
        Random rng = new Random();
        int made = 0;
        for (int i = 0; i < count * 6 && made < count; i++) {
            double x = centre.x + (rng.nextDouble() * 2 - 1) * radius, z = centre.z + (rng.nextDouble() * 2 - 1) * radius;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z));
            if (Math.abs(y - centre.y) > 6) continue;
            if (Soldiers.spawn(level, new Vec3(x, y, z), rng.nextFloat() * 360, spec, owner) != null) made++;
        }
        int total = made;
        source.sendSuccess(() -> Component.literal("spawned " + total + " " + sideName), false);
        return made;
    }

    private static int profile(CommandSourceStack source, boolean reset) {
        var report = SoldierControl.profile(reset);
        report.addProperty("server_tick_ms_avg", Math.round(source.getServer().getAverageTickTimeNanos() / 1e4) / 100.0);
        source.sendSuccess(() -> Component.literal(report.toString()), false);
        return 1;
    }
}
