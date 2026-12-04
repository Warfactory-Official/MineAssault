package com.wf.mineassault.gun.client;

import org.jetbrains.annotations.Nullable;

/**
 * Takedown bookkeeping of the held gun: hotbar leaves it => clip plays on a snapshot ({@code T}) until {@code until},
 * then equip. Client thread.
 */
final class Holster<T> {
    enum Step {
        /** Nothing pending. */
        IDLE,
        /** Hotbar left the gun: caller tries a takedown ({@link #begin}). */
        TAKEDOWN,
        /** Gun selected again during its takedown: snapshot dropped, clip to cancel. */
        RETURNED,
        /** Takedown clip still plays. */
        HOLDING,
        /** Takedown ended this tick: snapshot dropped, equip follows. */
        ENDED
    }

    @Nullable
    private T stack;
    private float until;
    /** Takedown began with use / attack held: the new item stays inert until both are released. */
    private boolean release;

    @Nullable
    T stack() {
        return stack;
    }

    /** {@code usingOrAttacking}: use or attack key down; {@code heldHere}: main hand is the held gun in its slot. */
    Step tick(boolean usingOrAttacking, boolean hasHeld, boolean heldHere, float now) {
        if (release && !usingOrAttacking) {
            release = false;
        }
        if (stack != null) {
            if (heldHere) {
                stack = null;
                return Step.RETURNED;
            }
            if (now < until) {
                return Step.HOLDING;
            }
            stack = null;
            return Step.ENDED;
        }
        return hasHeld && !heldHere ? Step.TAKEDOWN : Step.IDLE;
    }

    void begin(T snapshot, float until) {
        stack = snapshot;
        this.until = until;
        release = true;
    }

    void clear() {
        stack = null;
        release = false;
    }

    /** Use / attack never reach vanilla while: gun in hand, takedown plays, inert after one, hotbar left the held gun. */
    boolean blocksInteract(boolean mainHandIsGun, boolean hasHeld, boolean heldHere) {
        return mainHandIsGun || stack != null || release || hasHeld && !heldHere;
    }
}
