package com.wf.mineassault.compat.medical;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.Predicate;

/**
 * WFMedical {@code api.MedicalState} / {@code api.MedicalSway}, bound reflectively; absent mod or API => neutral
 * (hands free, no pain). Client reads see only the local player's stats.
 * TODO(wfmedical): compile against the jar once its API ships in a release.
 */
public final class Medical {
    private static final Logger LOG = LogUtils.getLogger();
    @Nullable
    private static MethodHandle hands;
    @Nullable
    private static MethodHandle intensity;
    @Nullable
    private static MethodHandle amplitude;
    @Nullable
    private static MethodHandle suppress;

    private Medical() {
    }

    public static void bind() {
        if (!ModList.get().isLoaded("wfmedical")) {
            return;
        }
        try {
            MethodHandles.Lookup l = MethodHandles.publicLookup();
            Class<?> sway = Class.forName("com.warfactory.medical.api.MedicalSway");
            Class<?> state = Class.forName("com.warfactory.medical.api.MedicalState");
            MethodType ofPlayer = MethodType.methodType(boolean.class, Player.class);
            MethodHandle h = l.findStatic(state, "isHandsDisabled", ofPlayer);
            MethodHandle i = l.findStatic(state, "painSwayIntensity", MethodType.methodType(float.class, Player.class));
            MethodHandle a = l.findStatic(sway, "amplitudeDegrees", MethodType.methodType(float.class));
            MethodHandle s = l.findStatic(sway, "suppress", MethodType.methodType(void.class, Predicate.class));
            hands = h;
            intensity = i;
            amplitude = a;
            suppress = s;
            LOG.info("WFMedical API bound");
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            LOG.warn("WFMedical present without its API ({}); hands and pain ignored", e.toString());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("WFMedical API binding", e);
        }
    }

    /** Test seam: hands state from {@code disabled}; null => unbound (hands free). */
    public static void bindHands(@Nullable Predicate<Player> disabled) {
        try {
            hands = disabled == null ? null : MethodHandles.lookup().findVirtual(Predicate.class, "test",
                    MethodType.methodType(boolean.class, Object.class)).bindTo(disabled)
                    .asType(MethodType.methodType(boolean.class, Player.class));
        } catch (NoSuchMethodException | IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Unconscious or both arms out. */
    public static boolean handsDisabled(Player p) {
        if (hands == null) {
            return false;
        }
        try {
            return (boolean) hands.invokeExact(p);
        } catch (Throwable t) {
            throw new IllegalStateException("WFMedical hands read", t);
        }
    }

    /** Pain sway intensity [0, 1]. */
    public static float painIntensity(Player p) {
        if (intensity == null) {
            return 0;
        }
        try {
            return (float) intensity.invokeExact(p);
        } catch (Throwable t) {
            throw new IllegalStateException("WFMedical pain read", t);
        }
    }

    /** Peak pain sway at intensity 1, degrees. */
    public static float amplitudeDeg() {
        if (amplitude == null) {
            return 0;
        }
        try {
            return (float) amplitude.invokeExact();
        } catch (Throwable t) {
            throw new IllegalStateException("WFMedical sway amplitude read", t);
        }
    }

    /** Client: WFMedical writes no pain sway for {@code holdsGun} players; MineAssault applies its own. */
    public static void suppressSway(Predicate<Player> holdsGun) {
        if (suppress == null) {
            return;
        }
        try {
            suppress.invoke(holdsGun);
        } catch (Throwable t) {
            throw new IllegalStateException("WFMedical sway suppress", t);
        }
    }
}
