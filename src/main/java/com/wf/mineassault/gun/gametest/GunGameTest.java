package com.wf.mineassault.gun.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.DynamicOps;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.GunActions.Kind;
import com.wf.mineassault.gun.GunActions.Result;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.magazine.api.*;
import com.wf.wflib.round.api.KineticPresets;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.*;
import com.wf.wflib.platform.ids.Ids;

/** Server gun state machine on a FakePlayer; main hand = slot 0. */
@PrefixGameTestTemplate(false)
public final class GunGameTest {
    public static final ResourceLocation RIFLE = Ids.parse("matestg:rifle");
    public static final ResourceLocation LMG = Ids.parse("matestg:lmg");
    public static final ResourceLocation SHOTGUN = Ids.parse("matestg:shotgun");
    public static final ResourceLocation STANAG = Ids.parse("matest:stanag");
    static final ResourceLocation MAGTEST = Ids.parse("matestg:magtest");
    static final ResourceLocation MAG_BOX = Ids.parse("matest:mag_box");
    public static final ResourceLocation BELT = Ids.parse("matest:belt100");
    static final ResourceLocation DUAL_GUN = Ids.parse("matestg:dual");
    static final ResourceLocation DUAL = Ids.parse("matest:dual");

    private GunGameTest() {
    }

    public static Holder<Item> item(String id) {
        return BuiltInRegistries.ITEM.wrapAsHolder(BuiltInRegistries.ITEM.get(Ids.parse(id)));
    }

    public static ResourceLocation rl(String id) {
        return Ids.parse(id);
    }

    /** Pack variants of {@code wflib:5.56x45}. */
    public static ResourceLocation ball() {
        return rl("matest:r556");
    }

    public static ResourceLocation ap() {
        return rl("matest:r556_ap");
    }

    public static FakePlayer player(GameTestHelper h, ResourceLocation gun) {
        PackGameTest.testContent(h);
        FakePlayer p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ma_gunner"));
        p.getInventory().clearContent();
        p.getInventory().selected = 0;
        p.getInventory().items.set(0, new ItemStack(item(gun.toString())));
        return p;
    }

    static ItemStack magazine(ResourceLocation id, MagContents c) {
        return new MagRef(item(id.toString()), c).toStack();
    }

    public static MagContents runs(int links, ResourceLocation round, int n) {
        return new MagContents(List.of(new Run(round, n)), links);
    }

    static GunState state(FakePlayer p) {
        return Guns.state(p.getMainHandItem());
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void defaultComponents(GameTestHelper h) {
        PackGameTest.testContent(h);
        GunState s = Guns.state(new ItemStack(item(RIFLE.toString())));
        h.assertTrue(s.mode() == GunDef.FireMode.SEMI, "initial mode = fireModes[0]");
        h.assertTrue(s.attachments().equals(Map.of(Slot.SIGHT, Mount.of(item("matest:red_dot"), 0))), "default sight fitted");
        h.assertTrue(s.mag().isEmpty() && s.chamber().isEmpty() && s.bolt() == Bolt.READY, "empty");
        h.assertTrue(MagFill.contents(new ItemStack(item(STANAG.toString()))).equals(MagContents.EMPTY), "mag empty");
        ItemStack a = new ItemStack(item(RIFLE.toString()));
        ItemStack b = a.copy();
        Guns.set(b, s.withMode(GunDef.FireMode.AUTO));
        GunItem g = (GunItem) a.getItem();
        h.assertFalse(g.shouldCauseReequipAnimation(a, b, false), "same gun, new state => no re-equip");
        h.assertTrue(g.shouldCauseReequipAnimation(a, new ItemStack(item("matestg:pistol")), false), "other gun");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void componentCodecsRoundTrip(GameTestHelper h) {
        PackGameTest.testContent(h);
        GunState s = new GunState(Optional.of(new MagRef(item(STANAG.toString()),
                new MagContents(List.of(new Run(ball(), 10), new Run(ap(), 3)), 1))),
                MagContents.EMPTY, Optional.of(ap()), Bolt.SPENT, GunDef.FireMode.AUTO,
                Map.of(Slot.SIGHT, new Mount(item("matest:red_dot"), 3, 2, 0, 0, Map.of(Slot.SIGHT,
                        Mount.of(item("matest:red_dot"), 0)), new MagContents(List.of(new Run(ball(), 1)), 1),
                        Optional.of(ap()), Bolt.SPENT)), 1, 2, true, true, true).withLaserOff(true).withCheek(3);
        DynamicOps<Tag> ops = h.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag tag = GunState.CODEC.encodeStart(ops, s).getOrThrow();
        h.assertTrue(GunState.CODEC.parse(ops, tag).getOrThrow().equals(s), "codec round trip");
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.OTHER);
        GunState.STREAM_CODEC.encode(buf, s);
        h.assertTrue(GunState.STREAM_CODEC.decode(buf).equals(s), "stream codec round trip");
        CompoundTag stone = ((CompoundTag) tag).copy();
        stone.putString("chamber", "minecraft:stone");
        h.assertTrue(GunState.CODEC.parse(ops, stone).isError(), "non-round chamber refused");
        CompoundTag links = ((CompoundTag) tag).copy();
        links.put("internal", MagContents.CODEC.encodeStart(ops, runs(2, ball(), 1)).getOrThrow());
        h.assertTrue(GunState.CODEC.parse(ops, links).isError(), "internal links 2 => error, not throw");
        // Stream encode is unchecked => a client can send these; decode must refuse.
        for (GunState wrong : List.of(s.withChamber(Optional.of(rl("minecraft:stone")), Bolt.READY),
                s.withMag(Optional.of(new MagRef(BuiltInRegistries.ITEM.wrapAsHolder(Items.DIRT), MagContents.EMPTY))),
                s.withInternal(runs(1, rl("wflib:5.56x45"), 1)),
                new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                        GunDef.FireMode.SEMI, Map.of(Slot.SIGHT, Mount.of(item(STANAG.toString()), 0))))) {
            RegistryFriendlyByteBuf b = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.OTHER);
            GunState.STREAM_CODEC.encode(b, wrong);
            try {
                GunState.STREAM_CODEC.decode(b);
                h.fail("stream decode accepted " + wrong);
            } catch (DecoderException expected) {
            }
        }
        h.succeed();
    }

    /** Empty gun: insert (reloadTactical fallback 45 t), chamber; then AP swap: ejected mag keeps its rounds. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void reloadSwapKeepsRounds(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        p.getInventory().items.set(1, magazine(STANAG, runs(1, ball(), 30)));
        p.getInventory().items.set(2, magazine(STANAG, runs(1, ap(), 30)));
        p.getInventory().items.set(3, magazine(STANAG, runs(1, ap(), 5)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "reload started");
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.BUSY, "busy");
        h.startSequence()
                .thenIdle(40)
                .thenExecute(() -> h.assertTrue(state(p).mag().isEmpty(), "applied before its 45 ticks"))
                .thenIdle(7)
                .thenExecute(() -> {
                    GunState s = state(p);
                    h.assertTrue(s.chamber().equals(Optional.of(ball())), "closed bolt chambered");
                    h.assertTrue(s.mag().orElseThrow().contents().equals(runs(1, ball(), 29)), "29 in mag");
                    h.assertTrue(p.getInventory().items.get(1).isEmpty(), "inserted mag left slot 1");
                    h.assertTrue(GunActions.start(p, Kind.RELOAD, -1) == Result.STARTED, "AP swap started");
                })
                .thenIdle(47)
                .thenExecute(() -> {
                    GunState s = state(p);
                    h.assertTrue(s.mag().orElseThrow().contents().equals(runs(1, ap(), 30)), "fullest picked: AP 30");
                    h.assertTrue(s.chamber().equals(Optional.of(ball())), "tactical keeps the chambered round");
                    h.assertTrue(MagFill.contents(p.getInventory().items.get(2)).equals(runs(1, ball(), 29)),
                            "ejected mag keeps 29 rounds in the freed slot");
                    ItemStack same = magazine(STANAG, runs(1, ap(), 30));
                    p.getInventory().items.set(4, same);
                    h.assertTrue(GunActions.start(p, Kind.RELOAD, 4) == Result.REFUSED, "identical mag refused");
                    p.getInventory().items.set(1, magazine(STANAG, MagContents.EMPTY));
                    h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "empty mag loads");
                })
                .thenSucceed();
    }

    /** Default pick: fullest; empty magazines only into an empty magwell. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void defaultPickLoadsEmptyMagazine(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        GunDef def = ((GunItem) p.getMainHandItem().getItem()).def();
        p.getInventory().items.set(1, magazine(STANAG, MagContents.EMPTY));
        h.assertTrue(GunActions.bestMagazine(p.getInventory(), def, state(p)) == 1, "empty mag into empty gun");
        p.getInventory().items.set(2, magazine(STANAG, runs(1, ball(), 3)));
        h.assertTrue(GunActions.bestMagazine(p.getInventory(), def, state(p)) == 2, "rounds beat empty");
        h.assertTrue(GunActions.bestMagazine(p.getInventory(), def, state(p).withMag(
                Optional.of(Guns.magRef(magazine(STANAG, runs(1, ap(), 1))).seated()))) == 2, "seated: empty skipped");
        p.getInventory().items.set(2, ItemStack.EMPTY);
        h.assertTrue(GunActions.bestMagazine(p.getInventory(), def, state(p).withMag(
                Optional.of(Guns.magRef(magazine(STANAG, runs(1, ap(), 1))).seated()))) == -1, "seated: no empty swap");
        h.succeed();
    }

    /** Coupled magazine: seats feeding its top half; that half dry => reload flips (reloadQuick), no swap. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void coupledMagazineFlips(GameTestHelper h) {
        FakePlayer p = player(h, DUAL_GUN);
        GunDef def = ((GunItem) p.getMainHandItem().getItem()).def();
        p.getInventory().items.set(1, magazine(DUAL, runs(1, ball(), 60)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "seat started");
        h.startSequence()
                .thenIdle(51)
                .thenExecute(() -> {
                    GunState s = state(p);
                    MagRef m = s.mag().orElseThrow();
                    h.assertTrue(m.reserve() == 30 && m.half() == 0 && m.live() == 29, "fed half 0: " + m);
                    for (int i = 0; i < 30; i++) {
                        s = GunLogic.consume(def, s).after();
                    }
                    h.assertTrue(GunLogic.consume(def, s) == null, "dry at the half boundary");
                    Guns.set(p.getMainHandItem(), s);
                    p.getInventory().items.set(2, magazine(DUAL, runs(1, ap(), 60)));
                    h.assertTrue(GunActions.start(p, Kind.RELOAD, -1) == Result.STARTED, "quick started");
                })
                .thenIdle(15)
                .thenExecute(() -> h.assertTrue(state(p).mag().orElseThrow().reserve() == 30, "not before the clip"))
                .thenIdle(7)
                .thenExecute(() -> {
                    GunState s = state(p);
                    MagRef m = s.mag().orElseThrow();
                    h.assertTrue(m.reserve() == 0 && m.half() == 1, "flipped: " + m);
                    h.assertTrue(s.chamber().equals(Optional.of(ball())) && m.contents().total() == 29, "chambered");
                    h.assertTrue(MagFill.contents(p.getInventory().items.get(2)).total() == 60, "no swap");
                    DynamicOps<Tag> ops = h.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
                    MagRef held = new MagRef(item(DUAL.toString()), m.contents(), 30);
                    h.assertTrue(MagRef.CODEC.parse(ops, MagRef.CODEC.encodeStart(ops, held).getOrThrow())
                            .getOrThrow().equals(held), "reserve round trip");
                })
                .thenSucceed();
    }

    /** magtest {@code commit} 0.8 of 1.2 s: swap at tick 16; a switch after it keeps the seated magazine. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void switchAfterCommitKeepsSwap(GameTestHelper h) {
        FakePlayer p = player(h, MAGTEST);
        p.getInventory().items.set(1, magazine(MAG_BOX, runs(1, ball(), 20)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "started");
        h.startSequence()
                .thenIdle(14)
                .thenExecute(() -> h.assertTrue(state(p).mag().isEmpty(), "not before the commit"))
                .thenIdle(4)
                .thenExecute(() -> {
                    h.assertTrue(state(p).mag().isPresent(), "committed");
                    h.assertTrue(GunActions.busy(p), "busy to the end");
                    p.getInventory().selected = 5;
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    h.assertFalse(GunActions.busy(p), "cancelled");
                    h.assertTrue(Guns.state(p.getInventory().items.get(0)).mag().isPresent()
                            && p.getInventory().items.get(1).isEmpty(), "swap kept");
                })
                .thenSucceed();
    }

    /** lmg loadStart(8t)+loadEnd(8t)+beltFeed(12t), no authored commit: grab at beltFeed's start (t16), not the chain's end (t28). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void beltGrabsAtFeedStartOnFreshLoad(GameTestHelper h) {
        FakePlayer p = player(h, LMG);
        p.getInventory().items.set(1, magazine(BELT, runs(1, ball(), 100)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "started");
        h.startSequence()
                .thenIdle(14)
                .thenExecute(() -> h.assertTrue(state(p).mag().isEmpty(), "not before beltFeed starts"))
                .thenIdle(4)
                .thenExecute(() -> {
                    h.assertTrue(state(p).mag().isPresent(), "grabbed at beltFeed's start");
                    h.assertTrue(GunActions.busy(p), "beltFeed still playing");
                })
                .thenIdle(10)
                .thenExecute(() -> h.assertFalse(GunActions.busy(p), "chain over"))
                .thenSucceed();
    }

    /** lmg reloadTactical(24t, commit t16)+beltFeed(12t): swap commits at reloadTactical's own point, well before beltFeed starts (t24). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void beltSwapCommitsBeforeBeltFeedAnimation(GameTestHelper h) {
        FakePlayer p = player(h, LMG);
        Guns.set(p.getMainHandItem(), state(p).withMag(Optional.of(new MagRef(item(BELT.toString()), runs(1, ball(), 5)))));
        p.getInventory().items.set(1, magazine(BELT, runs(1, ball(), 100)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "started");
        h.startSequence()
                .thenIdle(14)
                .thenExecute(() -> h.assertTrue(state(p).mag().orElseThrow().contents().total() == 5, "not before the commit"))
                .thenIdle(4)
                .thenExecute(() -> {
                    h.assertTrue(state(p).mag().orElseThrow().contents().total() == 100, "swapped at reloadTactical's commit");
                    h.assertTrue(GunActions.busy(p), "beltFeed still to play");
                })
                .thenIdle(18)
                .thenExecute(() -> h.assertFalse(GunActions.busy(p), "chain over"))
                .thenSucceed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void switchingItemCancels(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        p.getInventory().items.set(1, magazine(STANAG, runs(1, ball(), 30)));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, 1) == Result.STARTED, "started");
        h.startSequence()
                .thenIdle(10)
                .thenExecute(() -> p.getInventory().selected = 5)
                .thenIdle(2)
                .thenExecute(() -> {
                    h.assertFalse(GunActions.busy(p), "cancelled");
                    p.getInventory().selected = 0;
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    h.assertTrue(state(p).mag().isEmpty(), "nothing applied");
                    h.assertFalse(p.getInventory().items.get(1).isEmpty(), "mag still in inventory");
                })
                .thenSucceed();
    }

    /** Takedown 0.3 s = 6 t - slack 3 t: hotbar off the gun locks use; back to the gun lifts it. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void takedownLocksNewItem(GameTestHelper h) {
        FakePlayer p = player(h, DUAL_GUN);
        p.getInventory().items.set(1, new ItemStack(Items.SNOWBALL));
        h.assertFalse(Switching.busy(p), "holding the gun");
        p.getInventory().selected = 1;
        h.assertTrue(Switching.busy(p), "takedown locks");
        h.assertTrue(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(p, InteractionHand.MAIN_HAND))
                .isCanceled(), "use cancelled");
        p.getInventory().selected = 0;
        h.assertFalse(Switching.busy(p), "back to the gun");
        p.getInventory().selected = 1;
        h.assertTrue(Switching.busy(p), "second takedown");
        h.startSequence()
                .thenIdle(Math.round(0.3F * 20) - 3)
                .thenExecute(() -> {
                    h.assertFalse(Switching.busy(p), "takedown over");
                    h.assertFalse(NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickItem(p,
                            InteractionHand.MAIN_HAND)).isCanceled(), "use allowed");
                })
                .thenSucceed();
    }

    /** loadStart 4 t, loadLoop 5 t per round, loadEnd 4 t, then chamber. 3 shells for 4 slots. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void internalLoadsPerRound(GameTestHelper h) {
        FakePlayer p = player(h, SHOTGUN);
        p.getInventory().items.set(1, AmmoItems.stack(rl("matest:r12g"), 3));
        p.getInventory().offhand.set(0, AmmoItems.stack(ball(), 10));
        h.assertTrue(GunActions.start(p, Kind.RELOAD, -1) == Result.STARTED, "load started");
        h.startSequence()
                .thenIdle(7)
                .thenExecute(() -> h.assertTrue(state(p).internal().isEmpty(), "none before first loop ends"))
                .thenIdle(5)
                .thenExecute(() -> h.assertTrue(state(p).internal().total() == 1, "one per loop: "
                        + state(p).internal().total()))
                .thenIdle(18)
                .thenExecute(() -> {
                    GunState s = state(p);
                    h.assertFalse(GunActions.busy(p), "done");
                    h.assertTrue(s.chamber().equals(Optional.of(rl("matest:r12g"))), "chambered at end");
                    h.assertTrue(s.internal().total() == 2, "2 in tube");
                    h.assertTrue(p.getInventory().items.get(1).isEmpty(), "shells consumed");
                    h.assertTrue(p.getInventory().offhand.getFirst().getCount() == 10, "wrong calibre untouched");
                })
                .thenSucceed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void manualActionCycles(GameTestHelper h) {
        FakePlayer p = player(h, SHOTGUN);
        ResourceLocation shell = rl("matest:r12g");
        Guns.set(p.getMainHandItem(), state(p).withInternal(runs(1, shell, 2))
                .withChamber(Optional.of(shell), Bolt.READY));
        h.assertTrue(shell.equals(Guns.consumeNextRound(p.getMainHandItem())), "fires chamber");
        h.assertTrue(state(p).bolt() == Bolt.SPENT, "spent");
        h.assertTrue(Guns.consumeNextRound(p.getMainHandItem()) == null, "no second shot uncycled");
        h.assertTrue(GunActions.start(p, Kind.CYCLE, -1) == Result.STARTED, "cycle started");
        h.startSequence()
                .thenIdle(5)
                .thenExecute(() -> h.assertTrue(state(p).bolt() == Bolt.SPENT, "cycle takes 10 t"))
                .thenIdle(7)
                .thenExecute(() -> {
                    GunState s = state(p);
                    h.assertTrue(s.bolt() == Bolt.READY && s.chamber().equals(Optional.of(shell)), "cycled");
                    h.assertTrue(s.internal().total() == 1, "fed from tube");
                    h.assertTrue(shell.equals(Guns.consumeNextRound(p.getMainHandItem())), "fires again");
                })
                .thenSucceed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void modeSwitchWithoutClipIsInstant(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        h.assertTrue(GunActions.start(p, Kind.MODE, -1) == Result.DONE, "instant");
        h.assertTrue(state(p).mode() == GunDef.FireMode.AUTO, "semi -> auto");
        FakePlayer q = player(h, SHOTGUN);
        h.assertTrue(GunActions.start(q, Kind.MODE, -1) == Result.REFUSED, "one mode");
        h.succeed();
    }

    /** One WFLib cartridge item per calibre: catalogue + pack variants of 5.56 share it; box + belt both take it. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void oneCartridgeItemFitsEveryMagazineOfItsCalibre(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        ResourceLocation wBall = rl("wflib:5.56x45/ball");
        ItemStack catalogue = AmmoItems.stack(wBall, 64);
        h.assertTrue(catalogue.getItem() == AmmoItems.stack(ball(), 1).getItem()
                        && catalogue.getItem() == AmmoItems.stack(ap(), 1).getItem(),
                "catalogue + pack 5.56 variants share one item");
        h.assertTrue(BuiltInRegistries.ITEM.getKey(catalogue.getItem()).equals(rl("wflib:cartridge_5_56x45")),
                "item id " + BuiltInRegistries.ITEM.getKey(catalogue.getItem()));
        ItemStack box = magazine(STANAG, MagContents.EMPTY);
        ItemStack belt = magazine(BELT, MagContents.EMPTY);
        p.getInventory().items.set(1, catalogue);
        p.getInventory().items.set(2, AmmoItems.stack(rl("matest:r12g"), 20));
        h.assertTrue(MagFill.fill(new PlayerRounds(p), box) == 30, "box filled from the one stack");
        h.assertTrue(MagFill.fill(new PlayerRounds(p), belt) == 34, "belt takes the rest of it: " + MagFill.contents(belt));
        h.assertTrue(MagFill.contents(box).equals(runs(1, wBall, 30)) && MagFill.contents(belt).equals(runs(1, wBall, 34)),
                "catalogue variant in both");
        h.assertTrue(p.getInventory().items.get(1).isEmpty() && p.getInventory().items.get(2).getCount() == 20,
                "12 gauge (pack calibre item) untouched");
        p.getInventory().items.set(0, box);
        h.assertTrue("calibre".equals(MagLoad.refusal(p, LoadPreset.of(rl("matest:r12g")))), "12 gauge refused");
        h.succeed();
    }

    /** Belt runs of three variants (catalogue, pack, catalogue): codec round trip, drained top first. Fired: FireGameTest. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void mixedBeltAcrossVariants(GameTestHelper h) {
        FakePlayer p = player(h, LMG);
        ResourceLocation wBall = rl("wflib:5.56x45/ball"), wTracer = rl("wflib:5.56x45/tracer");
        MagContents belt = new MagContents(List.of(new Run(wBall, 2), new Run(ap(), 2), new Run(wTracer, 2)), 1);
        ItemStack mag = magazine(BELT, belt);
        h.assertTrue(ItemStack.isSameItemSameComponents(mag, magazine(BELT, MagContents.CODEC.parse(
                h.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE),
                MagContents.CODEC.encodeStart(h.getLevel().registryAccess().createSerializationContext(
                        NbtOps.INSTANCE), belt).getOrThrow()).getOrThrow())), "mixed belt codec");
        Guns.set(p.getMainHandItem(), state(p).withMag(Optional.of(new MagRef(item(BELT.toString()), belt))));
        List<ResourceLocation> fired = new ArrayList<>();
        for (ResourceLocation r; (r = Guns.consumeNextRound(p.getMainHandItem())) != null; ) {
            fired.add(r);
        }
        h.assertTrue(fired.equals(List.of(wTracer, wTracer, ap(), ap(), wBall, wBall)), "order " + fired);
        h.assertTrue(KineticPresets.get(wTracer).tracerColor() != 0
                        && KineticPresets.get(wBall).tracerColor() == 0,
                "each variant its own preset");
        h.succeed();
    }

    /** 250 rounds in 3 links => 3 belt items, the partial one holds the top runs. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void beltUnloadSplits(GameTestHelper h) {
        FakePlayer p = player(h, LMG);
        MagContents belt = new MagContents(List.of(new Run(ap(), 150), new Run(ball(), 100)), 3);
        Guns.set(p.getMainHandItem(), state(p).withMag(Optional.of(new MagRef(item(BELT.toString()), belt))));
        h.assertTrue(GunActions.start(p, Kind.UNLOAD, -1) == Result.STARTED, "unload started");
        h.startSequence()
                .thenIdle(22)
                .thenExecute(() -> {
                    h.assertTrue(state(p).mag().isEmpty(), "belt out");
                    List<MagContents> got = p.getInventory().items.stream().filter(Guns::isMagazine)
                            .map(MagFill::contents).toList();
                    h.assertTrue(got.equals(List.of(runs(1, ap(), 100), new MagContents(
                                    List.of(new Run(ap(), 50), new Run(ball(), 50)), 1), runs(1, ball(), 50))),
                            "pieces " + got);
                })
                .thenSucceed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void emptyBeltBoxComesBack(GameTestHelper h) {
        FakePlayer unloads = player(h, LMG), reloads = player(h, LMG);
        for (FakePlayer p : List.of(unloads, reloads)) {
            Guns.set(p.getMainHandItem(), state(p).withMag(Optional.of(new MagRef(item(BELT.toString()), MagContents.EMPTY))));
        }
        reloads.getInventory().items.set(1, magazine(BELT, runs(1, ap(), 100)));
        h.assertTrue(GunActions.start(unloads, Kind.UNLOAD, -1) == Result.STARTED, "unload started");
        h.assertTrue(GunActions.start(reloads, Kind.RELOAD, 1) == Result.STARTED, "reload started");
        h.startSequence()
                .thenIdle(100)
                .thenExecute(() -> {
                    h.assertTrue(state(unloads).mag().isEmpty(), "box out");
                    h.assertTrue(state(reloads).mag().orElseThrow().contents().total() == 100, "box swapped");
                    for (FakePlayer p : List.of(unloads, reloads)) {
                        List<MagContents> got = p.getInventory().items.stream().filter(Guns::isMagazine)
                                .map(MagFill::contents).toList();
                        h.assertTrue(got.equals(List.of(MagContents.EMPTY)), "one empty box, got " + got);
                    }
                })
                .thenSucceed();
    }

    /**
     * {@link MagLoad}: one round per interval by preset, stopped => seated rounds stay, ends when a kind runs out;
     * unload top first at half the interval; leaving the slot stops it.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 300)
    public static void timedLoadSeatsRoundByRound(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        ItemStack mag = magazine(STANAG, MagContents.EMPTY);
        p.getInventory().items.set(0, mag);
        p.getInventory().offhand.set(0, AmmoItems.stack(ap(), 5));
        p.getInventory().items.set(1, AmmoItems.stack(ball(), 64));
        double seconds = ServerConfig.MAG_LOAD_SECONDS.get();
        int t = MagLoad.roundTicks(mag, seconds, false);
        int u = MagLoad.roundTicks(mag, seconds, true);
        LoadPreset tracer3 = new LoadPreset(ap(), new LoadPreset.Mix(ball(), LoadPreset.Pattern.EVERY_NTH, 3));
        h.assertTrue("no_rounds".equals(MagLoad.refusal(p, LoadPreset.of(rl("wflib:5.56x45/tracer")))),
                "uncarried kind refused");
        MagLoad.start(p, 1, tracer3);
        h.assertTrue(MagLoad.running(p), "started");
        h.startSequence()
                .thenIdle(4 * t + t / 2)
                .thenExecute(() -> {
                    h.assertTrue(MagFill.contents(mag).total() == 4, "4 intervals: " + MagFill.contents(mag));
                    MagLoad.stop(p, MagLoad.End.REQUESTED);
                })
                .thenIdle(2 * t)
                .thenExecute(() -> {
                    h.assertTrue(MagFill.contents(mag).total() == 4, "stopped: " + MagFill.contents(mag));
                    MagLoad.start(p, 2, tracer3);
                })
                .thenIdle(6 * t)
                .thenExecute(() -> {
                    h.assertTrue(!MagLoad.running(p), "ended: AP (5) gone at position 9");
                    h.assertTrue(MagFill.contents(mag).runs().equals(List.of(new Run(ball(), 1), new Run(ap(), 2),
                            new Run(ball(), 1), new Run(ap(), 2), new Run(ball(), 1), new Run(ap(), 1))),
                            "preset: " + MagFill.contents(mag));
                    h.assertTrue(new PlayerRounds(p).count(ap()) == 0 && new PlayerRounds(p).count(ball()) == 61,
                            "taken from the inventory");
                    MagLoad.start(p, 3, null);
                })
                .thenIdle(2 * u + 1)
                .thenExecute(() -> {
                    h.assertTrue(MagFill.contents(mag).runs().equals(List.of(new Run(ball(), 1), new Run(ap(), 2),
                            new Run(ball(), 1), new Run(ap(), 2))), "2 off the top: " + MagFill.contents(mag));
                    h.assertTrue(new PlayerRounds(p).count(ap()) == 1 && new PlayerRounds(p).count(ball()) == 62,
                            "back to the inventory");
                    p.getInventory().selected = 2;
                })
                .thenIdle(2 * u)
                .thenExecute(() -> {
                    h.assertTrue(!MagLoad.running(p) && MagFill.contents(mag).total() == 6, "slot left: stopped");
                })
                .thenSucceed();
    }

    /** Creative: uncarried kind at once over a full magazine, links kept; unload leaves nothing in the inventory. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void creativeLoadsAnyRoundAtOnce(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        p.setGameMode(GameType.CREATIVE);
        ItemStack mag = magazine(BELT, runs(2, ball(), 200));
        p.getInventory().items.set(0, mag);
        MagLoad.start(p, 1, LoadPreset.of(ap()));
        h.assertTrue(!MagLoad.running(p) && MagFill.contents(mag).equals(runs(2, ap(), 200)),
                "all ap: " + MagFill.contents(mag));
        h.assertTrue("calibre".equals(MagLoad.refusal(p, LoadPreset.of(rl("matest:r12g")))), "12 gauge refused");
        MagLoad.start(p, 2, null);
        h.assertTrue(MagFill.contents(mag).isEmpty() && new PlayerRounds(p).count(ap()) == 0, "emptied, none kept");
        p.setGameMode(GameType.SURVIVAL);
        h.assertTrue("no_rounds".equals(MagLoad.refusal(p, LoadPreset.of(ap()))), "survival: carried rounds only");
        h.succeed();
    }

    /** Emptied stack stays in the slot as the same instance. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void droppedMagazineEndsTheLoad(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        p.getInventory().items.set(0, magazine(STANAG, MagContents.EMPTY));
        p.getInventory().items.set(1, AmmoItems.stack(ball(), 20));
        MagLoad.start(p, 1, LoadPreset.of(ball()));
        h.assertTrue(MagLoad.running(p), "started");
        p.getInventory().removeFromSelected(true);
        h.runAfterDelay(MagLoad.roundTicks(magazine(STANAG, MagContents.EMPTY), ServerConfig.MAG_LOAD_SECONDS.get(), false) + 2L, () -> {
            h.assertTrue(!MagLoad.running(p), "ended");
            h.assertTrue(new PlayerRounds(p).count(ball()) == 20, "no round taken");
            h.succeed();
        });
    }

    /** {@code LoadMag}: refusals; mix LAST_N = bottom rounds. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 400)
    public static void loadPresetRequest(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        p.getInventory().items.set(1, AmmoItems.stack(ball(), 20));
        p.getInventory().items.set(2, AmmoItems.stack(ap(), 20));
        p.getInventory().items.set(3, AmmoItems.stack(rl("matest:r12g"), 20));
        LoadPreset mix = new LoadPreset(ball(), new LoadPreset.Mix(ap(), LoadPreset.Pattern.LAST_N, 4));
        h.assertTrue("no_magazine".equals(MagLoad.refusal(p, mix)), "gun in hand");
        p.getInventory().items.set(0, magazine(STANAG, MagContents.EMPTY));
        h.assertTrue("calibre".equals(MagLoad.refusal(p, LoadPreset.of(rl("matest:r12g")))), "12g in a 5.56 magazine");
        h.assertTrue("calibre".equals(MagLoad.refusal(p, new LoadPreset(ball(), new LoadPreset.Mix(rl("matest:r12g"),
                LoadPreset.Pattern.LAST_N, 4)))), "12g mix");
        h.assertTrue("empty".equals(MagLoad.refusal(p, null)), "nothing to unload");
        MagLoad.start(p, 1, mix);
        int t = MagLoad.roundTicks(p.getMainHandItem(), ServerConfig.MAG_LOAD_SECONDS.get(), false);
        h.runAfterDelay(25L * t, () -> {
            h.assertTrue(!MagLoad.running(p), "ended: ball gone");
            h.assertTrue(MagFill.contents(p.getMainHandItem()).runs().equals(List.of(new Run(ap(), 4),
                    new Run(ball(), 20))), "last 4 = bottom = ap: " + MagFill.contents(p.getMainHandItem()));
            h.succeed();
        });
    }

    /** Coupled magazine loads {@code capacity} per half; its bar reads the whole pair. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void coupledMagazineFillsEveryHalf(GameTestHelper h) {
        FakePlayer p = player(h, DUAL_GUN);
        p.getInventory().items.set(1, AmmoItems.stack(ball(), 64));
        ItemStack mag = magazine(DUAL, MagContents.EMPTY);
        h.assertTrue(MagFill.fill(new PlayerRounds(p), mag, LoadPreset.of(ball())) == 60, "60: " + MagFill.contents(mag));
        h.assertTrue(!mag.isBarVisible(), "full bar");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void componentUpdateReachesStack(GameTestHelper h) {
        FakePlayer p = player(h, RIFLE);
        ItemStack gun = p.getMainHandItem();
        Guns.set(gun, state(p).withMag(Optional.of(new MagRef(item(STANAG.toString()), runs(1, ball(), 2))))
                .withChamber(Optional.of(ap()), Bolt.READY));
        h.assertTrue(ap().equals(Guns.consumeNextRound(gun)), "chamber first");
        h.assertTrue(gun.get(GunContent.GUN_STATE.get()).chamber().equals(Optional.of(ball())), "rechambered");
        h.succeed();
    }
}
