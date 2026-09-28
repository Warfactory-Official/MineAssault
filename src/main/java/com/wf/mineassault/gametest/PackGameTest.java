package com.wf.mineassault.gametest;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.ModContent;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Run;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.item.RoundItem;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.net.ShotAck;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.kinetic.KineticPresetRegistry;
import com.wf.wflib.round.Rounds;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** Needs {@code src/test/packs} staged into the gametest run (stageGameTestPacks). */
@GameTestHolder(MineAssault.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PackGameTest {
    static final ResourceLocation R556 = ResourceLocation.parse("matest:r556");
    static final ResourceLocation RIFLE = ResourceLocation.parse("matestg:rifle");
    private static final Logger LOG = LogUtils.getLogger();
    static final String BUILTIN = "matest.builtin";
    static final ResourceLocation PISTOL9 = ResourceLocation.parse("matestb:pistol9");
    static final ResourceLocation R9 = ResourceLocation.parse("matestb:r9");

    private PackGameTest() {
    }

    static Content testContent(GameTestHelper h) {
        Content c = MineAssault.content();
        h.assertTrue(c.guns().containsKey(RIFLE) && c.rounds().containsKey(R556), "test packs not loaded");
        return c;
    }

    @GameTest(template = "empty")
    public static void itemsRegisteredPerDef(GameTestHelper h) {
        Content c = testContent(h);
        c.rounds().forEach((id, d) -> check(h, id, i -> i instanceof RoundItem r && r.def() == d));
        c.magazines().forEach((id, d) -> check(h, id, i -> i instanceof MagazineItem m && m.def() == d));
        c.guns().forEach((id, d) -> check(h, id, i -> i instanceof GunItem g && g.def() == d));
        c.attachments().forEach((id, d) -> check(h, id, i -> i instanceof AttachmentItem a && a.def() == d));
        long test = BuiltInRegistries.ITEM.keySet().stream()
                .filter(k -> k.getNamespace().equals("matest") || k.getNamespace().equals("matestg")).count();
        h.assertTrue(test == 26, "matest items registered: " + test + " != 26");
        h.assertTrue(BuiltInRegistries.ITEM.get(RIFLE).getDescriptionId().equals("item.matestg.rifle"),
                "description id");
        h.assertTrue(BuiltInRegistries.ITEM.get(R556).getDefaultMaxStackSize() == 64, "round stack size");
        h.assertTrue(BuiltInRegistries.ITEM.get(RIFLE).getDefaultMaxStackSize() == 1, "gun stack size");
        h.succeed();
    }

    private static void check(GameTestHelper h, ResourceLocation id, Predicate<Item> ok) {
        h.assertTrue(BuiltInRegistries.ITEM.containsKey(id), id + " not registered");
        h.assertTrue(ok.test(BuiltInRegistries.ITEM.get(id)), id + " wrong item type or def");
        h.assertTrue(ModContent.items().get(id) == BuiltInRegistries.ITEM.get(id), id + " index");
    }

    @GameTest(template = "empty")
    public static void creativeTabPerPack(GameTestHelper h) {
        Content c = testContent(h);
        for (ContentPack p : c.packs()) {
            boolean has = BuiltInRegistries.CREATIVE_MODE_TAB.containsKey(ModContent.tabId(p));
            h.assertTrue(has == !p.defs().isEmpty(), p.id() + ": tab " + has + ", defs " + p.defs().size());
            if (!has) {
                continue;
            }
            CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.get(ModContent.tabId(p));
            tab.buildContents(new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false,
                    h.getLevel().registryAccess()));
            h.assertTrue(tab.getDisplayItems().size() == p.defs().size(),
                    p.id() + " tab shows " + tab.getDisplayItems().size() + " != " + p.defs().size());
        }
        h.succeed();
    }

    /** Listener + payload wiring; the client half (reply, pack finder, hint mixin) needs a real client. */
    @GameTest(template = "empty")
    public static void handshakeWired(GameTestHelper h) {
        Content c = testContent(h);
        RegisterConfigurationTasksEvent e = new RegisterConfigurationTasksEvent(null);
        ModList.get().getModContainerById(MineAssault.MOD_ID).orElseThrow().getEventBus().post(e);
        List<ConfigurationTask> tasks = e.getConfigurationTasks().stream()
                .filter(t -> t.type().equals(PackHandshake.TASK)).toList();
        h.assertTrue(tasks.size() == 1, "pack task registered " + tasks.size() + "x");
        List<CustomPacketPayload> sent = new ArrayList<>();
        ((ICustomConfigurationTask) tasks.getFirst()).run(sent::add);
        h.assertTrue(sent.equals(List.of(new PackHandshake.ServerPacks(c.packs().stream()
                .map(PackHandshake.Entry::of).toList()))), "task sends local packs: " + sent);
        h.assertTrue(NetworkRegistry.getCodec(PackHandshake.ServerPacks.TYPE.id(), ConnectionProtocol.CONFIGURATION,
                PacketFlow.CLIENTBOUND) != null, "server_packs payload registered");
        h.assertTrue(NetworkRegistry.getCodec(PackHandshake.ClientPacks.TYPE.id(), ConnectionProtocol.CONFIGURATION,
                PacketFlow.SERVERBOUND) != null, "client_packs payload registered");
        h.succeed();
    }

    /** {@code src/gametest/builtin} = gametest mod model only: read from the mod file, never the packs dir. */
    @GameTest(template = "empty")
    public static void builtInPackFromTheModFile(GameTestHelper h) {
        Content c = testContent(h);
        List<String> ids = c.packs().stream().map(ContentPack::id).toList();
        ContentPack b = c.packs().stream().filter(p -> p.id().equals(BUILTIN)).findFirst().orElse(null);
        h.assertTrue(b != null && b.builtin() && !b.zip(), "built-in test pack: " + b);
        Path root = ModList.get().getModFileById(MineAssault.MOD_ID).getFile().findResource(MineAssault.BUILTIN_PACKS);
        h.assertTrue(b.source().getFileSystem() == root.getFileSystem() && b.source().startsWith(root),
                "source " + b.source() + " not under the mod file's " + root);
        h.assertTrue(!Files.exists(MineAssault.packsDir().resolve("matest_builtin")), "staged into the packs dir");
        h.assertTrue(ids.indexOf(BUILTIN) < ids.indexOf("matest.base"), "built-ins first: " + ids);
        h.assertTrue(c.packs().stream().filter(p -> !p.builtin()).allMatch(p -> p.source().startsWith(
                MineAssault.packsDir())), "external packs from the packs dir");
        h.assertTrue(c.guns().containsKey(PISTOL9) && BuiltInRegistries.ITEM.get(PISTOL9) instanceof GunItem,
                "built-in gun registered");
        h.assertTrue(PackHandshake.Entry.of(b).equals(new PackHandshake.Entry(BUILTIN, b.sha256(), true))
                && b.sha256().length() == 64, "handshake entry " + PackHandshake.Entry.of(b));
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void builtInGunFires(GameTestHelper h) {
        FireGameTest.Shooter s = FireGameTest.shooter(h, PISTOL9);
        Holder<Item> r9 = GunGameTest.item(R9.toString());
        s.set(s.state().withMag(Optional.of(new MagRef(GunGameTest.item("matestb:mag9"),
                new MagContents(List.of(new Run(r9, 2)), 1)))).withChamber(Optional.of(r9), Bolt.READY));
        List<ServerFire.Verdict> v = s.fire(0, 100, FireGameTest.aim(0));
        h.assertTrue(v.equals(List.of(ServerFire.Verdict.FIRED)), "verdict " + v);
        List<ShotAck> acks = s.acks();
        h.assertTrue(acks.size() == 1 && acks.getFirst().accepted(), "ack " + acks);
        h.assertTrue(R9.equals(Rounds.preset(h.getLevel(), acks.getFirst().roundKeys()[0]).id()), "built-in round");
        h.assertTrue(s.left() == 2, "rounds left " + s.left());
        FireGameTest.cleanUp(h, s);
        h.succeed();
    }

    /**
     * Every built-in gun (test pack alone; + the shipped bundle when built with it): chamber + full feed of a round of
     * its first calibre, one shot => FIRED + accepted ack.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everyBuiltInGunFires(GameTestHelper h) {
        Content c = testContent(h);
        List<String> bad = new ArrayList<>();
        int fired = 0;
        for (ContentPack pack : c.packs()) {
            if (!pack.builtin()) {
                continue;
            }
            for (ResourceLocation id : pack.defs()) {
                GunDef g = c.guns().get(id);
                if (g == null) {
                    continue;
                }
                ResourceLocation cal = g.feed() instanceof GunDef.Feed.Internal in ? in.calibres().getFirst()
                        : c.magazines().get(g.magazines().getFirst()).calibre();
                RoundDef rd = c.rounds().values().stream().filter(r -> r.calibre().equals(cal))
                        .min(Comparator.comparing(r -> !r.id().getNamespace().equals(id.getNamespace())))
                        .orElse(null);
                if (rd == null) {
                    bad.add(id + ": no round of " + cal);
                    continue;
                }
                Holder<Item> r = GunGameTest.item(rd.id().toString());
                FireGameTest.Shooter s = FireGameTest.shooter(h, id);
                try {
                    GunState st = s.state().withChamber(Optional.of(r), Bolt.READY);
                    if (g.feed() instanceof GunDef.Feed.Internal in) {
                        st = st.withInternal(GunGameTest.runs(1, r, in.capacity()));
                    } else {
                        MagazineDef m = c.magazines().get(g.magazines().getFirst());
                        st = st.withMag(Optional.of(new MagRef(GunGameTest.item(m.id().toString()),
                                GunGameTest.runs(1, r, m.capacity()))));
                    }
                    s.set(st);
                    List<ServerFire.Verdict> v = s.fire(0, 100, FireGameTest.aim(0));
                    List<ShotAck> acks = s.acks();
                    if (!v.equals(List.of(ServerFire.Verdict.FIRED)) || acks.size() != 1 || !acks.getFirst().accepted()) {
                        bad.add(id + ": " + v + " " + acks);
                    } else {
                        fired++;
                    }
                } finally {
                    FireGameTest.cleanUp(h, s);
                }
            }
        }
        LOG.info("everyBuiltInGunFires: {} built-in guns fired", fired);
        h.assertTrue(bad.isEmpty(), bad.size() + " failed: " + bad.subList(0, Math.min(5, bad.size())));
        h.assertTrue(fired > 0 && c.guns().containsKey(PISTOL9), "fired " + fired);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void presetPerRound(GameTestHelper h) {
        Content c = testContent(h);
        for (RoundDef r : c.rounds().values()) {
            KineticPreset p = KineticPresetRegistry.get(r.id());
            h.assertTrue(p != null, r.id() + " has no WFLib preset");
            h.assertTrue(Math.abs(p.muzzleSpeed() - r.speed() / 20f) < 1e-4, r.id() + " speed");
            h.assertTrue(Math.abs(p.caliberMm() - r.caliberMm()) < 1e-4, r.id() + " caliber");
        }
        h.succeed();
    }

    /**
     * Pack formula: 0.5 * 0.004 kg * (900 m/s)^2 / 1000 * 5 HP/kJ = 8.1 HP. Fired down from inside the barrier-encased
     * arena. Start on the target's 0.3-inflated face => WFLib sweep misses it; start 0.6 above.
     */
    @GameTest(template = "empty")
    public static void roundDamageFollowsPackFormula(GameTestHelper h) {
        testContent(h);
        Pig pig = h.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 2, 1.5));
        KineticPreset p = KineticPresetRegistry.get(R556);
        h.runAfterDelay(2, () -> {
            float before = pig.getHealth();
            Vec3 at = pig.getBoundingBox().getCenter();
            Rounds.launch(h.getLevel(), p, new Vec3(at.x, pig.getBoundingBox().maxY + 0.6, at.z),
                    new Vec3(0, -p.muzzleSpeed(), 0), null, null);
            h.runAfterDelay(3, () -> {
                float dmg = before - pig.getHealth();
                h.assertTrue(Math.abs(dmg - 8.1f) < 1e-3, "damage " + dmg + " != 8.1");
                h.succeed();
            });
        });
    }
}
