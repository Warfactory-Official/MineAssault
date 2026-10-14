package com.wf.mineassault.grenade;

import com.norwood.ahf.pose.GunPoses;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.item.GrenadeItem;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

/**
 * Third-person grenade body on AHF's gun layers, both sides (server rig = render). Pose set {@link #SET}; cocked =>
 * aim ({@code aim_upper}, {@code aim_fire_upper} throw); pin pull = {@link GunPoses.Once#RELOAD}, throw =
 * {@link GunPoses.Once#FIRE}. Server state written by {@link GrenadeHandling}, client by events (own: prediction).
 */
public final class GrenadePoses {
    public static final ResourceLocation SET = MineAssault.id("grenade");
    /** Set kept after a throw (last grenade => empty hand), ticks: >= every throw clip's stop tick. */
    public static final int THROW_HOLD_TICKS = 20;

    private static final Map<Player, Hand> SERVER = new WeakHashMap<>();
    private static final Map<Player, Hand> CLIENT = new WeakHashMap<>();
    private static BiConsumer<Player, GunPoses.Once> clientOnce = (p, o) -> {
    };

    private static final class Hand {
        boolean cocked;
        long until = Long.MIN_VALUE;
    }

    /** One body change: {@code cocked} after it, {@code move} played first (with the cocked state before it). */
    public enum Move {
        NONE, PIN, THROW
    }

    private GrenadePoses() {
    }

    /** Render one-shot player (client setup; this class loads on the dedicated server). */
    public static void clientOnce(BiConsumer<Player, GunPoses.Once> once) {
        clientOnce = once;
    }

    private static Map<Player, Hand> side(Player p) {
        return p.level().isClientSide ? CLIENT : SERVER;
    }

    /** Thread of {@code p}'s side. Throw: set kept {@link #THROW_HOLD_TICKS} first, one-shot under the old cock. */
    public static void apply(Player p, Move move, boolean cocked) {
        Hand h = side(p).computeIfAbsent(p, k -> new Hand());
        switch (move) {
            case PIN -> once(p, GunPoses.Once.RELOAD);
            case THROW -> {
                h.until = p.level().getGameTime() + THROW_HOLD_TICKS;
                once(p, GunPoses.Once.FIRE);
            }
            case NONE -> {
            }
        }
        h.cocked = cocked;
    }

    private static void once(Player p, GunPoses.Once kind) {
        if (p.level().isClientSide) {
            clientOnce.accept(p, kind);
        } else {
            GunPoses.playOnce(p, kind);
        }
    }

    /** {@code AhfHooks} pose set: grenade in hand, or a throw still playing. */
    @Nullable
    public static ResourceLocation poseSet(LivingEntity e) {
        return e instanceof Player p && posed(p) ? SET : null;
    }

    /** {@code AhfHooks} aim: cocked 1 / 0 while posed (overrides stance ADS), else no opinion. */
    public static double aim(LivingEntity e) {
        if (!(e instanceof Player p) || !posed(p)) {
            return Double.NaN;
        }
        Hand h = side(p).get(p);
        return h != null && h.cocked ? 1 : 0;
    }

    private static boolean posed(Player p) {
        if (p.getMainHandItem().getItem() instanceof GrenadeItem) {
            return true;
        }
        Hand h = side(p).get(p);
        return h != null && p.level().getGameTime() < h.until;
    }
}
