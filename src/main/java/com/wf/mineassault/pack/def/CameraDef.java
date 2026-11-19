package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

/**
 * Hand-held camera (a photograph is taken through WFLib's photo system). {@code fov} = the lens's vertical field of
 * view fully zoomed out, degrees; scoping in zooms by up to {@code zoomMax} (FOV divisor). {@code cooldownTicks}
 * between shots.
 */
public record CameraDef(ResourceLocation id, Display display, float massKg, float fov, float zoomMax,
                        int cooldownTicks) {
    public static final float DEFAULT_FOV = 70.0f;

    /** First-person draw scale of the model (authored in metres; hand items are drawn bigger than life). */
    private static final float HAND_SCALE = 24.0f;

    public float metresPerUnit() {
        return GunDef.MODEL_METRES_PER_UNIT * HAND_SCALE;
    }
}
