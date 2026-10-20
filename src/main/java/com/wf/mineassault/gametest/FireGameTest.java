package com.wf.mineassault.gametest;

import net.minecraft.world.level.ChunkPos;
import com.wf.wflib.util.ForcedChunks;
import com.mojang.authlib.GameProfile;
import com.norwood.ahf.lagcomp.EntityHistory;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.wflib.ammo.AmmoItems;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.compat.medical.Medical;
import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.magazine.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.wflib.magazine.Run;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.net.FireShot;
import com.wf.mineassault.net.GunEvent;
import com.wf.mineassault.net.GunSound;
import com.wf.mineassault.net.ShotAck;
import com.wf.mineassault.net.SpreadKey;
import com.wf.wflib.api.StrikeContext;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.kinetic.KineticPresetRegistry;
import com.wf.wflib.round.RocketEntity;
import com.wf.wflib.round.RoundEnd;
import com.wf.wflib.round.RoundNetwork;
import com.wf.wflib.round.Rounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.wf.mineassault.gametest.GunGameTest.ap;
import static com.wf.mineassault.gametest.GunGameTest.ball;
import static com.wf.mineassault.gametest.GunGameTest.item;
import static com.wf.mineassault.gametest.GunGameTest.runs;

/**
 * Server fire path: {@link ServerFire#handle} on a real {@link ServerPlayer} whose sends are captured. Lane
 * {@link #HEIGHT} above the arena along +z, a stone stop behind the target.
 */
@GameTestHolder(MineAssault.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FireGameTest {
    static final double HEIGHT = 7;
    static final double LANE = 2.5;
    static final ResourceLocation RIFLE = GunGameTest.RIFLE;
    static final ResourceLocation LMG = GunGameTest.LMG;

    /** Direct-hit damage before armour, by round key (watched keys only). */
    private static final Map<Long, Float> HURT = new ConcurrentHashMap<>();

    static {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LivingIncomingDamageEvent.class, e -> {
            StrikeContext s = StrikeContext.of(e.getSource());
            if (s != null && s.key() instanceof Long k && HURT.containsKey(k)) {
                HURT.put(k, e.getAmount());
            }
        });
    }

    private FireGameTest() {
    }

    record Shooter(ServerPlayer p, List<CustomPacketPayload> sent) {
        GunState state() {
            return Guns.state(p.getMainHandItem());
        }

        void set(GunState s) {
            Guns.set(p.getMainHandItem(), s);
        }

        /**
         * Zero sight angles => the honest client's ({@link ServerFire#sight}), from history before the packet. Wall
         * clock = game time: a catching-up server ticks faster than 20/s.
         */
        List<Verdict> fire(int seq, long clientTick, FireShot.Shot... shots) {
            List<FireShot.Shot> sent = new ArrayList<>(shots.length);
            float[] sight = new float[2];
            for (FireShot.Shot s : shots) {
                if (s.sightYaw() != 0 || s.sightPitch() != 0 || !(p.getMainHandItem().getItem() instanceof GunItem)) {
                    sent.add(s);
                    continue;
                }
                ServerFire.sight(p, clientTick + (double) s.subTick(), sight);
                sent.add(new FireShot.Shot(s.subTick(), s.dYaw(), s.dPitch(), s.ox(), s.oy(), s.oz(), sight[0],
                        sight[1], s.cone()));
            }
            return ServerFire.handle(p, new FireShot(seq, clientTick, EntityHistory.broadcastTick(p.serverLevel()),
                    sent), p.serverLevel().getGameTime() * 50_000_000L);
        }

        int left() {
            return GunLogic.roundsLeft(((GunItem) p.getMainHandItem().getItem()).def(), state());
        }

        /** Flushes; every ack sent so far, in order. */
        List<ShotAck> acks() {
            ServerFire.flushAcks();
            return sent.stream().filter(ShotAck.Batch.class::isInstance)
                    .flatMap(b -> ((ShotAck.Batch) b).acks().stream()).toList();
        }

        long batches() {
            return sent.stream().filter(ShotAck.Batch.class::isInstance).count();
        }
    }

    static FireShot.Shot aim(float sub) {
        return new FireShot.Shot(sub, 0, 0, 0, 0, 0);
    }

    static Vec3 lane(GameTestHelper h, double x, double z) {
        BlockPos o = h.absolutePos(BlockPos.ZERO);
        return new Vec3(o.getX() + x, o.getY() + HEIGHT, o.getZ() + z);
    }

    /** Real ServerPlayer at the lane start facing +z, gun in slot 0, sends captured; stone stop at z 4. */
    static Shooter shooter(GameTestHelper h, ResourceLocation gun) {
        Shooter s = player(h, gun, lane(h, 1.5, 0.5));
        ServerLevel level = h.getLevel();
        level.setBlockAndUpdate(BlockPos.containing(lane(h, 1.5, 4.5).add(0, 1, 0)), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(BlockPos.containing(lane(h, 1.5, 4.5)), Blocks.STONE.defaultBlockState());
        return s;
    }

    /** Real ServerPlayer at {@code at} facing +z, gun in slot 0, in the level (ticked by AHF + ServerFire). */
    static Shooter player(GameTestHelper h, ResourceLocation gun, Vec3 at) {
        PackGameTest.testContent(h);
        ServerLevel level = h.getLevel();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "ma_shooter");
        ServerPlayer p = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        List<CustomPacketPayload> sent = new CopyOnWriteArrayList<>();
        new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                if (packet instanceof ClientboundCustomPayloadPacket c) {
                    sent.add(c.payload());
                }
            }

            @Override
            public boolean hasChannel(ResourceLocation id) {
                return true;
            }
        };
        p.moveTo(at.x, at.y, at.z, 0, 0);
        p.setYHeadRot(0);
        p.getInventory().selected = 0;
        p.getInventory().items.set(0, new ItemStack(item(gun.toString())));
        level.addFreshEntity(p);
        return new Shooter(p, sent);
    }

    static void cleanUp(GameTestHelper h, Shooter s) {
        ServerFire.forget(s.p);
        s.p.discard();
        ServerLevel level = h.getLevel();
        level.setBlockAndUpdate(BlockPos.containing(lane(h, 1.5, 4.5).add(0, 1, 0)), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(BlockPos.containing(lane(h, 1.5, 4.5)), Blocks.AIR.defaultBlockState());
    }

    static Husk target(GameTestHelper h, Vec3 at) {
        Husk husk = new Husk(EntityType.HUSK, h.getLevel());
        husk.moveTo(at.x, at.y, at.z, 180, 0);
        husk.setNoAi(true);
        husk.setNoGravity(true);
        h.getLevel().addFreshEntity(husk);
        return husk;
    }

    /** Shooter eye onto {@code point}. */
    static void face(ServerPlayer p, Vec3 point) {
        Vec3 d = point.subtract(p.getEyePosition());
        p.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance())));
        p.setYHeadRot(p.getYRot());
    }

    static MagRef stanag(MagContents c) {
        return new MagRef(item(GunGameTest.STANAG.toString()), c);
    }

    /** Catalogue variant fired from a pack gun: preset = variant id, its tracer on the wire. */
    /**
     * Gunner fires through an assistant's co-op belt link: every shot accepted while the job runs; the link lands at
     * the bottom of what is left.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void firesWhileAssistantLinks(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        s.set(s.state().withMag(Optional.of(new MagRef(item(GunGameTest.BELT.toString()),
                runs(1, ball(), 60)))));
        net.neoforged.neoforge.common.util.FakePlayer mate = CoopGameTest.player(h, "ma_mate", 0.5, 0.5);
        Vec3 at = lane(h, 0.5, 0.5);
        mate.moveTo(at.x, at.y, at.z, 0, 0);
        mate.getInventory().items.set(3, CoopGameTest.belt(runs(1, ap(), 100)));
        com.wf.wflib.probe.ProbeActions.performEntity(mate, s.p, com.wf.mineassault.coop.CoopReload.ACTION, 0);
        h.assertTrue(com.wf.wflib.probe.ProbeJobs.busy(mate), "link started");
        GameTestSequence seq = h.startSequence();
        for (int i = 0; i < 6; i++) {
            int k = i;
            seq.thenIdle(2);
            seq.thenExecute(() -> {
                List<Verdict> v = s.fire(k, 100 + 2L * k, aim(0));
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v);
                h.assertTrue(com.wf.wflib.probe.ProbeJobs.busy(mate), "link running at shot " + k);
            });
        }
        seq.thenWaitUntil(() -> h.assertFalse(com.wf.wflib.probe.ProbeJobs.busy(mate), "link running"))
                .thenExecute(() -> {
                    MagContents c = s.state().mag().orElseThrow().contents();
                    h.assertTrue(c.equals(new MagContents(List.of(new Run(ap(), 100),
                            new Run(ball(), 54)), 2)), "linked under the fired belt: " + c);
                    h.assertTrue(mate.getInventory().items.get(3).isEmpty(), "belt left the assistant");
                    mate.discard();
                    cleanUp(h, s);
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void catalogueVariantFires(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ResourceLocation tracer = ResourceLocation.parse("wflib:5.56x45/tracer");
        s.set(s.state().withMag(Optional.of(stanag(new MagContents(List.of(new Run(tracer, 2)), 1))))
                .withChamber(Optional.of(tracer), Bolt.READY));
        face(s.p, lane(h, 1.5, 3.0).add(0, 1.0, 0));
        List<Verdict> v = s.fire(0, 100, aim(0));
        h.assertTrue(v.equals(List.of(Verdict.FIRED)), "verdict " + v);
        long key = s.acks().getFirst().roundKeys()[0];
        h.assertTrue(tracer.equals(Rounds.preset(h.getLevel(), key).id()), "preset " + Rounds.preset(h.getLevel(), key).id());
        h.assertTrue(Rounds.preset(h.getLevel(), key).tracerColor() == 0xFF5020, "catalogue tracer colour");
        h.succeed();
    }

    /** Chamber first, then the magazine's top; preset = round id; shooter + seq on the wire; damage x damageFactor. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void fireConsumesTopRoundAndLaunches(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ServerLevel level = h.getLevel();
        s.set(s.state().withMag(Optional.of(stanag(new MagContents(List.of(new Run(ball(), 3), new Run(ap(), 2)), 1))))
                .withChamber(Optional.of(ball()), Bolt.READY));
        Husk husk = target(h, lane(h, 1.5, 3.0));
        face(s.p, husk.position().add(0, 1.0, 0));
        List<Verdict> v = s.fire(0, 100, aim(0));
        h.assertTrue(v.equals(List.of(Verdict.FIRED)), "verdict " + v);
        GunState after = s.state();
        h.assertTrue(after.chamber().equals(Optional.of(ap())), "top of mag chambered: " + after.chamber());
        h.assertTrue(after.mag().orElseThrow().contents().equals(new MagContents(
                List.of(new Run(ball(), 3), new Run(ap(), 1)), 1)), "mag " + after.mag());
        List<ShotAck> acks = s.acks();
        h.assertTrue(acks.size() == 1 && acks.getFirst().accepted() && acks.getFirst().seq() == 0
                && acks.getFirst().roundKeys().length == 1, "ack " + acks);
        long key = acks.getFirst().roundKeys()[0];
        h.assertTrue(PackGameTest.R556.equals(Rounds.preset(level, key).id()), "chamber round fired first");
        h.assertTrue(Rounds.shooter(level, key) == s.p, "shooter");
        HURT.put(key, Float.NaN);
        h.runAfterDelay(3, () -> {
            try {
                RoundNetwork.Spawn spawn = spawn(s.sent, key);
                h.assertTrue(spawn != null && spawn.shooter() == s.p.getId() && spawn.seq() == 0, "spawn " + spawn);
                float hurt = HURT.remove(key);
                // 0.5 * 0.004 kg * 900^2 / 1000 * 5 HP/kJ = 8.1; rifle damageFactor 1.1.
                h.assertTrue(Math.abs(hurt - 8.1F * 1.1F) < 1e-3, "direct hit " + hurt + " != 8.91; end "
                        + end(s.sent, key) + ", husk at " + husk.position() + ", eye " + s.p.getEyePosition());
            } finally {
                husk.discard();
                cleanUp(h, s);
            }
            h.succeed();
        });
    }

    /** {@code blockPen} 10 (ap): through an oak plank (6 mm), husk behind hit for less than muzzle damage; plank kept. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void blockPenRoundPiercesAPlank(GameTestHelper h) {
        plankShot(h, true);
    }

    /** No {@code blockPen} (ball): ends in the plank, husk behind untouched. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void roundWithoutBlockPenStopsAtAPlank(GameTestHelper h) {
        plankShot(h, false);
    }

    private static void plankShot(GameTestHelper h, boolean pen) {
        ServerLevel level = h.getLevel();
        Shooter s = player(h, RIFLE, lane(h, 1.5, 0.5));
        s.set(s.state().withChamber(Optional.of(pen ? ap() : ball()), Bolt.READY));
        Husk husk = target(h, lane(h, 1.5, 5.0));
        Vec3 aim = husk.position().add(0, 1.0, 0);
        face(s.p, aim);
        BlockPos plank = BlockPos.containing(s.p.getEyePosition().add(aim).scale(0.5));
        BlockPos stop = BlockPos.containing(lane(h, 1.5, 7.5).add(0, 1, 0));
        level.setBlockAndUpdate(plank, Blocks.OAK_PLANKS.defaultBlockState());
        level.setBlockAndUpdate(stop, Blocks.STONE.defaultBlockState());
        List<Verdict> v = s.fire(0, 100, aim(0));
        h.assertTrue(v.equals(List.of(Verdict.FIRED)), "verdict " + v);
        long key = s.acks().getFirst().roundKeys()[0];
        HURT.put(key, Float.NaN);
        h.runAfterDelay(3, () -> {
            try {
                float hurt = HURT.remove(key);
                RoundNetwork.End end = end(s.sent, key);
                List<RoundNetwork.Pierce> pierces = s.sent.stream().filter(RoundNetwork.RoundPacket.class::isInstance)
                        .flatMap(c -> ((RoundNetwork.RoundPacket) c).pierces().stream())
                        .filter(p -> p.key() == key).toList();
                h.assertTrue(level.getBlockState(plank).is(Blocks.OAK_PLANKS), "plank destroyed");
                if (pen) {
                    // muzzle: 0.5 * 0.0036 * 950^2 / 1000 * 5 * 1.1 = 8.93; plank leaves 1 - 6/10 of the energy
                    h.assertTrue(hurt > 0 && hurt < 8.93F * 0.5F, "husk behind the plank: " + hurt + ", end " + end);
                    h.assertTrue(pierces.size() == 1 && pierces.getFirst().exited()
                            && pierces.getFirst().blockPos().equals(plank), "pierce to the shooter " + pierces);
                } else {
                    h.assertTrue(Float.isNaN(hurt), "husk hit through the plank: " + hurt);
                    h.assertTrue(end != null && end.reason() == RoundEnd.BLOCK
                            && BlockPos.containing(end.position()).equals(plank), "end " + end);
                    h.assertTrue(pierces.isEmpty(), "pierce " + pierces);
                }
            } finally {
                husk.discard();
                level.setBlockAndUpdate(plank, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(stop, Blocks.AIR.defaultBlockState());
                cleanUp(h, s);
            }
            h.succeed();
        });
    }

    @Nullable
    static RoundNetwork.End end(List<CustomPacketPayload> sent, long key) {
        for (CustomPacketPayload c : sent) {
            if (c instanceof RoundNetwork.RoundPacket rp) {
                for (RoundNetwork.End e : rp.ends()) {
                    if (e.key() == key) {
                        return e;
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    static RoundNetwork.Spawn spawn(List<CustomPacketPayload> sent, long key) {
        for (CustomPacketPayload c : sent) {
            if (c instanceof RoundNetwork.RoundPacket rp) {
                for (RoundNetwork.Spawn sp : rp.spawns()) {
                    if (sp.key() == key) {
                        return sp;
                    }
                }
            }
        }
        return null;
    }

    /** Target moved 2.5 blocks: a shot at where the shooter saw it (viewTick then) hits; the live view misses. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void rewoundShotHitsWhereTheTargetWas(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ServerLevel level = h.getLevel();
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        Husk husk = target(h, lane(h, 1.5, 3.0));
        Vec3 was = husk.position();
        long[] then = new long[1];
        long[] keys = new long[2];
        h.startSequence()
                .thenIdle(2)
                .thenExecute(() -> {
                    then[0] = level.getGameTime();
                    h.assertTrue(EntityHistory.has(husk, then[0]), "no history for the target");
                    husk.moveTo(was.x + LANE, was.y, was.z);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    face(s.p, was.add(0, 1.0, 0));
                    // Between ticks, as a packet: the first step's key is the next tick's.
                    level.getServer().tell(new TickTask(level.getServer().getTickCount(), () -> {
                        List<Verdict> rewound = ServerFire.handle(s.p, new FireShot(0, 100, then[0],
                                List.of(aim(0))));
                        List<Verdict> live = ServerFire.handle(s.p, new FireShot(1, 102,
                                EntityHistory.broadcastTick(level), List.of(aim(0))));
                        h.assertTrue(rewound.equals(List.of(Verdict.FIRED)) && live.equals(List.of(Verdict.FIRED)),
                                rewound + " " + live);
                        List<ShotAck> acks = s.acks();
                        keys[0] = acks.get(0).roundKeys()[0];
                        keys[1] = acks.get(1).roundKeys()[0];
                        HURT.put(keys[0], Float.NaN);
                        HURT.put(keys[1], Float.NaN);
                    }));
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    try {
                        float rewound = HURT.remove(keys[0]);
                        float live = HURT.remove(keys[1]);
                        h.assertTrue(!Float.isNaN(rewound), "rewound shot missed where the target was");
                        h.assertTrue(Float.isNaN(live), "live-view shot hit a target 2.5 blocks away: " + live);
                    } finally {
                        husk.discard();
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /**
     * 750 rpm = 1.6 client ticks: 0.5 and 1.5 ticks after the last refused, 1.6 fired. Seq ahead => refused +
     * resynced; seq behind (replay) => refused, expected seq kept; client tick not rising or far ahead => refused. All
     * acks of the tick in one batch.
     */
    @GameTest(template = "empty")
    public static void cadenceRejectsTooFast(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        try {
            List<Verdict> a = s.fire(0, 100, aim(0), aim(0.5F));
            h.assertTrue(a.equals(List.of(Verdict.FIRED, Verdict.CADENCE)), "same tick: " + a);
            List<Verdict> b = s.fire(2, 101, aim(0.5F), aim(0.6F));
            h.assertTrue(b.equals(List.of(Verdict.CADENCE, Verdict.FIRED)), "1.5 / 1.6 ticks later: " + b);
            h.assertTrue(s.fire(4, 101, aim(0.9F)).equals(List.of(Verdict.CLOCK)), "client tick not rising");
            h.assertTrue(s.fire(6, 104, aim(0)).equals(List.of(Verdict.SEQ)), "seq gap refused");
            h.assertTrue(s.fire(3, 105, aim(0)).equals(List.of(Verdict.SEQ)), "replayed seq refused");
            h.assertTrue(s.fire(7, 100_000, aim(0)).equals(List.of(Verdict.CLOCK)), "client clock far ahead");
            h.assertTrue(s.fire(8, 104, aim(0)).equals(List.of(Verdict.FIRED)), "resynced forward past the gap");
            h.assertTrue(s.left() == 8, "3 fired: " + s.left());
            List<ShotAck> acks = s.acks();
            h.assertTrue(acks.stream().map(ShotAck::accepted).toList().equals(
                    List.of(true, false, false, true, false, false, false, false, true)), "acks " + acks);
            h.assertTrue(acks.stream().map(ShotAck::seq).toList().equals(List.of(0, 1, 2, 3, 4, 6, 3, 7, 8)),
                    "ack seqs " + acks);
            h.assertTrue(s.batches() == 1, "one ack payload per tick: " + s.batches());
        } finally {
            cleanUp(h, s);
        }
        h.succeed();
    }

    /**
     * Pellets fly {@code spread(zeroed, cone, shotSeed(sessionKey, seq), k)}: the client predicts them (hip, shotgun
     * stand 3 sent and kept).
     */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void ownSpreadIsPredictableFromTheSessionKey(GameTestHelper h) {
        Shooter s = shooter(h, GunGameTest.SHOTGUN);
        ResourceLocation shell = GunGameTest.rl("matest:r12g");
        long[][] keys = new long[1][];
        Vec3[] zeroed = new Vec3[1];
        h.startSequence()
                .thenExecute(() -> {
                    s.set(s.state().withChamber(Optional.of(shell), Bolt.READY));
                    h.assertTrue(s.fire(0, 100, new FireShot.Shot(0, 0, 0, 0, 0, 0, 0, 0, 3))
                            .equals(List.of(Verdict.FIRED)), "fired");
                    zeroed[0] = ServerFire.LAST[1];
                    keys[0] = s.acks().getFirst().roundKeys();
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    try {
                        List<SpreadKey> sk = s.sent.stream().filter(SpreadKey.class::isInstance)
                                .map(SpreadKey.class::cast).toList();
                        h.assertTrue(sk.size() == 1, "spread keys sent " + sk.size());
                        long seed = FireMath.shotSeed(sk.getFirst().key(), 0);
                        h.assertTrue(keys[0].length > 1, "pellets " + keys[0].length);
                        for (int k = 0; k < keys[0].length; k++) {
                            RoundNetwork.Spawn a = spawn(s.sent, keys[0][k]);
                            h.assertTrue(a != null, "spawn " + k);
                            Vec3 v = new Vec3(a.vx(), a.vy(), a.vz()).normalize();
                            Vec3 want = FireMath.spread(zeroed[0], 3, seed, k);
                            h.assertTrue(v.distanceTo(want) < 1e-9, "pellet " + k + " " + v + " != " + want);
                        }
                    } finally {
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /**
     * Replaying a seq never replays its spread: a fresh session reusing seq 0 with the same aim flies other pellet
     * directions (new session => new key).
     */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void aNewSessionNeverReplaysASeqsSpread(GameTestHelper h) {
        Shooter s = shooter(h, GunGameTest.SHOTGUN);
        ResourceLocation shell = GunGameTest.rl("matest:r12g");
        long[][] keys = new long[2][];
        h.startSequence()
                .thenExecute(() -> {
                    s.set(s.state().withChamber(Optional.of(shell), Bolt.READY));
                    h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "first");
                    keys[0] = s.acks().getFirst().roundKeys();
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    ServerFire.forget(s.p);
                    s.set(s.state().withChamber(Optional.of(shell), Bolt.READY));
                    h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "replayed seq, new session");
                    keys[1] = s.acks().getLast().roundKeys();
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    try {
                        for (int k = 0; k < keys[0].length; k++) {
                            RoundNetwork.Spawn a = spawn(s.sent, keys[0][k]);
                            RoundNetwork.Spawn b = spawn(s.sent, keys[1][k]);
                            h.assertTrue(a != null && b != null, "spawns " + a + " " + b);
                            h.assertTrue(a.vx() != b.vx() || a.vy() != b.vy() || a.vz() != b.vz(),
                                    "pellet " + k + " replayed its direction: " + a + " " + b);
                        }
                    } finally {
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /**
     * Refused shots cost budget: a packet of 8 off-aim shots (cadence passes, nothing fired) runs out the 750 rpm
     * budget (10 ticks + 1 = 7.25 shots) => the 8th refused before the direction check; 11 packets in one 50 ms => the
     * 11th refused whole.
     */
    @GameTest(template = "empty")
    public static void floodIsRateLimited(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        try {
            FireShot.Shot[] off = new FireShot.Shot[8];
            for (int i = 0; i < off.length; i++) {
                off[i] = new FireShot.Shot(i / 8F, 20, 0, 0, 0, 0);
            }
            List<Verdict> v = s.fire(0, 100, off);
            h.assertTrue(v.subList(0, 7).stream().allMatch(x -> x == Verdict.DIRECTION)
                    && v.get(7) == Verdict.RATE, "budget: " + v);
            List<Verdict> last = null;
            for (int i = 1; i <= 10; i++) {
                last = s.fire(7 + i, 100 + i, new FireShot.Shot(0, 20, 0, 0, 0, 0));
            }
            h.assertTrue(last.equals(List.of(Verdict.RATE)), "11th packet in 50 ms: " + last);
            h.assertTrue(s.left() == 11, "nothing fired: " + s.left());
        } finally {
            cleanUp(h, s);
        }
        h.succeed();
    }

    /** Offset past deadzone cap + sway: refused, nothing consumed; inside: fired. */
    @GameTest(template = "empty")
    public static void directionRejectsSilentAim(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        try {
            h.assertTrue(s.fire(0, 100, new FireShot.Shot(0, 20, 0, 0, 0, 0)).equals(List.of(Verdict.DIRECTION)), "20 deg");
            h.assertTrue(s.fire(1, 102, new FireShot.Shot(0, 0, -8, 0, 0, 0)).equals(List.of(Verdict.DIRECTION)), "8 deg up");
            h.assertTrue(s.left() == 11, "nothing consumed");
            h.assertTrue(s.fire(2, 104, new FireShot.Shot(0, 3, 0, 0, 0, 0)).equals(List.of(Verdict.FIRED)), "inside cap");
        } finally {
            cleanUp(h, s);
        }
        h.succeed();
    }

    /**
     * Muzzle offset (shot along +z) past {@code ORIGIN_REACH}, off the shot line over {@code ORIGIN_LATERAL} (up over
     * cover, beside a corner) or behind {@code ORIGIN_BEHIND}: refused, nothing consumed; inside: launched exactly there.
     */
    @GameTest(template = "empty")
    public static void farOriginIsRefused(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        try {
            float far = (float) ServerFire.ORIGIN_REACH + 0.1F, side = (float) ServerFire.ORIGIN_LATERAL + 0.1F;
            float[][] bad = {{0, 0, far}, {0, side, 0.5F}, {-side, 0, 0.5F}, {0, 0, -(float) ServerFire.ORIGIN_BEHIND - 0.1F}};
            int seq = 0;
            for (float[] o : bad) {
                List<Verdict> v = s.fire(seq, 100 + seq, new FireShot.Shot(0, 0, 0, o[0], o[1], o[2]));
                h.assertTrue(v.equals(List.of(Verdict.ORIGIN)), Arrays.toString(o) + ": " + v);
                seq++;
            }
            h.assertTrue(s.left() == 11, "nothing consumed");
            Vec3 eye = s.p.getEyePosition();
            h.assertTrue(s.fire(seq, 100 + seq, new FireShot.Shot(0, 0, 0, 0.08F, -0.15F, 0.9F))
                    .equals(List.of(Verdict.FIRED)), "muzzle in reach");
            long key = s.acks().getLast().roundKeys()[0];
            Vec3 at = Rounds.position(h.getLevel(), key);
            h.assertTrue(at.distanceTo(eye.add(0.08F, -0.15F, 0.9F)) < 1e-6, "launched at " + at);
        } finally {
            cleanUp(h, s);
        }
        h.succeed();
    }

    /** Barrel through a wall: launched on the eye side of the wall face, ends in that block (no shot through it). */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void throughWallOriginIsClipped(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ServerLevel level = h.getLevel();
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        Vec3 eye = s.p.getEyePosition();
        BlockPos wall = BlockPos.containing(eye.add(0, 0, 1.0));
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        h.assertTrue(s.fire(0, 100, new FireShot.Shot(0, 0, 0, 0, 0, 1.6F)).equals(List.of(Verdict.FIRED)), "fired");
        long key = s.acks().getFirst().roundKeys()[0];
        Vec3 at = Rounds.position(level, key);
        double face = wall.getZ();
        h.assertTrue(at.z < face && at.z > face - 0.01 && Math.abs(at.x - eye.x) < 1e-6, "origin " + at + ", face z "
                + face);
        h.runAfterDelay(3, () -> {
            try {
                RoundNetwork.End end = end(s.sent, key);
                h.assertTrue(end != null && end.reason() == RoundEnd.BLOCK && end.z() >= face && end.z() < face + 1,
                        "ended in the wall block: " + end);
                h.assertTrue(level.getBlockState(wall).is(Blocks.STONE), "wall kept");
            } finally {
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                cleanUp(h, s);
            }
            h.succeed();
        });
    }

    /** Barrel through a mob: launched on the eye side of its box (no start past a close target). */
    @GameTest(template = "empty")
    public static void throughMobOriginIsClipped(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ServerLevel level = h.getLevel();
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        Vec3 eye = s.p.getEyePosition();
        Zombie z = EntityType.ZOMBIE.create(level);
        z.setNoAi(true);
        z.moveTo(eye.x, eye.y - 1.5, eye.z + 1.0, 0, 0);
        level.addFreshEntity(z);
        try {
            h.assertTrue(s.fire(0, 100, new FireShot.Shot(0, 0, 0, 0, 0, 1.6F)).equals(List.of(Verdict.FIRED)),
                    "fired");
            Vec3 at = Rounds.position(level, s.acks().getFirst().roundKeys()[0]);
            double face = z.getBoundingBox().minZ;
            h.assertTrue(at.z < face && at.z > face - 0.01, "origin " + at + ", mob face z " + face);
        } finally {
            z.discard();
            cleanUp(h, s);
        }
        h.succeed();
    }

    /**
     * Prone + bipod, then stand keeping BIPOD (rest unchanged => no support check on the request): the server drops
     * the unsupported rest after {@code ADS_JITTER_TICKS}, not when the client asks.
     */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void unsupportedBipodIsDropped(GameTestHelper h) {
        Shooter s = player(h, LMG, h.absoluteVec(new Vec3(1.5, 2, 1.5)));
        s.p.setOnGround(true);
        h.startSequence()
                .thenExecute(() -> h.assertTrue(AhfStance.request(s.p, new StanceRequest(Posture.PRONE, 0, 0, 0, Rest.BIPOD,
                        false, 0, 0)), "prone bipod"))
                .thenIdle(12)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.get(s.p).rest() == Rest.BIPOD, "bipod while prone");
                    h.assertTrue(AhfStance.request(s.p, new StanceRequest(Posture.STAND, 0, 0, 0, Rest.BIPOD, false, 0, 0)),
                            "stand, bipod kept");
                })
                .thenIdle(1)
                .thenExecute(() -> h.assertTrue(AhfStance.get(s.p).rest() == Rest.BIPOD, "grace: owner's own downgrade"))
                .thenIdle(5)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(AhfStance.get(s.p).rest() == Rest.NONE,
                                "standing, no wall: rest " + AhfStance.get(s.p).rest());
                    } finally {
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /** Hands disabled (WFMedical): ADS released by the server and refused while disabled. */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void disabledHandsReleaseAds(GameTestHelper h) {
        Shooter s = player(h, RIFLE, h.absoluteVec(new Vec3(1.5, 2, 1.5)));
        s.p.setOnGround(true);
        StanceRequest ads = new StanceRequest(Posture.STAND, 0, 0, 0, Rest.NONE, true, 0, 0);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(s.p, ads), "ads");
                    Medical.bindHands(q -> q == s.p);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    try {
                        h.assertFalse(AhfStance.get(s.p).ads(), "ads kept with hands disabled");
                        h.assertFalse(AhfStance.request(s.p, ads), "ads accepted with hands disabled");
                    } finally {
                        Medical.bindHands(null);
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /**
     * Fire sound by range, split at {@code fire.range} 64: {@code fire3p} (own range 48) to players 10 and 55 away,
     * {@code fireDistant} (256, volume 0.8, reach kept) 100 away, nothing 300 away; {@link GunEvent} (with the
     * round's case) to a tracker. Shooter: {@code fire3p} + its {@link GunEvent} (Flashback recording).
     */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void soundsAndEventsReachByRange(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        Shooter near = player(h, RIFLE, lane(h, 11.5, 0.5));
        Shooter edge = player(h, RIFLE, lane(h, 56.5, 0.5));
        Shooter mid = player(h, RIFLE, lane(h, 101.5, 0.5));
        Shooter far = player(h, RIFLE, lane(h, 301.5, 0.5));
        h.startSequence()
                .thenIdle(1)
                .thenExecute(() -> paired(near))
                .thenIdle(1)
                .thenExecute(() -> h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "fired"))
                .thenIdle(2)
                .thenExecute(() -> {
                    try {
                        ResourceLocation fire3p = ResourceLocation.parse("matest:gun.fire3p");
                        List<GunSound> n = sounds(near, s.p);
                        List<GunSound> e = sounds(edge, s.p);
                        List<GunSound> m = sounds(mid, s.p);
                        h.assertTrue(n.size() == 1 && n.getFirst().range() == 48 && n.getFirst().volume() == 1
                                && n.getFirst().event().equals(fire3p), "near " + n);
                        h.assertTrue(e.size() == 1 && e.getFirst().event().equals(fire3p), "edge: fire3p " + e);
                        h.assertTrue(m.size() == 1 && m.getFirst().range() == 256 && m.getFirst().volume() == 0.8F,
                                "mid: fireDistant " + m);
                        h.assertTrue(sounds(far, s.p).isEmpty(), "far " + sounds(far, s.p));
                        List<GunSound> own = sounds(s, s.p);
                        h.assertTrue(own.size() == 1 && own.getFirst().event().equals(fire3p), "shooter: fire3p " + own);
                        h.assertTrue(events(near, s.p).equals(List.of(GunAction.FIRE)), "tracker " + events(near, s.p));
                        h.assertTrue(near.sent.stream().filter(GunEvent.class::isInstance).map(GunEvent.class::cast)
                                .filter(g -> g.entity() == s.p.getId()).map(GunEvent::casing).toList()
                                .equals(List.of(com.wf.wflib.ammo.Casing.RIFLE)), "fired round's case on the event");
                        h.assertTrue(events(s, s.p).equals(List.of(GunAction.FIRE)), "shooter " + events(s, s.p));
                    } finally {
                        cleanUp(h, near);
                        cleanUp(h, edge);
                        cleanUp(h, mid);
                        cleanUp(h, far);
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /** Suppressor fitted: {@code fireSuppressed3p} (volume 0.5) 10 away; no {@code fireDistant} 100 away. */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void suppressedShotHasNoDistantReport(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        GunState st = s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()),
                Bolt.READY);
        Map<Slot, Mount> att = new HashMap<>(st.attachments());
        att.put(Slot.BARREL, Mount.of(item("matest:suppressor"), 0));
        s.set(st.withAttachments(att));
        Shooter near = player(h, RIFLE, lane(h, 11.5, 0.5));
        Shooter mid = player(h, RIFLE, lane(h, 101.5, 0.5));
        h.startSequence()
                .thenIdle(1)
                .thenExecute(() -> h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "fired"))
                .thenIdle(2)
                .thenExecute(() -> {
                    try {
                        List<GunSound> n = sounds(near, s.p);
                        h.assertTrue(n.size() == 1 && n.getFirst().volume() == 0.5F && n.getFirst().range() == 32,
                                "near: fireSuppressed3p " + n);
                        h.assertTrue(sounds(mid, s.p).isEmpty(), "mid: no fireDistant " + sounds(mid, s.p));
                    } finally {
                        cleanUp(h, near);
                        cleanUp(h, mid);
                        cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }

    /** {@code viewer} has every pending chunk (its dummy connection is never ticked, so none went out) + re-paired. */
    static void paired(Shooter viewer) {
        for (int i = 0; i < 20; i++) {
            viewer.p.connection.chunkSender.sendNextChunks(viewer.p);
            viewer.p.connection.chunkSender.onChunkBatchReceivedByClient(64);
        }
        viewer.p.serverLevel().getChunkSource().move(viewer.p);
    }

    static List<GunSound> sounds(Shooter to, ServerPlayer from) {
        return to.sent.stream().filter(GunSound.class::isInstance).map(GunSound.class::cast)
                .filter(g -> g.x() == from.getX() && g.z() == from.getZ()).toList();
    }

    static List<GunAction> events(Shooter to, ServerPlayer from) {
        return to.sent.stream().filter(GunEvent.class::isInstance).map(GunEvent.class::cast)
                .filter(g -> g.entity() == from.getId()).map(GunEvent::action).toList();
    }

    /** AHF weaponsBlocked (downed): fire and reload refused. */
    @GameTest(template = "empty")
    public static void weaponsBlockedBlocks(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        s.set(s.state().withMag(Optional.of(stanag(runs(1, ball(), 10)))).withChamber(Optional.of(ball()), Bolt.READY));
        s.p.getInventory().items.set(1, new MagRef(item(GunGameTest.STANAG.toString()), runs(1, ap(), 30)).toStack());
        try {
            AhfStance.setDowned(s.p, true);
            h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.BLOCKED)), "downed");
            h.assertTrue(GunActions.start(s.p, GunActions.Kind.RELOAD, 1) == GunActions.Result.REFUSED, "reload");
            AhfStance.setDowned(s.p, false);
            h.assertTrue(s.fire(1, 102, aim(0)).equals(List.of(Verdict.FIRED)), "released");
        } finally {
            AhfStance.setDowned(s.p, false);
            cleanUp(h, s);
        }
        h.succeed();
    }

    /**
     * Belt [catalogue ball 2 | pack ap 2 | catalogue tracer 1] (top last): tracer ap ap ball ball, one packet per 2
     * ticks at 800 rpm; each launched under its own variant preset (tracer colour on the tracer only).
     */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void mixedMagazineFiresRunsInOrder(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        ServerLevel level = h.getLevel();
        ResourceLocation wBall = ResourceLocation.parse("wflib:5.56x45/ball");
        ResourceLocation wTracer = ResourceLocation.parse("wflib:5.56x45/tracer");
        s.set(s.state().withMag(Optional.of(new MagRef(item(GunGameTest.BELT.toString()),
                new MagContents(List.of(new Run(wBall, 2), new Run(ap(), 2), new Run(wTracer, 1)), 1)))));
        List<KineticPreset> fired = new ArrayList<>();
        GameTestSequence seq = h.startSequence();
        for (int i = 0; i < 6; i++) {
            int k = i;
            seq.thenIdle(2);
            seq.thenExecute(() -> {
                List<Verdict> v = s.fire(k, 100 + 2L * k, aim(0));
                h.assertTrue(v.equals(List.of(k < 5 ? Verdict.FIRED : Verdict.EMPTY)), "shot " + k + ": " + v);
                ShotAck a = s.acks().getLast();
                if (a.accepted()) {
                    fired.add(Rounds.preset(level, a.roundKeys()[0]));
                }
            });
        }
        seq.thenExecute(() -> {
            try {
                ResourceLocation apId = ResourceLocation.parse("matest:r556_ap");
                List<ResourceLocation> ids = fired.stream().map(KineticPreset::id).toList();
                h.assertTrue(ids.equals(List.of(wTracer, apId, apId, wBall, wBall)), "order " + ids);
                List<Boolean> tracers = fired.stream().map(p -> p.tracerColor() != 0).toList();
                h.assertTrue(tracers.equals(List.of(true, false, false, false, false)), "tracers " + tracers);
            } finally {
                cleanUp(h, s);
            }
        }).thenSucceed();
    }

    /**
     * Steady ADS => ADS cone (rifle 0.2 deg). Jitter-widened band midpoint (lo = 1 - 3 x 0.2) gave 0.44 deg: 12 shots
     * all inside 0.2 then ~ 0.21^12.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void steadyAdsShotsTakeTheAdsCone(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        ServerLevel level = h.getLevel();
        s.set(s.state().withMag(Optional.of(stanag(new MagContents(List.of(new Run(ball(), 20)), 1))))
                .withChamber(Optional.of(ball()), Bolt.READY));
        h.assertTrue(AhfStance.request(s.p, new StanceRequest(Posture.STAND, 0, 0, 0, Rest.NONE, true, 0, 0)), "ads");
        double[] worst = {0};
        GameTestSequence seq = h.startSequence();
        for (int i = 0; i < 12; i++) {
            int k = i;
            // Fresh session per shot (clock anchor, recoil ring); its ADS track ramps from 0 over the idle.
            seq.thenExecute(() -> ServerFire.forget(s.p)).thenIdle(20).thenExecute(() -> {
                GunState before = s.state();
                List<Verdict> v = s.fire(0, 100, aim(0));
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v);
                long key = s.acks().getLast().roundKeys()[0];
                KineticPreset preset = Rounds.preset(level, key);
                GunDef def = ((GunItem) s.p.getMainHandItem().getItem()).def();
                Vec3 zeroed = Zeroing.sighted(def, before, preset, Vec3.directionFromRotation(s.p.getXRot(),
                        s.p.getYRot()), com.wf.mineassault.gun.BarrelVelocity.muzzleSpeed(preset,
                        com.wf.mineassault.round.Round.of(preset.id()), def, before), Vec3.ZERO).dir();
                double deg = Math.toDegrees(Math.acos(Math.min(1, Rounds.velocity(level, key).normalize()
                        .dot(zeroed))));
                worst[0] = Math.max(worst[0], deg);
            });
        }
        seq.thenExecute(() -> {
            try {
                h.assertTrue(worst[0] <= 0.2 + 1e-3, "steady ADS shot " + worst[0] + " deg off, ADS cone 0.2");
            } finally {
                cleanUp(h, s);
            }
        }).thenSucceed();
    }

    /**
     * {@link Zeroing#cross} == {@code RocketEntity} flight, tick for tick: steep launch above the template lid, in burn
     * (6) and after (14). Lane chunks forced: unforced neighbour => frozen rocket.
     */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void rocketFlightMatchesTheZeroSolver(GameTestHelper h) {
        KineticPreset preset = KineticPresetRegistry.get(ResourceLocation.parse("matest:rocket"));
        Vec3 from = h.absoluteVec(new Vec3(1.5, 24, 1.5));
        Vec3 dir = Vec3.directionFromRotation(-75, 30).normalize();
        double reach = 15 * (preset.muzzleSpeed() + preset.motorAccel() * preset.burnTicks());
        List<ChunkPos> lane = new ArrayList<>();
        for (double d = 0; d <= reach + 16; d += 8) {
            ChunkPos c = new ChunkPos(BlockPos.containing(from.add(dir.scale(d))));
            if (!lane.contains(c)) {
                lane.add(c);
                ForcedChunks.set(h.getLevel(), c.x, c.z, true);
            }
        }
        RocketEntity e = RocketEntity.fire(h.getLevel(), preset, from, dir, 0, Vec3.ZERO, null, null, null);
        Zeroing.Flight f = Zeroing.Flight.of(preset, preset.muzzleSpeed());
        double[] worst = new double[1];
        for (int n : new int[]{6, 14}) {
            h.runAfterDelay(n, () -> {
                Vec3 at = e.position().subtract(from);
                Vec3 solved = Zeroing.cross(Vec3.ZERO, dir, dir, at.dot(dir) - 1e-9, f);
                worst[0] = Math.max(worst[0], solved == null ? 1e9 : solved.distanceTo(at));
            });
        }
        h.runAfterDelay(15, () -> {
            String seen = "removed " + e.isRemoved() + ", speed " + e.getDeltaMovement().length() + ", tick "
                    + e.tickCount + ", rise " + (e.getY() - from.y);
            e.discard();
            lane.forEach(c -> ForcedChunks.set(h.getLevel(), c.x, c.z, false));
            h.assertTrue(e.getDeltaMovement().length() > preset.muzzleSpeed() * 1.5, "motor fired: " + seen);
            h.assertTrue(worst[0] < 1e-4, "solver vs entity: " + worst[0]);
            h.succeed();
        });
    }

    /** Shotshell: 8 pellets, one seq, 8 keys. Motor round: a RocketEntity per shot. */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void pelletsAndRockets(GameTestHelper h) {
        Shooter s = shooter(h, GunGameTest.SHOTGUN);
        ServerLevel level = h.getLevel();
        ResourceLocation shell = GunGameTest.rl("matest:r12g");
        s.set(s.state().withChamber(Optional.of(shell), Bolt.READY));
        h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "shotgun");
        ShotAck a = s.acks().getFirst();
        h.assertTrue(a.roundKeys().length == 8, "pellets " + a.roundKeys().length);
        for (long k : a.roundKeys()) {
            h.assertTrue(Rounds.preset(level, k).id().equals(ResourceLocation.parse("matest:r12g")), "pellet preset");
        }
        Shooter r = shooter(h, ResourceLocation.parse("matestg:rpg"));
        ResourceLocation rocket = GunGameTest.rl("matest:rocket");
        r.set(r.state().withInternal(runs(1, rocket, 1)));
        h.assertTrue(r.fire(0, 100, aim(0)).equals(List.of(Verdict.FIRED)), "rpg");
        Entity e = level.getEntity((int) r.acks().getFirst().roundKeys()[0]);
        boolean ok = e instanceof RocketEntity re && re.preset().id().equals(ResourceLocation.parse("matest:rocket"))
                && re.shooter() == r.p;
        if (e != null) {
            e.discard();
        }
        h.runAfterDelay(4, () -> {
            try {
                h.assertTrue(ok, "rocket entity " + e);
                RoundNetwork.Spawn first = spawn(s.sent, a.roundKeys()[0]);
                RoundNetwork.Spawn last = spawn(s.sent, a.roundKeys()[7]);
                h.assertTrue(first != null && last != null && first.seq() == 0 && last.seq() == 0,
                        "pellets share the seq: " + first + " " + last);
                h.assertTrue(r.state().internal().isEmpty(), "rocket left the tube");
            } finally {
                cleanUp(h, s);
                cleanUp(h, r);
            }
            h.succeed();
        });
    }
}
