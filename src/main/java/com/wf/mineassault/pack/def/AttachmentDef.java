package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** {@code mountLength}: mm a rail slot gives it, 0 = none. {@code slots}: nested, never rails. */
public record AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                            @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                            boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots) {

    /** {@code (base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)}. */
    public record Modifier(float addend, float percent, float multiplier) {
    }

    /**
     * zoom = FOV divisor; {@code zoom[0]} initial. {@code height}: mm, sight line above the mount base.
     * {@code eyeRelief}: view units (blocks); null = full-ADS eye distance. {@code mask}: PiP picture overlay
     * (alpha) over the reticle, under the eye-box shadow. {@code reticleSize}: MOA, image width (non-PiP);
     * {@code reticleColor}: rgb, multiplies the image.
     */
    public record Sight(List<Float> zoom, boolean pip, @Nullable String aimNode, @Nullable String lensNode,
                        @Nullable ResourceLocation reticle, @Nullable ResourceLocation mask, float height,
                        List<Float> zeros, @Nullable Float eyeRelief, float reticleSize, int reticleColor) {
        public static final float RETICLE_SIZE_MOA = 60;
        public static final int WHITE = 0xFFFFFF;
    }

    /** Flip magnifier: {@code zoom} x the sights it sits behind while up; {@code folded} drawn while down. */
    public record Magnifier(float zoom, Transform folded) {
    }

    public enum Stat implements Named {
        RPM("rpm"), DAMAGE("damage"), VELOCITY("velocity"), SPREAD("spread"), RECOIL_PITCH("recoilPitch"),
        RECOIL_YAW("recoilYaw"), ADS_TIME("adsTime");

        private final String key;

        Stat(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
