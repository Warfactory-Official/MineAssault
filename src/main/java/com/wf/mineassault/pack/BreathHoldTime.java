package com.wf.mineassault.pack;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses server breath-hold durations in ticks or seconds into the 20 Hz game tick domain. */
public final class BreathHoldTime {
    private static final Pattern DURATION = Pattern.compile("(?i)^([0-9]+(?:\\.[0-9]+)?)([TS])$");
    public static final long DEFAULT_LIMIT_TICKS = 40;
    public static final long DEFAULT_OVERRUN_COOLDOWN_TICKS = 80;

    private BreathHoldTime() {
    }

    public static boolean valid(Object value, boolean allowZero) {
        if (!(value instanceof String text)) return false;
        try {
            parseTicks(text, allowZero);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    public static long parseTicks(String value, boolean allowZero) {
        if (value == null) throw new IllegalArgumentException("duration is required");
        Matcher matcher = DURATION.matcher(value.trim());
        if (!matcher.matches()) throw new IllegalArgumentException("duration must end in T (ticks) or S (seconds)");
        double amount;
        try {
            amount = Double.parseDouble(matcher.group(1));
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("invalid duration number", error);
        }
        double ticks = matcher.group(2).equalsIgnoreCase("S") ? amount * 20 : amount;
        if (!Double.isFinite(ticks) || ticks < 0 || !allowZero && ticks == 0 || ticks > Long.MAX_VALUE / 4.0) {
            throw new IllegalArgumentException("duration is outside the supported range");
        }
        return (long) Math.ceil(ticks);
    }
}
