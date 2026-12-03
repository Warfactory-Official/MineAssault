package com.wf.mineassault.gun;

import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.Medical;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.carry.api.Shoulder;
import com.wf.wflib.nvg.api.NvgWorn;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;

/**
 * Hands gate for fire, timed actions, ADS, co-op, stance requests; both sides. Exo arm part critical => locked.
 * {@link #SHOULDER_ONLY} main hand without {@link Shoulder#PERMIT} (powered exo rig) => locked; creative exempt (as
 * wflib carry). Tag also {@code wflib:carry_only}; self-shouldered ({@link GunSystem}).
 */
public final class Gates {
    /** Crew weapons (CombinedAssault kits' {@code shoulder_gun}). */
    public static final TagKey<Item> SHOULDER_ONLY = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(MineAssault.MOD_ID, "shoulder_only"));

    private Gates() {
    }

    public static boolean blocked(Player p) {
        return AhfStance.weaponsBlocked(p) || Medical.handsDisabled(p) || Exo.triggerLocked(p)
                || p.getMainHandItem().is(SHOULDER_ONLY) && !p.isCreative() && !Shoulder.PERMIT.get().test(p);
    }

    public static boolean inactive(Player p) {
        return !p.isAlive() || p.isSpectator();
    }

    /** ADS only: active sight is PiP without {@code nvgCompatible} and the wearer's night vision is down. */
    public static boolean adsRefused(Player p, GunDef def, GunState s) {
        return NvgWorn.down(p) && Sights.active(def, s).nvgBlocked();
    }
}
