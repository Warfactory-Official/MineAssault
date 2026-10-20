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
import com.wf.mineassault.grenade.Stun;
import com.wf.mineassault.guided.GuidedServer;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.Switching;
import com.wf.mineassault.gun.ModComponents;
import com.wf.mineassault.net.GunNet;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.net.ServerRules;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.stance.StanceRules;
import com.wf.wflib.MissileModels;
import com.wf.wflib.content.WFLibContent;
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
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.slf4j.Logger;

import com.wf.mineassault.round.PotionEffect;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Mod(MineAssault.MOD_ID)
public final class MineAssault {
    public static final String MOD_ID = "mineassault";
    /** Mod jar resource dir of jar packs. */
    public static final String JAR_PACKS = "mineassault_packs";
    private static final Logger LOG = LogUtils.getLogger();

    private static volatile Content content = Content.EMPTY;
    private static List<PackLoader.Provider> providers = List.of();

    public MineAssault(IEventBus modBus, ModContainer container, Dist dist) {
        Path dir = packsDir();
        PotionEffect.register();
        Stun.register();
        long t0 = System.nanoTime();
        providers = providers();
        content = PackLoader.load(providers, dir, ModList.get()::isLoaded);
        PackLoader.registerAmmo(content);
        PackLoader.requestWflib(content, MOD_ID);
        WFLibContent.spareBarrel(MOD_ID);
        log(content, t0);
        PoseSets.register(content.poseSets());
        modBus.addListener(RegisterEvent.class, e -> {
            if (e.getRegistryKey().equals(Registries.ITEM)) {
                WFLibContent.freeze();
                content = PackLoader.link(content);
            }
            ModContent.register(e, content);
        });
        modBus.addListener(PackHandshake::onRegisterPayloads);
        modBus.addListener(PackHandshake::onRegisterTasks);
        modBus.addListener(GunNet::onRegisterPayloads);
        modBus.addListener(com.wf.mineassault.net.GrenadeNet::onRegisterPayloads);
        modBus.addListener(ModContent::onModifyDefaultComponents);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(() -> {
            if (ModList.get().isLoaded("wfweight")) {
                WFWeightCompat.register();
            }
            Medical.bind();
            StanceRules.register();
            CoopReload.register();
            com.wf.mineassault.coop.CoopBarrel.register();
            ModContent.items().values().forEach(i -> {
                if (i instanceof com.wf.mineassault.item.PackArmorItem a) {
                    a.registerProfile();
                }
            });
        }));
        modBus.addListener(FMLLoadCompleteEvent.class,
                e -> e.enqueueWork(() -> {
                    PackLoader.checkWarheads(content, WarheadRegistry::exists);
                    PackLoader.checkLaunchers(content, MissilePresetRegistry::exists, WarheadRegistry::exists,
                            MissileModels::exists, BuiltInRegistries.ITEM::containsKey);
                }));
        ModComponents.REGISTER.register(modBus);
        ModContent.MATERIALS.register(modBus);
        ModEntities.REGISTER.register(modBus);
        NeoForge.EVENT_BUS.addListener(GunActions::onServerTick);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.grenade.GrenadeHandling::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.grenade.GrenadeHandling::onDeath);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.grenade.GrenadeHandling::onLogout);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.grenade.GrenadeHandling::onStartTracking);
        NeoForge.EVENT_BUS.addListener(Stun::onTick);
        NeoForge.EVENT_BUS.addListener(Stun::onJoin);
        NeoForge.EVENT_BUS.addListener(Switching::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(Switching::onRightClickItem);
        NeoForge.EVENT_BUS.addListener(Switching::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(Switching::onLeftClickBlock);
        NeoForge.EVENT_BUS.addListener(Switching::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(Switching::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(Switching::onAttack);
        NeoForge.EVENT_BUS.addListener(Switching::onLogout);
        NeoForge.EVENT_BUS.addListener(Switching::onServerStopped);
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
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.coop.CoopBarrel::onServerTick);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.coop.CoopBarrel::onServerStopped);
        NeoForge.EVENT_BUS.addListener(ServerHits::onDamage);
        NeoForge.EVENT_BUS.addListener(ServerHits::onServerTick);
        NeoForge.EVENT_BUS.addListener(DebugCommands::onRegister);
        NeoForge.EVENT_BUS.addListener(ContentReload::onAddReloadListeners);
        NeoForge.EVENT_BUS.addListener(com.wf.mineassault.anim.RigProbe::onServerTick);
        container.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
        if (dist.isClient()) {
            modBus.addListener(ClientPacks::onAddPackFinders);
            MineAssaultClient.init(modBus, container);
        }
    }

    /** Every mod file with a {@link #JAR_PACKS} dir, mod id order. */
    private static List<PackLoader.Provider> providers() {
        List<PackLoader.Provider> out = new ArrayList<>();
        for (IModFileInfo f : ModList.get().getModFiles()) {
            Path root = f.getFile().findResource(JAR_PACKS);
            if (!f.getMods().isEmpty() && Files.isDirectory(root)) {
                out.add(new PackLoader.Provider(f.getMods().getFirst().getModId(), root));
            }
        }
        out.sort(Comparator.comparing(PackLoader.Provider::mod));
        return List.copyOf(out);
    }

    /** Jar pack sources found at mod construction; mod files fixed until restart. */
    public static List<PackLoader.Provider> jarPacks() {
        return providers;
    }

    static void log(Content c, long t0) {
        LOG.info("Content packs ({} jar providers + {}): {} packs, {} calibres, {} rounds, {} magazines, {} guns,"
                        + " {} attachments, {} pose sets in {} ms", providers.size(), packsDir(), c.packs().size(),
                c.calibres().size(), c.rounds().size(), c.magazines().size(), c.guns().size(), c.attachments().size(),
                c.poseSets().size(), (System.nanoTime() - t0) / 1_000_000);
        for (ContentPack p : c.packs()) {
            LOG.info("  {} ({}{} {}): {} defs, sha256 {}", p.id(), p.origin(), p.mod().isEmpty() ? "" : " " + p.mod(),
                    p.source().getFileName(), p.defs().size(), p.sha256());
        }
    }

    public static Path packsDir() {
        return FMLPaths.GAMEDIR.get().resolve(MOD_ID).resolve("packs");
    }

    /** Installed packs; linked at item registration ({@link PackLoader#link}), replaced by {@link ContentReload}. */
    public static Content content() {
        return content;
    }

    static void content(Content c) {
        content = c;
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
