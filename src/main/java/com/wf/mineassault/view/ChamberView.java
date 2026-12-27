package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * What shows at a gun's {@code chamber_seat}: the chambered cartridge or fired case, only while the action is open (read
 * from the posed bolt / slide / charging handle), latched over an action (server state commits mid-clip), carried back
 * by the bolt, let go ({@link Shown#eject}) or pushed in from the magazine. Pure; one per drawn gun.
 */
final class ChamberView {
    /** m: opening under this => nothing (a round behind a shut bolt pokes through). */
    static final float MIN_OPEN = 0.003F;
    /** m: opening this far under the stroke's peak => forward stroke. */
    static final float REVERSE = 0.002F;
    /** Inspect: ride capped at this share of the ejection point. */
    static final float PRESS_CHECK = 0.9F;
    /** Fed round on the bore line from this share of its length; at the magazine lips from its full length. */
    static final float FEED_BORE = 0.6F;
    /**
     * m: loadStartEmpty held round hiding at or under this opening = chambered (binding rides it to 2 mm); wider = not
     * fetched yet (clip key 0 flash, 870: hidden at 77 mm open => shell on the open bolt before the hand had one).
     */
    static final float HIDE_SHUT = 0.015F;

    enum Content {NONE, LIVE, SPENT}

    /**
     * One frame. {@code elapsed}: in {@code action} (fire: its overlay's time; going back = a new one). {@code chamber} /
     * {@code chambered}: state's content ({@link #content}) and variant; {@code next}: top of the feed;
     * {@code fired}: variant of a spent case; {@code incoming}: round the hand loads; {@code open} m; {@code held}:
     * the held round shows; {@code oal}, {@code ejectAt} m: cartridge length, ride length to the ejection point.
     */
    record In(@Nullable GunAction action, float elapsed, Content chamber, @Nullable ResourceLocation chambered,
              @Nullable ResourceLocation next, @Nullable ResourceLocation fired, @Nullable ResourceLocation incoming,
              float open, boolean held, float oal, float ejectAt) {
    }

    /**
     * {@code back}: m the rim sits behind the seat; {@code lift}: 1 at the magazine lips, 0 on the bore line;
     * {@code eject}: the bolt lets go of it this frame.
     */
    record Shown(Content content, @Nullable ResourceLocation round, float back, float lift, boolean eject) {
    }

    @Nullable
    private GunAction action;
    private float elapsed, peak;
    private boolean forward, thrown, loaded, started, held;
    private Content content = Content.NONE;
    @Nullable
    private ResourceLocation round, next;

    /** Closed or manual action, no round nodes of its own (cylinders and launchers show those). */
    static boolean eligible(GunDef def) {
        return def.action() != GunDef.Action.OPEN && !GunLogic.cylinder(def) && def.parts().roundNodes().isEmpty();
    }

    /** {@code gone}: the spent case already left (released breech). */
    static Content content(GunState s, boolean gone) {
        return s.chamber().isPresent() ? Content.LIVE
                : s.bolt() == Bolt.SPENT && !gone ? Content.SPENT : Content.NONE;
    }

    void reset() {
        started = false;
        action = null;
    }

    Shown step(In in) {
        boolean fresh = !started || in.action != action || in.elapsed < elapsed - 1e-4F;
        if (!started) {
            take(in);
        }
        started = true;
        action = in.action;
        elapsed = in.elapsed;
        if (fresh) {
            peak = 0;
            forward = thrown = loaded = held = false;
        }
        peak = Math.max(peak, in.open);
        forward |= peak > MIN_OPEN && in.open < peak - REVERSE;
        Shown shown = plan(in, fresh);
        held = in.held;
        return in.held || in.open <= MIN_OPEN || shown.content == Content.NONE
                ? new Shown(Content.NONE, null, 0, 0, shown.eject) : shown;
    }

    private Shown plan(In in, boolean fresh) {
        float ride = Math.min(in.open, in.ejectAt);
        GunAction a = in.action;
        if (GunAnimator.firing(a)) {
            take(in);
            // the ejected particle is the case: nothing rides back; the next round only comes forward
            return content == Content.SPENT ? show(ride)
                    : forward && content == Content.LIVE && a != GunAction.FIRE_LAST && a != GunAction.FIRE_LAST_ADS
                    ? fed(in, round) : NOTHING;
        }
        if (a == null) {
            take(in);
            return show(ride);
        }
        return switch (a) {
            case CYCLE, UNJAM, CHARGE -> {
                if (fresh) {
                    // charge after a reload: the chamber stays as the reload left it, whatever the state says
                    if (a != GunAction.CHARGE) take(in);
                    next = content == Content.NONE && in.chambered != null ? in.chambered : in.next;
                }
                // a fallback ejection or a reload's release may have taken the case already
                if (content == Content.SPENT && in.chamber == Content.NONE) thrown = true;
                boolean eject = !thrown && content != Content.NONE && peak > MIN_OPEN && (in.open >= in.ejectAt || forward);
                thrown |= eject;
                if (forward) {
                    Shown fed = next == null ? NOTHING : fed(in, next);
                    if (in.open <= MIN_OPEN) {
                        content = next == null ? Content.NONE : Content.LIVE;
                        round = next;
                    }
                    yield new Shown(fed.content, fed.round, fed.back, fed.lift, eject);
                }
                yield thrown ? new Shown(Content.NONE, null, 0, 0, eject) : show(ride);
            }
            case RELOAD_EMPTY, MAG_IN_EMPTY, BELT_FEED, BELT_FEED_OPEN, BELT_REMOVE, BELT_LINK -> {
                if (content == Content.NONE && forward && in.chambered != null) {
                    if (in.open <= MIN_OPEN) {
                        content = Content.LIVE;
                        round = in.chambered;
                    }
                    yield fed(in, in.chambered);
                }
                yield show(0);
            }
            case INSPECT, INSPECT_UNLOADED, MAG_CHECK -> show(Math.min(in.open, PRESS_CHECK * in.ejectAt));
            case INSPECT_EMPTY, INSPECT_UNLOADED_EMPTY -> NOTHING;
            case LOAD_START_EMPTY -> {
                // the held round carries it in; the seat takes over once that hides near shut
                loaded |= held && !in.held && in.open <= HIDE_SHUT;
                if (!loaded || in.held) yield NOTHING;
                content = Content.LIVE;
                round = in.chambered != null ? in.chambered : in.incoming;
                yield show(ride);
            }
            case RELOAD_TACTICAL, MAG_IN_TACTICAL, RELOAD_QUICK, UNLOAD, UNLOAD_EMPTY, LOAD_START, LOAD_LOOP, LOAD_END,
                 BARREL_CHANGE -> {
                if (content == Content.SPENT && in.chamber == Content.NONE) content = Content.NONE;
                yield show(0);
            }
            default -> {
                take(in);
                yield show(ride);
            }
        };
    }

    private static final Shown NOTHING = new Shown(Content.NONE, null, 0, 0, false);

    private void take(In in) {
        content = in.chamber;
        round = content == Content.SPENT ? in.fired : in.chambered;
    }

    private Shown show(float back) {
        return new Shown(content, round, back, 0, false);
    }

    /** Pushed forward by the bolt face, up from the lips onto the bore line as it closes. */
    private static Shown fed(In in, @Nullable ResourceLocation round) {
        float lift = Math.clamp((in.open - FEED_BORE * in.oal) / ((1 - FEED_BORE) * in.oal), 0F, 1F);
        return new Shown(Content.LIVE, round, Math.min(in.open, in.oal), lift, false);
    }
}
