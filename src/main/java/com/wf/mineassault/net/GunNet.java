package com.wf.mineassault.net;

import com.wf.mineassault.attach.AttachServer;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.Magazines;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Optional;
import java.util.function.Consumer;

/** Gun play payloads. Client handlers injected: this class loads on the dedicated server. */
public final class GunNet {
    private static Consumer<ShotAck.Batch> onAck = a -> {
    };
    private static Consumer<GunActionResult> onActionResult = r -> {
    };
    private static Consumer<GunEvent> onEvent = e -> {
    };
    private static Consumer<GunSound> onSound = e -> {
    };
    private static Consumer<TuneResult> onTune = e -> {
    };
    private static Consumer<HitConfirm> onHit = e -> {
    };
    private static Consumer<ServerRules> onRules = e -> {
    };
    private static Consumer<BreathHoldState> onBreathHold = e -> {
    };
    private static Consumer<GuidedLock> onLock = e -> {
    };
    private static Consumer<SpreadKey> onSpreadKey = e -> {
    };

    private GunNet() {
    }

    public static void clientHandlers(Consumer<ShotAck.Batch> ack, Consumer<GunActionResult> actionResult,
                                      Consumer<GunEvent> event, Consumer<GunSound> sound,
                                      Consumer<TuneResult> tune, Consumer<HitConfirm> hit) {
        onAck = ack;
        onActionResult = actionResult;
        onEvent = event;
        onSound = sound;
        onTune = tune;
        onHit = hit;
    }

    public static void clientRules(Consumer<ServerRules> rules) {
        onRules = rules;
    }

    public static void clientBreathHoldHandler(Consumer<BreathHoldState> state) {
        onBreathHold = state;
    }

    public static void lockHandler(Consumer<GuidedLock> lock) {
        onLock = lock;
    }

    public static void spreadKeyHandler(Consumer<SpreadKey> key) {
        onSpreadKey = key;
    }

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("14");
        r.playToServer(GunCommand.TYPE, GunCommand.CODEC, (c, ctx) -> {
            ServerPlayer p = (ServerPlayer) ctx.player();
            PacketDistributor.sendToPlayer(p, new GunActionResult(c.kind(), GunActions.start(p, c.kind(), c.magSlot())));
        });
        r.playToServer(GunTune.TYPE, GunTune.CODEC, (t, ctx) -> PacketDistributor.sendToPlayer(
                (ServerPlayer) ctx.player(), new TuneResult(t.op(),
                        Optional.ofNullable(AttachServer.handle((ServerPlayer) ctx.player(), t)))));
        r.playToServer(FillMag.TYPE, FillMag.CODEC, (f, ctx) -> {
            if (f.mix().isPresent() && f.count() < 1) {
                return;
            }
            int n = Magazines.fillRequested(ctx.player(), f.preset());
            ctx.player().displayClientMessage(n < 0 ? Component.translatable("mineassault.load.refused")
                    : Component.translatable("mineassault.load.done", n), true);
        });
        r.playToServer(FireShot.TYPE, FireShot.CODEC, (f, ctx) -> ServerFire.handle((ServerPlayer) ctx.player(), f));
        r.playToServer(BreathHoldCommand.TYPE, BreathHoldCommand.CODEC,
                (command, ctx) -> ServerFire.breathHold((ServerPlayer) ctx.player(), command.pressed()));
        r.playToClient(ShotAck.Batch.TYPE, ShotAck.Batch.CODEC, (a, ctx) -> onAck.accept(a));
        r.playToClient(GunActionResult.TYPE, GunActionResult.CODEC, (a, ctx) -> onActionResult.accept(a));
        r.playToClient(GunEvent.TYPE, GunEvent.CODEC, (a, ctx) -> onEvent.accept(a));
        r.playToClient(GunSound.TYPE, GunSound.CODEC, (a, ctx) -> onSound.accept(a));
        r.playToClient(TuneResult.TYPE, TuneResult.CODEC, (a, ctx) -> onTune.accept(a));
        r.playToClient(HitConfirm.TYPE, HitConfirm.CODEC, (a, ctx) -> onHit.accept(a));
        r.playToClient(ServerRules.TYPE, ServerRules.CODEC, (a, ctx) -> onRules.accept(a));
        r.playToClient(BreathHoldState.TYPE, BreathHoldState.CODEC, (a, ctx) -> onBreathHold.accept(a));
        r.playToClient(GuidedLock.TYPE, GuidedLock.CODEC, (a, ctx) -> onLock.accept(a));
        r.playToClient(SpreadKey.TYPE, SpreadKey.CODEC, (a, ctx) -> onSpreadKey.accept(a));
    }
}
