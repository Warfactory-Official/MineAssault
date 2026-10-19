package com.wf.mineassault.grenade;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.grenade.GrenadeWarheads;
import com.wf.wflib.warhead.WarheadRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Stun: a mob held at NoAI (no goals, no movement, no attacks; gravity and knockback still apply) until a game
 * time. The {@code mineassault:flashbang} warhead is WFLib's flashbang plus this on every mob that saw the flash.
 * Server thread only.
 */
public final class Stun {
    public static final ResourceLocation FLASHBANG = MineAssault.id("flashbang");
    public static final int FLASHBANG_TICKS = 100;
    /** Blocks; WFLib's own flash reach on mobs. */
    private static final double REACH = 24;
    /** Marks a NoAI that is ours: saved with the mob, so a stun cut short by an unload is lifted on load. */
    private static final String TAG = "mineassault_stun";

    private static final Map<Mob, Long> UNTIL = new WeakHashMap<>();

    private Stun() {
    }

    /** WFLib's flashbang first; it also blinds and dazes. Call at mod construction. */
    public static void register() {
        WarheadRegistry.register(FLASHBANG, (source, pos) -> {
            WarheadRegistry.get(GrenadeWarheads.FLASHBANG, WarheadRegistry.INERT).detonate(source, pos);
            if (!(source.level() instanceof ServerLevel level)) {
                return;
            }
            for (Mob mob : level.getEntitiesOfClass(Mob.class, new AABB(pos, pos).inflate(REACH),
                    LivingEntity::isAlive)) {
                var eye = mob.getEyePosition();
                // Same test as WFLib's mob daze: past 0.1 the flash is too weak to count; walls block it.
                if (GrenadeWarheads.flashFor(eye.distanceTo(pos), 1) > 0.1f && level.clip(new ClipContext(pos, eye,
                        ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()))
                        .getType() == HitResult.Type.MISS) {
                    apply(mob, FLASHBANG_TICKS);
                }
            }
        });
    }

    /** Stun for {@code ticks} from now; longer stun wins. A mob already NoAI by someone else is left alone. */
    public static void apply(Mob mob, int ticks) {
        long until = mob.level().getGameTime() + ticks;
        if (UNTIL.containsKey(mob)) {
            UNTIL.merge(mob, until, Math::max);
        } else if (!mob.isNoAi()) {
            UNTIL.put(mob, until);
            mob.setNoAi(true);
            mob.getPersistentData().putBoolean(TAG, true);
            mob.setTarget(null);
            mob.getNavigation().stop();
        }
    }

    public static boolean stunned(Mob mob) {
        return UNTIL.containsKey(mob);
    }

    public static void onTick(EntityTickEvent.Pre event) {
        if (UNTIL.isEmpty() || !(event.getEntity() instanceof Mob mob) || mob.level().isClientSide) {
            return;
        }
        Long until = UNTIL.get(mob);
        if (until != null && until <= mob.level().getGameTime()) {
            lift(mob);
        }
    }

    /** A saved stun whose clock is gone (unloaded or restarted): lift it. */
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof Mob mob && !mob.level().isClientSide && !UNTIL.containsKey(mob)
                && mob.getPersistentData().getBoolean(TAG)) {
            lift(mob);
        }
    }

    private static void lift(Mob mob) {
        UNTIL.remove(mob);
        mob.getPersistentData().remove(TAG);
        mob.setNoAi(false);
    }
}
