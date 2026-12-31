package com.wf.mineassault.gun.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.AttachServer;
import com.wf.mineassault.attach.GunTune;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.wear.PartRole;
import com.wf.mineassault.wear.WearMath;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static com.wf.mineassault.fire.gametest.FireGameTest.*;
import static com.wf.mineassault.gun.gametest.GunGameTest.*;
import static com.wf.mineassault.gun.gametest.GunGameTest.RIFLE;

/** Part wear on the server fire path, toggle, field swap, suppressor wear ({@code matestg:rifle}, test family). */
@PrefixGameTestTemplate(false)
public final class WearGameTest {
    private static final long SERIAL = 0x5EED;

    private WearGameTest() {
    }

    private static GunDef def(Shooter s) {
        return ((GunItem) s.p().getMainHandItem().getItem()).def();
    }

    /** 30 rounds seated, chambered, serial set. */
    private static Shooter loaded(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        GunState st = s.state().withMag(Optional.of(stanag(runs(1, ball(), 30)))).withChamber(Optional.of(ball()),
                Bolt.READY);
        s.set(st.withWear(st.wear().withSerial(SERIAL)));
        return s;
    }

    private static GunState worn(GunState s, PartRole r, float used) {
        return s.withWear(s.wear().withUsed(r, used));
    }

    /** {@code n} shots 2 ticks apart; {@code each} gets the verdicts of shot {@code k}. */
    private static GameTestSequence volley(GameTestHelper h, Shooter s, int n, VerdictCheck each) {
        return volley(h.startSequence(), s, 0, n, each);
    }

    /** Shots {@code from .. from + n - 1} (seq, client tick {@code 100 + 2 k}) onto {@code seq}. */
    private static GameTestSequence volley(GameTestSequence seq, Shooter s, int from, int n, VerdictCheck each) {
        for (int i = from; i < from + n; i++) {
            int k = i;
            seq.thenIdle(2).thenExecute(() -> each.check(k, s.fire(k, 100 + 2L * k, aim(0))));
        }
        return seq;
    }

    private interface VerdictCheck {
        void check(int k, List<Verdict> v);
    }

    /** acc 0.99 + one shot's 0.024 => one point, on {@code pick(serial, 0)}. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60, batch = "wear")
    public static void shotAppliesAPointToTheSeededPart(GameTestHelper h) {
        Shooter s = loaded(h);
        GunState st = s.state();
        s.set(st.withWear(new PartWear(SERIAL, 0.99F, 0, Map.of())));
        Maintenance m = def(s).maintenance();
        PartRole[] roles = m.roles();
        PartRole want = roles[WearMath.pick(SERIAL, 0, m.weights(roles))];
        volley(h, s, 1, (k, v) -> h.assertTrue(v.equals(List.of(Verdict.FIRED)), "fired " + v))
                .thenExecute(() -> {
                    PartWear w = s.state().wear();
                    h.assertTrue(w.points() == 1, "points " + w.points());
                    float got = want == PartRole.BARREL ? s.state().barrel().wear() * m.parts().get(want).dp()
                            : w.used(want);
                    h.assertTrue(Math.abs(got - 1) < 1e-3, want.key() + " took " + got + ", wear " + w);
                    cleanUp(h, s);
                }).thenSucceed();
    }

    /** Worn trigger group: some pulls MISFIRE, those leave the rounds; worn bolt: a fired shot jams. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 120, batch = "wear")
    public static void wornPartsMisfireAndJam(GameTestHelper h) {
        Shooter s = loaded(h);
        s.set(worn(s.state(), PartRole.TRIGGER_GROUP, def(s).maintenance().parts().get(PartRole.TRIGGER_GROUP).dp()));
        int start = s.left();
        int[] misfires = {0};
        boolean[] jammed = {false};
        GameTestSequence seq = volley(h, s, 16, (k, v) -> {
            if (v.equals(List.of(Verdict.MISFIRE))) {
                misfires[0]++;
            } else {
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v);
            }
        }).thenExecute(() -> {
            h.assertTrue(misfires[0] > 0 && misfires[0] < 16, "misfires " + misfires[0] + "/16 at condition 0");
            h.assertTrue(s.left() == start - (16 - misfires[0]), "misfires consumed nothing: " + s.left());
            s.set(worn(worn(s.state(), PartRole.TRIGGER_GROUP, 0), PartRole.BOLT_GROUP,
                    def(s).maintenance().parts().get(PartRole.BOLT_GROUP).dp()));
        });
        volley(seq, s, 16, 10, (k, v) -> {
            if (!jammed[0]) {
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "bolt shot " + k + ": " + v);
                jammed[0] = s.state().bolt() == Bolt.JAMMED;
            } else {
                h.assertTrue(v.equals(List.of(Verdict.JAMMED)), "jammed refuses: " + v);
            }
        }).thenExecute(() -> {
            h.assertTrue(jammed[0], "worn bolt never jammed in 10");
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Off: no point applied, worn trigger group never misfires, suppressor unworn, no swim wear. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80, batch = "durability_off")
    public static void toggleOffAppliesNoWear(GameTestHelper h) {
        ServerConfig.DURABILITY.set(false);
        Shooter s = loaded(h);
        GunState st = worn(s.state(), PartRole.TRIGGER_GROUP, def(s).maintenance().parts().get(PartRole.TRIGGER_GROUP).dp());
        st = st.withWear(new PartWear(SERIAL, 0.99F, 0, st.wear().used()));
        Map<Slot, Mount> att = new HashMap<>(st.attachments());
        att.put(Slot.BARREL, Mount.of(item("matest:suppressor"), 0));
        s.set(st.withAttachments(att));
        GunState start = s.state();
        volley(h, s, 8, (k, v) -> h.assertTrue(v.equals(List.of(Verdict.FIRED)), "off shot " + k + ": " + v))
                .thenExecute(() -> {
                    try {
                        GunState now = s.state();
                        h.assertTrue(now.wear().equals(start.wear()), "wear moved: " + now.wear());
                        h.assertTrue(now.barrel().wear() == 0, "barrel wear " + now.barrel().wear());
                        h.assertTrue(now.attachments().get(Slot.BARREL).used() == 0, "suppressor worn");
                        h.assertTrue(Durability.suppression(def(s), now.withTree(Map.of(Slot.BARREL,
                                        now.attachments().get(Slot.BARREL).withUsed(1000))), false).suppressed(),
                                "off => worn suppressor works");
                    } finally {
                        ServerConfig.DURABILITY.set(true);
                        cleanUp(h, s);
                    }
                }).thenSucceed();
    }

    /** Lowest part with a better spare goes first; exchange keeps the old part's dp on the spare; slot never empty. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200, batch = "wear")
    public static void serviceSwapsTheWorstPart(GameTestHelper h) {
        Shooter s = loaded(h);
        GunDef def = def(s);
        Maintenance m = def.maintenance();
        float boltDp = m.parts().get(PartRole.BOLT_GROUP).dp();
        float springDp = m.parts().get(PartRole.SPRING).dp();
        s.set(worn(worn(s.state(), PartRole.BOLT_GROUP, boltDp * 0.7F), PartRole.SPRING, springDp * 0.5F));
        PartItem bolt = Parts.items().get(Parts.key(def, PartRole.BOLT_GROUP).id());
        PartItem spring = Parts.items().get(Parts.key(def, PartRole.SPRING).id());
        h.assertTrue(bolt != null && spring != null, "part items registered");
        var inv = s.p().getInventory();
        inv.items.set(5, new ItemStack(spring));
        ItemStack worse = new ItemStack(bolt);
        worse.set(Parts.DP.get(), boltDp * 0.1F);
        inv.items.set(6, worse);
        h.assertTrue(Service.pick(def, s.state(), inv.items).role() == PartRole.SPRING,
                "worse bolt spare skipped => spring");
        inv.items.set(7, new ItemStack(bolt));
        Service.Pick pick = Service.pick(def, s.state(), inv.items);
        h.assertTrue(pick.role() == PartRole.BOLT_GROUP && pick.slot() == 7, "worst part first: " + pick);
        s.p().setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.TORCH));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.SERVICE, -1) == GunActions.Result.REFUSED,
                "two hands");
        s.p().setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, ItemStack.EMPTY);
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.BARREL, -1) == GunActions.Result.REFUSED,
                "fixed barrel: no field change");
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.SERVICE, -1) == GunActions.Result.STARTED, "service");
        h.startSequence().thenIdle(Service.ticks(def, PartRole.BOLT_GROUP) + 1).thenExecute(() -> {
            GunState st = s.state();
            h.assertTrue(st.wear().used(PartRole.BOLT_GROUP) == 0, "new bolt fitted: " + st.wear());
            ItemStack out = inv.items.get(7);
            h.assertTrue(out.getItem() == bolt && Math.abs(Parts.dp(out, boltDp) - boltDp * 0.3F) < 1e-3,
                    "old bolt on the spare: " + Parts.dp(out, boltDp));
            h.assertTrue(st.wear().used(PartRole.SPRING) == springDp * 0.5F, "spring untouched");
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** A gun built from worn parts starts with their wear, once; parts of other guns change nothing. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100, batch = "wear")
    public static void aBuiltGunKeepsTheWearOfItsParts(GameTestHelper h) {
        Shooter s = loaded(h);
        GunDef def = def(s);
        Maintenance m = def.maintenance();
        float boltDp = m.parts().get(PartRole.BOLT_GROUP).dp(), barrelDp = m.parts().get(PartRole.BARREL).dp();
        ItemStack bolt = new ItemStack(Parts.items().get(Parts.key(def, PartRole.BOLT_GROUP).id()));
        bolt.set(Parts.DP.get(), boltDp * 0.45F);
        ItemStack barrel = new ItemStack(Parts.items().get(Parts.key(def, PartRole.BARREL).id()));
        barrel.set(Parts.DP.get(), barrelDp * 0.8F);
        ItemStack gun = new ItemStack(s.p().getMainHandItem().getItem());
        gun.set(GunContent.BUILT_FROM.get(), net.minecraft.world.item.component.ItemContainerContents.fromItems(
                List.of(bolt, barrel, new ItemStack(Items.STICK))));
        gun.getItem().inventoryTick(gun, h.getLevel(), s.p(), 9, false);
        GunState st = Guns.state(gun);
        h.assertTrue(Math.abs(PartWear.condition(m, st, PartRole.BOLT_GROUP) - 0.45F) < 1e-3, "bolt: " + st.wear());
        h.assertTrue(Math.abs(PartWear.condition(m, st, PartRole.BARREL) - 0.8F) < 1e-3, "barrel: " + st.barrel());
        h.assertTrue(PartWear.condition(m, st, PartRole.SPRING) == 1, "spring not listed => new");
        h.assertTrue(!gun.has(GunContent.BUILT_FROM.get()) && st.wear().serial() != 0, "fitted once");
        cleanUp(h, s);
        h.succeed();
    }

    /** Cleaning needs a kit, free hands and something dirty; cleans every part down to its wear, spends one use. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 260, batch = "wear")
    public static void cleaningRestoresPartsToTheirWear(GameTestHelper h) {
        Shooter s = loaded(h);
        GunDef def = def(s);
        Maintenance m = def.maintenance();
        float boltDp = m.parts().get(PartRole.BOLT_GROUP).dp();
        GunState st = worn(s.state(), PartRole.BOLT_GROUP, boltDp * 0.3F);
        st = st.withWear(st.wear().withDirt(PartRole.BOLT_GROUP, 0.8F).withDirt(PartRole.SPRING, 0.6F));
        s.set(st);
        var inv = s.p().getInventory();
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.CLEAN, -1) == GunActions.Result.REFUSED, "no kit");
        inv.items.set(5, new ItemStack(Parts.kit()));
        s.p().setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.TORCH));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.CLEAN, -1) == GunActions.Result.REFUSED, "two hands");
        s.p().setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, ItemStack.EMPTY);
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.CLEAN, -1) == GunActions.Result.STARTED, "clean");
        h.startSequence().thenIdle(Cleaning.TICKS + 1).thenExecute(() -> {
            PartWear w = s.state().wear();
            h.assertTrue(Math.abs(w.dirt(PartRole.BOLT_GROUP) - 0.3F) < 1e-4, "worn bolt caps at its wear: " + w);
            h.assertTrue(w.dirt(PartRole.SPRING) == 0, "spring clean: " + w);
            h.assertTrue(inv.items.get(5).getDamageValue() == 1, "one kit use");
            h.assertTrue(GunActions.start(s.p(), GunActions.Kind.CLEAN, -1) == GunActions.Result.REFUSED,
                    "nothing left to clean");
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Shots wear the fitted suppressor; condition steps; dp rides the item off and back on. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80, batch = "wear")
    public static void suppressorWearsAndKeepsItsDp(GameTestHelper h) {
        Shooter s = loaded(h);
        GunState st = s.state();
        Map<Slot, Mount> att = new HashMap<>(st.attachments());
        att.put(Slot.BARREL, Mount.of(item("matest:suppressor"), 0));
        s.set(st.withAttachments(att));
        AttachmentDef.Durability d = s.state().attachments().get(Slot.BARREL).def().durability();
        h.assertTrue(d != null, "suppressor durability default");
        volley(h, s, 4, (k, v) -> h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v))
                .thenExecute(() -> {
                    float used = s.state().attachments().get(Slot.BARREL).used();
                    h.assertTrue(Math.abs(used - 4 * d.wear()) < 1e-4, "used " + used);
                    GunDef def = def(s);
                    Consumer<Float> at = c -> s.set(s.state().withTree(Map.of(Slot.BARREL,
                            s.state().attachments().get(Slot.BARREL).withUsed(d.dp() * (1 - c)).withDirt(0))));
                    at.accept(0.8F);
                    h.assertTrue(Durability.suppression(def, s.state(), true).equals(Durability.Suppression.FULL),
                            "80% full");
                    at.accept(0.45F);
                    Durability.Suppression mid = Durability.suppression(def, s.state(), true);
                    h.assertTrue(mid.suppressed() && Math.abs(mid.distant() - 0.25F) < 1e-4 && !mid.flash(),
                            "45%: " + mid);
                    at.accept(0.2F);
                    h.assertTrue(Durability.suppression(def, s.state(), true).flash(), "20% flash");
                    at.accept(0F);
                    h.assertTrue(Durability.suppression(def, s.state(), true).equals(Durability.Suppression.NONE),
                            "0 => unsuppressed");
                    at.accept(0.5F);
                    h.assertTrue(AttachServer.handle(s.p(), new GunTune(GunTune.Op.REMOVE, List.of(Slot.BARREL), 0, 0))
                            == null, "removed");
                    int slot = -1;
                    for (int i = 0; i < s.p().getInventory().items.size(); i++) {
                        if (s.p().getInventory().items.get(i).is(item("matest:suppressor"))) {
                            slot = i;
                        }
                    }
                    h.assertTrue(slot >= 0, "suppressor back in the inventory");
                    float left = Parts.dp(s.p().getInventory().items.get(slot), d.dp());
                    h.assertTrue(Math.abs(left - d.dp() * 0.5F) < 1e-2, "dp on the item " + left);
                    h.assertTrue(AttachServer.handle(s.p(), new GunTune(GunTune.Op.FIT, List.of(Slot.BARREL), slot, 0))
                            == null, "refitted");
                    float back = s.state().attachments().get(Slot.BARREL).used();
                    h.assertTrue(Math.abs(back - d.dp() * 0.5F) < 1e-2, "used back on the mount " + back);
                    cleanUp(h, s);
                }).thenSucceed();
    }

    /** Hotbar gun in water: serial assigned, swimRate per second through the accumulator. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60, batch = "wear")
    public static void swimmingWearsTheHotbarGun(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        BlockPos feet = s.p().blockPosition();
        h.getLevel().setBlockAndUpdate(feet, Blocks.WATER.defaultBlockState());
        h.getLevel().setBlockAndUpdate(feet.above(), Blocks.WATER.defaultBlockState());
        ItemStack gun = s.p().getMainHandItem();
        float rate = def(s).maintenance().swimRate();
        h.succeedWhen(() -> {
            if (h.getLevel().getGameTime() % 20 != 0) {
                h.fail("waiting for a whole second");
            }
            s.p().baseTick();
            gun.inventoryTick(h.getLevel(), s.p(), 0, true);
            PartWear w = s.state().wear();
            h.assertTrue(w.serial() != 0, "serial assigned");
            h.assertTrue(Math.abs(w.acc() - rate) < 1e-6 && w.points() == 0, "one second in water: " + w);
            h.getLevel().setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
            h.getLevel().setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
            cleanUp(h, s);
        });
    }

    /** Every shipped barrel item and quick-change type has an extracted glTF ({@code tools/barrel_models.py}). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 20, batch = "wear")
    public static void everyShippedBarrelHasAModel(GameTestHelper h) {
        var c = MineAssault.content();
        java.util.Set<net.minecraft.resources.ResourceLocation> used = new java.util.TreeSet<>();
        java.util.List<String> missing = new java.util.ArrayList<>();
        Parts.catalog(c).forEach((id, e) -> {
            if (e.key().role() == PartRole.BARREL
                    && e.members().stream().anyMatch(m -> m.getNamespace().startsWith("ma_"))) {
                var m = com.wf.mineassault.gun.BarrelModels.of(c, e);
                if (m == null) {
                    missing.add(id + " " + e.members());
                } else {
                    used.add(m);
                }
            }
        });
        c.guns().values().stream().filter(g -> g.id().getNamespace().startsWith("ma_")).forEach(g -> g.barrel().type().ifPresent(t -> {
            var m = com.wf.mineassault.gun.BarrelModels.ofType(c, t);
            if (m == null) {
                missing.add("spare " + t);
            } else {
                used.add(m);
            }
        }));
        System.out.println("BARREL_MODELS_USED " + used);
        h.assertTrue(missing.isEmpty(), "no barrel model: " + missing);
        h.succeed();
    }
}
