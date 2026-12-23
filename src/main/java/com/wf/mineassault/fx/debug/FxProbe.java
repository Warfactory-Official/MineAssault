package com.wf.mineassault.fx.debug;

/** Harness counters and toggles of {@code fx}. */
public final class FxProbe {
    public static final FxProbe PROBE = new FxProbe();

    /** Shots from the player's own prediction, from a received event, and own events dropped live. */
    public volatile int shotsLocal, shotsEvent, eventsDroppedSelf;
    /** Every drawn shooter holding a gun flashes every frame (a 1-tick flash is hard to catch). */
    public volatile boolean forceFlash;
    /** Shot sounds received, dropped as "the replay is seeking", dropped stale, queued to play, played. */
    public volatile int soundIn, soundSkipped, soundStale, soundQueued, soundPlayed;
    /** Muzzle flashes, casings spawned; casings played by fallback; muzzle shot calls; muzzle lights submitted. */
    public volatile int flashes, casings, fallbacks, shotCalls, lightsMade;
    /** Loose belt links spawned. */
    public volatile int links;
    /** File name => the frame after the next flash spawn saved to {@code screenshots/}; path in {@code MuzzleFx.captured}. */
    public volatile String captureFlash;
    /** Flashlight flares drawn by the last main pass; lamps offered; strongest visibility among them. */
    public volatile int drawn, offered;
    public volatile float strongest;
    /** Flashlight flares: draw nothing (A/B screenshots); brightness multiplier (alpha sweep). */
    public volatile boolean forceOff;
    public volatile float alphaScale = 1;
    /** Weapon light spill overrides: strength (NaN = client option), half angle (NaN = default), shadowed. */
    public volatile double spillTest = Double.NaN;
    public volatile float spillOuterTest = Float.NaN;
    public volatile boolean spillShadowTest = true;
    /** {@code MA_SOUND} log lines. */
    public volatile boolean log;
    /** Per frame, drawn distance of the last passed round to the camera; {@code MA_PASS} past its minimum / at its end, with the longest frame between. */
    public volatile boolean nearMiss;
    /** {@code GameRenderer.render} entries, and how many of them posted {@code Pre} themselves. */
    public volatile int renders, synthesised;

    private FxProbe() {
    }
}
