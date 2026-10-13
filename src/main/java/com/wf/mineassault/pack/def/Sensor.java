package com.wf.mineassault.pack.def;

import com.wf.wflib.drone.cam.CameraMode;

/** PiP sight picture mode besides the plain one ({@code sight.sensors}); WFLib sight chain. */
public enum Sensor implements Named {
    NVG("nvg", CameraMode.INTENSIFIER),
    THERMAL("thermal", CameraMode.THERMAL);

    private final String key;
    private final CameraMode mode;

    Sensor(String key, CameraMode mode) {
        this.key = key;
        this.mode = mode;
    }

    @Override
    public String key() {
        return key;
    }

    public CameraMode mode() {
        return mode;
    }
}
