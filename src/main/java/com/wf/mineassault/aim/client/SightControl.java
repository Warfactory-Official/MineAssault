package com.wf.mineassault.aim.client;

import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.attach.GunTune;
import com.wf.mineassault.attach.TuneResult;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Local sight choice: sight cycle (ADS only), per-sight zero, ranged zero, flip magnifier, PiP sensor. Sent as {@link GunTune};
 * applied locally until the stack echoes it ({@link #tuned}) or {@link #PENDING_TICKS} pass. Switch = {@link #SWITCH_S}
 * blend. Sensor = left hand on the sight ({@link #touchWeight}); picture flips at contact, echo masked until then.
 * Magnifier = same reach ({@link #flipWeight}); hinge over [{@link #FLIP_FROM}, {@link #FLIP_TO}] (frame clock), listed
 * raised only from {@code FLIP_TO} / until {@code TOUCH_EASE_S} (tick clock, <= 1 tick late) => never mid-hinge.
 */
public final class SightControl {
    public static final float SWITCH_S = 0.3F;
    /** Sight touch: whole reach, contact (sensor flips), reach in / out, s. */
    static final float TOUCH_S = 0.7F, TOUCH_CONTACT_S = 0.35F, TOUCH_EASE_S = 0.25F;
    static final float FLIP_FROM = TOUCH_EASE_S + 0.05F, FLIP_TO = TOUCH_S - TOUCH_EASE_S;
    static final int PENDING_TICKS = 40;

    private static int pendingSight = -1;
    private static int sightTicks;
    @Nullable
    private static List<Slot> zeroPath;
    private static int pendingZero = -1;
    private static int zeroTicks;
    @Nullable
    private static List<Slot> rangePath;
    private static int pendingRange = -1;
    private static int rangeTicks;
    @Nullable
    private static Boolean pendingMag;
    private static int magTicks;
    private static float flipAt = -1;
    private static boolean flipUp;
    @Nullable
    private static List<Slot> touchPath;
    private static int touchFrom, touchTo, touchTicks;
    private static float touchAt, clock;

    @Nullable
    private static GunState listFor;
    private static List<Sights.Sight> list = List.of();
    private static int active = -1;
    private static int previous = -1;
    private static float switchedAt = -1;
    /** Sight paths of the tracked list: a new tree (not a zero change) restarts switch tracking. */
    @Nullable
    private static List<List<Slot>> paths;

    private SightControl() {
    }

    public static void reset() {
        pendingSight = pendingZero = pendingRange = -1;
        zeroPath = rangePath = null;
        pendingMag = null;
        flipAt = -1;
        touchPath = null;
        listFor = null;
        paths = null;
        active = previous = -1;
        switchedAt = -1;
    }

    /** {@code s} with the unconfirmed local choices. */
    public static GunState tuned(GunState s) {
        if (pendingSight >= 0) {
            s = s.withSight(pendingSight);
        }
        if (pendingMag != null) {
            s = s.withMagnifier(pendingMag);
        }
        if (flipping(clock)) {
            s = s.withMagnifier(flipUp ? clock - flipAt >= FLIP_TO : clock - flipAt < TOUCH_EASE_S);
        }
        if (touchPath != null) {
            Mount m = Tree.mount(s.attachments(), touchPath);
            if (m != null) {
                s = s.withTree(Tree.with(s.attachments(), touchPath,
                        m.withSensor(clock - touchAt < TOUCH_CONTACT_S ? touchFrom : touchTo)));
            }
        }
        if (pendingZero >= 0) {
            if (zeroPath.isEmpty()) {
                s = s.withIronZero(pendingZero);
            } else {
                Mount m = Tree.mount(s.attachments(), zeroPath);
                if (m != null) {
                    s = s.withTree(Tree.with(s.attachments(), zeroPath, m.withZero(pendingZero)));
                }
            }
        }
        if (pendingRange >= 0) {
            Mount m = Tree.mount(s.attachments(), rangePath);
            if (m != null) {
                s = s.withTree(Tree.with(s.attachments(), rangePath, m.withRange(pendingRange)));
            }
        }
        return s;
    }

    /** Sight list of {@code s}; cached per state instance. */
    public static List<Sights.Sight> list(GunDef def, GunState s) {
        if (s != listFor) {
            listFor = s;
            list = Sights.list(def, s);
        }
        return list;
    }

    /** World zoom of the active sight, blended from the previous one while switching. */
    public static float zoom(float now) {
        if (active < 0 || active >= list.size()) {
            return 1;
        }
        float z = list.get(active).zoom();
        return previous < 0 || previous >= list.size() ? z : z + (list.get(previous).zoom() - z) * (1 - blend(now));
    }

    public static int active() {
        return active;
    }

    public static int previous() {
        return previous;
    }

    /** Switch progress [0, 1] at {@code now}, smoothstep. */
    public static float blend(float now) {
        if (previous < 0) {
            return 1;
        }
        float t = Math.min(Math.max((now - switchedAt) / SWITCH_S, 0), 1);
        return t * t * (3 - 2 * t);
    }

    /** Per tick: pending expiry against the stack ({@code server}), switch tracking on the tuned state. */
    public static void tick(GunDef def, GunState server, GunState tuned, float now) {
        clock = now;
        if (touchPath != null && now - touchAt > TOUCH_S) {
            Mount m = Tree.mount(server.attachments(), touchPath);
            if (m == null || m.sensor() == touchTo || ++touchTicks > PENDING_TICKS) {
                touchPath = null;
            }
        }
        if (pendingSight >= 0 && (server.sight() == pendingSight || ++sightTicks > PENDING_TICKS)) {
            pendingSight = -1;
        }
        if (pendingMag != null && (server.magnifier() == pendingMag || ++magTicks > PENDING_TICKS)) {
            pendingMag = null;
        }
        if (pendingZero >= 0 && (zeroOf(server, zeroPath) == pendingZero && rangeOf(server, zeroPath) == 0
                || ++zeroTicks > PENDING_TICKS)) {
            pendingZero = -1;
        }
        if (pendingRange >= 0 && (rangeOf(server, rangePath) == pendingRange || ++rangeTicks > PENDING_TICKS)) {
            pendingRange = -1;
        }
        List<Sights.Sight> l = list(def, tuned);
        int a = Sights.index(l, tuned);
        List<List<Slot>> p = l.stream().map(Sights.Sight::path).toList();
        if (!p.equals(paths)) {
            paths = p;
            previous = -1;
        } else if (a != active) {
            previous = active;
            switchedAt = now;
        }
        active = a;
        if (pendingSight < 0 && skipped(l.get(a)) && l.size() > 1) {
            cycle(def, tuned);
        }
    }

    private static int zeroOf(GunState s, List<Slot> path) {
        if (path.isEmpty()) {
            return s.ironZero();
        }
        Mount m = Tree.mount(s.attachments(), path);
        return m == null ? -1 : m.zero();
    }

    private static float rangeOf(GunState s, List<Slot> path) {
        Mount m = path.isEmpty() ? null : Tree.mount(s.attachments(), path);
        return m == null ? 0 : m.range();
    }

    /** Next sight; only while aiming. Obstructed irons skipped. */
    public static void cycle(GunDef def, GunState s) {
        List<Sights.Sight> l = list(def, s);
        if (l.size() < 2) {
            return;
        }
        int at = Sights.index(l, s);
        int next = (at + 1) % l.size();
        if (skipped(l.get(next)) && (next + 1) % l.size() != at) {
            next = (next + 1) % l.size();
        }
        if (next == at || skipped(l.get(next))) {
            return;
        }
        pendingSight = next;
        sightTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.SIGHT, List.of(), next, 0));
    }

    private static boolean skipped(Sights.Sight sight) {
        return sight.path() == null && !sight.canted() && ViewmodelRenderer.ironsObstructed();
    }

    /** Active sight's zero one step up / down; ranged zero => step 0. Selected underbarrel => its zeros. */
    public static void zero(GunDef def, GunState s, int step) {
        List<Sights.Sight> l = list(def, s);
        Sights.Sight sight = l.get(Sights.index(l, s));
        List<Slot> under = Underbarrel.selected(s);
        if (under != null) {
            Mount m = Tree.mount(s.attachments(), under);
            sight = new Sights.Sight(under, 0, 1, 0, false, 0, 0, m.def().weapon().ads().zeros(), m.zero());
        }
        int z = sight.ranged() > 0 ? 0 : Math.min(Math.max(sight.zero() + step, 0), sight.zeros().size() - 1);
        if (z == sight.zero() && sight.ranged() == 0) {
            return;
        }
        pendingRange = -1;
        zeroPath = sight.path() == null ? List.of() : sight.path();
        pendingZero = z;
        zeroTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.ZERO, zeroPath, z, 0));
        Minecraft.getInstance().player.displayClientMessage(Component.translatable("mineassault.zero",
                Math.round(sight.zeros().get(z))), true);
    }

    /** Mount at {@code path} zeroed at {@code metres} (active rangefinder). */
    static void range(List<Slot> path, int metres) {
        rangePath = path;
        pendingRange = metres;
        rangeTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.RANGE, path, metres, 0));
    }

    /** Active PiP sight with sensors: next of off -> sensors..., hand on the sight; ignored mid-touch. */
    public static void sensor(GunDef def, GunState s, float now) {
        if (touchPath != null && now - touchAt < TOUCH_S || flipping(now)) {
            return;
        }
        List<Sights.Sight> l = list(def, s);
        Sights.Sight sight = l.get(Sights.index(l, s));
        Mount m = sight.path() == null || !sight.pip() ? null : Tree.mount(s.attachments(), sight.path());
        if (m == null || m.def().sensors().isEmpty()) {
            return;
        }
        clock = now;
        touchPath = sight.path();
        touchFrom = m.sensor();
        touchTo = (m.sensor() + 1) % (m.def().sensors().size() + 1);
        touchAt = now;
        touchTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.SENSOR, touchPath, touchTo, 0));
        Minecraft.getInstance().player.displayClientMessage(Component.translatable("mineassault.sensor."
                + (touchTo == 0 ? "off" : m.def().sensors().get(touchTo - 1).key())), true);
    }

    /** Sight being touched; null => none. */
    @Nullable
    public static List<Slot> touchPath() {
        return touchPath;
    }

    /** Left hand weight on the touched sight at {@code now}: eased in, held, eased out over {@link #TOUCH_S}. */
    public static float touchWeight(float now) {
        if (touchPath == null) {
            return 0;
        }
        return reach(now - touchAt);
    }

    private static float reach(float t) {
        if (t < 0 || t > TOUCH_S) {
            return 0;
        }
        float w = Math.min(Math.min(t, TOUCH_S - t) / TOUCH_EASE_S, 1);
        return w * w * (3 - 2 * w);
    }

    private static boolean flipping(float now) {
        return flipAt >= 0 && now - flipAt <= TOUCH_S;
    }

    /** Left hand weight on the magnifier at {@code now}; 0 => no flip. */
    public static float flipWeight(float now) {
        return flipAt < 0 ? 0 : reach(now - flipAt);
    }

    /** Magnifier raised [0, 1] at {@code now} (frame clock); no flip => {@code s}. */
    public static float hinge(GunState s, float now) {
        if (!flipping(now)) {
            return s.magnifier() ? 1 : 0;
        }
        float t = Math.min(Math.max((now - flipAt - FLIP_FROM) / (FLIP_TO - FLIP_FROM), 0), 1);
        float e = t * t * (3 - 2 * t);
        return flipUp ? e : 1 - e;
    }

    /** Toggle by hand; ignored mid-touch / mid-flip. */
    public static void magnifier(GunState s, float now) {
        if (!Sights.magnifiable(s) || touchPath != null && now - touchAt < TOUCH_S || flipping(now)) {
            return;
        }
        clock = now;
        flipAt = now;
        flipUp = !s.magnifier();
        pendingMag = flipUp;
        magTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.MAGNIFIER, List.of(), pendingMag ? 1 : 0, 0));
    }

    /** Refused => the local choice of that kind dropped. */
    public static void onResult(TuneResult r) {
        if (r.refusal().isEmpty()) {
            return;
        }
        switch (r.op()) {
            case SIGHT -> pendingSight = -1;
            case ZERO -> pendingZero = -1;
            case RANGE -> pendingRange = -1;
            case MAGNIFIER -> {
                pendingMag = null;
                flipAt = -1;
            }
            case SENSOR -> touchPath = null;
            default -> {
            }
        }
    }
}
