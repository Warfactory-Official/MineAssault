package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.GunAction;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Right hand path through a launcher underbarrel's load / unload (left holds the host's magazine). Waypoints at
 * fractions of the running step; smoothstep between.
 */
final class LauncherHands {
    /** Path points; {@link #POUCH} = vest pocket below the host's right grip. */
    enum Point { TRIGGER, GRAB, POUCH, BREECH, MUZZLE }

    private record Key(float at, Point point) {
    }

    private static final Key[] SLIDE_LOAD = {new Key(0, Point.GRAB), new Key(0.25F, Point.GRAB),
            new Key(0.5F, Point.POUCH), new Key(0.75F, Point.BREECH), new Key(1, Point.GRAB)};
    private static final Key[] SLIDE_CLOSE = {new Key(0, Point.GRAB), new Key(0.67F, Point.GRAB),
            new Key(1, Point.TRIGGER)};
    private static final Key[] SLIDE_UNLOAD = {new Key(0, Point.GRAB), new Key(0.28F, Point.GRAB),
            new Key(0.5F, Point.BREECH), new Key(0.75F, Point.POUCH), new Key(1, Point.GRAB)};
    private static final Key[] MUZZLE_LOAD = {new Key(0, Point.TRIGGER), new Key(0.3F, Point.POUCH),
            new Key(0.6F, Point.MUZZLE), new Key(0.8F, Point.MUZZLE), new Key(1, Point.TRIGGER)};
    private static final Key[] MUZZLE_UNLOAD = {new Key(0, Point.TRIGGER), new Key(0.35F, Point.MUZZLE),
            new Key(0.55F, Point.MUZZLE), new Key(0.85F, Point.POUCH), new Key(1, Point.TRIGGER)};

    private LauncherHands() {
    }

    /** {@code slide}: breech opens by a sliding barrel ({@code grab} role), else muzzle-loaded. Null => no path. */
    @Nullable
    private static Key[] path(@Nullable GunAction action, boolean slide) {
        if (action == null) return null;
        return switch (action) {
            case LOAD_START, LOAD_LOOP -> slide ? SLIDE_LOAD : MUZZLE_LOAD;
            case LOAD_END -> slide ? SLIDE_CLOSE : null;
            case UNLOAD -> slide ? SLIDE_UNLOAD : MUZZLE_UNLOAD;
            default -> null;
        };
    }

    /** Hand goal at {@code fraction} of {@code action}'s step -> {@code out}; false => no path (out untouched). */
    static boolean at(@Nullable GunAction action, boolean slide, float fraction, Vector3fc[] points, Vector3f out) {
        Key[] keys = path(action, slide);
        if (keys == null) return false;
        int i = 1;
        while (i < keys.length - 1 && fraction > keys[i].at) i++;
        Key a = keys[i - 1], b = keys[i];
        float t = Math.clamp((fraction - a.at) / Math.max(b.at - a.at, 1e-6F), 0, 1);
        out.set(points[a.point.ordinal()]).lerp(points[b.point.ordinal()], t * t * (3 - 2 * t));
        return true;
    }
}
