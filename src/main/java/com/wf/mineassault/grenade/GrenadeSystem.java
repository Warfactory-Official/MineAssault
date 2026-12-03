package com.wf.mineassault.grenade;

import com.wf.mineassault.grenade.gametest.GrenadeGameTest;
import com.wf.mineassault.grenade.gametest.EffectGameTest;
import com.wf.mineassault.gun.CommandBudget;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.grenade.client.LocalGrenade;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import com.norwood.ahf.hook.AhfHooks;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.grenade.client.GrenadeClient;
import com.wf.mineassault.grenade.debug.GrenadeCommands;
import com.wf.mineassault.pack.PackItems;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Set;

/** Hand grenades: items, throw handling, flashbang stun, third-person throw poses. */
public final class GrenadeSystem implements MineAssaultSystem {
    /** Client sends <= 1 / tick. */
    private static final CommandBudget COMMANDS = new CommandBudget(2, 20);

    @Override
    public String id() {
        return "grenade";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "anim", "fx", "view");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, EffectGameTest.class, GrenadeGameTest.class);
        Stun.register();
        PoseSets.EXTRA.register(GrenadePoses.SET, 0, new PoseSets.Extra(GrenadePoses.SET, GrenadePoses::poseSet));
        AhfHooks.addGunAimProgress(1, GrenadePoses::aim);
        GrenadeContent.COMPONENTS.register(modBus);
        modBus.addListener(RegisterEvent.class, e -> e.register(Registries.ITEM, helper -> MineAssault.content()
                .grenades().values().forEach(d -> PackItems.put(helper, d.id(), new GrenadeItem(d)))));
        modBus.addListener(GrenadeSystem::onRegisterPayloads);
        NeoForge.EVENT_BUS.addListener(GrenadeHandling::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(GrenadeHandling::onDeath);
        NeoForge.EVENT_BUS.addListener(GrenadeHandling::onToss);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, GrenadeHandling::onLogout);
        NeoForge.EVENT_BUS.addListener(GrenadeHandling::onStartTracking);
        NeoForge.EVENT_BUS.addListener(Stun::onTick);
        NeoForge.EVENT_BUS.addListener(Stun::onJoin);
        NeoForge.EVENT_BUS.addListener(GrenadeCommands::onRegister);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("grenade-2");
        r.playToServer(GrenadePayloads.Command.TYPE, GrenadePayloads.Command.CODEC, (c, ctx) -> {
            ServerPlayer p = (ServerPlayer) ctx.player();
            if (COMMANDS.take(p)) {
                GrenadeHandling.command(p, c.command());
            }
        });
        r.playToClient(GrenadePayloads.Sync.TYPE, GrenadePayloads.Sync.CODEC, (s, ctx) -> LocalGrenade.onSync(s));
        r.playToClient(GrenadePayloads.Body.TYPE, GrenadePayloads.Body.CODEC, (b, ctx) -> GrenadeClient.onBody(b));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        GrenadeClient.register(modBus);
    }
}
