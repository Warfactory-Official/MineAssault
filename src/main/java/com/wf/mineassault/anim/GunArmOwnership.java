package com.wf.mineassault.anim;

import com.wf.ahf.stance.AhfStance;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/** Whether the held gun's stance drives a player's arms. Shared by server rig arms and the drawn third-person arms. */
public final class GunArmOwnership {
    private GunArmOwnership() {
    }

    /**
     * {@code invisible} / {@code weaponsBlocked} (DOWNED) / {@code climb > 0} => stance clip owns the arms; no
     * {@code GRIP_RIGHT} => authored body pose stays.
     */
    public static boolean drives(boolean invisible, boolean weaponsBlocked, float climb, boolean gripRight) {
        return !invisible && !weaponsBlocked && !(climb > 0.0F) && gripRight;
    }

    public static boolean drives(Player player, @Nullable SemanticRig rig) {
        return drives(player.isInvisible(), AhfStance.weaponsBlocked(player), AhfStance.climb(player, 1.0F),
                rig != null && rig.has(RigRole.GRIP_RIGHT));
    }
}
