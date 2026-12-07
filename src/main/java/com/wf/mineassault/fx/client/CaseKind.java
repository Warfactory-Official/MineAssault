package com.wf.mineassault.fx.client;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleStyle;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.client.AmmoModels;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * What flies out of a gun: {@code variant}'s spent case, or ({@code live}) its whole cartridge. {@code key}: particle
 * pool ({@link FxWorld}); spent cases share it by {@link AmmoModels#casingKey}.
 */
record CaseKind(ResourceLocation key, ResourceLocation variant, boolean live) {
    /** Casing tumble rad/s; life s; drawn scale over the real case (1 cm brass vanishes past 2 m). */
    static final float SPIN = 30;
    static final float LIFE = 8;
    static final float SCALE = 1.5F;

    private static int style = -1;

    /** Null: unknown or caseless (nothing leaves the gun). */
    @Nullable
    static CaseKind of(@Nullable ResourceLocation variant, boolean live) {
        ResourceLocation key = variant == null ? null : AmmoModels.casingKey(variant);
        return key == null ? null : new CaseKind(live ? variant.withPrefix("live/") : key, variant, live);
    }

    /** One style for every pool (256 per JVM, never released); registered on first use. */
    static int style() {
        if (style < 0) {
            style = ParticleBuffer.getInstance().registerStyle(ParticleStyle.builder()
                    .gravity(16)
                    .spin(SPIN)
                    .bouncesOnContact(0.3F, 0.45F)
                    .fadeOut(0.9F)
                    .build());
        }
        return style;
    }

    /** Base at the origin, mouth / nose +Z, metres; null while building. */
    @Nullable
    GemRenderGltfModel model() {
        return live ? AmmoModels.cartridge(variant) : AmmoModels.casing(variant);
    }

    /** {@link #model} -> centred on the origin, axis +Y (what the BODY particle and {@link CaseFlight} turn). */
    Matrix4f centred(Matrix4f out) {
        return live ? out.rotationX((float) (-Math.PI / 2)).translate(0, 0, -calibre().overallMm() / 2000)
                : AmmoModels.casingCentred(variant, out);
    }

    /** The drawn centre rests this x {@link #SCALE} off a surface, m. */
    float radius() {
        return AmmoModels.casingRadius(variant);
    }

    /** Pool capacity (oldest overwritten): casings alive for {@link #LIFE} at that class's rate of fire. */
    int ring() {
        return live ? 32 : switch (calibre().casing()) {
            case PISTOL -> 128;
            case RIFLE -> 192;
            default -> 64;
        };
    }

    private Calibre calibre() {
        AmmoVariant v = Ammo.variant(variant);
        return Ammo.calibre(v.calibre());
    }
}
