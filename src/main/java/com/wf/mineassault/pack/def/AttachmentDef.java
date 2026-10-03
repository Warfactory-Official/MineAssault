package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.RigRole;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;

/** {@code mountLength}: mm a rail slot gives it, 0 = none. {@code slots}: nested, never rails. */
public record AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                            @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                            boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots,
                            @Nullable ModelAnchors anchors, List<Sight> alternateSights,
                            @Nullable SemanticRig semanticRig, @Nullable MassProperties massProperties) {

    public AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                         @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                         boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots,
                         @Nullable ModelAnchors anchors, List<Sight> alternateSights,
                         @Nullable SemanticRig semanticRig) {
        this(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, mountLength, slots,
                anchors, alternateSights, semanticRig, null);
    }

    /** @deprecated Canonical rail footprint comes from {@link #mountingFootprintMm()}. */
    @Deprecated(forRemoval = false)
    public float mountLength() { return mountLength; }

    public AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                         @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                         boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots) {
        this(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, mountLength, slots, null,
                List.of(), null);
    }

    public AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                         @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                         boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots,
                         @Nullable ModelAnchors anchors) {
        this(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, mountLength, slots,
                anchors, List.of(), null);
    }

    public AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                         @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                         boolean hideFlash, float massKg, float mountLength, Map<Slot, GunDef.SlotDef> slots,
                         @Nullable ModelAnchors anchors, List<Sight> alternateSights) {
        this(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, mountLength, slots,
                anchors, alternateSights, null);
    }

    public AttachmentDef withAnchors(ModelAnchors anchors) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg,
                mountLength, slots, anchors, alternateSights, semanticRig, massProperties);
    }

    /**
     * Rebuild an optic from legacy GLB {@code extras.mineassaultSight} hints.
     *
     * @deprecated Canonical channels are declared in the attachment definition and paired to semantic interfaces.
     */
    @Deprecated(forRemoval = false)
    public AttachmentDef withSightHints(Sight primary, List<Sight> alternates, ModelAnchors frames) {
        return new AttachmentDef(id, display, slot, modifiers, primary, magnifier, suppressor, hideFlash, massKg,
                mountLength, slots, frames, List.copyOf(alternates), semanticRig, massProperties);
    }

    public AttachmentDef withSemanticRig(SemanticRig rig) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg,
                mountLength, slots, anchors, alternateSights, rig, massProperties);
    }

    public AttachmentDef withMassProperties(@Nullable MassProperties properties) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg,
                mountLength, slots, anchors, alternateSights, semanticRig, properties);
    }

    public Sight sight(int channel) {
        if (channel == 0 && sight != null) {
            return sight;
        }
        return alternateSights.get(channel - 1);
    }

    public int sightCount() {
        return sight == null ? 0 : 1 + alternateSights.size();
    }

    /** Attachment model units converted to meters using the same authored display scale as its rendered model. */
    public float metresPerUnit() {
        return GunDef.MODEL_METRES_PER_UNIT * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }

    /** Physical mounting footprint from MOUNT to MOUNT_END, or the legacy declared length when absent. */
    public float mountingFootprintMm() {
        if (semanticRig != null && semanticRig.has(RigRole.MOUNT) && semanticRig.has(RigRole.MOUNT_END)) {
            var mount = semanticRig.require(RigRole.MOUNT).referenceTransform().getTranslation(new org.joml.Vector3f());
            var end = semanticRig.require(RigRole.MOUNT_END).referenceTransform().getTranslation(new org.joml.Vector3f());
            return mount.distance(end) * metresPerUnit() * 1000;
        }
        // TODO(stage 11): remove the numeric fallback after every rail attachment authors MOUNT_END.
        return mountLength;
    }

    /** The node slot name is used only to address the renderer's node palette after semantic resolution. */
    public String eyeNode(Sight channel) {
        if (channel.channelId() != null && semanticRig != null) {
            var frames = semanticRig.interfaceById(channel.channelId());
            if (frames != null) return frames.require(RigRole.SIGHT_EYE).gltfNodeName();
        }
        return channel.aimNode();
    }

    /** The node slot name is used only to address the renderer's node palette after semantic resolution. */
    public String lensNode(Sight channel) {
        if (channel.channelId() != null && semanticRig != null) {
            var frames = semanticRig.interfaceById(channel.channelId());
            if (frames != null) return frames.require(RigRole.SIGHT_LENS).gltfNodeName();
        }
        return channel.lensNode();
    }

    @Nullable public Matrix4f mountFrame() {
        if (semanticRig != null && semanticRig.has(RigRole.MOUNT)) {
            return semanticRig.require(RigRole.MOUNT).referenceTransform();
        }
        return anchors == null ? null : anchors.frame("mount_base");
    }

    /** {@code (base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)}. */
    public record Modifier(float addend, float percent, float multiplier) {
    }

    /**
     * zoom = FOV divisor; {@code zoom[0]} initial. {@code height}: mm, sight line above the mount base.
     * {@code eyeRelief}: view units (blocks); null = full-ADS eye distance. {@code mask}: PiP picture overlay
     * (alpha) over the reticle, under the eye-box shadow. {@code reticleSize}: MOA, image width (non-PiP);
     * {@code reticleColor}: rgb, multiplies the image. {@code misalignment*}: persistent angular zero error,
     * degrees in the upright sight frame (right, up); animated flex is added at fire time.
     */
    public record Sight(List<Float> zoom, boolean pip, @Nullable String aimNode, @Nullable String lensNode,
                        @Nullable ResourceLocation reticle, @Nullable ResourceLocation mask, float height,
                        List<Float> zeros, @Nullable Float eyeRelief, float reticleSize, int reticleColor,
                        float misalignmentYaw, float misalignmentPitch, @Nullable String channelId) {
        public static final float RETICLE_SIZE_MOA = 60;
        public static final int WHITE = 0xFFFFFF;

        /** @deprecated Node-name eye lookup is retained for unannotated legacy optics; use {@link #channelId()}. */
        @Deprecated(forRemoval = false)
        public String aimNode() { return aimNode; }

        /** @deprecated Node-name lens lookup is retained for unannotated legacy optics; use {@link #channelId()}. */
        @Deprecated(forRemoval = false)
        public String lensNode() { return lensNode; }

        /** @deprecated Canonical sight height is derived from semantic eye, lens, and mount frames. */
        @Deprecated(forRemoval = false)
        public float height() { return height; }

        public Sight(List<Float> zoom, boolean pip, @Nullable String aimNode, @Nullable String lensNode,
                     @Nullable ResourceLocation reticle, @Nullable ResourceLocation mask, float height,
                     List<Float> zeros, @Nullable Float eyeRelief, float reticleSize, int reticleColor) {
            this(zoom, pip, aimNode, lensNode, reticle, mask, height, zeros, eyeRelief, reticleSize, reticleColor,
                    0, 0, null);
        }

        public Sight(List<Float> zoom, boolean pip, @Nullable String aimNode, @Nullable String lensNode,
                     @Nullable ResourceLocation reticle, @Nullable ResourceLocation mask, float height,
                     List<Float> zeros, @Nullable Float eyeRelief, float reticleSize, int reticleColor,
                     float misalignmentYaw, float misalignmentPitch) {
            this(zoom, pip, aimNode, lensNode, reticle, mask, height, zeros, eyeRelief, reticleSize, reticleColor,
                    misalignmentYaw, misalignmentPitch, null);
        }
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
