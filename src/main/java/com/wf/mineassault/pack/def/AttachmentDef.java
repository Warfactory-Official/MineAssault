package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.wflib.sight.api.Optic;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.List;
import java.util.Map;

/**
 * {@code rear}: body reach behind MOUNT along the parent rail (face clearance, sights); mm, {@code hostUnits} => model
 * units. {@code slots}: nested; rail = interface of this model. {@code weapon}: underbarrel weapon (internal feed; id + display + rig =
 * the attachment's), fired from its own MUZZLE while selected ({@code Underbarrel}). {@code durability}: suppressors only.
 * {@code daylight}: plain picture before {@code sensors}; false => sensor-only sight, first sensor by default.
 * {@code device}: recoil behaviour replacing the gun's built-in muzzle device; null => not a muzzle device.
 */
public record AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                            @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                            boolean hideFlash, float massKg, float rear, Map<Slot, GunDef.SlotDef> slots,
                            List<Sight> alternateSights, @Nullable SemanticRig semanticRig,
                            @Nullable MassProperties massProperties, boolean hostUnits, @Nullable Laser laser,
                            List<Sensor> sensors, boolean daylight, @Nullable Rangefinder rangefinder,
                            @Nullable Flashlight flashlight, @Nullable GunDef weapon,
                            @Nullable Durability durability, @Nullable GunDef.Device device) {

    public AttachmentDef(ResourceLocation id, Display display, Slot slot, Map<Stat, Modifier> modifiers,
                         @Nullable Sight sight, @Nullable Magnifier magnifier, boolean suppressor,
                         boolean hideFlash, float massKg, float rear, Map<Slot, GunDef.SlotDef> slots,
                         List<Sight> alternateSights, @Nullable SemanticRig semanticRig,
                         @Nullable MassProperties massProperties, boolean hostUnits, @Nullable Laser laser,
                         List<Sensor> sensors, @Nullable Rangefinder rangefinder,
                         @Nullable Flashlight flashlight, @Nullable GunDef weapon) {
        this(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, rear, slots,
                alternateSights, semanticRig, massProperties, hostUnits, laser, sensors, true, rangefinder, flashlight, weapon,
                suppressor ? Durability.SUPPRESSOR : null, suppressor ? GunDef.Device.SUPPRESSOR : null);
    }

    /** Suppressor wear: {@code dp} to 0 condition, {@code wear} points per shot through it. */
    public record Durability(float dp, float wear) {
        public static final Durability SUPPRESSOR = new Durability(1000, 0.25F);
    }

    public AttachmentDef withSemanticRig(SemanticRig rig) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, rear,
                slots, alternateSights, rig, massProperties, hostUnits, laser, sensors, daylight, rangefinder, flashlight,
                weapon == null ? null : weapon.withSemanticRig(rig), durability, device);
    }

    public AttachmentDef withWeapon(GunDef weapon) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, rear,
                slots, alternateSights, semanticRig, massProperties, hostUnits, laser, sensors, daylight, rangefinder, flashlight,
                weapon, durability, device);
    }

    public AttachmentDef withMassProperties(@Nullable MassProperties properties) {
        return new AttachmentDef(id, display, slot, modifiers, sight, magnifier, suppressor, hideFlash, massKg, rear,
                slots, alternateSights, semanticRig, properties, hostUnits, laser, sensors, daylight, rangefinder, flashlight,
                weapon, durability, device);
    }

    /** Picture modes the sensor key cycles. */
    public int sensorModes() {
        return sensors.isEmpty() ? 0 : sensors.size() + (daylight ? 1 : 0);
    }

    /** Picture mode; null => plain, or past the list (pack shortened since). */
    @Nullable
    public Sensor sensor(int mode) {
        int i = daylight ? mode - 1 : mode;
        return i >= 0 && i < sensors.size() ? sensors.get(i) : null;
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

    /**
     * Model unit, m: {@code hostUnits} (TACZ: authored in the gun's model space) => the parent's {@code host}, else
     * the authored display scale.
     */
    public float metresPerUnit(float host) {
        return hostUnits ? host
                : GunDef.MODEL_METRES_PER_UNIT * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }

    /** Rail footprint MOUNT -> MOUNT_END, mm ({@code host}: parent model unit, m). */
    public float mountingFootprintMm(float host) {
        var mount = semanticRig.require(RigRole.MOUNT).referenceTransform().getTranslation(new Vector3f());
        var end = semanticRig.require(RigRole.MOUNT_END).referenceTransform().getTranslation(new Vector3f());
        return mount.distance(end) * metresPerUnit(host) * 1000;
    }

    public float mountRearMm(float host) {
        return hostUnits ? rear * host * 1000 : rear;
    }

    /** Renderer palette node of the channel's SIGHT_EYE. */
    public String eyeNode(Sight channel) {
        return channel(channel).require(RigRole.SIGHT_EYE).gltfNodeName();
    }

    /** Renderer palette node of the channel's SIGHT_LENS. */
    public String lensNode(Sight channel) {
        return channel(channel).require(RigRole.SIGHT_LENS).gltfNodeName();
    }

    public SemanticInterface channel(Sight channel) {
        return semanticRig.interfaceById(channel.channelId());
    }

    public Matrix4f mountFrame() {
        return semanticRig.require(RigRole.MOUNT).referenceTransform();
    }

    /** {@code (base + sum addend) * max(1 + sum percent, 0) * prod max(multiplier, 0)}. */
    public record Modifier(float addend, float percent, float multiplier) {
    }

    /**
     * One optic channel on the model interface {@code channelId}. zoom = FOV divisor; {@code zoom[0]} initial.
     * {@code eyeRelief}: view units (blocks); null = full-ADS eye distance. {@code mask}: PiP picture overlay (alpha)
     * over the reticle, under the eye-box shadow. {@code reticleSize}: MOA, image width; PiP 0 => fills the picture;
     * {@code reticleZoom}: PiP, > 0 => second focal plane, {@code reticleSize} true at that magnification;
     * {@code reticleColor}: rgb, multiplies the image. {@code misalignment*}: persistent angular zero error, degrees in
     * the upright sight frame (right, up); animated flex is added at fire time. {@code nvgCompatible}: PiP usable with
     * night vision down (clip-on, low-power); other PiP refuses ADS then. {@code collimated}: non-PiP reticle at infinity
     * (reflex / holographic); false => etched on the window plane (prism, ACOG), fixed size and parallax with the sight. {@code fullscreen}: PiP picture fills the screen
     * ({@code view.CluScreen}) while this sight is active.
     */
    public record Sight(List<Float> zoom, boolean pip, @Nullable ResourceLocation reticle,
                        @Nullable ResourceLocation mask, List<Float> zeros, @Nullable Float eyeRelief,
                        float reticleSize, int reticleColor, float misalignmentYaw, float misalignmentPitch,
                        String channelId, float reticleZoom, boolean nvgCompatible,
                        boolean collimated, boolean fullscreen) implements Optic {
        public static final float RETICLE_SIZE_MOA = 60;
        public static final int WHITE = 0xFFFFFF;

        public Sight(List<Float> zoom, boolean pip, @Nullable ResourceLocation reticle, @Nullable ResourceLocation mask,
                     List<Float> zeros, @Nullable Float eyeRelief, float reticleSize, int reticleColor,
                     float misalignmentYaw, float misalignmentPitch, String channelId, float reticleZoom) {
            this(zoom, pip, reticle, mask, zeros, eyeRelief, reticleSize, reticleColor, misalignmentYaw,
                    misalignmentPitch, channelId, reticleZoom, false, true, false);
        }

        /** World FOV divisor at full ADS: PiP => gun {@code ads.zoom} (magnification in the picture), else {@code zoom[0]}. */
        public float worldZoom(float gunZoom) {
            return pip ? gunZoom : zoom.getFirst();
        }
    }

    /**
     * Flip magnifier. Magnifier slot: {@code zoom} x the sights it sits behind while up; {@code folded} drawn while
     * down. {@code channel} (sight attachment, integrated): sight channel listed only while up, others only while down;
     * roles {@code magnifier} (rest = folded) + {@code magnifier_up}.
     */
    public record Magnifier(float zoom, Transform folded, @Nullable String channel) {
    }

    /** Channel listed in {@code Sights.list} with the magnifier {@code up}. */
    public boolean listed(Sight channel, boolean up) {
        return magnifier == null || magnifier.channel() == null || channel.channelId().equals(magnifier.channel()) == up;
    }

    /** Integrated magnifier channel? */
    public boolean magnified(Sight channel) {
        return magnifier != null && channel.channelId().equals(magnifier.channel());
    }

    /** Add-on magnifier whose {@code magnifier} role subtree folds, clamp staying. */
    public boolean magnifierHinged() {
        return magnifier != null && magnifier.channel() == null && semanticRig.has(RigRole.MAGNIFIER);
    }

    /** Integrated magnifier folded -> up, model space: {@code ref(magnifier_up) ref(magnifier)^-1}. */
    public Matrix4f magnifierUp(Matrix4f out) {
        return semanticRig.require(RigRole.MAGNIFIER_UP).referenceTransform(out)
                .mul(semanticRig.require(RigRole.MAGNIFIER).referenceTransform().invert());
    }

    /** Readout in the sight on {@code rangefind}; {@code active} => mount zero := reading. {@code maxRange}: m. */
    public record Rangefinder(boolean active, float maxRange, @Nullable Screen screen) {
        public static final float MAX_RANGE = 1500;
    }

    /** Readout face on the model: centre {@code at}, facing +Z, digits {@code height} tall; model units. */
    public record Screen(Vector3fc at, float height, int color) {
    }

    public enum Stat implements Named {
        RPM("rpm"), DAMAGE("damage"), VELOCITY("velocity"), SPREAD("spread"), RECOIL_PITCH("recoilPitch"),
        RECOIL_YAW("recoilYaw"), ADS_TIME("adsTime"), DURABILITY("durability"), PATTERN("pattern");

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
