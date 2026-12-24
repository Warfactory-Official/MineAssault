package com.wf.mineassault.fx.client;

import com.wf.gemrender.particle.*;
import com.wf.mineassault.MineAssault;
import dev.engine_room.flywheel.api.instance.InstanceType;
import dev.engine_room.flywheel.api.model.Model;
import net.minecraft.resources.ResourceLocation;

import java.util.function.Supplier;

/**
 * Particle kinds on GemRender. {@code ring} = emitter capacity per region = budget (oldest overwritten). Units per
 * second. Cases: {@link CaseKind}.
 */
enum FxKind {
    FLASH(64, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .size(1, -0.3F)
            .tint(0xFFC870)
            .alpha(1, 1.5F)
            .glow(1)
            .build(), "flash", Material.GLOW),
    /** Burning gas (flamer nozzle, pilot light): coloured per particle by {@link ParticleLook}. */
    FLAME(512, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.9F))
            .gravity(-1.5F)
            .size(1, 2.5F)
            .alpha(1, 1.5F)
            .glow(1)
            .spin(1.5F)
            .build(), "flash", Material.GLOW),
    SMOKE(256, GemRenderParticleTypes.BILLBOARD, () -> ParticleStyle.builder()
            .drag(ParticleStyle.dragFromPerTickFactor(0.88F))
            .gravity(-0.25F)
            .size(0.1F, 0.4F)
            .tint(0.6F, 0.6F, 0.6F)
            .alpha(0.2F, 1.2F)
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
            .build(), "hole", Material.DECAL);

    enum Material {
        ABSORBANCE, GLOW, CUTOUT, DECAL
    }

    final int ring;
    final InstanceType<ParticleInstance> type;
    private final Supplier<ParticleStyle> style;
    private final Material material;
    private final ResourceLocation texture;
    private int styleId = -1;

    FxKind(int ring, InstanceType<ParticleInstance> type, Supplier<ParticleStyle> style, String texture,
           Material material) {
        this.ring = ring;
        this.type = type;
        this.style = style;
        this.material = material;
        this.texture = MineAssault.id("textures/particle/" + texture + ".png");
    }

    /** Registered on first use (256 styles per JVM, never released). */
    int style() {
        if (styleId < 0) {
            styleId = ParticleBuffer.getInstance().registerStyle(style.get());
        }
        return styleId;
    }

    /** Client thread (Flywheel builds visuals on its executor). */
    Model model() {
        return switch (material) {
            case ABSORBANCE -> ParticleModels.absorbance(texture);
            case GLOW -> ParticleModels.glowing(texture);
            case CUTOUT -> ParticleModels.cutout(texture);
            case DECAL -> ParticleModels.decal(texture);
        };
    }
}
