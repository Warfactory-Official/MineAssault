package com.wf.mineassault.pack.gametest;

import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.ShotAck;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.gametest.GunGameTest;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackArmorItem;
import com.wf.mineassault.pack.PackCarrierItem;
import com.wf.mineassault.pack.PackFilterItem;
import com.wf.mineassault.pack.PackMaskItem;
import com.wf.mineassault.pack.PackInsertItem;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.def.*;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.packs.api.Pack;
import com.wf.wflib.packs.api.PackEntry;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;
import com.wf.wflib.platform.ids.Ids;

/** Needs {@code src/test/packs} staged into the gametest run (stageGameTestPacks). */
@PrefixGameTestTemplate(false)
public final class PackGameTest {
    public static final ResourceLocation R556 = Ids.parse("matest:r556");
    public static final ResourceLocation RIFLE = Ids.parse("matestg:rifle");
    private static final Logger LOG = LogUtils.getLogger();
    static final String BUILTIN = "matest.builtin";
    static final ResourceLocation PISTOL9 = Ids.parse("matestb:pistol9");
    static final String BUILTIN_PACKS_PROPERTY = "mineassault.gametest.builtinPacks";
    static final String SHINING_PACK = "mwshining.official";
    static final ResourceLocation SHINING_AK = Ids.parse("mwshining:official/tcp.ak74");
    static final ResourceLocation SHINING_PF3 = Ids.parse("mwshining:official/tcp.panzerfaust3");
    static final ResourceLocation SHINING_SPENT = Ids.parse("mwshining:official/tcp.panzerfaust3_spent");
    static final ResourceLocation R9 = Ids.parse("matestb:r9");

    private PackGameTest() {
    }

    public static Content testContent(GameTestHelper h) {
        Content c = MineAssault.content();
        h.assertTrue(c.guns().containsKey(RIFLE) && c.rounds().containsKey(R556), "test packs not loaded");
        return c;
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void itemsRegisteredPerDef(GameTestHelper h) {
        Content c = testContent(h);
        c.magazines().forEach((id, d) -> check(h, id, i -> i instanceof PackMagazineItem m && m.def() == d));
        c.guns().forEach((id, d) -> check(h, id, i -> i instanceof GunItem g && g.def() == d));
        c.attachments().forEach((id, d) -> check(h, id, i -> i instanceof AttachmentItem a && a.def() == d));
        c.grenades().forEach((id, d) -> check(h, id, i -> i instanceof GrenadeItem g && g.def() == d));
        c.armor().forEach((id, d) -> check(h, id, i -> i instanceof PackArmorItem a && a.def() == d
                || i instanceof PackInsertItem n && n.def() == d || i instanceof PackCarrierItem r && r.def() == d
                || i instanceof PackMaskItem m && m.def() == d || i instanceof PackFilterItem f && f.def() == d));
        long test = BuiltInRegistries.ITEM.keySet().stream()
                .filter(k -> k.getNamespace().equals("matest") || k.getNamespace().equals("matestg")).count();
        // defs + part items + one cartridge per pack calibre (matest: 12g, 40mm, fx, rocket84, stinger70)
        long want = Stream.of(c.magazines(), c.guns(), c.attachments(), c.grenades(), c.armor(), c.backpacks(),
                        Parts.catalog(c))
                .flatMap(m -> m.keySet().stream())
                .filter(k -> k.getNamespace().equals("matest") || k.getNamespace().equals("matestg")).count() + 5;
        Parts.catalog(c).keySet().forEach(id -> h.assertTrue(BuiltInRegistries.ITEM.get(id) == Parts.items().get(id),
                id + " part item"));
        h.assertTrue(test == want, "matest items registered: " + test + " != " + want);
        h.assertTrue(BuiltInRegistries.ITEM.get(RIFLE).getDescriptionId().equals("item.matestg.rifle"),
                "description id");
        h.assertFalse(BuiltInRegistries.ITEM.containsKey(R556), "round = variant, no item");
        h.assertTrue(AmmoItems.stack(R556, 1).getMaxStackSize() == 64, "round stack size");
        h.assertTrue(BuiltInRegistries.ITEM.get(RIFLE).getDefaultMaxStackSize() == 1, "gun stack size");
        h.succeed();
    }

    private static void check(GameTestHelper h, ResourceLocation id, Predicate<Item> ok) {
        h.assertTrue(BuiltInRegistries.ITEM.containsKey(id), id + " not registered");
        h.assertTrue(ok.test(BuiltInRegistries.ITEM.get(id)), id + " wrong item type or def");
        h.assertTrue(PackItems.items().get(id) == BuiltInRegistries.ITEM.get(id), id + " index");
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void creativeTabs(GameTestHelper h) {
        Content c = testContent(h);
        Map<String, PackItems.Tab> tabs = PackItems.tabs(c);
        Set<ResourceLocation> shownDefs = new HashSet<>();
        tabs.forEach((id, t) -> {
            h.assertTrue(BuiltInRegistries.CREATIVE_MODE_TAB.containsKey(PackItems.tabId(id)), id + " not registered");
            CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.get(PackItems.tabId(id));
            tab.buildContents(new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false,
                    h.getLevel().registryAccess()));
            int shown = t.items().size() + t.rounds().size() + PackItems.spares(c, t.items()).size();
            h.assertTrue(tab.getDisplayItems().size() == shown, id + " tab shows " + tab.getDisplayItems().size() + " != " + shown);
            Stream.concat(t.items().stream(), t.rounds().stream())
                    .forEach(d -> h.assertTrue(shownDefs.add(d), id + ": " + d + " in two tabs"));
        });
        CreativeModeTab parts = BuiltInRegistries.CREATIVE_MODE_TAB.get(PackItems.tabId(PackItems.PARTS));
        h.assertTrue(parts != null, "parts tab not registered");
        parts.buildContents(new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false,
                h.getLevel().registryAccess()));
        h.assertTrue(parts.getDisplayItems().size() == Parts.stacks(c).size() && !parts.getDisplayItems().isEmpty(),
                "parts tab shows " + parts.getDisplayItems().size());
        h.assertTrue(parts.getDisplayItems().stream().allMatch(s -> s.getItem() instanceof PartItem
                || s.getItem() instanceof com.wf.mineassault.gun.Cleaning.Kit), "non-part in parts tab");
        for (ContentPack p : c.packs()) {
            p.defs().stream().filter(d -> !c.calibres().containsKey(d)
                    && !(c.rounds().containsKey(d) && !c.rounds().get(d).adds()) && !c.motions().containsKey(d)
                    && !c.families().containsKey(d) && BuiltInRegistries.ITEM.containsKey(d))
                    .forEach(d -> h.assertTrue(shownDefs.contains(d), p.id() + ": " + d + " in no tab"));
        }
        h.succeed();
    }

    /** Pack rounds are WFLib ammo registered under the pack id: a second source of the id => both named. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void duplicateAmmoIdNamesBothSources(GameTestHelper h) {
        testContent(h);
        h.assertTrue("matest.base".equals(Ammo.source(R556)), "source " + Ammo.source(R556));
        try {
            Ammo.register(Ammo.variant(R556), "other.pack");
            h.fail("duplicate variant accepted");
        } catch (IllegalStateException e) {
            h.assertTrue(e.getMessage().contains("other.pack") && e.getMessage().contains("matest.base"), e.getMessage());
        }
        h.succeed();
    }

    /** {@code src/gametest/builtin} = gametest mod model only: read from the mod file, never the packs dir. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void builtInPackFromTheModFile(GameTestHelper h) {
        Content c = testContent(h);
        List<String> ids = c.packs().stream().map(ContentPack::id).toList();
        ContentPack b = c.packs().stream().filter(p -> p.id().equals(BUILTIN)).findFirst().orElse(null);
        h.assertTrue(b != null && b.origin() == Pack.Origin.JAR && b.mod().equals(MineAssault.MOD_ID),
                "jar test pack: " + b);
        Path root = ModList.get().getModFileById(MineAssault.MOD_ID).getFile().findResource(MineAssault.packs().spec().jarDir());
        h.assertTrue(b.source().getFileSystem() == root.getFileSystem() && b.source().startsWith(root),
                "source " + b.source() + " not under the mod file's " + root);
        h.assertTrue(!Files.exists(MineAssault.packs().packsDir().resolve("matest_builtin")), "staged into the packs dir");
        h.assertTrue(ids.indexOf(BUILTIN) < ids.indexOf("matest.base"), "built-ins first: " + ids);
        h.assertTrue(c.packs().stream().filter(p -> p.origin() != Pack.Origin.JAR).allMatch(p -> p.source().startsWith(
                MineAssault.packs().packsDir())), "external packs from the packs dir");
        h.assertTrue(c.guns().containsKey(PISTOL9) && BuiltInRegistries.ITEM.get(PISTOL9) instanceof GunItem,
                "built-in gun registered");
        h.assertTrue(PackEntry.of(b.pack()).equals(new PackEntry(BUILTIN, b.sha256(), MineAssault.MOD_ID))
                && b.sha256().length() == 64, "handshake entry " + PackEntry.of(b.pack()));
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void builtInGunFires(GameTestHelper h) {
        FireGameTest.Shooter s = FireGameTest.shooter(h, PISTOL9);
        ResourceLocation r9 = R9;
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

    /** Registered only when the build lists the pack (gradle {@code builtin_packs}); otherwise logged as skipped. */
    @GameTestGenerator
    public static List<TestFunction> shiningTestSet() {
        if (!List.of(System.getProperty(BUILTIN_PACKS_PROPERTY, "").split(",")).contains(SHINING_PACK)) {
            LOG.info("shiningTestSetShipped skipped: {} not in built-in packs", SHINING_PACK);
            return List.of();
        }
        return List.of(new TestFunction("defaultBatch", "shiningtestsetshipped", MineAssault.MOD_ID + ":empty", 40, 0,
                true, PackGameTest::shiningTestSetShipped));
    }

    /**
     * Shining test set (row 18) shipped. AK-74: rail sights, mount, bipod, both fire modes, every action a closed
     * magazine rifle plays (cycle: manual, beltLink: belt). Panzerfaust 3: one shot => the spent tube in the hand.
     */
    static void shiningTestSetShipped(GameTestHelper h) {
        Content c = testContent(h);
        GunDef ak = c.guns().get(SHINING_AK);
        h.assertTrue(ak != null, SHINING_AK + " not loaded");
        h.assertTrue(c.packs().stream().anyMatch(p -> p.origin() == Pack.Origin.JAR && p.defs().contains(SHINING_AK)), "not built-in");
        GunDef.SlotDef sight = ak.slots().get(Slot.SIGHT);
        GunDef.SlotDef mount = ak.slots().get(Slot.MOUNT);
        h.assertTrue(ak.rails().containsKey("top") && "top".equals(sight.rail()) && sight.accepts().size() == 4
                && mount != null && "top".equals(mount.rail()), "AK rail slots " + ak.slots().keySet());
        h.assertTrue(ak.bipod() && ak.fireModes().size() == 2, "AK bipod / modes");
        EnumSet<GunAction> want =
                EnumSet.allOf(GunAction.class);
        want.removeAll(List.of(GunAction.CYCLE,
                GunAction.BELT_LINK, GunAction.CHARGE));
        want.removeAll(ak.animations().keySet());
        h.assertTrue(want.isEmpty(), "AK actions missing " + want);
        GunDef pf = c.guns().get(SHINING_PF3);
        h.assertTrue(pf.disposable() != null && SHINING_SPENT.equals(pf.disposable().spent()) && !pf.coopReload(),
                "PF3 disposable");
        FireGameTest.Shooter s = FireGameTest.shooter(h, SHINING_PF3);
        try {
            h.assertTrue(s.left() == 1, "fresh PF3 holds " + s.left());
            List<ServerFire.Verdict> v = s.fire(0, 100, FireGameTest.aim(0));
            h.assertTrue(v.equals(List.of(ServerFire.Verdict.FIRED)), "PF3: " + v);
            h.assertTrue(BuiltInRegistries.ITEM.getKey(s.p().getMainHandItem().getItem()).equals(SHINING_SPENT),
                    "spent tube in hand: " + s.p().getMainHandItem());
        } finally {
            for (long k : s.acks().isEmpty() ? new long[0] : s.acks().getFirst().roundKeys()) {
                Entity e = h.getLevel().getEntity((int) k);
                if (e != null) {
                    e.discard();
                }
            }
            FireGameTest.cleanUp(h, s);
        }
        h.succeed();
    }

    /**
     * Every built-in gun (test pack alone; + the shipped bundle when built with it): chamber + full feed of a round of
     * its first calibre, one shot => FIRED + accepted ack.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void everyBuiltInGunFires(GameTestHelper h) {
        Content c = testContent(h);
        List<String> bad = new ArrayList<>();
        int fired = 0;
        for (ContentPack pack : c.packs()) {
            if (pack.origin() != Pack.Origin.JAR) {
                continue;
            }
            for (ResourceLocation id : pack.defs()) {
                GunDef g = c.guns().get(id);
                if (g == null) {
                    continue;
                }
                ResourceLocation cal = g.feed() instanceof GunDef.Feed.Internal in ? in.calibres().getFirst()
                        : c.magazines().get(g.magazines().getFirst()).calibre();
                ResourceLocation r = c.rounds().values().stream().map(RoundDef::ref)
                        .filter(v -> Ammo.variant(v).calibre().equals(cal))
                        .min(Comparator.comparing(v -> !v.getNamespace().equals(id.getNamespace())))
                        .orElseGet(() -> Ammo.defaultVariant(cal).id());
                FireGameTest.Shooter s = FireGameTest.shooter(h, id);
                try {
                    // mounted-only guns (Gates.SHOULDER_ONLY) fire from a bare hand only in creative
                    if (com.wf.wflib.platform.item.Stacks.is(s.p().getMainHandItem(), com.wf.mineassault.gun.Gates.SHOULDER_ONLY)) {
                        s.p().gameMode.changeGameModeForPlayer(net.minecraft.world.level.GameType.CREATIVE);
                    }
                    GunState st = s.state().withChamber(Optional.of(r), Bolt.READY);
                    if (g.feed() instanceof GunDef.Feed.Internal in) {
                        st = st.withInternal(GunGameTest.runs(1, r, in.capacity()));
                    } else {
                        MagazineDef m = c.magazines().get(g.magazines().getFirst());
                        st = st.withMag(Optional.of(new MagRef(GunGameTest.item(m.id().toString()),
                                GunGameTest.runs(1, r, m.capacity()))));
                    }
                    s.set(st);
                    List<ServerFire.Verdict> v = s.pull(0, 100, FireGameTest.aim(0));
                    List<ShotAck> acks = s.acks();
                    // lock-on launchers rightly refuse a shot with nothing locked (GuidedGameTest covers them)
                    if (g.guided() != null && v.equals(List.of(ServerFire.Verdict.NO_LOCK))) {
                        continue;
                    }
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

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void presetPerRound(GameTestHelper h) {
        Content c = testContent(h);
        for (RoundDef r : c.rounds().values().stream().filter(RoundDef::adds).toList()) {
            KineticPreset p = KineticPresets.get(r.id());
            h.assertTrue(p != null, r.id() + " has no WFLib preset");
            h.assertTrue(Math.abs(p.muzzleSpeed() - r.variant().speed() / 20f) < 1e-4, r.id() + " speed");
            h.assertTrue(Math.abs(p.caliberMm() - Ammo.calibre(r.variant().calibre()).bulletMm())
                    < 1e-4, r.id() + " caliber");
        }
        h.succeed();
    }

    /**
     * Pack formula: 0.5 * 0.004 kg * (900 m/s)^2 / 1000 * 5 HP/kJ = 8.1 HP. Fired down from inside the barrier-encased
     * arena. Start on the target's 0.3-inflated face => WFLib sweep misses it; start 0.6 above.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void roundDamageFollowsPackFormula(GameTestHelper h) {
        testContent(h);
        Pig pig = h.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 2, 1.5));
        KineticPreset p = KineticPresets.get(R556);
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
