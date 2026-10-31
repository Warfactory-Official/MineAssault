package com.wf.mineassault.attach;

import com.wf.wflib.core.api.WFLibContent;
import com.wf.mineassault.attach.gametest.AttachGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.gun.client.LocalGun;
import java.util.Optional;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.attach.debug.AttachCommands;
import com.wf.mineassault.pack.PackItems;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Set;

/** Attachments: items, fitting, sights, bipods, lights. */
public final class AttachSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "attach";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "wflib:magazine");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, AttachGameTest.class);
        if (GameTestSetup.active()) {
            WFLibContent.nvg(MineAssault.MOD_ID + " tests", "nvg_pvs14");
        }
        modBus.addListener(RegisterEvent.class, e -> e.register(Registries.ITEM, helper -> MineAssault.content()
                .attachments().values().forEach(d -> PackItems.put(helper, d.id(), new AttachmentItem(d)))));
        NeoForge.EVENT_BUS.addListener(AttachCommands::onRegister);
        modBus.addListener(AttachSystem::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("attach-15");
        r.playToServer(GunTune.TYPE, GunTune.CODEC, (t, ctx) -> PacketDistributor.sendToPlayer(
                (ServerPlayer) ctx.player(), new TuneResult(t.op(),
                        Optional.ofNullable(AttachServer.handle((ServerPlayer) ctx.player(), t)))));
        r.playToClient(TuneResult.TYPE, TuneResult.CODEC, (a, ctx) -> LocalGun.onTune(a));
    }
}
