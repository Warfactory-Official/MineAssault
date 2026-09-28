package com.wf.mineassault.compat.wfweight;

import com.warfactory.ultimateweight.neoforge.attachment.StaminaAttachmentData;
import com.warfactory.ultimateweight.neoforge.attachment.WeightAttachments;
import net.minecraft.world.entity.player.Player;

/** Server fatigue from WFWeight's stamina attachment. Class-loaded only with wfweight present. */
public final class WeightServer {
    private WeightServer() {
    }

    /** 1 - stamina fraction, [0, 1]; same formula as the client's {@code WeightClient}. */
    public static float fatigue(Player p) {
        StaminaAttachmentData st = p.getExistingDataOrNull(WeightAttachments.STAMINA.get());
        return st != null && st.staminaEnabled() && st.maxStamina() > 0
                ? (float) Math.min(Math.max(1 - st.currentStamina() / st.maxStamina(), 0), 1) : 0;
    }
}
