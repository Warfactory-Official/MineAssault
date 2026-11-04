package com.wf.mineassault.labs;

import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;

/** Entry for parity tests: the launcher values of a gun in its default fit. */
public final class GunLabs {

    public record Launch(double muzzleVelocity, double dispersionMoa, double damageScale) {
    }

    private GunLabs() {
    }

    public static Launch launch(GunDef gun, ResourceLocation round) {
        GunLauncher l = new GunLauncher(new GunConfigs.Config(gun, round, null, null));
        return new Launch(l.muzzleVelocity(), l.dispersionMoa(), l.damageScale());
    }
}
