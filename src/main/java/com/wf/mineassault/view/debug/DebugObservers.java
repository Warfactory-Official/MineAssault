package com.wf.mineassault.view.debug;

import com.wf.mineassault.view.NodePoints;

/** Built-in debug adapters of {@link ViewObservers}. */
public final class DebugObservers {
    private DebugObservers() {
    }

    public static void install() {
        ViewObservers.register(ViewProbe.PROBE);
        ViewObservers.register(ClipCheck.INSTANCE);
        ViewObservers.register(NodePoints.INSTANCE);
        ViewObservers.register(ViewmodelTrace.INSTANCE);
        ViewObservers.register(BeltDebug.INSTANCE);
    }
}
