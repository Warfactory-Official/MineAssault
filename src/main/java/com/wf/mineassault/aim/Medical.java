package com.wf.mineassault.aim;

import com.warfactory.medical.body.api.MedicalState;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;

/**
 * WFMedical {@code api}; absent mod => neutral (hands free). WFMedical types reached only after
 * {@link #present} => loads without it. Client reads see only the local player's stats.
 */
public final class Medical {
    private static boolean present;

    private Medical() {
    }

    public static void bind() {
        present = ModList.get().isLoaded("wfmedical");
    }

    /** Unconscious or both arms out. */
    public static boolean handsDisabled(Player p) {
        return present && MedicalState.isHandsDisabled(p);
    }
}
