package com.wf.mineassault.compat.medical;

import com.warfactory.medical.api.MedicalState;
import com.warfactory.medical.api.MedicalSway;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/**
 * WFMedical {@code api}; absent mod => neutral (hands free, no pain). WFMedical types reached only after
 * {@link #present} => loads without it. Client reads see only the local player's stats.
 */
public final class Medical {
    private static boolean present;
    @Nullable
    private static Predicate<Player> handsOverride;

    private Medical() {
    }

    public static void bind() {
        present = ModList.get().isLoaded("wfmedical");
    }

    /** Test seam: hands state from {@code disabled}; null => WFMedical (or free without it). */
    public static void bindHands(@Nullable Predicate<Player> disabled) {
        handsOverride = disabled;
    }

    /** Unconscious or both arms out. */
    public static boolean handsDisabled(Player p) {
        if (handsOverride != null) {
            return handsOverride.test(p);
        }
        return present && MedicalState.isHandsDisabled(p);
    }

    /** Pain sway intensity [0, 1]. */
    public static float painIntensity(Player p) {
        return present ? MedicalState.painSwayIntensity(p) : 0;
    }

    /** Peak pain sway at intensity 1, degrees. */
    public static float amplitudeDeg() {
        return present ? MedicalSway.amplitudeDegrees() : 0;
    }

    /** Client: WFMedical writes no pain sway for {@code holdsGun} players; MineAssault applies its own. */
    public static void suppressSway(Predicate<Player> holdsGun) {
        if (present) {
            MedicalSway.suppress(holdsGun);
        }
    }
}
