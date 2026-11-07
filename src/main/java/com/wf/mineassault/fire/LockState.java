package com.wf.mineassault.fire;

import java.util.function.IntSupplier;

/** Client guided-lock state for mandatory systems; {@code guided} installs the source. */
public final class LockState {
    /** 0 no target, 1 seeking, 2 locked. */
    public static volatile IntSupplier source = () -> 0;

    private LockState() {
    }
}
