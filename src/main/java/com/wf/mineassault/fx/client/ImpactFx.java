package com.wf.mineassault.fx.client;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.gemrender.particle.LevelContactProbe;
import com.wf.gemrender.particle.ParticleCollision;
import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticleLook;
import com.wf.mineassault.pack.Round;
import com.wf.wflib.round.api.RoundEnd;
import com.wf.wflib.round.api.RoundPierce;
import com.wf.wflib.round.api.RoundRicochet;
import com.wf.wflib.round.api.RoundSurface;
import com.wf.wflib.round.api.client.ClientRounds;
import com.wf.wflib.round.api.client.RoundObserver;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import com.wf.wflib.geom.api.Segments;

/**
 * Round impacts on GemRender particles + round {@code impact[.surface]} sounds: pierce entry and exit, ricochet (block
 * surface, water, armour = metal), {@code BLOCK} end, {@code ENTITY} end (sound only), water entry (step clipped against water within {@link #RANGE_SQ}). Per {@link Surface}: dust tinted from the block texture, chips
 * (stone, dirt, glass), splinters (wood), sparks (metal), droplets (water); bullet mark on block faces. Cosmetic;
 * client thread.
 */
public final class ImpactFx implements RoundObserver {
    /** Impacts per client tick with particles; excess => sound only (automatic fire into a wall). */
    static final int BUDGET = 24;
    /** Beyond => no particles; sounds reach their pack range. */
    static final double RANGE_SQ = 96 * 96;
    /** Mark life, seconds: uniform in [MARK_MIN, MARK_MAX]. */
    static final float MARK_MIN = 1;
    static final float MARK_MAX = 3;
    /** Mark centre kept this far inside the hit block face (quad unclipped at block edges). */
    static final double MARK_INSET = 0.05;
    static final float PALE = 0.45F;

    private record PierceSound(Surface surface, Vec3 at, long tick) {
    }

    private static int spent;
    private static long ticks;
    /** Rounds whose last pierce stopped inside the block: their {@code BLOCK} end is that entry, drawn already. */
    private static final LongOpenHashSet STOPPED = new LongOpenHashSet();
    /** Rounds already splashed (water entry once). */
    private static final LongOpenHashSet WET = new LongOpenHashSet();
    /** Pierce events carry the key only: their sounds wait for the round's next tick / end (same tick). */
    private static final Long2ObjectOpenHashMap<List<PierceSound>> PIERCE_SOUNDS = new Long2ObjectOpenHashMap<>();
    private static final RandomSource RANDOM = RandomSource.create();
    /** Harness: impacts drawn per surface, marks, and their time since start. */
    static final int[] IMPACTS = new int[Surface.values().length];
    static int marks;
    static long nanos;
    static Vec3 lastImpact = Vec3.ZERO;
    /** Harness: water clips (in-range round steps) and their time, ns. */
    static int clips;
    static long clipNanos;

    private ImpactFx() {
    }

    public static void register() {
        ClientRounds.OBSERVERS.register(MineAssault.id("impact_fx"), 0, new ImpactFx());
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre e) -> {
            spent = 0;
            ticks++;
            PIERCE_SOUNDS.values().removeIf(l -> ticks - l.getFirst().tick > 2);
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            STOPPED.clear();
            WET.clear();
            PIERCE_SOUNDS.clear();
        });
    }

    @Override
    public void tick(ClientRounds.Round r) {
        flushPierceSounds(r);
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || r.resting() || WET.contains(r.key())) {
            return;
        }
        Vec3 from = r.previous();
        Vec3 to = r.position();
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        if (Segments.closest(from, to, cam).distanceToSqr(cam) > RANGE_SQ) {
            return;
        }
        // Water only: a round stopped in a block past the water ends outside it.
        long t0 = System.nanoTime();
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.WATER,
                CollisionContext.empty()));
        clipNanos += System.nanoTime() - t0;
        clips++;
        if (hit.getType() != HitResult.Type.BLOCK || !level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER)) {
            return;
        }
        WET.add(r.key());
        Vec3 v = r.velocity();
        sound(r.preset().id(), Surface.WATER, hit.getLocation());
        particles(Surface.WATER, null, null, hit.getLocation(), new Vec3(0, 1, 0),
                v.lengthSqr() < 1e-8 ? new Vec3(0, -1, 0) : v.normalize(), false);
    }

    @Override
    public void pierced(RoundPierce p) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        BlockState state = level.getBlockState(p.blockPos());
        Surface surface = Surface.of(state.getSoundType(level, p.blockPos(), null));
        Vec3 in = p.entry();
        Vec3 n = Vec3.atLowerCornerOf(p.face().getNormal());
        Vec3 d = p.point().subtract(in);
        Vec3 dir = d.lengthSqr() < 1e-8 ? n.reverse() : d.normalize();
        List<PierceSound> pending = PIERCE_SOUNDS.computeIfAbsent(p.key(), k -> new ArrayList<>(2));
        pending.add(new PierceSound(surface, in, ticks));
        particles(surface, p.blockPos(), state, in, n, dir, true);
        if (!p.exited()) {
            STOPPED.add(p.key());
            return;
        }
        Vec3 out = p.point();
        BlockHitResult exit = level.clip(new ClipContext(out.add(dir.scale(0.5)), out.subtract(dir.scale(0.05)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        Vec3 en = exit.getType() == HitResult.Type.BLOCK && exit.getBlockPos().equals(p.blockPos())
                ? Vec3.atLowerCornerOf(exit.getDirection().getNormal()) : dir;
        pending.add(new PierceSound(surface, out, ticks));
        particles(surface, p.blockPos(), state, out, en, dir, true);
    }

    @Override
    public void ricocheted(RoundRicochet r) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        Vec3 n = r.normal();
        BlockPos pos = r.surface() == RoundSurface.BLOCK ? BlockPos.of(r.block()) : null;
        BlockState state = pos == null ? null : level.getBlockState(pos);
        Surface surface = switch (r.surface()) {
            case BLOCK -> Surface.of(state.getSoundType(level, pos, null));
            case WATER -> Surface.WATER;
            case ENTITY -> Surface.METAL;
        };
        PIERCE_SOUNDS.computeIfAbsent(r.key(), k -> new ArrayList<>(2)).add(new PierceSound(surface, r.position(),
                ticks));
        particles(surface, pos, state, r.position(), n, n.reverse(), pos != null);
    }

    private static void flushPierceSounds(ClientRounds.Round r) {
        List<PierceSound> pending = PIERCE_SOUNDS.remove(r.key());
        if (pending != null) {
            for (PierceSound ps : pending) {
                sound(r.preset().id(), ps.surface, ps.at);
            }
        }
    }

    @Override
    public void ended(ClientRounds.Round round, Vec3 at, RoundEnd reason) {
        flushPierceSounds(round);
        WET.remove(round.key());
        if (STOPPED.remove(round.key())) {
            return;
        }
        if (reason == RoundEnd.ENTITY) {
            sound(round.preset().id(), Surface.FLESH, at);
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (reason != RoundEnd.BLOCK || level == null) {
            return;
        }
        Vec3 v = round.velocity();
        Vec3 dir = v.lengthSqr() < 1e-8 ? new Vec3(0, -1, 0) : v.normalize();
        BlockHitResult hit = level.clip(new ClipContext(at.subtract(dir.scale(0.5)), at.add(dir.scale(0.5)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        BlockPos pos;
        Vec3 n;
        Vec3 p;
        if (hit.getType() == HitResult.Type.BLOCK) {
            pos = hit.getBlockPos();
            n = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            p = hit.getLocation();
        } else {
            pos = BlockPos.containing(at.add(dir.scale(0.05)));
            n = dir.reverse();
            p = at;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return;
        }
        Surface surface = Surface.of(state.getSoundType(level, pos, null));
        sound(round.preset().id(), surface, p);
        particles(surface, pos, state, p, n, dir, true);
    }

    /** Round {@code impact.<surface>} > {@code impact} at {@code at}; not an ammo variant / no key => silent. */
    static void sound(ResourceLocation round, Surface surface, Vec3 at) {
        Round def = Round.orNull(round);
        if (def == null) {
            return;
        }
        SoundSpec s = def.sounds().get("impact." + surface.key());
        if (s == null) {
            s = def.sounds().get("impact");
        }
        if (s != null) {
            GunAudio.at(GunAudio.Kind.IMPACT, s, at.x, at.y, at.z, 0);
        }
    }

    /**
     * Particles + mark of one impact at {@code at} on a face with outward normal {@code n}, round travelling
     * {@code dir} (exit: leaving along it); within range and budget.
     */
    static void particles(Surface surface, @Nullable BlockPos block, @Nullable BlockState state, Vec3 at, Vec3 n,
                          Vec3 dir, boolean mark) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || spent >= BUDGET
                || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(at) > RANGE_SQ) {
            return;
        }
        long t0 = System.nanoTime();
        spent++;
        IMPACTS[surface.ordinal()]++;
        lastImpact = at;
        // Spray: face normal bent 40% toward the ricochet of the incoming direction.
        Vec3 out = n.add(dir.subtract(n.scale(2 * dir.dot(n))).scale(0.4)).normalize();
        double x = at.x + n.x * 0.02, y = at.y + n.y * 0.02, z = at.z + n.z * 0.02;
        double lx = x + n.x * 0.3, ly = y + n.y * 0.3, lz = z + n.z * 0.3;
        int colour = state == null ? ParticleLook.WHITE : ParticleLook.blockColour(level, block, state);
        int look = ParticleLook.lit(level, lx, ly, lz, colour);
        int pale = ParticleLook.lit(level, lx, ly, lz, pale(colour));
        ParticleCollision.Probe probe = LevelContactProbe.of(level);
        switch (surface) {
            case METAL -> {
                burst(FxKind.SPARK, probe, x, y, z, out, 8, 5, 9, 0.35F, 0.3F, ParticleLook.NONE);
                dust(x, y, z, out, 2, ParticleLook.lit(level, lx, ly, lz, 0x606060));
            }
            case WOOD -> {
                burst(FxKind.SPLINTER, probe, x, y, z, out, 4, 2.5F, 5, 0.9F, 0.6F, look);
                dust(x, y, z, out, 3, pale);
            }
            case WATER -> {
                int white = ParticleLook.lit(level, x, y + 0.5, z, ParticleLook.WHITE);
                burst(FxKind.DROPLET, probe, x, y, z, n, 10, 2.5F, 5, 0.7F, 0.35F, white);
                dust(x, y, z, n, 2, ParticleLook.lit(level, x, y + 0.5, z, 0xE8F0FF));
            }
            default -> {
                burst(FxKind.CHIP, probe, x, y, z, out, 3, 2, 4.5F, 0.9F, 0.6F, look);
                dust(x, y, z, out, 6, pale);
            }
        }
        if (mark && block != null) {
            mark(level, block, at, n);
        }
        nanos += System.nanoTime() - t0;
    }

    private static void burst(FxKind kind, ParticleCollision.Probe probe, double x, double y, double z, Vec3 out,
                              int n, float speedMin, float speedMax, float life, float lifeRandom, int look) {
        ParticleEmitter em = FxWorld.emitter(kind, x, y, z);
        if (em == null) {
            return;
        }
        for (int i = 0; i < n; i++) {
            double s = speedMin + (speedMax - speedMin) * RANDOM.nextFloat();
            em.spawn(probe, x, y, z, (out.x + RANDOM.nextGaussian() * 0.35) * s,
                    (out.y + RANDOM.nextGaussian() * 0.35) * s + 1, (out.z + RANDOM.nextGaussian() * 0.35) * s,
                    life + lifeRandom * RANDOM.nextFloat(), 0.7F + 0.6F * RANDOM.nextFloat(),
                    RANDOM.nextFloat() * 6.2832F, 1, 0, look);
        }
    }

    private static void dust(double x, double y, double z, Vec3 out, int n, int look) {
        ParticleEmitter em = FxWorld.emitter(FxKind.DUST, x, y, z);
        if (em == null) {
            return;
        }
        for (int i = 0; i < n; i++) {
            double s = 0.8 + 1.6 * RANDOM.nextFloat();
            em.spawn(x, y, z, (out.x + RANDOM.nextGaussian() * 0.3) * s, (out.y + RANDOM.nextGaussian() * 0.3) * s,
                    (out.z + RANDOM.nextGaussian() * 0.3) * s, 1.0F + 0.8F * RANDOM.nextFloat(),
                    0.7F + 0.6F * RANDOM.nextFloat(), RANDOM.nextFloat() * 6.2832F, 1, look);
        }
    }

    /** Black quad on the face, centre clamped {@link #MARK_INSET} inside the block's face; life 1..3 s. */
    static void mark(ClientLevel level, BlockPos block, Vec3 at, Vec3 n) {
        ParticleEmitter em = FxWorld.emitter(FxKind.MARK, at.x, at.y, at.z);
        if (em == null) {
            return;
        }
        marks++;
        Direction.Axis axis = Direction.getNearest(n.x, n.y, n.z).getAxis();
        double x = axis == Direction.Axis.X ? at.x : clampIn(at.x, block.getX());
        double y = axis == Direction.Axis.Y ? at.y : clampIn(at.y, block.getY());
        double z = axis == Direction.Axis.Z ? at.z : clampIn(at.z, block.getZ());
        em.spawnDecal(x, y, z, n.x, n.y, n.z, MARK_MIN + (MARK_MAX - MARK_MIN) * RANDOM.nextFloat(),
                0.8F + 0.4F * RANDOM.nextFloat(), RANDOM.nextFloat() * 6.2832F,
                ParticleLook.lit(level, x + n.x * 0.5, y + n.y * 0.5, z + n.z * 0.5, ParticleLook.WHITE));
    }

    /** Dust reads lighter than the surface it leaves: colour {@link #PALE} of the way to white. */
    static int pale(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return Math.round(r + (255 - r) * PALE) << 16 | Math.round(g + (255 - g) * PALE) << 8
                | Math.round(b + (255 - b) * PALE);
    }

    static double clampIn(double v, int block) {
        return Math.clamp(v, block + MARK_INSET, block + 1 - MARK_INSET);
    }
}
