package com.wf.mineassault;

import com.wf.wflib.core.api.WFSystem;
import com.wf.wflib.core.api.WFSystems;

/** A MineAssault system: on/off in {@code mineassault/systems.toml}; own ids bare in {@link #requires()}. */
public interface MineAssaultSystem extends WFSystem {

    @Override
    default boolean enabled() {
        return WFSystems.enabled(MineAssault.MOD_ID + ":" + id());
    }
}
