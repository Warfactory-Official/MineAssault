package com.wf.mineassault.fx.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.DroppedGear;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.fx.HitConfirm;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import com.wf.mineassault.gun.GunContent;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.fire.gametest.FireGameTest.aim;
import static com.wf.mineassault.fire.gametest.FireGameTest.cleanUp;
import static com.wf.mineassault.fire.gametest.FireGameTest.face;
import static com.wf.mineassault.fire.gametest.FireGameTest.lane;
import static com.wf.mineassault.fire.gametest.FireGameTest.shooter;
import static com.wf.mineassault.fire.gametest.FireGameTest.stanag;
import static com.wf.mineassault.fire.gametest.FireGameTest.target;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/** Phase 9 server side: dropped gear entity, hit confirmation to the shooter. */
@PrefixGameTestTemplate(false)
public final class FxGameTest {
    private FxGameTest() {
    }

    /** Tossed gun and magazine: vanilla item entity replaced by {@link DroppedGear}; stack + pickup delay kept. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void tossedGearBecomesDroppedGear(GameTestHelper h) {
        FireGameTest.Shooter s = shooter(h, FireGameTest.RIFLE);
        s.p().getInventory().items.set(1, new ItemStack(item(GunGameTest.STANAG.toString())));
        ItemStack gun = s.p().getMainHandItem().copy();
        s.p().drop(s.p().getInventory().removeFromSelected(true), false, true);
        s.p().getInventory().selected = 1;
        s.p().drop(s.p().getInventory().removeFromSelected(true), false, true);
        AABB near = new AABB(s.p().blockPosition()).inflate(4);
        h.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    try {
                        List<ItemEntity> items = h.getLevel().getEntitiesOfClass(ItemEntity.class, near);
                        h.assertTrue(items.size() == 2 && items.stream().allMatch(e -> e instanceof DroppedGear
                                && e.getType() == GunContent.DROPPED_GEAR.get() && e.hasPickUpDelay()),
                                "two dropped gear with pickup delay: " + items);
                        h.assertTrue(items.stream().anyMatch(e -> ItemStack.matches(e.getItem(), gun)), "gun kept");
                        ItemEntity copy = items.getFirst().copy();
                        h.assertTrue(copy instanceof DroppedGear && copy.getUUID().equals(items.getFirst().getUUID())
                                && ItemStack.matches(copy.getItem(), items.getFirst().getItem()),
                                "pickup-particle copy is dropped gear (renderer cast): " + copy);
                    } finally {
                        h.getLevel().getEntitiesOfClass(ItemEntity.class, near).forEach(ItemEntity::discard);
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /** {@code /give}: the display-only item it spawns ({@code makeFakeItem} after the join) must not stay as gear. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void giveDisplayItemLeavesNoGear(GameTestHelper h) {
        FireGameTest.Shooter s = shooter(h, FireGameTest.RIFLE);
        AABB near = new AABB(s.p().blockPosition()).inflate(4);
        ItemEntity shown = s.p().drop(new ItemStack(item(GunGameTest.STANAG.toString())), false);
        h.assertTrue(shown != null, "drop spawned nothing");
        shown.makeFakeItem();
        h.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    try {
                        List<ItemEntity> items = h.getLevel().getEntitiesOfClass(ItemEntity.class, near);
                        h.assertTrue(items.isEmpty(), "display item left behind (dupe): " + items);
                    } finally {
                        h.getLevel().getEntitiesOfClass(ItemEntity.class, near).forEach(ItemEntity::discard);
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /** Round hits a husk: body => {@code HIT}, head => {@code HEAD}; a killing hit => {@code KILL} (not the hit too). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80)
    public static void hitsAreConfirmedToTheShooter(GameTestHelper h) {
        FireGameTest.Shooter s = shooter(h, FireGameTest.RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()),
                Bolt.READY));
        Husk husk = target(h, lane(h, 1.5, 3.0));
        Vec3 chest = husk.position().add(0, 1.0, 0);
        Vec3 head = husk.position().add(0, husk.getEyeHeight(), 0);
        h.startSequence()
                .thenExecute(() -> {
                    face(s.p(), chest);
                    List<Verdict> v = s.fire(0, 100, aim(0));
                    h.assertTrue(v.equals(List.of(Verdict.FIRED)), "fired " + v);
                })
                .thenIdle(12)
                .thenExecute(() -> {
                    h.assertTrue(confirms(s).equals(List.of(HitConfirm.Kind.HIT)), "hit: " + confirms(s));
                    s.sent().clear();
                    husk.setHealth(husk.getMaxHealth());
                    face(s.p(), head);
                    List<Verdict> v = s.fire(1, 102, aim(0));
                    h.assertTrue(v.equals(List.of(Verdict.FIRED)), "fired at head " + v);
                })
                .thenIdle(12)
                .thenExecute(() -> {
                    h.assertTrue(confirms(s).equals(List.of(HitConfirm.Kind.HEAD)), "head: " + confirms(s));
                    s.sent().clear();
                    husk.setHealth(1);
                    face(s.p(), chest);
                    List<Verdict> v = s.fire(2, 104, aim(0));
                    h.assertTrue(v.equals(List.of(Verdict.FIRED)), "fired again " + v);
                })
                .thenIdle(4)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(confirms(s).equals(List.of(HitConfirm.Kind.KILL)), "kill: " + confirms(s));
                    } finally {
                        husk.discard();
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    static List<HitConfirm.Kind> confirms(FireGameTest.Shooter s) {
        return s.sent().stream().filter(HitConfirm.class::isInstance).map(p -> ((HitConfirm) p).kind()).toList();
    }
}
