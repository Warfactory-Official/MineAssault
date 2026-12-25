package com.wf.mineassault.attach.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.*;
import com.wf.mineassault.attach.GunTune.Op;
import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.gametest.GunGameTest;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.nvg.api.NvgComponents;
import com.wf.wflib.nvg.api.NvgContent;
import com.wf.wflib.nvg.api.NvgState;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static com.wf.mineassault.fire.gametest.FireGameTest.*;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/**
 * Attachments through {@link AttachServer} (the {@link GunTune} handler) and zeroed fire through {@link ServerFire}.
 * Carbine (PACK: test packs): 200 mm rail at 50 mm, irons 60 mm; optic 60 mm long, sight 40 mm, piggy slot 55 mm;
 * rmr 20 mm long, sight 20 mm; magnifier 50 mm; offset mount 25 mm, its slot 30 mm at 45 deg.
 */
@PrefixGameTestTemplate(false)
public final class AttachGameTest {
    static final ResourceLocation CARBINE = Ids.parse("matestg:carbine");

    private AttachGameTest() {
    }

    private static FakePlayer gunner(GameTestHelper h, String... inventory) {
        FakePlayer p = GunGameTest.player(h, CARBINE);
        for (int i = 0; i < inventory.length; i++) {
            p.getInventory().items.set(1 + i, new ItemStack(item(inventory[i])));
        }
        return p;
    }

    @Nullable
    private static Fit.Refusal tune(FakePlayer p, Op op, List<Slot> path, int a, int b) {
        return AttachServer.handle(p, new GunTune(op, path, a, b));
    }

    private static int count(Inventory inv, String id) {
        return inv.countItem(item(id).value());
    }

    /** Fit / slide refused past the rail and on overlap; accepted placements consume the item; remove returns the tree. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void railFitAndOverlapRefused(GameTestHelper h) {
        FakePlayer p = gunner(h, "matest:optic", "matest:magnifier", "matest:offset_mount", "matest:rmr");
        List<Slot> sight = List.of(Slot.SIGHT);
        List<Slot> mag = List.of(Slot.MAGNIFIER);
        List<Slot> mount = List.of(Slot.MOUNT);
        List<Slot> piggy = List.of(Slot.SIGHT, Slot.SIGHT);
        h.assertTrue(tune(p, Op.FIT, sight, 1, 0) == null, "optic at [0, 60)");
        h.assertTrue(count(p.getInventory(), "matest:optic") == 0, "optic taken from the inventory");
        h.assertTrue(tune(p, Op.FIT, mag, 2, 5) == Fit.Refusal.RAIL_OVERLAP, "magnifier [50, 100) overlaps");
        h.assertTrue(count(p.getInventory(), "matest:magnifier") == 1, "refused fit keeps the item");
        h.assertTrue(tune(p, Op.FIT, mag, 2, 16) == Fit.Refusal.RAIL_RANGE, "magnifier past the rail end");
        h.assertTrue(tune(p, Op.FIT, mag, 2, 6) == null, "magnifier [60, 110)");
        h.assertTrue(tune(p, Op.FIT, mount, 3, 18) == Fit.Refusal.RAIL_RANGE, "mount [180, 205) past 200");
        h.assertTrue(tune(p, Op.FIT, mount, 3, 17) == null, "mount [170, 195)");
        h.assertTrue(tune(p, Op.SLIDE, sight, 1, 0) == Fit.Refusal.RAIL_OVERLAP, "optic slid onto the magnifier");
        h.assertTrue(tune(p, Op.SLIDE, mag, 13, 0) == Fit.Refusal.RAIL_OVERLAP, "magnifier [130, 180) onto the mount");
        h.assertTrue(tune(p, Op.SLIDE, mag, 12, 0) == null, "magnifier [120, 170)");
        h.assertTrue(tune(p, Op.SLIDE, sight, 6, 0) == null, "optic [60, 120)");
        h.assertTrue(tune(p, Op.SLIDE, sight, -1, 0) == Fit.Refusal.RAIL_RANGE, "before the rail start");
        h.assertTrue(tune(p, Op.SLIDE, List.of(Slot.BARREL), 0, 0) == Fit.Refusal.EMPTY, "nothing to slide");
        h.assertTrue(tune(p, Op.FIT, piggy, 4, 0) == null, "rmr piggyback on the optic");
        GunState s = Guns.state(p.getMainHandItem());
        h.assertTrue(s.attachments().get(Slot.SIGHT).notch() == 6 && s.attachments().get(Slot.MAGNIFIER).notch() == 12
                && s.attachments().get(Slot.MOUNT).notch() == 17, "notches " + s.attachments());
        h.assertTrue(s.attachments().get(Slot.SIGHT).children().get(Slot.SIGHT).item().equals(item("matest:rmr")),
                "piggyback in the tree");
        h.assertTrue(tune(p, Op.REMOVE, sight, 0, 0) == null, "optic removed");
        h.assertTrue(count(p.getInventory(), "matest:optic") == 1 && count(p.getInventory(), "matest:rmr") == 1,
                "optic and its rmr back");
        int rmr = p.getInventory().findSlotMatchingItem(new ItemStack(item("matest:rmr")));
        h.assertTrue(tune(p, Op.FIT, piggy, rmr, 0) == Fit.Refusal.NO_SLOT, "no optic => no piggy slot");
        h.assertTrue(tune(p, Op.FIT, List.of(Slot.GRIP), rmr, 0) == Fit.Refusal.NO_SLOT, "carbine has no grip slot");
        h.assertTrue(tune(p, Op.FIT, sight, 0, 0) == Fit.Refusal.NO_ITEM, "slot 0 = the gun");
        h.succeed();
    }

    /** PiP sensors: off -> nvg -> thermal per mount; past the list, no sensors, empty slot => refused. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void sightSensorChecked(GameTestHelper h) {
        FakePlayer p = gunner(h, "matest:optic");
        List<Slot> sight = List.of(Slot.SIGHT);
        h.assertTrue(tune(p, Op.SENSOR, sight, 1, 0) == Fit.Refusal.NO_SENSOR, "empty slot");
        h.assertTrue(tune(p, Op.FIT, sight, 1, 0) == null, "optic");
        h.assertTrue(tune(p, Op.SENSOR, sight, 1, 0) == Fit.Refusal.NO_SENSOR, "optic has no sensors");
        // Carbine rail does not accept it: seated directly (SENSOR checks the mount, not the fit).
        ItemStack gun = p.getMainHandItem();
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:pip_scope"), 0, 0, Map.of()))));
        h.assertTrue(tune(p, Op.SENSOR, sight, 3, 0) == Fit.Refusal.NO_SENSOR, "past thermal");
        h.assertTrue(tune(p, Op.SENSOR, sight, 2, 0) == null, "thermal");
        h.assertTrue(Guns.state(p.getMainHandItem()).attachments().get(Slot.SIGHT).sensor() == 2, "stored");
        h.assertTrue(tune(p, Op.SENSOR, sight, 0, 0) == null, "off");
        h.succeed();
    }

    /** Night vision down + PiP sight => ADS refused; goggle up, or a non-PiP sight => allowed. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void nvgRefusesPipAds(GameTestHelper h) {
        FakePlayer p = gunner(h);
        ItemStack gun = p.getMainHandItem();
        GunDef def = ((GunItem) gun.getItem()).def();
        ItemStack nvg = new ItemStack(NvgContent.NVG_PVS14.get());
        nvg.set(NvgComponents.STATE.get(), new NvgState(true, false, 0.7f));
        p.setItemSlot(EquipmentSlot.HEAD, nvg);
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:pip_scope"), 0, 0, Map.of()))));
        h.assertTrue(Gates.adsRefused(p, def, Guns.state(gun)), "PiP + goggle down allowed");
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:red_dot"), 0, 0, Map.of()))));
        h.assertFalse(Gates.adsRefused(p, def, Guns.state(gun)), "red dot refused");
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:pip_scope"), 0, 0, Map.of()))));
        nvg.set(NvgComponents.STATE.get(), new NvgState(false, false, 0.7f));
        h.assertFalse(Gates.adsRefused(p, def, Guns.state(gun)), "goggle up refused");
        h.succeed();
    }

    /** Hip-carried gun: no aiming on its irons, aiming through a fitted sight. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void hipGunAimsOnlyThroughAFittedSight(GameTestHelper h) {
        FakePlayer p = GunGameTest.player(h, Ids.parse("matestg:open_smg"));
        ItemStack gun = p.getMainHandItem();
        GunDef def = ((GunItem) gun.getItem()).def();
        h.assertTrue(def.pose().hold() == GunDef.Hold.HIP, "open_smg is hip-carried");
        Guns.set(gun, Guns.state(gun).withTree(Map.of()));
        h.assertTrue(Gates.adsRefused(p, def, Guns.state(gun)), "irons: aimed");
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:red_dot"), 0, 0, Map.of()))));
        h.assertFalse(Gates.adsRefused(p, def, Guns.state(gun)), "red dot: refused");
        h.succeed();
    }

    /** Active rangefinder: reading in [1, maxRange] => mount zero; step zero clears it; passive / none refused. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void rangedZeroChecked(GameTestHelper h) {
        FakePlayer p = gunner(h);
        List<Slot> sight = List.of(Slot.SIGHT);
        GunDef def = ((GunItem) p.getMainHandItem().getItem()).def();
        ItemStack gun = p.getMainHandItem();
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:red_dot"), 0, 0, Map.of()))));
        h.assertTrue(tune(p, Op.RANGE, sight, 400, 0) == Fit.Refusal.NO_RANGEFINDER, "passive");
        Guns.set(gun, Guns.state(gun).withTree(Map.of(Slot.SIGHT, new Mount(item("matest:pip_scope"), 0, 0, Map.of()))));
        h.assertTrue(tune(p, Op.RANGE, sight, 0, 0) == Fit.Refusal.NO_RANGEFINDER, "0 m");
        h.assertTrue(tune(p, Op.RANGE, sight, 801, 0) == Fit.Refusal.NO_RANGEFINDER, "past maxRange 800");
        h.assertTrue(tune(p, Op.RANGE, sight, 437, 0) == null, "437 m");
        GunState s = Guns.state(gun);
        h.assertTrue(s.attachments().get(Slot.SIGHT).range() == 437 && Sights.active(def, s).zeroRange() == 437,
                "ranged zero " + s.attachments());
        h.assertTrue(tune(p, Op.ZERO, sight, 0, 0) == null, "step zero");
        s = Guns.state(gun);
        h.assertTrue(s.attachments().get(Slot.SIGHT).range() == 0 && Sights.active(def, s).zeroRange() == 100,
                "step clears range " + s.attachments());
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void sightSettingsChecked(GameTestHelper h) {
        FakePlayer p = gunner(h, "matest:optic", "matest:magnifier");
        h.assertTrue(tune(p, Op.SIGHT, List.of(), 1, 0) == null, "irons: canted point aim is sight 1");
        h.assertTrue(tune(p, Op.SIGHT, List.of(), 2, 0) == Fit.Refusal.NO_SIGHT, "irons + canted only");
        h.assertTrue(tune(p, Op.SIGHT, List.of(), 0, 0) == null, "back to irons");
        h.assertTrue(tune(p, Op.ZERO, List.of(), 3, 0) == Fit.Refusal.NO_ZERO, "iron zeros 100/300/800");
        h.assertTrue(tune(p, Op.ZERO, List.of(), 2, 0) == null, "iron zero 800");
        h.assertTrue(tune(p, Op.MAGNIFIER, List.of(), 1, 0) == Fit.Refusal.NO_MAGNIFIER, "no magnifier");
        h.assertTrue(tune(p, Op.FIT, List.of(Slot.SIGHT), 1, 0) == null, "optic");
        h.assertTrue(tune(p, Op.ZERO, List.of(Slot.SIGHT), 1, 0) == null, "optic zero 300");
        h.assertTrue(tune(p, Op.ZERO, List.of(Slot.MOUNT), 1, 0) == Fit.Refusal.NO_SIGHT, "nothing there");
        h.assertTrue(tune(p, Op.FIT, List.of(Slot.MAGNIFIER), 2, 8) == null, "magnifier");
        h.assertTrue(tune(p, Op.MAGNIFIER, List.of(), 1, 0) == null, "flip up");
        GunState s = Guns.state(p.getMainHandItem());
        h.assertTrue(s.ironZero() == 2 && s.attachments().get(Slot.SIGHT).zero() == 1 && s.magnifier(), "state " + s);
        h.assertTrue(tune(p, Op.REMOVE, List.of(Slot.MAGNIFIER), 0, 0) == null && !Guns.state(p.getMainHandItem())
                .magnifier(), "removing the magnifier folds it");
        h.succeed();
    }

    /**
     * Rifle grip underbarrel (40 mm, capacity 1, open; no clips => loadStart 8 t + loadEnd 8 t): selection needs one
     * fitted; reload fills its mount, rifle magazine untouched; removal returns item + rounds, selection cleared.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void underbarrelLoadsItsOwnTube(GameTestHelper h) {
        FakePlayer p = GunGameTest.player(h, Ids.parse("matestg:rifle"));
        p.getInventory().items.set(1, new ItemStack(item("matest:underbarrel")));
        ResourceLocation grenade = Ids.parse("matest:r40mm");
        p.getInventory().items.set(2, AmmoItems.stack(grenade, 2));
        h.assertTrue(tune(p, Op.UNDER, List.of(), 1, 0) == Fit.Refusal.NO_WEAPON, "nothing to select");
        h.assertTrue(tune(p, Op.FIT, List.of(Slot.GRIP), 1, 0) == null, "fitted");
        h.assertTrue(tune(p, Op.UNDER, List.of(), 1, 0) == null && Guns.state(p.getMainHandItem()).under(), "armed");
        var mag = Guns.state(p.getMainHandItem()).mag();
        h.assertTrue(GunActions.start(p, GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED, "load started");
        h.startSequence()
                .thenIdle(18)
                .thenExecute(() -> {
                    GunState s = Guns.state(p.getMainHandItem());
                    h.assertTrue(s.attachments().get(Slot.GRIP).rounds().total() == 1, "tube loaded " + s);
                    h.assertTrue(s.mag().equals(mag), "rifle feed untouched");
                    h.assertTrue(new PlayerRounds(p).count(grenade) == 1, "one taken");
                    h.assertTrue(tune(p, Op.REMOVE, List.of(Slot.GRIP), 0, 0) == null, "removed");
                    h.assertFalse(Guns.state(p.getMainHandItem()).under(), "selection cleared");
                    h.assertTrue(new PlayerRounds(p).count(grenade) == 2, "round returned");
                    h.assertTrue(count(p.getInventory(), "matest:underbarrel") == 1, "item returned");
                })
                .thenSucceed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void weaponLightNeedsAFlashlight(GameTestHelper h) {
        FakePlayer p = gunner(h, "matest:flashlight");
        h.assertTrue(tune(p, Op.LIGHT, List.of(), 1, 0) == Fit.Refusal.NO_LIGHT, "no flashlight");
        h.assertTrue(tune(p, Op.FIT, List.of(Slot.FLASHLIGHT), 1, 8) == null, "flashlight");
        h.assertTrue(tune(p, Op.LIGHT, List.of(), 1, 0) == null && WeaponLight.shining(((GunItem) p.getMainHandItem().getItem()).def(), Guns.state(p.getMainHandItem())),
                "on");
        h.assertTrue(tune(p, Op.REMOVE, List.of(Slot.FLASHLIGHT), 0, 0) == null
                && !Guns.state(p.getMainHandItem()).light(), "removing the last flashlight turns it off");
        h.succeed();
    }

    /**
     * One zeroed shot: sight setup, expected bore from the eye in the sight frame (mm), zero index; {@code muzzle}
     * (right, up, along the sight line, m) = drawn-model origin sent instead of the no-model one, null none.
     */
    private record Case(String name, Map<Slot, Mount> tree, int sight, double boreX, double boreY, int zero,
                        @Nullable Vec3 muzzle) {
        Case(String name, Map<Slot, Mount> tree, int sight, double boreX, double boreY, int zero) {
            this(name, tree, sight, boreX, boreY, zero, null);
        }
    }

    private record Flight(Case c, long key, Vec3 eye, Vec3 aim, double range, List<Vec3> path) {
    }

    /**
     * Per sight (iron, optic, piggyback rmr, canted rmr) and zero 100 / 300 / 800: shot sent from the client's no-model
     * origin ({@link Zeroing#shotOrigin} = bore, sight frame offset) leaves there and crosses the sight line at the zero range within 1 cm (WFLib flight, dragged round).
     * Model muzzle 13 cm over the eye (pack height 60 mm under it; Levka VSS kind): zeroed from where it leaves.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 400)
    public static void zeroHitsAtRangePerSight(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        FireGameTest.Shooter s = FireGameTest.player(h, CARBINE, lane(h, 1.5, 0.5));
        s.p().setXRot(-15);
        s.p().setYRot(0);
        Mount optic = new Mount(item("matest:optic"), 0, 0, Map.of());
        Mount rmr = Mount.of(item("matest:rmr"), 0);
        double r45 = Math.toRadians(45);
        double gx = 50 * Math.sin(r45), gy = 50 + 50 * Math.cos(r45);
        List<Case> cases = new ArrayList<>();
        for (int z = 0; z < 3; z++) {
            cases.add(new Case("iron", Map.of(), 0, 0, -60, z));
            cases.add(new Case("canted point", Map.of(), 1, 0, -60 - Sights.CANT_LIFT_MM, z));
            cases.add(new Case("optic", Map.of(Slot.SIGHT, optic.withZero(z)), 0, 0, -90, z));
            cases.add(new Case("piggyback", Map.of(Slot.SIGHT, optic.withChildren(Map.of(Slot.SIGHT, rmr.withZero(z)))),
                    1, 0, -125, z));
            cases.add(new Case("canted", Map.of(Slot.MOUNT, new Mount(item("matest:offset_mount"), 10, 0,
                    Map.of(Slot.SIGHT, rmr.withZero(z)))), 1, -gx * Math.cos(r45) + gy * Math.sin(r45),
                    -gx * Math.sin(r45) - gy * Math.cos(r45), z));
        }
        cases.add(new Case("iron, model muzzle", Map.of(), 0, 0, -60, 0, new Vec3(0.03, 0.13, 0.75)));
        double[] ranges = {100, 300, 800};
        List<Flight> flights = new ArrayList<>();
        GunDef def = ((GunItem) s.p().getMainHandItem().getItem()).def();
        Round round = Round.of(GunGameTest.rl("matest:r556_match"));
        h.assertTrue(Zeroing.shotOrigin(new Vector3f(0.1F, -0.2F, 0.9F), def, s.state(), round, Vec3.ZERO)
                .equals(new Vec3(0.1F, -0.2F, 0.9F)), "model muzzle kept");
        GunState base = s.state().withMag(Optional.of(stanag(runs(1, GunGameTest.rl("matest:r556_match"), 30))))
                .withChamber(Optional.of(GunGameTest.rl("matest:r556_match")), Bolt.READY);
        for (int i = 0; i < cases.size(); i++) {
            Case c = cases.get(i);
            s.set(base.withAttachments(c.tree).withSight(c.sight).withIronZero(c.tree.isEmpty() ? c.zero : 0));
            ServerFire.forget(s.p());
            s.sent().clear();
            Vec3 eye = s.p().getEyePosition();
            Vec3 aim = Vec3.directionFromRotation(s.p().getXRot(), s.p().getYRot()).normalize();
            Vec3 right = aim.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 up = right.cross(aim);
            Vec3 want = right.scale(c.boreX / 1000).add(up.scale(c.boreY / 1000));
            Vec3 o = Zeroing.shotOrigin(null, def, s.state(), round, aim);
            h.assertTrue(o.distanceTo(want) < 1e-6, c.name + ": no-model origin " + o + ", bore " + want);
            if (c.muzzle != null) {
                o = want = right.scale(c.muzzle.x).add(up.scale(c.muzzle.y)).add(aim.scale(c.muzzle.z));
            }
            Vec3 bore = eye.add(want);
            List<Verdict> v = s.fire(0, 100, new FireShot.Shot(0, 0, 0, (float) o.x, (float) o.y, (float) o.z));
            h.assertTrue(v.equals(List.of(Verdict.FIRED)), c.name + ": verdict " + v);
            long key = s.acks().getFirst().roundKeys()[0];
            Vec3 at = Rounds.position(level, key);
            h.assertTrue(at.distanceTo(bore) < 1e-6, c.name + ": launched at " + at + ", bore " + bore);
            List<Vec3> path = new ArrayList<>(List.of(at));
            flights.add(new Flight(c, key, eye, aim, ranges[c.zero], path));
        }
        h.onEachTick(() -> {
            for (Flight f : flights) {
                Vec3 at = Rounds.position(level, f.key);
                if (at != null && !at.equals(f.path.getLast())) {
                    f.path.add(at);
                }
            }
        });
        h.succeedWhen(() -> {
            for (Flight f : flights) {
                Vec3 last = f.path.getLast();
                if (last.subtract(f.eye).dot(f.aim) < f.range) {
                    h.assertTrue(Rounds.position(level, f.key) != null, f.c.name + " zero " + f.range
                            + ": round ended short at " + last);
                    h.fail(f.c.name + " zero " + f.range + ": in flight");
                }
            }
            try {
                for (Flight f : flights) {
                    Vec3 hit = crossing(f);
                    Vec3 want = f.eye.add(f.aim.scale(f.range));
                    h.assertTrue(hit.distanceTo(want) < 0.01, f.c.name + " zero " + f.range + ": crossed "
                            + hit.distanceTo(want) + " off the sight line");
                }
            } finally {
                flights.forEach(f -> Rounds.destroy(level, f.key));
                cleanUp(h, s);
            }
        });
    }

    /** Sampled path (straight between ticks) through the plane {@code (x - eye) . aim = range}. */
    private static Vec3 crossing(Flight f) {
        for (int i = 1; i < f.path.size(); i++) {
            double a = f.path.get(i - 1).subtract(f.eye).dot(f.aim) - f.range;
            double b = f.path.get(i).subtract(f.eye).dot(f.aim) - f.range;
            if (b >= 0) {
                return f.path.get(i - 1).lerp(f.path.get(i), a / (a - b));
            }
        }
        throw new IllegalStateException("never crossed");
    }
}
