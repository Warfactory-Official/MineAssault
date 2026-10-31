package com.wf.mineassault.guided.gametest;

import com.wf.wflib.recon.api.SignatureProviders;
import com.wf.wflib.recon.api.SignatureProvider;
import com.wf.wflib.recon.api.Signature;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.guided.api.event.GuidedLaunchEvent;
import com.wf.mineassault.guided.GuidedServer;
import com.wf.mineassault.guided.LockTrack;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.guided.GuidedLock;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.missile.api.MissileEntity;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.missile.api.SeekerDecoy;
import com.wf.wflib.missile.api.SeekerMode;
import com.wf.wflib.recon.api.Band;
import com.wf.wflib.round.api.RocketEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.fire.gametest.FireGameTest.Shooter;
import static com.wf.mineassault.fire.gametest.FireGameTest.aim;
import static com.wf.mineassault.fire.gametest.FireGameTest.face;
import static com.wf.mineassault.gun.gametest.GunGameTest.rl;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/**
 * Lock-on + guided launch on a real {@link net.minecraft.server.level.ServerPlayer} (ADS through AHF). Lane vertical
 * (surface-to-air): shooter at the arena, targets above in its chunk column, 3x3 chunks forced.
 */
@PrefixGameTestTemplate(false)
public final class GuidedGameTest {
    static final ResourceLocation STINGER = rl("matestg:stinger_placeholder");
    static final ResourceLocation STINGER_AIR = rl("matestg:stinger_air");
    static final ResourceLocation FREE = rl("matestg:guided_free");
    static final ResourceLocation DISPOSABLE = rl("matestg:disposable");
    static final ResourceLocation DISPOSABLE_SPENT = rl("matestg:disposable_spent");
    static final ResourceLocation ROUND = rl("matest:stinger");
    /** Entity tag => THERMAL 1.0 (a running engine); untagged husk => fallback, THERMAL 0. */
    public static final String HOT = "matest_hot";
    static final List<GuidedLaunchEvent> LAUNCHES = new CopyOnWriteArrayList<>();
    /** Missile relative to target per tick, for the failure message. */
    static final StringBuilder TRACE = new StringBuilder();

    public static void setup() {
        NeoForge.EVENT_BUS.addListener(GuidedLaunchEvent.class, LAUNCHES::add);
        SignatureProviders.PROVIDERS.register(MineAssault.id("gametest_hot"), 1000, new SignatureProvider() {
            @Nullable
            @Override
            public Signature of(Entity e) {
                return e.getTags().contains(HOT) ? new Signature(1, 0, 1, 0, 0) : null;
            }
        });
    }

    private GuidedGameTest() {
    }

    static Vec3 base(GameTestHelper h) {
        return Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
    }

    static void force(GameTestHelper h, boolean on) {
        ChunkPos c = new ChunkPos(h.absolutePos(new BlockPos(1, 2, 1)));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                h.getLevel().setChunkForced(c.x + dx, c.z + dz, on);
            }
        }
    }

    static Husk husk(GameTestHelper h, Vec3 at, boolean hot) {
        Husk husk = FireGameTest.target(h, at);
        if (hot) {
            husk.addTag(HOT);
        }
        return husk;
    }

    /** NoGravity, never moved after spawn: {@link Entity#onGround()} reads its vanilla-default true. */
    static ArmorStand airTarget(GameTestHelper h, Vec3 at, boolean hot) {
        ArmorStand a = new ArmorStand(EntityType.ARMOR_STAND, h.getLevel());
        a.moveTo(at.x, at.y, at.z, 0, 0);
        a.setNoGravity(true);
        a.setInvisible(true);
        if (hot) {
            a.addTag(HOT);
        }
        h.getLevel().addFreshEntity(a);
        return a;
    }

    static Shooter shooter(GameTestHelper h, ResourceLocation gun) {
        force(h, true);
        return FireGameTest.player(h, gun, base(h));
    }

    static boolean ads(Shooter s, boolean on) {
        return AhfStance.request(s.p(), new StanceRequest(Posture.STAND, 0, 0, 0, Rest.NONE, on, 0, 0));
    }

    static int target(Shooter s) {
        LockTrack t = GuidedServer.track(s.p());
        return t == null ? LockTrack.NONE : t.target();
    }

    static boolean locked(Shooter s, GuidedDef g) {
        LockTrack t = GuidedServer.track(s.p());
        return t != null && t.locked(g.lockTicks());
    }

    static GuidedDef guided(ResourceLocation gun) {
        return MineAssault.content().guns().get(gun).guided();
    }

    static void done(GameTestHelper h, Shooter s, Entity... es) {
        for (Entity e : es) {
            e.discard();
        }
        FireGameTest.cleanUp(h, s);
        force(h, false);
    }

    /**
     * Hot target 2 deg off the sight line, cold one on it: hot acquired (signature gate), not while hip;
     * LOCKED exactly {@code lockTicks - 1} ticks after acquisition, never earlier; LOCKED synced to the shooter.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 120)
    public static void lockAcquiresAfterLockTimeNotBefore(GameTestHelper h) {
        Shooter s = shooter(h, STINGER);
        GuidedDef g = guided(STINGER);
        Vec3 eye = s.p().getEyePosition();
        Husk cold = husk(h, eye.add(0, 30, 0), false);
        Husk hot = husk(h, eye.add(Math.tan(Math.toRadians(2)) * 30, 30, 0), true);
        face(s.p(), cold.getBoundingBox().getCenter());
        int[] tick = {0};
        int[] acquired = {-1};
        int[] lockedAt = {-1};
        boolean[] wrong = {false};
        h.startSequence()
                .thenExecuteFor(10, () -> wrong[0] |= target(s) != LockTrack.NONE)
                .thenExecute(() -> h.assertTrue(ads(s, true), "ads"))
                .thenExecuteFor(g.lockTicks() + 20, () -> {
                    tick[0]++;
                    int t = target(s);
                    if (t != LockTrack.NONE && t != hot.getId()) {
                        wrong[0] = true;
                    }
                    if (t == hot.getId() && acquired[0] < 0) {
                        acquired[0] = tick[0];
                    }
                    if (locked(s, g) && lockedAt[0] < 0) {
                        lockedAt[0] = tick[0];
                    }
                })
                .thenExecute(() -> {
                    try {
                        h.assertFalse(wrong[0], "target while hip, or the cold husk");
                        h.assertTrue(acquired[0] > 0 && lockedAt[0] > 0, "acquired " + acquired[0] + ", locked "
                                + lockedAt[0]);
                        h.assertTrue(lockedAt[0] - acquired[0] == g.lockTicks() - 1, "locked "
                                + (lockedAt[0] - acquired[0]) + " ticks after acquisition, lockTicks " + g.lockTicks());
                        h.assertTrue(s.sent().stream().anyMatch(p -> p instanceof GuidedLock l && l.locked()
                                && l.target() == hot.getId()), "LOCKED not synced");
                    } finally {
                        done(h, s, cold, hot);
                    }
                })
                .thenSucceed();
    }

    /**
     * {@code targets: air}: a NoGravity target spawned once and never moved, nothing below it, locks despite
     * {@link Entity#onGround()} reading its vanilla-default true (the live collision probe, not the stale flag,
     * gates the classification). Grounded target (husk standing on the arena floor) with the same gun: never locked.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 120)
    public static void airTargetLocksDespiteStaleOnGroundFlag(GameTestHelper h) {
        Shooter s = shooter(h, STINGER_AIR);
        GuidedDef g = guided(STINGER_AIR);
        Vec3 eye = s.p().getEyePosition();
        ArmorStand hot = airTarget(h, eye.add(0, 30, 0), true);
        BlockPos floor = new BlockPos(4, 1, 1);
        h.setBlock(floor, Blocks.STONE.defaultBlockState());
        Husk grounded = husk(h, Vec3.atBottomCenterOf(h.absolutePos(floor.above())), true);
        face(s.p(), hot.getBoundingBox().getCenter());
        boolean[] lockedGrounded = {false};
        h.startSequence()
                .thenExecute(() -> h.assertTrue(ads(s, true), "ads"))
                .thenIdle(g.lockTicks() + 5)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(locked(s, g), "air target never locked; onGround=" + hot.onGround());
                        face(s.p(), grounded.getBoundingBox().getCenter());
                    } finally {
                        hot.discard();
                    }
                })
                .thenIdle(g.lockTicks() + 5)
                .thenExecute(() -> {
                    try {
                        lockedGrounded[0] = GuidedServer.track(s.p()) != null && GuidedServer.track(s.p())
                                .locked(g.lockTicks());
                        h.assertFalse(lockedGrounded[0], "grounded target locked by an air-only gun");
                    } finally {
                        done(h, s, grounded);
                    }
                })
                .thenSucceed();
    }

    /** Look-away within grace: target and progress kept; past grace: reset. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 120)
    public static void losingAimResets(GameTestHelper h) {
        Shooter s = shooter(h, STINGER);
        GuidedDef g = guided(STINGER);
        Vec3 eye = s.p().getEyePosition();
        Husk hot = husk(h, eye.add(0.5, 30, 0), true);
        Vec3 away = eye.add(30, 30, 0);
        int[] progress = {0};
        h.startSequence()
                .thenExecute(() -> {
                    face(s.p(), hot.getBoundingBox().getCenter());
                    h.assertTrue(ads(s, true), "ads");
                })
                .thenIdle(10)
                .thenExecute(() -> {
                    h.assertTrue(target(s) == hot.getId(), "not acquired");
                    progress[0] = GuidedServer.track(s.p()).progress();
                    face(s.p(), away);
                })
                .thenIdle(g.graceTicks() - 1)
                .thenExecute(() -> {
                    h.assertTrue(target(s) == hot.getId(), "dropped within grace");
                    h.assertTrue(GuidedServer.track(s.p()).progress() == progress[0], "progress moved while lost");
                    face(s.p(), hot.getBoundingBox().getCenter());
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    h.assertTrue(GuidedServer.track(s.p()).progress() > progress[0], "not resumed");
                    face(s.p(), away);
                })
                .thenIdle(g.graceTicks() + 2)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(target(s) == LockTrack.NONE, "kept past grace");
                        h.assertTrue(GuidedServer.track(s.p()).progress() == 0, "progress kept past grace");
                    } finally {
                        done(h, s, hot);
                    }
                })
                .thenSucceed();
    }

    /**
     * Locked shot: IR missile designated on the target, launch event posted; target crossing at 0.5 b/t is hit
     * (first 24 ticks; straight flight to the launch aim point misses by blocks, proximity 1.5).
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void lockedShotHomesAndHits(GameTestHelper h) {
        TRACE.setLength(0);
        Shooter s = shooter(h, STINGER);
        GuidedDef g = guided(STINGER);
        s.set(s.state().withInternal(runs(1, ROUND, 1)));
        Vec3 eye = s.p().getEyePosition();
        Husk hot = husk(h, eye.add(0, 50, -3), true);
        MissileEntity[] m = {null};
        int[] hitAt = {-1};
        int[] t = {0};
        h.startSequence()
                .thenExecute(() -> {
                    face(s.p(), hot.getBoundingBox().getCenter());
                    h.assertTrue(ads(s, true), "ads");
                })
                .thenIdle(g.lockTicks() + 5)
                .thenExecute(() -> {
                    h.assertTrue(locked(s, g), "not locked");
                    LAUNCHES.clear();
                    List<Verdict> v = s.fire(0, 100, aim(0));
                    h.assertTrue(v.equals(List.of(Verdict.FIRED)), "fire: " + v);
                    Entity e = h.getLevel().getEntity((int) s.acks().getFirst().roundKeys()[0]);
                    h.assertTrue(e instanceof MissileEntity, "no missile: " + e);
                    m[0] = (MissileEntity) e;
                    h.assertTrue(hot.getUUID().equals(m[0].seeker().getDesignatedTargetId()), "not designated");
                    h.assertTrue(m[0].seeker().mode() == SeekerMode.INFRARED, "seeker " + m[0].seeker().mode());
                    h.assertTrue(LAUNCHES.size() == 1 && LAUNCHES.getFirst().target() == hot
                            && LAUNCHES.getFirst().missile() == m[0], "launch event " + LAUNCHES);
                    h.assertTrue(target(s) == LockTrack.NONE, "lock kept after the shot");
                })
                .thenExecuteFor(80, () -> {
                    if (m[0] == null) {
                        return;
                    }
                    t[0]++;
                    if (t[0] <= 30 && m[0].isAlive()) {
                        TRACE.append(String.format("%n%d %s v=%s ph=%s des=%s tgt=%s", t[0],
                                m[0].position().subtract(hot.position()), m[0].getDeltaMovement(),
                                m[0].flight().getPhase(), m[0].seeker().getDesignatedTargetId() != null,
                                m[0].flight().getTarget() == null ? null : m[0].flight().getTarget().subtract(hot.position())));
                    }
                    if (hot.isAlive() && t[0] <= 24) {
                        hot.setPos(hot.getX() + 0.5, hot.getY(), hot.getZ());
                    }
                    if (hitAt[0] < 0 && (!hot.isAlive() || hot.getHealth() < hot.getMaxHealth())) {
                        hitAt[0] = t[0];
                    }
                })
                .thenExecute(() -> {
                    try {
                        h.assertTrue(m[0] != null && hitAt[0] > 0, "target never hit; missile "
                                + (m[0] == null ? null : m[0].position() + " alive " + m[0].isAlive()) + ", target "
                                + hot.position() + TRACE);
                    } finally {
                        if (m[0] != null) {
                            m[0].discard();
                        }
                        done(h, s, hot);
                    }
                })
                .thenSucceed();
    }

    /** requireLock without lock: refused, round kept. requireLock false: fires, no designated target. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void unlockedShotRefusedOrUnguided(GameTestHelper h) {
        Shooter s = shooter(h, STINGER);
        s.set(s.state().withInternal(runs(1, ROUND, 1)));
        List<Verdict> v = s.fire(0, 100, aim(0));
        h.assertTrue(v.equals(List.of(Verdict.NO_LOCK)), "stinger unlocked: " + v);
        h.assertTrue(s.left() == 1, "round consumed by a refused shot");
        Shooter f = FireGameTest.player(h, FREE, base(h).add(2, 0, 0));
        f.set(f.state().withInternal(runs(1, ROUND, 1)));
        List<Verdict> fv = f.fire(0, 100, aim(0));
        Entity e = fv.equals(List.of(Verdict.FIRED)) ? h.getLevel().getEntity((int) f.acks().getFirst()
                .roundKeys()[0]) : null;
        try {
            h.assertTrue(fv.equals(List.of(Verdict.FIRED)), "free unlocked: " + fv);
            h.assertTrue(e instanceof MissileEntity mm && mm.seeker().getDesignatedTargetId() == null,
                    "unguided missile expected: " + e);
            h.assertTrue(f.left() == 0, "round not consumed");
        } finally {
            if (e != null) {
                e.discard();
            }
            FireGameTest.cleanUp(h, f);
            done(h, s);
        }
        h.succeed();
    }

    /**
     * Fresh disposable: loaded from the item default; one shot => hand empty (or the spent item). Empty disposable
     * with rockets in the inventory: reload + unload refused; control: rpg, same inventory, reload starts.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void disposableIsSpentAndNeverReloads(GameTestHelper h) {
        Shooter s = shooter(h, DISPOSABLE);
        Shooter sp = FireGameTest.player(h, DISPOSABLE_SPENT, base(h).add(2, 0, 0));
        List<Entity> rockets = new ArrayList<>();
        try {
            h.assertTrue(s.left() == 1, "fresh disposable holds " + s.left());
            for (Shooter x : List.of(s, sp)) {
                List<Verdict> v = x.fire(0, 100, aim(0));
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "disposable: " + v);
                Entity r = h.getLevel().getEntity((int) x.acks().getFirst().roundKeys()[0]);
                h.assertTrue(r instanceof RocketEntity, "rocket " + r);
                rockets.add(r);
            }
            h.assertTrue(s.p().getMainHandItem().isEmpty(), "spent => consumed: " + s.p().getMainHandItem());
            h.assertTrue(sp.p().getMainHandItem().is(Items.STICK), "spent => stick: " + sp.p().getMainHandItem());

            ItemStack empty = new ItemStack(GunGameTest.item(DISPOSABLE.toString()));
            Guns.set(empty, Guns.state(empty).withInternal(MagContents.EMPTY));
            s.p().getInventory().items.set(0, empty);
            s.p().getInventory().items.set(1, AmmoItems.stack(rl("matest:rocket"), 4));
            GunDef d = ((GunItem) empty.getItem()).def();
            h.assertTrue(GunLogic.roundsLeft(d, Guns.state(empty)) == 0, "not empty");
            h.assertTrue(GunActions.start(s.p(), GunActions.Kind.RELOAD, -1) == GunActions.Result.REFUSED,
                    "disposable reload not refused");
            s.p().getInventory().items.set(0, new ItemStack(GunGameTest.item(DISPOSABLE.toString())));
            h.assertTrue(GunActions.start(s.p(), GunActions.Kind.UNLOAD, -1) == GunActions.Result.REFUSED,
                    "disposable unload not refused");
            ItemStack rpg = new ItemStack(GunGameTest.item("matestg:rpg"));
            s.p().getInventory().items.set(0, rpg);
            GunActions.Result rr = GunActions.start(s.p(), GunActions.Kind.RELOAD, -1);
            h.assertTrue(rr == GunActions.Result.STARTED || rr == GunActions.Result.DONE, "control: rpg reload " + rr);
        } finally {
            GunActions.cancel(s.p());
            rockets.forEach(Entity::discard);
            FireGameTest.cleanUp(h, sp);
            done(h, s);
        }
        h.succeed();
    }

    /** THERMAL decoy without an entity type of its own. */
    static final class TestFlare extends ArmorStand implements SeekerDecoy {
        final float strength;

        TestFlare(Level level, float strength) {
            super(EntityType.ARMOR_STAND, level);
            this.strength = strength;
            setNoGravity(true);
            setInvisible(true);
        }

        @Override
        public float decoyStrength(Band band) {
            return band == Band.THERMAL ? strength : 0;
        }
    }

    /**
     * Flare salvo (3 weak flares, strength 0.05, beside a THERMAL 1 target) seduces the IR missile at
     * {@code decoyChance}: one roll per salvo. Gate |rate - p| <= 4.5 sd, sd = sqrt(p(1-p)/n); false fail ~7e-6.
     * Must reject per-flare race 1-(1-0.05/1.05)^3 and per-flare roll at p 1-(1-p)^3.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void flareSalvoSeducesAtDecoyChance(GameTestHelper h) {
        Shooter s = shooter(h, STINGER);
        GunDef def = ((GunItem) s.p().getMainHandItem().getItem()).def();
        float chance = def.guided().decoyChance();
        int n = 400;
        double bound = 4.5 * Math.sqrt(chance * (1 - chance) / n);
        double race = 1 - Math.pow(1 - 0.05 / 1.05, 3);
        double perFlare = 1 - Math.pow(1 - chance, 3);
        Vec3 eye = s.p().getEyePosition();
        Husk hot = husk(h, eye.add(0, 30, 0), true);
        List<Entity> flares = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            TestFlare f = new TestFlare(h.getLevel(), 0.05F);
            f.moveTo(hot.getX() + 1 + i, hot.getY(), hot.getZ());
            h.getLevel().addFreshEntity(f);
            flares.add(f);
        }
        int seduced = 0;
        try {
            h.assertTrue(Math.abs(race - chance) > bound && Math.abs(perFlare - chance) > bound,
                    "gate cannot tell salvo " + chance + " from race " + race + " / per-flare " + perFlare);
            Vec3 dir = hot.getBoundingBox().getCenter().subtract(eye).normalize();
            for (int i = 0; i < n; i++) {
                MissileEntity m = GuidedServer.launch(s.p(), def, eye, dir, Vec3.ZERO, hot);
                m.tick();
                if (m.seeker().getDesignatedTargetId() != null && !m.seeker().getDesignatedTargetId()
                        .equals(hot.getUUID())) {
                    seduced++;
                }
                m.discard();
            }
            double p = seduced / (double) n;
            h.assertTrue(Math.abs(p - chance) <= bound, "seduced " + p + " of " + n + ", decoyChance " + chance
                    + " +- " + bound);
        } finally {
            flares.forEach(Entity::discard);
            done(h, s, hot);
        }
        h.succeed();
    }

    /**
     * Hot target ~1 km out (its chunk forced, as a pilot's own), unloaded chunks between: locked, middle chunk never
     * loaded by the line of sight; a ray ending under the worldgen surface of an unloaded chunk is blocked.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 300)
    public static void lockBeyondLoadedChunks(GameTestHelper h) {
        Shooter s = shooter(h, STINGER);
        GuidedDef g = guided(STINGER);
        ServerLevel level = h.getLevel();
        Vec3 eye = s.p().getEyePosition();
        Vec3 at = eye.add(-700, 150, -700);
        ChunkPos far = new ChunkPos(BlockPos.containing(at));
        ChunkPos mid = new ChunkPos(BlockPos.containing(eye.add(-350, 0, -350)));
        Husk[] hot = new Husk[1];
        boolean[] midLoaded = {false};
        boolean[] lockedSeen = {false};
        h.startSequence()
                .thenExecute(() -> {
                    h.assertFalse(level.getChunkSource().hasChunk(mid.x, mid.z), "setup: middle chunk loaded");
                    level.setChunkForced(far.x, far.z, true);
                })
                .thenWaitUntil(() -> h.assertTrue(level.getChunkSource().hasChunk(far.x, far.z), "far chunk"))
                .thenExecute(() -> {
                    hot[0] = husk(h, at, true);
                    hot[0].setPersistenceRequired();
                    face(s.p(), hot[0].getBoundingBox().getCenter());
                    h.assertTrue(ads(s, true), "ads");
                })
                .thenWaitUntil(() -> h.assertTrue(target(s) == hot[0].getId(), "not acquired, target " + target(s)))
                .thenExecuteFor(g.lockTicks() + 5, () -> {
                    lockedSeen[0] |= locked(s, g) && target(s) == hot[0].getId();
                    midLoaded[0] |= level.getChunkSource().hasChunk(mid.x, mid.z);
                })
                .thenExecute(() -> {
                    try {
                        h.assertTrue(lockedSeen[0], "no lock at " + (int) eye.distanceTo(at) + " blocks, target "
                                + target(s));
                        h.assertFalse(midLoaded[0], "line of sight loaded the middle chunk");
                        ChunkPos under = new ChunkPos(BlockPos.containing(eye.add(-500, 0, 500)));
                        double y = GuidedServer.surface(level, under.x, under.z) - 2;
                        Vec3 buried = new Vec3(under.getMiddleBlockX(), y, under.getMiddleBlockZ());
                        Vec3 above = eye.add(-300, 100, 300);
                        h.assertTrue(GuidedServer.clear(level, s.p(), above, buried.add(0, 4, 0)),
                                "ray over unloaded surface blocked");
                        h.assertFalse(GuidedServer.clear(level, s.p(), above, buried), "ray under unloaded surface clear");
                        h.assertFalse(level.getChunkSource().hasChunk(under.x, under.z), "surface probe loaded chunk");
                    } finally {
                        level.setChunkForced(far.x, far.z, false);
                        done(h, s, hot[0]);
                    }
                })
                .thenSucceed();
    }
}
