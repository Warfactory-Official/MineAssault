package com.wf.mineassault;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.attach.AttachServer;
import com.wf.mineassault.attach.Fit;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.GunTune;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.round.Round;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.kinetic.KineticPresetRegistry;
import com.wf.wflib.round.Rounds;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Op test commands (level 2): drive another player's gun + stance from the server (harness bots have no client).
 * {@code shoot <shooter> <round> <count> [shots]}: {@code shots} shots of {@code count} rounds along the look, one tick,
 * full fire FX (sounds, trackers' {@code GunEvent}). {@code coop <assistant> <gunner>}: co-op reload probe action.
 */
public final class DebugCommands {
    private DebugCommands() {
    }

    public static void onRegister(RegisterCommandsEvent e) {
        register(e.getDispatcher());
    }

    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2)).then(ArmorGallery.node()));
        d.register(Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2))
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
                                                                IntegerArgumentType.getInteger(c, "shots"))))))))
                .then(Commands.literal("stance")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("posture", StringArgumentType.word())
                                        .then(Commands.argument("lean", FloatArgumentType.floatArg(-1, 1))
                                                .then(Commands.argument("ads", BoolArgumentType.bool())
                                                        .executes(c -> stance(c.getSource(),
                                                                EntityArgument.getPlayers(c, "targets"),
                                                                StringArgumentType.getString(c, "posture"),
                                                                FloatArgumentType.getFloat(c, "lean"),
                                                                BoolArgumentType.getBool(c, "ads"), 0))
                                                        .then(Commands.argument("level", IntegerArgumentType.integer(-2, 1))
                                                                .executes(c -> stance(c.getSource(),
                                                                        EntityArgument.getPlayers(c, "targets"),
                                                                        StringArgumentType.getString(c, "posture"),
                                                                        FloatArgumentType.getFloat(c, "lean"),
                                                                        BoolArgumentType.getBool(c, "ads"),
                                                                        IntegerArgumentType.getInteger(c, "level")))))))))
                .then(Commands.literal("downed")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("downed", BoolArgumentType.bool())
                                        .executes(c -> downed(c.getSource(), EntityArgument.getPlayers(c, "targets"),
                                                BoolArgumentType.getBool(c, "downed"))))))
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
                                                                        IntegerArgumentType.getInteger(c, "b")))))))))
                .then(Commands.literal("coop")
                        .then(Commands.argument("assistant", EntityArgument.player())
                                .then(Commands.argument("gunner", EntityArgument.player())
                                        .executes(c -> coop(c.getSource(), EntityArgument.getPlayer(c, "assistant"),
                                                EntityArgument.getPlayer(c, "gunner"), com.wf.mineassault.coop.CoopReload.ACTION))
                                        .then(Commands.literal("barrel")
                                                .executes(c -> coop(c.getSource(), EntityArgument.getPlayer(c, "assistant"),
                                                        EntityArgument.getPlayer(c, "gunner"),
                                                        com.wf.mineassault.coop.CoopBarrel.ACTION))))))
                .then(Commands.literal("action")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .executes(c -> action(c.getSource(),
                                                EntityArgument.getPlayers(c, "targets"),
                                                StringArgumentType.getString(c, "kind"))))))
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

    private static int shoot(CommandSourceStack src, ServerPlayer p, ResourceLocation round, int count, int shots) {
        KineticPreset preset = KineticPresetRegistry.get(round);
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

    private static int stance(CommandSourceStack src, Collection<ServerPlayer> ps, String posture, float lean,
                              boolean ads, int level) {
        Posture pos = Posture.valueOf(posture.toUpperCase(Locale.ROOT));
        int ok = 0;
        for (ServerPlayer p : ps) {
            if (AhfStance.request(p, StanceRequest.STAND.withPosture(pos).withLevel(level).withLean(lean).withAds(ads, 0, 0))) {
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

    /** {@code GunTune} as the target sent it; path {@code sight/sight}, {@code -} = empty. */
    private static int tune(CommandSourceStack src, ServerPlayer p, String op, String path, int a, int b) {
        List<Slot> slots = path.equals("-") ? List.of() : Arrays.stream(path.split("/"))
                .map(k -> Slot.valueOf(k.toUpperCase(Locale.ROOT))).toList();
        Fit.Refusal r = AttachServer.handle(p, new GunTune(GunTune.Op.valueOf(op.toUpperCase(Locale.ROOT)), slots, a,
                b));
        src.sendSuccess(() -> Component.literal("tune " + (r == null ? "ok" : r)), false);
        return r == null ? 1 : 0;
    }

    /** Assistant starts a co-op probe action (reload / barrel change) on the gunner, as from the probe UI. */
    private static int coop(CommandSourceStack src, ServerPlayer assistant, ServerPlayer gunner,
                            net.minecraft.resources.ResourceLocation action) {
        com.wf.wflib.probe.ProbeActions.performEntity(assistant, gunner, action, 0);
        boolean started = com.wf.wflib.probe.ProbeJobs.busy(assistant);
        src.sendSuccess(() -> Component.literal("coop " + (started ? "started" : "refused")), false);
        return started ? 1 : 0;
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
