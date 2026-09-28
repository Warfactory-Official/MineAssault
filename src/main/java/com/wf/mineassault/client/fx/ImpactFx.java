package com.wf.mineassault.client.fx;

import com.wf.wflib.round.RoundEnd;
import com.wf.wflib.round.RoundNetwork;
import com.wf.wflib.round.client.ClientRounds;
import com.wf.wflib.round.client.RoundObserver;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Block dust + one smoke where rounds meet blocks: pierce entry and exit, {@code BLOCK} end. Cosmetic; client thread. */
public final class ImpactFx implements RoundObserver {
    static final int DUST = 4;
    /** Puffs per client tick; excess dropped (automatic fire into a wall). */
    static final int BUDGET = 24;
    /** Beyond => none; vanilla culls particles past 32 anyway. */
    static final double RANGE_SQ = 32 * 32;

    private static int spent;
    /** Rounds whose last pierce stopped inside the block: their {@code BLOCK} end is that entry, drawn already. */
    private static final LongOpenHashSet STOPPED = new LongOpenHashSet();
    /** Puffs drawn and their time since start (harness). */
    static int puffs;
    static long nanos;

    private ImpactFx() {
    }

    public static void register() {
        ClientRounds.addObserver(new ImpactFx());
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre e) -> spent = 0);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> STOPPED.clear());
    }

    @Override
    public void tick(ClientRounds.Round round) {
    }

    @Override
    public void pierced(RoundNetwork.Pierce p) {
        Vec3 in = p.entry();
        Vec3 n = Vec3.atLowerCornerOf(p.face().getNormal());
        puff(p.blockPos(), in, n);
        if (!p.exited()) {
            STOPPED.add(p.key());
        } else {
            Vec3 out = p.point();
            Vec3 d = out.subtract(in);
            puff(p.blockPos(), out, d.lengthSqr() < 1e-8 ? n.reverse() : d.normalize());
        }
    }

    @Override
    public void ended(ClientRounds.Round round, Vec3 at, RoundEnd reason) {
        if (STOPPED.remove(round.key()) || reason != RoundEnd.BLOCK) {
            return;
        }
        Vec3 v = round.velocity();
        Vec3 dir = v.lengthSqr() < 1e-8 ? new Vec3(0, -1, 0) : v.normalize();
        puff(BlockPos.containing(at.add(dir.scale(0.05))), at, dir.reverse());
    }

    /** {@code normal}: direction the dust leaves in. */
    static void puff(BlockPos block, Vec3 at, Vec3 normal) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(at) > RANGE_SQ) {
            return;
        }
        if (spent >= BUDGET) {
            return;
        }
        long t0 = System.nanoTime();
        BlockState state = level.getBlockState(block);
        if (state.isAir()) {
            return;
        }
        spent++;
        puffs++;
        RandomSource r = level.random;
        BlockParticleOption dust = new BlockParticleOption(ParticleTypes.BLOCK, state);
        for (int i = 0; i < DUST; i++) {
            double s = 0.08 + 0.12 * r.nextDouble();
            level.addParticle(dust, at.x, at.y, at.z, normal.x * s + r.nextGaussian() * 0.04,
                    normal.y * s + r.nextGaussian() * 0.04, normal.z * s + r.nextGaussian() * 0.04);
        }
        level.addParticle(ParticleTypes.SMOKE, at.x, at.y, at.z, normal.x * 0.03, normal.y * 0.03, normal.z * 0.03);
        nanos += System.nanoTime() - t0;
    }
}
