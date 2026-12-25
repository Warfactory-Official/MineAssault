package com.wf.mineassault.gun;

import com.wf.mineassault.aim.Recoil;
import com.wf.ahf.stance.AhfStance;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.Medical;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.carry.api.Shoulder;
import com.wf.wflib.core.api.OrderedRegistry;
import com.wf.wflib.nvg.api.NvgWorn;
import com.wf.wflib.ragdoll.api.Ragdolls;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Predicate;
import com.wf.wflib.platform.ids.Ids;

/**
 * Held-gun gate: {@link #refusal(ServerPlayer, Activity)} server; {@link #blocked} / {@link #inactive} both sides.
 * Exo arm part critical => blocked. {@link #SHOULDER_ONLY} main hand without {@link Shoulder#PERMIT} (powered exo rig)
 * => blocked; creative exempt (as wflib carry). Tag also {@code wflib:carry_only}; self-shouldered ({@link GunSystem}).
 */
public final class Gates {
    /** Crew weapons (CombinedAssault kits' {@code shoulder_gun}). */
    public static final TagKey<Item> SHOULDER_ONLY = TagKey.create(Registries.ITEM,
            Ids.of(MineAssault.MOD_ID, "shoulder_only"));
    /** Other systems' work on the player's gun (co-op barrel change): {@link Refusal#OTHERS}. */
    public static final OrderedRegistry<Predicate<Player>> OTHERS = OrderedRegistry.create("mineassault:busy");

    /** Declaration order = precedence. */
    public enum Refusal {
        /** Dead or spectator. */
        INACTIVE,
        BLOCKED,
        /** Own timed action ({@link GunActions}). */
        OWN_ACTION,
        /** Takedown ({@link Switching}). */
        SWITCHING,
        OTHERS
    }

    public enum Activity {
        FIRE(EnumSet.allOf(Refusal.class)),
        ACTION(EnumSet.allOf(Refusal.class)),
        /** Attachment tree edit, underbarrel switch. */
        TUNE(EnumSet.allOf(Refusal.class)),
        /** Gunner side of a co-op job: the job itself is {@link Refusal#OTHERS}. */
        COOP(EnumSet.of(Refusal.OWN_ACTION, Refusal.SWITCHING)),
        COOK_OFF(EnumSet.of(Refusal.INACTIVE, Refusal.OWN_ACTION, Refusal.OTHERS));

        final Set<Refusal> checks;

        Activity(Set<Refusal> checks) {
            this.checks = checks;
        }
    }

    private Gates() {
    }

    /** First held condition {@code a} checks; {@code held} asked in precedence order, checked ones only. */
    @Nullable
    public static Refusal refusal(Activity a, Predicate<Refusal> held) {
        for (Refusal r : Refusal.values()) {
            if (a.checks.contains(r) && held.test(r)) {
                return r;
            }
        }
        return null;
    }

    @Nullable
    public static Refusal refusal(ServerPlayer p, Activity a) {
        return refusal(a, r -> switch (r) {
            case INACTIVE -> inactive(p);
            case BLOCKED -> blocked(p);
            case OWN_ACTION -> GunActions.busy(p);
            case SWITCHING -> Switching.busy(p);
            case OTHERS -> OTHERS.values().stream().anyMatch(b -> b.test(p));
        });
    }

    public static boolean blocked(Player p) {
        return AhfStance.weaponsBlocked(p) || Ragdolls.active(p) || Medical.handsDisabled(p) || Exo.triggerLocked(p)
                || p.getMainHandItem().is(SHOULDER_ONLY) && !p.isCreative() && !Shoulder.PERMIT.get().test(p);
    }

    public static boolean inactive(Player p) {
        return !p.isAlive() || p.isSpectator();
    }

    /** NVG down over a blocked sight; one-hand grip on a long gun; hip-carried gun on its irons. */
    public static boolean adsRefused(Player p, GunDef def, GunState s) {
        return def.pose().hold() == GunDef.Hold.HIP && Sights.active(def, s).path() == null || NvgWorn.down(p) && Sights.active(def, s).nvgBlocked()
                || s.oneHand() && Recoil.oneHandAllowed(def) && !Recoil.pistolBrace(def);
    }
}
