package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public record AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                            @Nullable Sight sight, boolean suppressor, boolean hideFlash, float massKg) {

    /** {@code (base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)}. */
    public record Modifier(float addend, float percent, float multiplier) {
    }

    /** zoom = FOV divisor; {@code zoom[0]} initial. {@code eyeRelief}: view units (blocks); null = full-ADS eye distance. */
    public record Sight(List<Float> zoom, boolean pip, @Nullable String aimNode, @Nullable String lensNode,
                        @Nullable ResourceLocation reticle, @Nullable Float eyeRelief) {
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
