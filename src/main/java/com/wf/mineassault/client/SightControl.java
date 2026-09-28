package com.wf.mineassault.client;

import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.net.GunTune;
import com.wf.mineassault.net.TuneResult;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Local sight choice: sight cycle (ADS only), per-sight zero, flip magnifier. Sent as {@link GunTune}; applied
 * locally until the stack echoes it ({@link #tuned}) or {@link #PENDING_TICKS} pass. Switch = {@link #SWITCH_S} blend.
 */
public final class SightControl {
    public static final float SWITCH_S = 0.3F;
    static final int PENDING_TICKS = 40;

    private static int pendingSight = -1;
    private static int sightTicks;
    @Nullable
    private static List<Slot> zeroPath;
    private static int pendingZero = -1;
    private static int zeroTicks;
    @Nullable
    private static Boolean pendingMag;
    private static int magTicks;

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

    static void reset() {
        pendingSight = pendingZero = -1;
        zeroPath = null;
        pendingMag = null;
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
    static void tick(GunDef def, GunState server, GunState tuned, float now) {
        if (pendingSight >= 0 && (server.sight() == pendingSight || ++sightTicks > PENDING_TICKS)) {
            pendingSight = -1;
        }
        if (pendingMag != null && (server.magnifier() == pendingMag || ++magTicks > PENDING_TICKS)) {
            pendingMag = null;
        }
        if (pendingZero >= 0 && (zeroOf(server, zeroPath) == pendingZero || ++zeroTicks > PENDING_TICKS)) {
            pendingZero = -1;
        }
        List<Sights.Sight> l = list(def, tuned);
        int a = tuned.sight() < l.size() ? tuned.sight() : 0;
        List<List<Slot>> p = l.stream().map(Sights.Sight::path).toList();
        if (!p.equals(paths)) {
            paths = p;
            previous = -1;
        } else if (a != active) {
            previous = active;
            switchedAt = now;
        }
        active = a;
    }

    private static int zeroOf(GunState s, List<Slot> path) {
        if (path.isEmpty()) {
            return s.ironZero();
        }
        Mount m = Tree.mount(s.attachments(), path);
        return m == null ? -1 : m.zero();
    }

    /** Next sight; only while aiming. */
    static void cycle(GunDef def, GunState s) {
        List<Sights.Sight> l = list(def, s);
        if (l.size() < 2) {
            return;
        }
        int next = (Math.min(s.sight(), l.size() - 1) + 1) % l.size();
        pendingSight = next;
        sightTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.SIGHT, List.of(), next, 0));
    }

    /** Active sight's zero one step up / down. */
    static void zero(GunDef def, GunState s, int step) {
        Sights.Sight sight = list(def, s).get(Math.min(s.sight(), list(def, s).size() - 1));
        int z = Math.min(Math.max(sight.zero() + step, 0), sight.zeros().size() - 1);
        if (z == sight.zero()) {
            return;
        }
        zeroPath = sight.path() == null ? List.of() : sight.path();
        pendingZero = z;
        zeroTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.ZERO, zeroPath, z, 0));
        Minecraft.getInstance().player.displayClientMessage(Component.translatable("mineassault.zero",
                Math.round(sight.zeros().get(z))), true);
    }

    static void magnifier(GunState s) {
        Mount m = s.attachments().get(Slot.MAGNIFIER);
        if (m == null || m.def().magnifier() == null) {
            return;
        }
        pendingMag = !s.magnifier();
        magTicks = 0;
        PacketDistributor.sendToServer(new GunTune(GunTune.Op.MAGNIFIER, List.of(), pendingMag ? 1 : 0, 0));
    }

    /** Refused => the local choice of that kind dropped. */
    static void onResult(TuneResult r) {
        if (r.refusal().isEmpty()) {
            return;
        }
        switch (r.op()) {
            case SIGHT -> pendingSight = -1;
            case ZERO -> pendingZero = -1;
            case MAGNIFIER -> pendingMag = null;
            default -> {
            }
        }
    }
}
