package com.wf.mineassault.grenade;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.wflib.grenade.api.GrenadeWarheads;
import com.wf.wflib.warhead.api.Warheads;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.wf.wflib.platform.nbt.Nbt;

/**
 * Stun: a mob held at NoAI (no goals, no movement, no attacks; gravity and knockback still apply) until a game
 * time. The {@code mineassault:flashbang} warhead is WFLib's flashbang plus this on every mob that saw the flash.
 * Server thread only.
 */
public final class Stun {
    public static final ResourceLocation FLASHBANG = MineAssault.id("flashbang");
    /** Default length ({@code flashbangStunSeconds} in the server config, 5 s). */
    public static final int FLASHBANG_TICKS = 100;
    /** Blocks; WFLib's own flash reach on mobs. */
    private static final double REACH = 24;
    /** Marks a NoAI that is ours: saved with the mob, so a stun cut short by an unload is lifted on load. */
    private static final String TAG = "mineassault_stun";

    private static final Map<Mob, Long> UNTIL = new ConcurrentHashMap<>();

    private Stun() {
    }

    /** WFLib's flashbang first; it also blinds and dazes. Call at mod construction. */
    public static void register() {
        Warheads.register(FLASHBANG, (source, pos) -> {
            Warheads.get(GrenadeWarheads.FLASHBANG, Warheads.INERT).detonate(source, pos);
            if (!(source.level() instanceof ServerLevel level)) {
                return;
            }
            int ticks = flashbangTicks();
            if (ticks <= 0) {
                return;
            }
            for (Mob mob : level.getEntitiesOfClass(Mob.class, new AABB(pos, pos).inflate(REACH),
                    LivingEntity::isAlive)) {
                var eye = mob.getEyePosition();
                // Same test as WFLib's mob daze: past 0.1 the flash is too weak to count; walls block it.
                if (GrenadeWarheads.flashFor(eye.distanceTo(pos), 1) > 0.1f && level.clip(new ClipContext(pos, eye,
                        ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()))
                        .getType() == HitResult.Type.MISS) {
                    apply(mob, ticks);
                }
            }
        });
    }

    /** The configured flashbang stun in ticks; the default while the config is not loaded. */
    public static int flashbangTicks() {
        try {
            return (int) Math.round(ServerConfig.FLASHBANG_STUN_SECONDS.get() * 20);
        } catch (IllegalStateException notLoaded) {
            return FLASHBANG_TICKS;
        }
    }

    /** Stun for {@code ticks} from now; longer stun wins. A mob already NoAI by someone else is left alone. */
    public static void apply(Mob mob, int ticks) {
        long until = mob.level().getGameTime() + ticks;
        if (UNTIL.computeIfPresent(mob, (m, old) -> Math.max(old, until)) != null) {
            return;
        }
        if (!mob.isNoAi()) {
            if (UNTIL.putIfAbsent(mob, until) != null) {
                UNTIL.merge(mob, until, Math::max);
                return;
            }
            mob.setNoAi(true);
            mob.getPersistentData().putBoolean(TAG, true);
            mob.setTarget(null);
            mob.getNavigation().stop();
        }
    }

    public static boolean stunned(Mob mob) {
        return UNTIL.containsKey(mob);
    }

    /** Lifts every expired stun from the server clock: a stunned mob in a chunk that stopped ticking is freed on time too. */
    public static void onTick(ServerTickEvent.Post event) {
        if (UNTIL.isEmpty()) {
            return;
        }
        for (Map.Entry<Mob, Long> en : UNTIL.entrySet()) {
            Mob mob = en.getKey();
            if (en.getValue() <= mob.level().getGameTime() || mob.isRemoved()) {
                lift(mob);
            }
        }
    }

    /** A saved stun whose clock is gone (unloaded or restarted): lift it. */
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof Mob mob && !mob.level().isClientSide && !UNTIL.containsKey(mob)
                && Nbt.getBoolean(mob.getPersistentData(), TAG)) {
            lift(mob);
        }
    }

    private static void lift(Mob mob) {
        UNTIL.remove(mob);
        mob.getPersistentData().remove(TAG);
        mob.setNoAi(false);
    }
}
