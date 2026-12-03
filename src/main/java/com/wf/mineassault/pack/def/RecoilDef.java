package com.wf.mineassault.pack.def;

import com.wf.wflib.recoil.api.RecoilProfile.CurveKey;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Recoil character ({@code recoils/<id>.json}), referenced by gun {@code recoil.character}; physics keeps every
 * magnitude. {@code shape}: transient muzzle rise, {@code [s, unit gain]} (empty => simulated); {@code drift}: yaw
 * tendency by shot index, {@code [shot, x residual climb]} (empty => none).
 */
public record RecoilDef(ResourceLocation id, List<CurveKey> shape, List<CurveKey> drift) {
    public RecoilDef {
        shape = List.copyOf(shape);
        drift = List.copyOf(drift);
    }
}
