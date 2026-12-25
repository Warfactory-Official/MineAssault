package com.wf.mineassault.fire.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.AttachServer;
import com.wf.mineassault.attach.Fit;
import com.wf.mineassault.attach.GunTune;
import com.wf.ahf.lagcomp.EntityHistory;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.ShotRules;
import com.wf.mineassault.fire.TriggerInput;
import com.wf.mineassault.gun.CellRef;
import com.wf.mineassault.gun.Cells;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.ahf.stance.Posture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import com.wf.wflib.platform.nbt.Nbt;

import static com.wf.mineassault.fire.gametest.FireGameTest.*;
import static com.wf.mineassault.gun.gametest.GunGameTest.rl;

/** Cell feeds, held beam, one-hand grip on a real player ({@code matestg:beamer}: energy cell, beam auto, round semi). */
@PrefixGameTestTemplate(false)
public final class MechanicsGameTest {
    static final ResourceLocation BEAMER = rl("matestg:beamer");
    static final String ENERGY = "matest_energy";
    static final long CAPACITY = 10_000;

    private MechanicsGameTest() {
    }

    /** Test cell: a stick holding {@link #ENERGY} units (custom data). */
    public static void setup() {
        Cells.ENERGY.register(MineAssault.id("gametest_stick"), new Cells.EnergySource() {
            @Override
            public long stored(ItemStack s) {
                return s.is(Items.STICK) ? Nbt.getLong(s.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag(), ENERGY) : -1;
            }

            @Override
            public long capacity(ItemStack s) {
                return CAPACITY;
            }

            @Override
            public ItemStack drained(ItemStack s, long units) {
                return cell(stored(s) - units);
            }
        });
    }

    static ItemStack cell(long units) {
        ItemStack s = new ItemStack(Items.STICK);
        CompoundTag t = new CompoundTag();
        t.putLong(ENERGY, units);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(t));
        return s;
    }

    static long units(GunState s) {
        return s.cell().map(c -> Nbt.getLong(c.stack().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag(), ENERGY)).orElse(-1L);
    }

    /** Held beam: the server emits each tick the owner holds; target burned, cell drained 400/s = 20 / tick. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80, batch = "mechanics")
    public static void beamDrainsTheCellAndBurnsTheTarget(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        s.set(s.state().withCell(Optional.of(new CellRef(cell(10_000)))));
        Husk target = target(h, lane(h, 1.5, 3.5));
        face(s.p(), target.getBoundingBox().getCenter());
        float health = target.getHealth();
        long[] tick = {1000};
        h.onEachTick(() -> {
            if (tick[0] < 1020) {
                ServerFire.trigger(s.p(), new TriggerInput(false, true, tick[0]++, 0, 0, 0, 0, 0, EntityHistory.broadcastTick(s.p().serverLevel())),
                        s.p().serverLevel().getGameTime() * 50_000_000L);
            }
        });
        h.startSequence().thenIdle(30).thenExecute(() -> {
            long drained = 10_000 - units(s.state());
            h.assertTrue(drained >= 200 && drained % 20 == 0, "cell drained per tick held: " + drained);
            h.assertTrue(target.getHealth() < health, "beam burned the target: " + target.getHealth());
            long after = units(s.state());
            h.runAfterDelay(10, () -> {
                h.assertTrue(units(s.state()) == after, "released (input stopped) => no drain");
                target.discard();
                cleanUp(h, s);
                h.succeed();
            });
        });
    }

    /** Reload: the fullest accepted cell in, the old one back in its slot; unload: cell out. */
    /**
     * A held beam whose drawn muzzle sits past ShotRules' lateral bound (a big gun carried at the hip) still fires,
     * from the eye: those ticks were dropped, so held fire landed only some of the time.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80, batch = "mechanics")
    public static void heldBeamFiresWithAFarOffMuzzle(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        s.set(s.state().withCell(Optional.of(new CellRef(cell(10_000)))));
        Husk target = target(h, lane(h, 1.5, 3.5));
        face(s.p(), target.getBoundingBox().getCenter());
        float health = target.getHealth();
        long[] tick = {1000};
        h.onEachTick(() -> {
            if (tick[0] < 1020) {
                ServerFire.trigger(s.p(), new TriggerInput(false, true, tick[0]++, 0, 0, 0.9F, -0.5F, 0.4F,
                                EntityHistory.broadcastTick(s.p().serverLevel())),
                        s.p().serverLevel().getGameTime() * 50_000_000L);
            }
        });
        h.startSequence().thenIdle(30).thenExecute(() -> {
            long drained = 10_000 - units(s.state());
            h.assertTrue(drained >= 200, "a far-off muzzle still fires every held tick: drained " + drained);
            h.assertTrue(target.getHealth() < health, "and burns the target: " + target.getHealth());
            target.discard();
            cleanUp(h, s);
            h.succeed();
        });
    }

    /** Less than one tick's draw left (perSecond / 20) is empty: otherwise the cell is never swapped and fire stalls. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 20, batch = "mechanics")
    public static void heldCellShortOfATicksDrawIsEmpty(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        GunDef d = def(s);
        long perTick = (((GunDef.Feed.Cell) d.feed()).perSecond() + 19) / 20;
        h.assertTrue(GunLogic.roundsLeft(d, s.state().withCell(Optional.of(new CellRef(cell(perTick - 1))))) == 0,
                "short of a tick's draw => no rounds left");
        h.assertTrue(GunLogic.roundsLeft(d, s.state().withCell(Optional.of(new CellRef(cell(perTick))))) > 0,
                "a full tick's draw => can fire");
        cleanUp(h, s);
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200, batch = "mechanics")
    public static void cellReloadSwapsTheFullest(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        s.set(s.state().withCell(Optional.of(new CellRef(cell(100)))));
        var inv = s.p().getInventory();
        inv.items.set(1, cell(500));
        inv.items.set(2, cell(3000));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED, "reload");
        h.startSequence().thenIdle(100).thenExecute(() -> {
            h.assertTrue(units(s.state()) == 3000, "fullest seated: " + units(s.state()));
            h.assertTrue(inv.items.get(2).is(Items.STICK) && Cells.stored((GunDef.Feed.Cell) def(s).feed(),
                    inv.items.get(2)) == 100, "old cell into its slot");
            h.assertTrue(GunActions.start(s.p(), GunActions.Kind.UNLOAD, -1) == GunActions.Result.STARTED, "unload");
        }).thenIdle(100).thenExecute(() -> {
            h.assertTrue(s.state().cell().isEmpty(), "unloaded");
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Reload from a stack of three cells: one seated, two left in the slot, the old cell placed back. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200, batch = "mechanics")
    public static void cellReloadTakesOneFromAStack(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        s.set(s.state().withCell(Optional.of(new CellRef(cell(100)))));
        var inv = s.p().getInventory();
        inv.items.set(1, cell(3000).copyWithCount(3));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED, "reload");
        h.startSequence().thenIdle(100).thenExecute(() -> {
            h.assertTrue(units(s.state()) == 3000 && s.state().cell().get().stack().getCount() == 1,
                    "one full cell seated: " + s.state().cell());
            h.assertTrue(inv.items.get(1).getCount() == 2, "slot keeps two: " + inv.items.get(1));
            GunDef.Feed.Cell feed = (GunDef.Feed.Cell) def(s).feed();
            h.assertTrue(inv.items.stream().anyMatch(i -> i.is(Items.STICK) && Cells.stored(feed, i) == 100),
                    "old cell placed back");
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** A cell the feed no longer lists: no shots, and any accepted cell replaces it. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40, batch = "mechanics")
    public static void unlistedSeatedCellIsDry(GameTestHelper h) {
        Shooter s = shooter(h, BEAMER);
        s.set(s.state().withCell(Optional.of(new CellRef(new ItemStack(Items.REDSTONE)))));
        s.p().getInventory().items.set(1, cell(100));
        h.assertTrue(GunLogic.roundsLeft(def(s), s.state()) == 0, "no shots");
        h.assertTrue(GunActions.bestCell(s.p().getInventory(), def(s), s.state()) == 1, "replaced");
        cleanUp(h, s);
        h.succeed();
    }

    /** Grip toggle: allowed gun only; one-handed => wider cone, long gun ADS refused. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40, batch = "mechanics")
    public static void oneHandGripTogglesAndCosts(GameTestHelper h) {
        Shooter rifle = shooter(h, RIFLE);
        h.assertTrue(AttachServer.handle(rifle.p(), new GunTune(GunTune.Op.GRIP, List.of(), 1, 0))
                == Fit.Refusal.TWO_HANDED, "rifle: two hands only");
        cleanUp(h, rifle);
        Shooter s = shooter(h, BEAMER);
        GunDef def = def(s);
        float two = ShotRules.cone(def, s.state(), null, Posture.STAND, 0, false, 0, 0, false);
        h.assertTrue(AttachServer.handle(s.p(), new GunTune(GunTune.Op.GRIP, List.of(), 1, 0)) == null, "toggled");
        h.assertTrue(s.state().oneHand(), "state");
        float one = ShotRules.cone(def, s.state(), null, Posture.STAND, 0, false, 0, 0, false);
        h.assertTrue(one > two * 2, "one-handed cone " + one + " vs " + two);
        h.assertTrue(Gates.adsRefused(s.p(), def, s.state()), "long gun one-handed: no ADS");
        cleanUp(h, s);
        h.succeed();
    }

    static GunDef def(Shooter s) {
        return ((GunItem) s.p().getMainHandItem().getItem()).def();
    }
}
