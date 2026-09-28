package com.wf.mineassault.stance;

import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.gun.Gates;
import net.minecraft.world.entity.player.Player;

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
    }

    private static Clock clock(Player p) {
        return (p.level().isClientSide ? CLIENT : SERVER).computeIfAbsent(p, k -> new Clock());
    }

    /** AHF rule: last in AHF's validation => a true return is applied, so cooldowns start here. */
    static boolean allow(Player p, StanceState cur, StanceRequest r) {
        Posture from = cur.requested();
        Posture to = r.posture();
        boolean body = to != from || r.lean() != cur.leanTarget() || r.rest() != cur.rest();
        if ((body || r.ads() && !cur.ads()) && Gates.blocked(p)) {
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
            case BIPOD -> RestLogic.hasBipod(p) && (lying || RestLogic.rested(p));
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

    /** Owner rest target in a request keeps AHF's rule: lean 0 while lying. */
    public static StanceRequest request(StanceState cur, Posture posture, float lean, Rest rest) {
        return new StanceRequest(posture, posture.lying() || cur.crawl() ? 0 : lean, rest, cur.ads(), cur.aimYaw(),
                cur.aimPitch());
    }
}
