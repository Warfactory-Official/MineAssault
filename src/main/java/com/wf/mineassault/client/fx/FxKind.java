package com.wf.mineassault.client.fx;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.particle.GemRenderParticleTypes;
import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleInstance;
import com.wf.gemrender.particle.ParticleModels;
import com.wf.gemrender.particle.ParticleStyle;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.view.GunModels;
import com.wf.wflib.ammo.Casing;
import dev.engine_room.flywheel.api.instance.InstanceType;
import dev.engine_room.flywheel.api.model.Model;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Particle kinds on GemRender. {@code ring} = emitter capacity per region = budget (oldest overwritten). Units per
 * second. Casing kinds: {@link Casing} glTF, drawn only once loaded.
 */
enum FxKind {
    FLASH(64, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .size(1, -0.3F)
            .tint(0xFFC870)
            .alpha(1, 1.5F)
            .glow(1)
            .build(), "flash", Material.GLOW),
    SMOKE(256, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.88F))
            .gravity(-0.25F)
            .size(0.12F, 0.9F)
            .tint(0.72F, 0.72F, 0.72F)
            .alpha(0.45F, 1.2F)
            .fadeIn(0.06F)
            .spin(0.6F)
            .build(), "smoke", Material.ABSORBANCE),
    SPARK(512, GemRenderParticleTypes.STREAK, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.96F))
            .gravity(14)
            .size(0.02F, 0)
            .tint(0xFFB040)
            .cool(0.35F, 0.6F)
            .streak(0.03F)
            .glow(1)
            .bouncesOnContact(0.4F, 0.6F)
            .build(), "spark", Material.GLOW),
    DUST(768, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.8F))
            .gravity(0.5F)
            .size(0.12F, 0.55F)
            .alpha(0.8F, 1.3F)
            .fadeIn(0.04F)
            .spin(0.8F)
            .build(), "dust", Material.ABSORBANCE),
    CHIP(384, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .gravity(18)
            .size(0.05F, 0)
            .spin(9)
            .fadeOut(0.7F)
            .bouncesOnContact(0.25F, 0.4F)
            .build(), "chip", Material.CUTOUT),
    SPLINTER(256, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.95F))
            .gravity(14)
            .size(0.07F, 0)
            .spin(7)
            .fadeOut(0.7F)
            .stopsOnContact()
            .build(), "splinter", Material.CUTOUT),
    DROPLET(384, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.97F))
            .gravity(16)
            .size(0.05F, 0.02F)
            .tint(0xDCEBFF)
            .alpha(0.8F, 1)
            .fadeOut(0.5F)
            .build(), "droplet", Material.ABSORBANCE),
    MARK(256, GemRenderParticleTypes.DECAL, () -> ParticleStyle.builder()
            .size(0.11F, 0)
            .alpha(0.95F, 1)
            .fadeOut(0.55F)
            .build(), "hole", Material.DECAL),
    CASING_PISTOL(128, Casing.PISTOL, 0.005F),
    CASING_RIFLE(256, Casing.RIFLE, 0.0048F),
    CASING_LARGE(64, Casing.LARGE, 0.0102F),
    CASING_SHOTSHELL(64, Casing.SHOTSHELL, 0.0111F);

    enum Material {
        ABSORBANCE, GLOW, CUTOUT, DECAL, RIGID
    }

    /** Casing tumble rad/s; life s; drawn scale over the real case (1 cm brass vanishes past 2 m). */
    static final float CASING_SPIN = 30;
    static final float CASING_LIFE = 8;
    static final float CASING_SCALE = 1.5F;

    final int ring;
    final InstanceType<ParticleInstance> type;
    private final Supplier<ParticleStyle> style;
    final Material material;
    @Nullable
    final ResourceLocation texture;
    @Nullable
    final Casing casing;
    /** Case radius (m, glTF): the drawn centre rests this x {@link #CASING_SCALE} off a surface. */
    final float radius;
    private int styleId = -1;

    FxKind(int ring, InstanceType<ParticleInstance> type, Supplier<ParticleStyle> style, String texture,
           Material material) {
        this.ring = ring;
        this.type = type;
        this.style = style;
        this.material = material;
        this.texture = MineAssault.id("textures/particle/" + texture + ".png");
        this.casing = null;
        this.radius = 0;
    }

    FxKind(int ring, Casing casing, float radius) {
        this.ring = ring;
        this.type = GemRenderParticleTypes.BODY;
        this.style = () -> ParticleStyle.builder()
                .gravity(16)
                .spin(CASING_SPIN)
                .bouncesOnContact(0.3F, 0.45F)
                .fadeOut(0.9F)
                .build();
        this.material = Material.RIGID;
        this.texture = ResourceLocation.fromNamespaceAndPath("wflib", "models/casing/" + casing.key + ".gltf");
        this.casing = casing;
        this.radius = radius;
    }

    /** Registered on first use (256 styles per JVM, never released). */
    int style() {
        if (styleId < 0) {
            styleId = ParticleBuffer.getInstance().registerStyle(style.get());
        }
        return styleId;
    }

    /**
     * Client thread (model handles are not thread-safe; Flywheel builds visuals on its executor). Null: casing model
     * not loaded yet.
     */
    @Nullable
    Model model() {
        return switch (material) {
            case ABSORBANCE -> ParticleModels.absorbance(texture);
            case GLOW -> ParticleModels.glowing(texture);
            case CUTOUT -> ParticleModels.cutout(texture);
            case DECAL -> ParticleModels.decal(texture);
            case RIGID -> {
                GemRenderGltfModel m = GunModels.model(texture);
                yield m == null ? null : ParticleModels.rigid(m);
            }
        };
    }

    @Nullable
    static FxKind of(Casing c) {
        return switch (c) {
            case NONE -> null;
            case PISTOL -> CASING_PISTOL;
            case RIFLE -> CASING_RIFLE;
            case LARGE -> CASING_LARGE;
            case SHOTSHELL -> CASING_SHOTSHELL;
            // TODO: no MineAssault gun fires a cannon calibre; CombinedAssault draws these.
            case CANNON -> null;
        };
    }
}
