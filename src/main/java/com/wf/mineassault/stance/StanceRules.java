package com.wf.mineassault.stance;

import com.wf.ahf.stance.*;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.knockdown.api.Knockdowns;
import com.wf.wflib.ragdoll.api.Ragdolls;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * MineAssault stance rules on AHF's mechanism: same code on the owner (prediction) and the server (validation).
 * Server cooldowns shorter by {@link #SERVER_TOLERANCE}: intents arrive with jitter.
 */
public final class StanceRules {
    static final int POSTURE_COOLDOWN = 6;
    /** Into or out of PRONE. */
    static final int PRONE_COOLDOWN = 14;
    static final int SLIDE_COOLDOWN = 30;
    static final int SERVER_TOLERANCE = 4;
    /** On top of vanilla's crawl factor. */
    public static final float PRONE_SPEED = 0.5F;
    public static final int SLIDE_TICKS = 12;
    /** Slide speed at start, blocks/tick; falls linearly to 0 over {@link #SLIDE_TICKS}. */
    public static final double SLIDE_BOOST = 0.35;
    /** Lying (prone, crawl): pitch >= -this, degrees. */
    public static final float PRONE_LOOK_UP = 30;
    /** Entered lying past {@link #PRONE_LOOK_UP}: pitch eased down, degrees / tick. */
    public static final float PRONE_LOOK_EASE = 4;

    private static final Map<Player, Clock> CLIENT = new WeakHashMap<>();
    private static final Map<Player, Clock> SERVER = new WeakHashMap<>();

    private StanceRules() {
    }

    private static final class Clock {
        long changedAt = Long.MIN_VALUE / 2;
        long slideAt = Long.MIN_VALUE / 2;
    }

    public static void register() {
        AhfStance.addRule(StanceRules::allow);
        Knockdowns.endProne();
    }

    private static Clock clock(Player p) {
        return (p.level().isClientSide ? CLIENT : SERVER).computeIfAbsent(p, k -> new Clock());
    }

    /** AHF rule: last in AHF's validation => a true return is applied, so cooldowns start here. */
    static boolean allow(Player p, StanceState cur, StanceRequest r) {
        Posture from = cur.requested();
        Posture to = r.posture();
        boolean body = to != from || r.level() != cur.level() || r.side() != cur.side() || r.lean() != cur.leanTarget()
                || r.rest() != cur.rest();
        if ((body || r.ads() && !cur.ads()) && Gates.blocked(p)
                && (r.ads() && !cur.ads() || !Ragdolls.active(p))) {
            return false;
        }
        if (r.ads() && !cur.ads() && p.getMainHandItem().getItem() instanceof GunItem gun
                && Gates.adsRefused(p, gun.def(), Guns.state(p.getMainHandItem()))) {
            return false;
        }
        if (r.lean() != 0 && p.isSprinting()) {
            return false;
        }
        if (r.rest() != cur.rest() && !restValid(p, cur, r)) {
            return false;
        }
        if (to == from) {
            return true;
        }
        if (!p.onGround()) {
            return false;
        }
        Clock c = clock(p);
        long now = p.level().getGameTime();
        int tol = p.level().isClientSide ? 0 : SERVER_TOLERANCE;
        int cooldown = to == Posture.PRONE || from == Posture.PRONE ? PRONE_COOLDOWN : POSTURE_COOLDOWN;
        if (now - c.changedAt < cooldown - tol) {
            return false;
        }
        boolean slide = p.isSprinting() && to == Posture.KNEEL;
        if (p.isSprinting() && to == Posture.PRONE || slide && now - c.slideAt < SLIDE_COOLDOWN - tol) {
            return false;
        }
        c.changedAt = now;
        if (slide) {
            c.slideAt = now;
        }
        return true;
    }

    private static boolean restValid(Player p, StanceState cur, StanceRequest r) {
        boolean lying = r.posture().lying() || cur.crawl() || cur.downed();
        return switch (r.rest()) {
            case NONE -> true;
            case RESTED -> !lying && RestLogic.rested(p);
            case BIPOD -> RestLogic.hasBipod(p) && (cur.crawl() || cur.downed()
                    ? RestLogic.seated(p, Posture.PRONE, 0) : RestLogic.seated(p, r.posture(), r.level()));
        };
    }

    /** Movement input factor after vanilla's own ({@code vanillaSlow}: crouch key or crawl already applied). */
    public static float inputFactor(Posture eff, boolean vanillaSlow, float sneakSpeed, boolean sliding) {
        if (sliding) {
            return 0;
        }
        return switch (eff) {
            case STAND, DOWNED -> 1;
            case KNEEL -> vanillaSlow ? 1 : sneakSpeed;
            case PRONE -> (vanillaSlow ? 1 : sneakSpeed) * PRONE_SPEED;
        };
    }

    public static boolean sprintAllowed(Posture eff) {
        return eff == Posture.STAND;
    }

    /** Synced ADS on with a gun in hand => no sprint. */
    public static boolean sprintAllowed(Player p) {
        StanceState s = AhfStance.get(p);
        return s == null || !s.ads() || !(p.getMainHandItem().getItem() instanceof GunItem);
    }

    /** Before the level ticks: a START_SPRINTING handled since is cleared before the entity sync. */
    public static void onLevelTick(LevelTickEvent.Pre e) {
        if (e.getLevel() instanceof ServerLevel l) {
            for (ServerPlayer p : l.players()) {
                if (p.isSprinting() && !sprintAllowed(p)) {
                    p.setSprinting(false);
                }
            }
        }
    }

    /** Owner rest target in a request keeps AHF's rule: lean 0 while lying. Another posture resets level + side. */
    public static StanceRequest request(StanceState cur, Posture posture, float lean, Rest rest) {
        return StanceRequest.of(cur).withPosture(posture).withLean(posture.lying() || cur.crawl() ? 0 : lean)
                .withRest(rest);
    }
}
