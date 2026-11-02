package com.wf.mineassault.guided;

import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.def.GuidedDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.missile.api.MissileEntity;
import com.wf.wflib.grenade.api.SightBlocker;
import com.wf.wflib.missile.api.FlightStages;
import com.wf.wflib.missile.api.MissilePresets;
import com.wf.wflib.missile.api.MissileBuilder;
import com.wf.wflib.recon.api.SignatureProviders;
import com.wf.wflib.sim.api.SimTargets;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import com.wf.wflib.missile.api.MissileContent;
import com.wf.mineassault.guided.api.event.GuidedLaunchEvent;

/**
 * Server-authoritative lock per shooter: ADS with a {@code guided} gun, candidate = gate + signature + target kind +
 * line of sight (blocks, {@link SightBlocker}). Launch = WFLib {@link MissileEntity}. Server thread only.
 */
public final class GuidedServer {
    /** {@code targets: air}: blocks above the motion-blocking heightmap. */
    static final double AIR_CLEARANCE = 3;
    /** {@link #supported} probe depth below the bounding box. */
    private static final double SUPPORT_EPS = 0.05;
    /** Seeking resync cadence, ticks; target / locked changes sent at once. */
    static final int SYNC_TICKS = 5;
    /** Per-chunk clip trimmed by this many blocks at each end: a clip touching an unloaded neighbour loads it. */
    private static final double CLIP_EPS = 1e-3;
    /** {@link #surface} entries per level before the memo is dropped. */
    private static final int SURFACE_CACHE = 1 << 16;

    private static final Map<ResourceKey<Level>, Long2IntOpenHashMap> SURFACES = new HashMap<>();

    private static final Map<UUID, Tracker> TRACKERS = new HashMap<>();
    /** Harness: lock tick cost (guided gun held), candidate searches. */
    static long nanos;
    static long ticks;
    static long searches;
    static long surfaceMisses;

    private GuidedServer() {
    }

    static final class Tracker {
        final LockTrack track = new LockTrack();
        int slot = -1;
        Item item;
        int sentTarget = Integer.MIN_VALUE;
        boolean sentLocked;
        int sinceSync;
    }

    public static void onServerTick(ServerTickEvent.Post e) {
        MinecraftServer server = e.getServer();
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer p : level.players()) {
                if (!(p instanceof FakePlayer)) {
                    tick(p);
                }
            }
        }
    }

    static void tick(ServerPlayer p) {
        GuidedDef g = p.getMainHandItem().getItem() instanceof GunItem gi ? gi.def().guided() : null;
        Tracker t = TRACKERS.get(p.getUUID());
        if (g == null) {
            if (t != null) {
                t.track.reset();
                sync(p, t, true);
                TRACKERS.remove(p.getUUID());
            }
            return;
        }
        if (t == null) {
            t = new Tracker();
            TRACKERS.put(p.getUUID(), t);
        }
        long t0 = System.nanoTime();
        lock(p, g, t);
        nanos += System.nanoTime() - t0;
        ticks++;
    }

    private static void lock(ServerPlayer p, GuidedDef g, Tracker t) {
        int sel = p.getInventory().selected;
        Item item = p.getMainHandItem().getItem();
        if (sel != t.slot || item != t.item) {
            t.slot = sel;
            t.item = item;
            t.track.reset();
        }
        StanceState st = AhfStance.get(p);
        if (st == null || !st.ads() || Gates.blocked(p)) {
            t.track.reset();
            sync(p, t, false);
            return;
        }
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition();
        Vec3 dir = Vec3.directionFromRotation(p.getXRot(), p.getYRot()).normalize();
        Entity held = t.track.target() == LockTrack.NONE ? null : level.getEntity(t.track.target());
        boolean heldValid = held != null && valid(p, g, eye, dir, held);
        if (heldValid) {
            SimTargets.keep(held);
        }
        int best = LockTrack.NONE;
        if (t.track.searching(heldValid, g.graceTicks())) {
            searches++;
            Entity b = best(p, g, eye, dir);
            best = b == null ? LockTrack.NONE : b.getId();
        }
        t.track.tick(heldValid, best, g.lockTicks(), g.graceTicks());
        sync(p, t, false);
    }

    /** Smallest off-axis angle among valid candidates in the cone box. */
    @Nullable
    static Entity best(ServerPlayer p, GuidedDef g, Vec3 eye, Vec3 dir) {
        AABB box = LockGeometry.coneBox(eye, dir, g.lockCone(), g.lockRange());
        ServerLevel level = p.serverLevel();
        SimTargets.onloadWhere(level, c -> LockGeometry.inGate(eye, dir, c, g.lockCone(), g.lockRange())
                && clear(level, p, eye, c));
        Entity best = null;
        double bestDeg = Double.MAX_VALUE;
        for (Entity e : level.getEntities(p, box, e -> true)) {
            double deg = LockGeometry.offAxisDeg(eye, dir, e.getBoundingBox().getCenter());
            if (deg < bestDeg && valid(p, g, eye, dir, e)) {
                best = e;
                bestDeg = deg;
            }
        }
        return best;
    }

    static boolean valid(ServerPlayer p, GuidedDef g, Vec3 eye, Vec3 dir, Entity e) {
        Vec3 c = e.getBoundingBox().getCenter();
        return e.isAlive() && !e.isSpectator() && e.getVehicle() == null && e.getRootVehicle() != p.getRootVehicle()
                && LockGeometry.inGate(eye, dir, c, g.lockCone(), g.lockRange())
                && SignatureProviders.of(e).on(g.seeker().band) >= g.minSignature() && kind(g.targets(), e)
                && clear(p.serverLevel(), p, eye, c);
    }

    static boolean kind(GuidedDef.Targets t, Entity e) {
        return switch (t) {
            case ANY -> true;
            case VEHICLES -> !(e instanceof LivingEntity);
            case AIR -> !supported(e) && !e.isInWater() && e.getY() - e.level().getHeight(
                    Heightmap.Types.MOTION_BLOCKING, e.getBlockX(), e.getBlockZ()) >= AIR_CLEARANCE;
        };
    }

    /**
     * Live collision probe just under {@code e}'s bounding box, not {@link Entity#onGround()} (stale true on a
     * NoAI/NoGravity entity that was teleported or spawned resting but never ran fall physics since).
     */
    private static boolean supported(Entity e) {
        AABB bb = e.getBoundingBox();
        AABB feet = new AABB(bb.minX, bb.minY - SUPPORT_EPS, bb.minZ, bb.maxX, bb.minY, bb.maxZ);
        return !e.level().noCollision(e, feet);
    }

    /**
     * WFLib seeker rule: no occluding block, no {@link SightBlocker} box on {@code from -> to}. Walked per chunk column:
     * loaded => block clip inside it; unloaded => never loaded, ray below its worldgen surface ({@link #surface}) =>
     * blocked.
     */
    public static boolean clear(ServerLevel level, Entity viewer, Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        double len = d.length();
        if (len < 1e-6) {
            return true;
        }
        double eps = CLIP_EPS / len;
        int cx = Mth.floor(from.x) >> 4;
        int cz = Mth.floor(from.z) >> 4;
        int sx = d.x > 0 ? 1 : -1;
        int sz = d.z > 0 ? 1 : -1;
        double stepX = d.x == 0 ? Double.POSITIVE_INFINITY : 16 / Math.abs(d.x);
        double stepZ = d.z == 0 ? Double.POSITIVE_INFINITY : 16 / Math.abs(d.z);
        double nextX = d.x == 0 ? Double.POSITIVE_INFINITY : (((cx + (sx > 0 ? 1 : 0)) << 4) - from.x) / d.x;
        double nextZ = d.z == 0 ? Double.POSITIVE_INFINITY : (((cz + (sz > 0 ? 1 : 0)) << 4) - from.z) / d.z;
        double t = 0;
        while (true) {
            double exit = Math.min(Math.min(nextX, nextZ), 1);
            if (level.getChunkSource().hasChunk(cx, cz)) {
                if (exit - t > 2 * eps && occluded(level, viewer, from.add(d.scale(t + eps)),
                        from.add(d.scale(exit - eps)))) {
                    return false;
                }
            } else if (Math.min(from.y + d.y * t, from.y + d.y * exit) < surface(level, cx, cz)) {
                return false;
            }
            if (exit >= 1) {
                break;
            }
            t = exit;
            if (nextX < nextZ) {
                cx += sx;
                nextX += stepX;
            } else {
                cz += sz;
                nextZ += stepZ;
            }
        }
        for (Entity b : level.getEntities(viewer, new AABB(from, to).inflate(1), x -> x instanceof SightBlocker)) {
            if (b.getBoundingBox().clip(from, to).isPresent() || b.getBoundingBox().contains(from)) {
                return false;
            }
        }
        return true;
    }

    private static boolean occluded(ServerLevel level, Entity viewer, Vec3 from, Vec3 to) {
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                viewer));
        return block.getType() != HitResult.Type.MISS && level.getBlockState(block.getBlockPos()).canOcclude();
    }

    /**
     * Worldgen solid surface at the centre of unloaded chunk {@code (cx, cz)}, memoized per level. Player edits and
     * in-chunk relief invisible: gap.
     */
    public static int surface(ServerLevel level, int cx, int cz) {
        Long2IntOpenHashMap heights = SURFACES.computeIfAbsent(level.dimension(), k -> new Long2IntOpenHashMap());
        long key = ChunkPos.asLong(cx, cz);
        int h = heights.getOrDefault(key, Integer.MIN_VALUE);
        if (h == Integer.MIN_VALUE) {
            if (heights.size() >= SURFACE_CACHE) {
                heights.clear();
            }
            ServerChunkCache chunks = level.getChunkSource();
            h = chunks.getGenerator().getBaseHeight((cx << 4) + 8, (cz << 4) + 8, Heightmap.Types.OCEAN_FLOOR_WG,
                    level, chunks.randomState());
            heights.put(key, h);
            surfaceMisses++;
        }
        return h;
    }

    private static void sync(ServerPlayer p, Tracker t, boolean force) {
        GuidedDef g = p.getMainHandItem().getItem() instanceof GunItem gi ? gi.def().guided() : null;
        boolean locked = g != null && t.track.locked(g.lockTicks());
        int target = t.track.target();
        t.sinceSync++;
        if (!force && target == t.sentTarget && locked == t.sentLocked
                && (target == LockTrack.NONE || locked || t.sinceSync < SYNC_TICKS)) {
            return;
        }
        t.sentTarget = target;
        t.sentLocked = locked;
        t.sinceSync = 0;
        PacketDistributor.sendToPlayer(p, new GuidedLock(target, t.track.progress(), locked));
    }

    /** Locked target of {@code p}'s held guided gun; null = no lock. */
    @Nullable
    public static Entity locked(ServerPlayer p, GuidedDef g) {
        Tracker t = TRACKERS.get(p.getUUID());
        return t == null || !t.track.locked(g.lockTicks()) ? null : p.serverLevel().getEntity(t.track.target());
    }

    /**
     * Missile at {@code origin} along {@code dir} (unit) at {@code launchSpeed} + {@code carrier}; {@code target}
     * null => flies to {@code lockRange} along {@code dir}. Lock consumed.
     */
    public static MissileEntity launch(ServerPlayer p, GunDef def, Vec3 origin, Vec3 dir, Vec3 carrier,
                                       @Nullable Entity target) {
        GuidedDef g = def.guided();
        ServerLevel level = p.serverLevel();
        Vec3 aim = target != null ? target.getBoundingBox().getCenter() : origin.add(dir.scale(g.lockRange()));
        MissileBuilder b = builder(level, g, aim)
                .seekerMode(g.seeker().mode, g.seekerFov(), g.lockRange())
                .decoyChance(g.decoyChance())
                .controlId(p.getUUID());
        if (target != null) {
            b.designatedTarget(target.getUUID());
        }
        if (p.getMainHandItem().getItem() instanceof GunItem gi && gi.def() == def
                && Guns.state(p.getMainHandItem()).mode() == GunDef.FireMode.DIRECT) {
            b.attackStage(FlightStages.rl("direct")).attackProfile(null);
        }
        MissileEntity m = b.build();
        m.moveTo(origin.x, origin.y, origin.z, (float) Math.toDegrees(Math.atan2(-dir.x, dir.z)),
                (float) -Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, dir.y)))));
        m.setDeltaMovement(dir.scale(g.launchSpeed() / 20).add(carrier));
        m.setOwner(p);
        level.addFreshEntity(m);
        Tracker t = TRACKERS.get(p.getUUID());
        if (t != null) {
            t.track.reset();
            sync(p, t, false);
        }
        NeoForge.EVENT_BUS.post(new GuidedLaunchEvent(p, def.id(), m, target));
        return m;
    }

    /** Preset: its own stages. Inline: rail drop ({@code air_launch}), then direct pursuit. */
    static MissileBuilder builder(ServerLevel level, GuidedDef g, Vec3 aim) {
        return switch (g.missile()) {
            case GuidedDef.Preset pr -> MissilePresets.get(pr.id()).builder(level, aim);
            case GuidedDef.Inline in -> {
                double cruise = in.speed() / 20.0;
                double accel = in.accel() / 400.0;
                yield MissileEntity.builder(MissileContent.STEALTH_MISSILE.get(), level)
                        .target(aim)
                        .model(in.model())
                        .detonation(in.warhead())
                        .cruiseSpeed(cruise)
                        .acceleration(accel)
                        .deceleration(Math.max(accel, in.drag() * cruise * cruise))
                        .fuel(MissileEntity.FuelType.SOLID, Math.max(1, Math.round(in.burn() * 20)))
                        .drag(in.drag(), true)
                        .gLimit(in.maxG() * 9.8 / 400.0, in.gSpeed() / 20.0)
                        .proximity(in.proximity())
                        .impactDamage(in.impactDamage())
                        .blast(in.blast(), in.breaksBlocks())
                        .health(in.health())
                        .ascentStage(FlightStages.rl("air_launch"))
                        .cruiseStage(FlightStages.rl("direct"))
                        .attackStage(FlightStages.rl("direct"))
                        .terrainFollow(0);
            }
        };
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        TRACKERS.remove(e.getEntity().getUUID());
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        TRACKERS.clear();
        SURFACES.clear();
    }

    /** Lock state of {@code p}; null = no tracker. */
    @Nullable
    public static LockTrack track(ServerPlayer p) {
        Tracker t = TRACKERS.get(p.getUUID());
        return t == null ? null : t.track;
    }
}
