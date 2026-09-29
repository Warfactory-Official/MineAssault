package com.wf.mineassault;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.client.ClientPacks;
import com.wf.mineassault.client.MineAssaultClient;
import com.wf.mineassault.compat.medical.Medical;
import com.wf.mineassault.compat.wfweight.WFWeightCompat;
import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.entity.ModEntities;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fx.ServerHits;
import com.wf.mineassault.guided.GuidedServer;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.ModComponents;
import com.wf.mineassault.net.GunNet;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.net.ServerRules;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.stance.StanceRules;
import com.wf.wflib.ammo.Ammo;
import com.wf.wflib.MissileModels;
import com.wf.wflib.item.MissilePresetRegistry;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.slf4j.Logger;

import com.wf.mineassault.round.PotionEffect;

import java.nio.file.Path;

@Mod(MineAssault.MOD_ID)
public final class MineAssault {
    public static final String MOD_ID = "mineassault";
    /** Jar resource dir of the built-in packs. */
    public static final String BUILTIN_PACKS = "mineassault_packs";
    private static final Logger LOG = LogUtils.getLogger();

    private static Content content = Content.EMPTY;

    public MineAssault(IEventBus modBus, ModContainer container, Dist dist) {
        Path dir = packsDir();
        PotionEffect.register();
        long t0 = System.nanoTime();
        content = PackLoader.load(container.getModInfo().getOwningFile().getFile().findResource(BUILTIN_PACKS), dir,
                ModList.get()::isLoaded);
        PackLoader.registerAmmo(content);
        LOG.info("Content packs (built-in + {}): {} packs, {} calibres, {} rounds, {} magazines, {} guns, {} attachments,"
                        + " {} pose sets in {} ms", dir, content.packs().size(), content.calibres().size(),
                content.rounds().size(), content.magazines().size(), content.guns().size(),
                content.attachments().size(), content.poseSets().size(), (System.nanoTime() - t0) / 1_000_000);
        for (ContentPack p : content.packs()) {
            LOG.info("  {} ({}{}): {} defs, sha256 {}", p.id(), p.builtin() ? "built-in " : "", p.source().getFileName(),
                    p.defs().size(), p.sha256());
        }
        PoseSets.register(content.poseSets());
        modBus.addListener(RegisterEvent.class, e -> {
            if (e.getRegistryKey().equals(Registries.ITEM)) {
                Ammo.freeze();
                content = PackLoader.link(content);
            }
            ModContent.register(e, content);
        });
        modBus.addListener(PackHandshake::onRegisterPayloads);
        modBus.addListener(PackHandshake::onRegisterTasks);
        modBus.addListener(GunNet::onRegisterPayloads);
        modBus.addListener(ModContent::onModifyDefaultComponents);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(() -> {
            if (ModList.get().isLoaded("wfweight")) {
                WFWeightCompat.register();
            }
            Medical.bind();
            StanceRules.register();
            CoopReload.register();
        }));
        modBus.addListener(FMLLoadCompleteEvent.class,
                e -> e.enqueueWork(() -> {
                    PackLoader.checkWarheads(content, WarheadRegistry::exists);
                    PackLoader.checkLaunchers(content, MissilePresetRegistry::exists, WarheadRegistry::exists,
                            MissileModels::exists, BuiltInRegistries.ITEM::containsKey);
                }));
        ModComponents.REGISTER.register(modBus);
        ModEntities.REGISTER.register(modBus);
        NeoForge.EVENT_BUS.addListener(GunActions::onServerTick);
        NeoForge.EVENT_BUS.addListener(StanceRules::onLevelTick);
        NeoForge.EVENT_BUS.addListener(ServerRules::onLogin);
        modBus.addListener(ServerRules::onConfig);
        NeoForge.EVENT_BUS.addListener(GunActions::onServerStopped);
        NeoForge.EVENT_BUS.addListener(ServerFire::onServerTick);
        NeoForge.EVENT_BUS.addListener(ServerFire::onLogout);
        NeoForge.EVENT_BUS.addListener(ServerFire::onServerStopped);
        NeoForge.EVENT_BUS.addListener(GuidedServer::onServerTick);
        NeoForge.EVENT_BUS.addListener(GuidedServer::onLogout);
        NeoForge.EVENT_BUS.addListener(GuidedServer::onServerStopped);
        NeoForge.EVENT_BUS.addListener(CoopReload::onDamage);
        NeoForge.EVENT_BUS.addListener(CoopReload::onServerTick);
        NeoForge.EVENT_BUS.addListener(CoopReload::onServerStopped);
        NeoForge.EVENT_BUS.addListener(ServerHits::onDamage);
        NeoForge.EVENT_BUS.addListener(ServerHits::onServerTick);
        NeoForge.EVENT_BUS.addListener(DebugCommands::onRegister);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.anim.RigProbe::onServerTick);
        container.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
        if (dist.isClient()) {
            modBus.addListener(ClientPacks::onAddPackFinders);
            MineAssaultClient.init(modBus, container);
        }
    }

    public static Path packsDir() {
        return FMLPaths.GAMEDIR.get().resolve(MOD_ID).resolve("packs");
    }

    /** Installed packs; fixed at item registration ({@link PackLoader#link}). */
    public static Content content() {
        return content;
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
