package com.wf.mineassault.fx.client;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleStyle;
import com.wf.mineassault.view.GunModels;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.client.AmmoModels;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * What flies out of a gun: {@code variant}'s spent case, ({@code live}) its whole cartridge, or ({@code link}) a
 * disintegrating belt's loose link. {@code key}: particle pool ({@link FxWorld}); spent cases share it by
 * {@link AmmoModels#casingKey}.
 */
record CaseKind(ResourceLocation key, @Nullable ResourceLocation variant, boolean live,
                @Nullable ResourceLocation link) {
    /** Casing tumble rad/s; life s; drawn scale over the real case (1 cm brass vanishes past 2 m). */
    static final float SPIN = 30;
    static final float LIFE = 8;
    static final float SCALE = 1.5F;

    private static int style = -1;

    /** Spent launch tube: dropped, not thrown. */
    boolean tube() {
        return variant != null && !live && AmmoModels.tube(variant);
    }

    float scale() {
        return tube() ? 1 : SCALE;
    }

    /** Null: unknown or caseless (nothing leaves the gun). */
    @Nullable
    static CaseKind of(@Nullable ResourceLocation variant, boolean live) {
        ResourceLocation key = variant == null ? null : AmmoModels.casingKey(variant);
        return key == null ? null : new CaseKind(live ? variant.withPrefix("live/") : key, variant, live, null);
    }

    /** {@code model}: origin on the cartridge axis, Z = it. */
    static CaseKind link(ResourceLocation model) {
        return new CaseKind(model.withPrefix("link/"), null, false, model);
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
        if (link != null) return GunModels.model(link);
        return live ? AmmoModels.cartridge(variant) : AmmoModels.casing(variant);
    }

    /** {@link #model} -> centred on the origin, axis +Y (what the BODY particle and {@link CaseFlight} turn). */
    Matrix4f centred(Matrix4f out) {
        if (link != null) {
            float[] b = linkBox();
            return out.rotationX((float) (-Math.PI / 2))
                    .translate(-(b[0] + b[3]) / 2, -(b[1] + b[4]) / 2, -(b[2] + b[5]) / 2);
        }
        return live ? out.rotationX((float) (-Math.PI / 2)).translate(0, 0, -calibre().overallMm() / 2000)
                : AmmoModels.casingCentred(variant, out);
    }

    /** The drawn centre rests this x {@link #scale} off a surface, m. */
    float radius() {
        if (link != null) {
            float[] b = linkBox();
            return (b[3] - b[0]) / 2;
        }
        return AmmoModels.casingRadius(variant);
    }

    /** {@link #model} bounds (min, max); asked only once it has built. */
    private float[] linkBox() {
        var bounds = model().bounds();
        float[] box = new float[6], out = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE,
                -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < bounds.size(); i++) {
            bounds.box(i, box);
            for (int k = 0; k < 3; k++) {
                out[k] = Math.min(out[k], box[k]);
                out[k + 3] = Math.max(out[k + 3], box[k + 3]);
            }
        }
        return out;
    }

    /** Pool capacity (oldest overwritten): casings alive for {@link #LIFE} at that class's rate of fire. */
    int ring() {
        if (link != null) return 192;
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
