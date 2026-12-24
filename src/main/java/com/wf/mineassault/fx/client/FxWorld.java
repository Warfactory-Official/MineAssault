package com.wf.mineassault.fx.client;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.particle.GemRenderParticleTypes;
import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleClock;
import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticleModels;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One emitter per {@link FxKind} around a region origin (float offsets; decals <= {@link ParticleEmitter#DECAL_REACH}),
 * plus one per {@link CaseKind#key} as cases of it appear (own effect each: this one never rebuilt for a new calibre).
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
    private final ClientLevel level;
    private final Vec3i origin;
    private final ParticleEmitter[] emitters = new ParticleEmitter[KINDS.length];
    /** Resolved on the client thread for the visual (built on Flywheel's executor). */
    private final Model[] models = new Model[KINDS.length];
    private final Map<ResourceLocation, Cases> cases = new HashMap<>();

    private FxWorld(ClientLevel level, Vec3 at) {
        this.level = level;
        for (FxKind k : KINDS) {
            emitters[k.ordinal()] = ParticleEmitter.create(k.style(), k.ring, at.x, at.y, at.z);
            models[k.ordinal()] = k.model();
        }
        origin = emitters[0].origin();
    }

    /** Emitter of {@code kind} reaching {@code (x, y, z)}; null => no FX (no level, no Flywheel, out of reach). */
    @Nullable
    static ParticleEmitter emitter(FxKind kind, double x, double y, double z) {
        FxWorld w = reaching(x, y, z);
        return w == null ? null : w.emitters[kind.ordinal()];
    }

    /** {@link CaseKind}'s emitter, made on first use; drawn once its model has built. */
    @Nullable
    static ParticleEmitter emitter(CaseKind kind, double x, double y, double z) {
        FxWorld w = reaching(x, y, z);
        if (w == null) {
            return null;
        }
        Cases c = w.cases.computeIfAbsent(kind.key(), k -> new Cases(w.level, kind,
                ParticleEmitter.create(CaseKind.style(), kind.ring(), w.origin.getX(), w.origin.getY(),
                        w.origin.getZ())));
        c.add();
        return c.emitter;
    }

    @Nullable
    private static FxWorld reaching(double x, double y, double z) {
        FxWorld w = current;
        return w == null || Math.abs(x - w.origin.getX()) > REACH || Math.abs(y - w.origin.getY()) > REACH
                || Math.abs(z - w.origin.getZ()) > REACH ? null : w;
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
            VisualizationManager.get(level).effects().queueAdd(current);
        } else {
            current.cases.values().forEach(Cases::add);
        }
    }

    /** Reloaded models are new keys: case pools (stale rigid meshes) dropped, remade on the next ejection. */
    public static void onReload(EndClientResourceReloadEvent e) {
        if (current != null) {
            current.dropCases();
        }
        RETIRING.forEach(FxWorld::dropCases);
    }

    private void dropCases() {
        cases.values().forEach(Cases::close);
        cases.clear();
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
        for (Cases c : cases.values()) {
            if (!c.emitter.isIdle()) {
                return false;
            }
        }
        close();
        return true;
    }

    /** Null once {@code level} is left: {@code VisualizationManager.get} makes a new one for it, never freed. */
    @Nullable
    private static VisualizationManager manager(ClientLevel level) {
        return level == Minecraft.getInstance().level ? VisualizationManager.get(level) : null;
    }

    private void close() {
        VisualizationManager vm = manager(level);
        if (vm != null) {
            vm.effects().queueRemove(this);
        }
        for (ParticleEmitter em : emitters) {
            em.close();
        }
        dropCases();
    }

    @Override
    public LevelAccessor level() {
        return level;
    }

    @Override
    public EffectVisual<?> visualize(VisualizationContext ctx, float partialTick) {
        return new Visual(ctx, this, partialTick);
    }

    /** One case pool of a region. */
    private static final class Cases implements Effect {
        private final ClientLevel level;
        private final CaseKind kind;
        final ParticleEmitter emitter;
        /** Set before the effect is queued; null until the model built. */
        @Nullable
        private Model model;

        Cases(ClientLevel level, CaseKind kind, ParticleEmitter emitter) {
            this.level = level;
            this.kind = kind;
            this.emitter = emitter;
        }

        void add() {
            GemRenderGltfModel m = model == null ? kind.model() : null;
            VisualizationManager vm = m == null ? null : manager(level);
            if (vm != null) {
                model = ParticleModels.rigid(m, kind.centred(new Matrix4f()));
                vm.effects().queueAdd(this);
            }
        }

        void close() {
            VisualizationManager vm = model == null ? null : manager(level);
            if (vm != null) {
                vm.effects().queueRemove(this);
            }
            emitter.close();
        }

        @Override
        public LevelAccessor level() {
            return level;
        }

        @Override
        public EffectVisual<?> visualize(VisualizationContext ctx, float partialTick) {
            return new CasesVisual(ctx, this, partialTick);
        }
    }

    private static final class CasesVisual extends AbstractVisual implements EffectVisual<Cases> {
        private final ParticlePool pool;

        CasesVisual(VisualizationContext ctx, Cases c, float partialTick) {
            super(ctx, (Level) c.level, partialTick);
            pool = new ParticlePool(ctx, c.emitter, GemRenderParticleTypes.BODY, c.model);
        }

        @Override
        protected void _delete() {
            pool.delete();
        }
    }

    private static final class Visual extends AbstractVisual implements EffectVisual<FxWorld> {
        private final List<ParticlePool> pools = new ArrayList<>();

        Visual(VisualizationContext ctx, FxWorld w, float partialTick) {
            super(ctx, (Level) w.level, partialTick);
            for (FxKind k : KINDS) {
                pools.add(new ParticlePool(ctx, w.emitters[k.ordinal()], k.type, w.models[k.ordinal()]));
            }
        }

        @Override
        protected void _delete() {
            pools.forEach(ParticlePool::delete);
        }
    }
}
