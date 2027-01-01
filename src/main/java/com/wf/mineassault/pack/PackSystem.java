package com.wf.mineassault.pack;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.client.ClientContent;
import com.wf.mineassault.pack.client.PackClient;
import com.wf.mineassault.pack.debug.ArmorGallery;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.pack.gametest.CarrierGameTest;
import com.wf.mineassault.pack.gametest.MaskGameTest;
import com.wf.mineassault.pack.gametest.SspGameTest;
import com.wf.mineassault.pack.gametest.SuitFamilyGameTest;
import com.wf.mineassault.pack.gametest.SuitGameTest;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.wflib.core.api.WFLibContent;
import com.wf.wflib.core.api.WFSystems;
import com.wf.wflib.missile.api.MissileModels;
import com.wf.wflib.missile.api.MissilePresets;
import com.wf.wflib.warhead.api.Warheads;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.slf4j.Logger;

import java.util.Set;

/** Content packs: load at construction (before every other system's {@code register}), items index, tabs, config. */
public final class PackSystem implements MineAssaultSystem {
    private static final Logger LOG = LogUtils.getLogger();

    @Override
    public String id() {
        return "pack";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("wflib:armor", "wflib:backpack", "wflib:barrel", "wflib:packs", "wflib:sight", "wflib:skin");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, PackGameTest.class, CarrierGameTest.class, MaskGameTest.class, SspGameTest.class, SuitFamilyGameTest.class, SuitGameTest.class);
        long t0 = System.nanoTime();
        MineAssault.packs().reconciler().set(MineAssault.MOD_ID, ClientContent::sync);
        Content content = MineAssault.packs().scan(packs -> PackLoader.load(packs, ModList.get()::isLoaded,
                PackSystem::systemOn));
        MineAssault.content(content);
        PackLoader.registerAmmo(content);
        PackLoader.requestWflib(content, MineAssault.MOD_ID);
        WFLibContent.spareBarrel(MineAssault.MOD_ID);
        log(content, t0);
        modBus.addListener(RegisterEvent.class, e -> {
            if (e.getRegistryKey().equals(Registries.ITEM)) {
                WFLibContent.freeze();
                MineAssault.content(PackLoader.link(MineAssault.content()));
            }
            PackItems.register(e, MineAssault.content());
        });
        modBus.addListener(PackSystem::onRegisterPayloads);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(() -> PackItems.items().values().forEach(i -> {
            if (i instanceof PackArmorItem a) {
                a.registerProfile();
            } else if (i instanceof PackInsertItem a) {
                a.registerProfile();
            } else if (i instanceof PackCarrierItem a) {
                a.registerProfile();
            }
        })));
        modBus.addListener(FMLLoadCompleteEvent.class, e -> e.enqueueWork(() -> {
            Content c = MineAssault.content();
            PackLoader.checkWarheads(c, Warheads::exists);
            PackLoader.checkLaunchers(c, MissilePresets::exists, Warheads::exists, MissileModels::exists,
                    BuiltInRegistries.ITEM::containsKey);
        }));
        PackItems.MATERIALS.register(modBus);
        NeoForge.EVENT_BUS.addListener(ServerRules::onLogin);
        NeoForge.EVENT_BUS.addListener(ArmorFeatures::onEntityTick);
        NeoForge.EVENT_BUS.addListener(ArmorFeatures::onIncomingDamage);
        NeoForge.EVENT_BUS.addListener(ArmorFeatures::onEquipmentChange);
        modBus.addListener(ServerRules::onConfig);
        NeoForge.EVENT_BUS.addListener(ContentReload::onAddReloadListeners);
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, e -> e.getDispatcher().register(
                Commands.literal(MineAssault.MOD_ID).requires(s -> s.hasPermission(2)).then(ArmorGallery.node())));
        container.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC, "mineassault/server.toml");
        if (FMLEnvironment.dist.isClient()) {
            container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC, "mineassault/client.toml");
        }
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("pack-7")
                .playToClient(ServerRules.TYPE, ServerRules.CODEC, (r, ctx) -> NeoForge.EVENT_BUS.post(r.event()));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        PackClient.register(modBus);
    }

    static boolean systemOn(String system) {
        return WFSystems.enabled(MineAssault.MOD_ID + ":" + system);
    }

    static void log(Content c, long t0) {
        LOG.info("Content packs ({} jar providers + {}): {} packs, {} calibres, {} rounds, {} magazines, {} guns,"
                        + " {} attachments, {} pose sets in {} ms", MineAssault.packs().providers().size(), MineAssault.packs().packsDir(),
                c.packs().size(), c.calibres().size(), c.rounds().size(), c.magazines().size(), c.guns().size(),
                c.attachments().size(), c.poseSets().size(), (System.nanoTime() - t0) / 1_000_000);
        for (ContentPack p : c.packs()) {
            LOG.info("  {} ({}{} {}): {} defs, sha256 {}", p.id(), p.origin(), p.mod().isEmpty() ? "" : " " + p.mod(),
                    p.source().getFileName(), p.defs().size(), p.sha256());
        }
    }
}
