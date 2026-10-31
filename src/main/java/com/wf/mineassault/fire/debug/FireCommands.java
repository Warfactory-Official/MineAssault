package com.wf.mineassault.fire.debug;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.Round;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Op test command (level 2), harness bots have no client: {@code shoot <shooter> <round> <count> [shots]} =
 * {@code shots} shots of {@code count} rounds along the look, one tick, full fire FX (sounds, trackers'
 * {@code GunEvent}).
 */
public final class FireCommands {
    private FireCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
                .then(Commands.literal("shoot")
                        .then(Commands.argument("shooter", EntityArgument.player())
                                .then(Commands.argument("round", ResourceLocationArgument.id())
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                                .executes(c -> shoot(c.getSource(),
                                                        EntityArgument.getPlayer(c, "shooter"),
                                                        ResourceLocationArgument.getId(c, "round"),
                                                        IntegerArgumentType.getInteger(c, "count"), 1))
                                                .then(Commands.argument("shots", IntegerArgumentType.integer(1, 16))
                                                        .executes(c -> shoot(c.getSource(),
                                                                EntityArgument.getPlayer(c, "shooter"),
                                                                ResourceLocationArgument.getId(c, "round"),
                                                                IntegerArgumentType.getInteger(c, "count"),
                                                                IntegerArgumentType.getInteger(c, "shots")))))))));
    }

    private static int shoot(CommandSourceStack src, ServerPlayer p, ResourceLocation round, int count, int shots) {
        KineticPreset preset = KineticPresets.get(round);
        if (preset == null) {
            src.sendFailure(Component.literal("no round preset " + round));
            return 0;
        }
        Vec3 eye = p.getEyePosition();
        Vec3 v = p.getLookAngle().scale(preset.muzzleSpeed());
        Round def = Round.orNull(round);
        for (int k = 0; k < shots; k++) {
            for (int i = 0; i < count; i++) {
                Rounds.launch(p.serverLevel(), preset, eye, v, p, null, 1.0F, 0, Rounds.NO_SEQ);
            }
            if (p.getMainHandItem().getItem() instanceof GunItem g && def != null) {
                ServerGunFx.fired(p, g.def(), Guns.state(p.getMainHandItem()), false, def);
            }
        }
        src.sendSuccess(() -> Component.literal("shot " + shots + " x " + count), false);
        return count * shots;
    }
}
