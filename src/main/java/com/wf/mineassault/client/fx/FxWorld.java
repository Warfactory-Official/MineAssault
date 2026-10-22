package com.wf.mineassault.client.fx;

import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleClock;
import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticlePool;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.api.visual.Effect;
import dev.engine_room.flywheel.api.visual.EffectVisual;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.lib.visual.AbstractVisual;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * One emitter per {@link FxKind} around a region origin (float offsets; decals <= {@link ParticleEmitter#DECAL_REACH}).
 * Camera past {@link #RECENTRE} from the origin => new region; old one kept until its particles die. Client thread.
 */
public final class FxWorld implements Effect {
    static final int RECENTRE = 512;
    /** Spawns further than this from the origin on any axis are dropped; camera reach >= REACH - RECENTRE. */
    static final int REACH = ParticleEmitter.DECAL_REACH;

    private static final FxKind[] KINDS = FxKind.values();
    @Nullable
    private static FxWorld current;
    private static final List<FxWorld> RETIRING = new ArrayList<>();
    /** Re-added next tick: a casing model loaded after the visual was built without it. */
    @Nullable
    private static FxWorld readd;

    private final ClientLevel level;
    private final Vec3i origin;
    private final ParticleEmitter[] emitters = new ParticleEmitter[KINDS.length];
    /** Resolved on the client thread for the visual (built on Flywheel's executor); null = not loaded. */
    private final Model[] models = new Model[KINDS.length];
    private boolean partial;

    private FxWorld(ClientLevel level, Vec3 at) {
        this.level = level;
        for (FxKind k : KINDS) {
            emitters[k.ordinal()] = ParticleEmitter.create(k.style(), k.ring, at.x, at.y, at.z);
        }
        origin = emitters[0].origin();
    }

    /** @return a model still missing */
    private boolean resolveModels() {
        boolean missing = false;
        for (FxKind k : KINDS) {
            if (models[k.ordinal()] == null) {
                models[k.ordinal()] = k.model();
                missing |= models[k.ordinal()] == null;
            }
        }
        return missing;
    }

    /** Emitter of {@code kind} reaching {@code (x, y, z)}; null => no FX (no level, no Flywheel, out of reach). */
    @Nullable
    static ParticleEmitter emitter(FxKind kind, double x, double y, double z) {
        FxWorld w = current;
        if (w == null || Math.abs(x - w.origin.getX()) > REACH || Math.abs(y - w.origin.getY()) > REACH
                || Math.abs(z - w.origin.getZ()) > REACH) {
            return null;
        }
        return w.emitters[kind.ordinal()];
    }

    /** Harness: live particles, every emitter of every mod. */
    public static int alive() {
        return ParticleBuffer.getInstance().aliveCount(ParticleClock.seconds());
    }

    @Nullable
    static ClientLevel currentLevel() {
        return current == null ? null : current.level;
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (readd != null) {
            if (readd == current) {
                VisualizationManager.get(readd.level).effects().queueAdd(readd);
            }
            readd = null;
        }
        if (current != null && (current.level != level || level == null)) {
            retire(true);
        }
        RETIRING.removeIf(FxWorld::closeIfIdle);
        if (level == null || !VisualizationManager.supportsVisualization(level)) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        if (current != null && (Math.abs(cam.x - current.origin.getX()) > RECENTRE
                || Math.abs(cam.y - current.origin.getY()) > RECENTRE
                || Math.abs(cam.z - current.origin.getZ()) > RECENTRE)) {
            retire(false);
        }
        if (current == null) {
            current = new FxWorld(level, mc.player != null ? mc.player.position() : cam);
            current.partial = current.resolveModels();
            VisualizationManager.get(level).effects().queueAdd(current);
        } else if (current.partial && !current.resolveModels()) {
            current.partial = false;
            VisualizationManager.get(level).effects().queueRemove(current);
            readd = current;
        }
    }

    /** Reloaded models are new keys; the stale rigid meshes never reach a rebuilt visual. */
    public static void onReload(EndClientResourceReloadEvent e) {
        if (current != null) {
            current.dropRigid();
            current.partial = true;
        }
        RETIRING.forEach(FxWorld::dropRigid);
    }

    private void dropRigid() {
        for (FxKind k : KINDS) {
            if (k.material == FxKind.Material.RIGID) {
                models[k.ordinal()] = null;
            }
        }
    }

    private static void retire(boolean levelGone) {
        FxWorld w = current;
        current = null;
        if (levelGone) {
            w.close();
        } else {
            RETIRING.add(w);
        }
    }

    private boolean closeIfIdle() {
        for (ParticleEmitter em : emitters) {
            if (!em.isIdle()) {
                return false;
            }
        }
        close();
        return true;
    }

    private void close() {
        VisualizationManager vm = VisualizationManager.get(level);
        if (vm != null) {
            vm.effects().queueRemove(this);
        }
        for (ParticleEmitter em : emitters) {
            em.close();
        }
    }

    @Override
    public LevelAccessor level() {
        return level;
    }

    @Override
    public EffectVisual<?> visualize(VisualizationContext ctx, float partialTick) {
        return new Visual(ctx, this, partialTick);
    }

    private static final class Visual extends AbstractVisual implements EffectVisual<FxWorld> {
        private final List<ParticlePool> pools = new ArrayList<>();

        Visual(VisualizationContext ctx, FxWorld w, float partialTick) {
            super(ctx, (Level) w.level, partialTick);
            for (FxKind k : KINDS) {
                Model m = w.models[k.ordinal()];
                if (m != null) {
                    pools.add(new ParticlePool(ctx, w.emitters[k.ordinal()], k.type, m));
                }
            }
        }

        @Override
        protected void _delete() {
            pools.forEach(ParticlePool::delete);
        }
    }
}
