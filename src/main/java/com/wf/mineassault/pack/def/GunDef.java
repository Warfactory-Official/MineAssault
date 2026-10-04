package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticInterface;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;

import java.util.List;
import java.util.Map;

/**
 * {@code magazines}: {@code feed.accepts} with tags expanded, pack order; empty for {@link Feed.Internal}.
 * {@code coopReload}: explicit, else belt feed or every accepted round explosive.
 * {@code poseSet}: third-person body animation set ({@code thirdPerson.animation}, {@code PoseSets}).
 * {@code flash}: muzzle effect preset at {@code socket_muzzle}.
 * {@code crosshair}: pack override; null => derived from the round ({@code Crosshair.shape}).
 * {@code guided}: lock-on launcher, null = none. {@code disposable}: spent after its last round, null = reloadable.
 * {@code sprint}: {@code animations.sprint} mask + clock.
 * {@code pose}: first-person corrections ({@code WeaponPose}).
 */
public record GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                     int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                     Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails,
                     Map<Slot, SlotDef> slots,
                     Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                     boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                     Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                     @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                     @Nullable ModelAnchors anchors, @Nullable SemanticRig semanticRig,
                     Map<String, AnimationLayer> layers, @Nullable MassProperties massProperties,
                     List<GunOperation> operations, @Nullable ResourceLocation animationFamily) {
    public GunDef {
        operations = List.copyOf(operations);
    }

    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable ModelAnchors anchors, @Nullable SemanticRig semanticRig,
                  Map<String, AnimationLayer> layers, @Nullable MassProperties massProperties,
                  List<GunOperation> operations) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig, layers,
                massProperties, operations, null);
    }

    public static final int MAX_ANIMATION_LAYERS = 8;

    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, null, null, Map.of(), null,
                List.of(), null);
    }

    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable ModelAnchors anchors) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, null, Map.of());
    }

    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable ModelAnchors anchors, @Nullable SemanticRig semanticRig) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig, Map.of());
    }

    /** Compatibility constructor for pack and test code predating authored mass properties. */
    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable ModelAnchors anchors, @Nullable SemanticRig semanticRig,
                  Map<String, AnimationLayer> layers) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig, layers, null);
    }

    /** Compatibility constructor for callers that do not yet declare mechanical operations. */
    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                  Ads ads, Viewmodel viewmodel, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable ModelAnchors anchors, @Nullable SemanticRig semanticRig,
                  Map<String, AnimationLayer> layers, @Nullable MassProperties massProperties) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread, recoil, ads,
                viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig, layers,
                massProperties, List.of(), null);
    }

    /** Keep the existing mass field as the source until every component has authored physical properties. */
    public MassProperties resolvedMassProperties() {
        return massProperties;
    }

    public GunDef withAnchors(ModelAnchors anchors) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash,
                parts, effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig, layers,
                massProperties, operations, animationFamily);
    }

    public GunDef withSemanticRig(SemanticRig rig) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet,
                flash, parts, effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, rig, layers,
                massProperties, operations, animationFamily);
    }

    public GunDef withMassProperties(@Nullable MassProperties properties) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet,
                flash, parts, effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig,
                layers, properties, operations, animationFamily);
    }

    public GunDef withAnimationFamily(@Nullable ResourceLocation family) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet,
                flash, parts, effects, crosshair, magazines, guided, disposable, sprint, pose, anchors, semanticRig,
                layers, massProperties, operations, family);
    }

    /** glTF material {@code extras.textureSlot} names the first-person renderer binds to the player's skin. */
    public static final List<String> TEXTURE_SLOTS = List.of("player_arm", "player_arm_slim", "player_sleeve_left",
            "player_sleeve_right", "player_sleeve_left_slim", "player_sleeve_right_slim");
    /** MW model unit (0.1 block) in the first-person player arm frame (0.9375). */
    public static final float MODEL_METRES_PER_UNIT = 0.09375F;

    public float metresPerUnit() {
        return MODEL_METRES_PER_UNIT * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }

    /** Semantic rail frames define physical length; unannotated models retain their declared legacy length. */
    public float railLengthMm(String id) {
        SemanticInterface rail = semanticRig == null ? null : semanticRig.interfaceById(id);
        return rail == null ? rails.get(id).length() : SemanticMount.railLengthMm(rail, metresPerUnit());
    }

    public int railNotches(String id) {
        return (int) Math.floor(railLengthMm(id) / Rail.PITCH_MM + 1e-4) + 1;
    }

    public GunDef resolved(List<ResourceLocation> magazines, boolean coopReload) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash,
                parts, effects, crosshair, List.copyOf(magazines), guided, disposable, sprint, pose, anchors, semanticRig,
                layers, massProperties, operations, animationFamily);
    }

    /**
     * {@code nodes} empty: sprint clip = base pose; else layer over the base on exactly these nodes, weight = sprint.
     * {@code move}: clip clock = horizontal blocks moved sprinting on ground, {@link #MOVE_S_PER_BLOCK} s per block
     * (MW {@code SPRINT_LOOP}).
     */
    public record Sprint(List<String> nodes, boolean move) {
        public static final Sprint BASE = new Sprint(List.of(), false);
        public static final float MOVE_S_PER_BLOCK = 0.2F;

        public boolean masked() {
            return !nodes.isEmpty();
        }
    }

    /**
     * {@code hipOffset}: added to the hip pocket, view m; {@code eyeRelief}: ADS eye to the nearest line-of-sight
     * geometry, m, null => {@code WeaponPose.MIN_RELIEF} minimum; {@code hold}: null => by body length + stock;
     * {@code hipGripNode}: explicit pistol hand contact, null => validated legacy node candidates.
     */
    public record Pose(Vector3fc hipOffset, @Nullable Float eyeRelief, @Nullable Hold hold,
                       @Nullable String hipGripNode) {
        public Pose(Vector3fc hipOffset, @Nullable Float eyeRelief, @Nullable Hold hold) {
            this(hipOffset, eyeRelief, hold, null);
        }

        public static final Pose NONE = new Pose(new org.joml.Vector3f(), null, null, null);
        /** Bounds, m: hip offset per axis, eye relief. */
        public static final float HIP_OFFSET_MAX = 0.1F, RELIEF_MIN = 0.02F, RELIEF_MAX = 0.4F;
    }

    /** Persistent animation motion activated by state independently of shot and reload operations. */
    public record AnimationLayer(@Nullable Segment enter, @Nullable Segment loop, @Nullable Segment exit,
                                 LayerActivation activation, LayerBlend blend, float fadeIn, float fadeOut) {
    }

    public enum LayerActivation implements Named {
        // TODO: Add deploy, charge, and heat activations when the matching client state is modeled.
        TRIGGER_HELD("trigger_held");

        private final String key;

        LayerActivation(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum LayerBlend implements Named {
        ADDITIVE("additive"), OVERRIDE("override");

        private final String key;

        LayerBlend(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Hold implements Named {
        PISTOL("pistol"), SHOULDER("shoulder");

        private final String key;

        Hold(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    /** {@code spent}: item left in the hand; null = consumed. */
    public record Disposable(@Nullable ResourceLocation spent) {
    }

    /**
     * Model-driven drawing. {@code camera}: animated node whose rotation shakes the view. {@code roundNodes} /
     * {@code shellNodes}: node drawn while feed rounds / spent ({@code capacity - rounds}) exceed its count.
     * {@code magazineRender}: per accepted magazine, gun nodes hidden / shown while seated and, for a magazine with
     * a model, its pose at {@code ammoModel} per fed half.
     */
    public record Parts(@Nullable Camera camera, Map<String, Integer> roundNodes, Map<String, Integer> shellNodes,
                        Map<ResourceLocation, MagRender> magazineRender) {
        public static final Parts NONE = new Parts(null, Map.of(), Map.of(), Map.of());
    }

    /** {@code scale}: fraction of the node's rotation applied to the camera. */
    public record Camera(String node, float scale) {
    }

    /** {@code transforms}: one per coupled magazine half, empty = at the node. */
    public record MagRender(List<Transform> transforms, List<String> hide, List<String> show) {
    }

    /** {@code ejectDelay}: s from shot (manual: cycle start) to case release; {@code smoke}: muzzle smoke factor. */
    public record Effects(float ejectDelay, boolean ejectSmoke, float smoke) {
        public static final Effects NONE = new Effects(0, false, 1);
    }

    public sealed interface Feed {
        record Magazine(Accepts accepts) implements Feed {
        }

        record Belt(Accepts accepts) implements Feed {
        }

        record Internal(int capacity, List<ResourceLocation> calibres, boolean perRound) implements Feed {
        }
    }

    /** Exactly one of {@code tag}, {@code ids}. */
    public record Accepts(@Nullable ResourceLocation tag, List<ResourceLocation> ids) {
    }

    /** Degrees, cone half-angle. */
    public record Spread(float stand, float kneel, float prone, float move, float ads) {
    }

    public record Recoil(List<CurveKey> pitch, List<CurveKey> yaw, float ads, float kneel, float pronePitch,
                         float proneYaw, float recoveryDelay, float recoveryRate) {
    }

    /** time s; offset deg drawn uniformly from {@code [min, max]}. */
    public record CurveKey(float time, float min, float max) {
    }

    /** {@code heightOverBore}: mm, iron sight line above the bore. {@code zeros}: m, ascending; {@code [0]} initial. */
    public record Ads(float time, float zoom, @Nullable String aimNode, float heightOverBore, List<Float> zeros) {
        public static final List<Float> DEFAULT_ZEROS = List.of(100F, 200F, 300F, 400F, 500F, 600F, 700F, 800F);
        public static final float DEFAULT_HEIGHT_MM = 65;

        /** @deprecated Use semantic sight roles on canonical guns; retained for unannotated guns. */
        @Deprecated(forRemoval = false)
        public String aimNode() { return aimNode; }

        /** @deprecated Use semantic sight/bore frames on canonical guns; retained for unannotated guns. */
        @Deprecated(forRemoval = false)
        public float heightOverBore() { return heightOverBore; }
    }

    /** Mount segment {@code start -> end} (glTF nodes), {@code length} mm, top {@code height} mm above the bore. */
    public record Rail(@Nullable String start, @Nullable String end, float length, float height) {
        public static final float PITCH_MM = 10;

        /** @deprecated Canonical rail endpoints are the {@code rail_start}/{@code rail_end} semantic interface. */
        @Deprecated(forRemoval = false)
        public @Nullable String start() { return start; }

        /** @deprecated Canonical rail endpoints are the {@code rail_start}/{@code rail_end} semantic interface. */
        @Deprecated(forRemoval = false)
        public @Nullable String end() { return end; }

        /** @deprecated Canonical rail length is derived from semantic rail frames. */
        @Deprecated(forRemoval = false)
        public float length() { return length; }

        /** @deprecated Canonical rail height is derived from semantic rail frames. */
        @Deprecated(forRemoval = false)
        public float height() { return height; }

        /** Notches 0..n-1, notch k at {@code k * PITCH_MM} from {@code start}. */
        @Deprecated(forRemoval = false)
        public int notches() {
            return (int) Math.floor(length / PITCH_MM + 1e-4) + 1;
        }
    }

    public record Viewmodel(Transform base, Transform hip, Transform aim, Transform sprint) {
    }

    /**
     * {@code node} null: attachment slot at the attachment's root. {@code height} mm: mount base above the parent's
     * (gun: above the bore); null => rail height, else gun {@code ads.heightOverBore}. {@code cant}: deg roll about the
     * bore, clockwise seen from behind.
     */
    public record SlotDef(List<ResourceLocation> accepts, @Nullable String node, Transform transform,
                          @Nullable ResourceLocation defaultAttachment, Map<ResourceLocation, Placement> placement,
                          @Nullable String rail, @Nullable Float height, float cant) {
        /** @deprecated Canonical sockets use the slot-keyed {@code mount_socket} interface. */
        @Deprecated(forRemoval = false)
        public @Nullable String node() { return node; }

        /** @deprecated Canonical slots seat through semantic mount frames. */
        @Deprecated(forRemoval = false)
        public Transform transform() { return transform; }

        /** @deprecated Canonical mount height is derived from semantic interfaces. */
        @Deprecated(forRemoval = false)
        public Float height() { return height; }
    }

    /** {@code aimNode}: attachment node on the view axis on this gun; over {@code sight.aimNode}. */
    public record Placement(@Nullable String node, Transform transform, @Nullable String aimNode,
                            @Nullable Vector3fc aimOffset, @Nullable Vector3fc aimRotate, List<String> hide,
                            List<String> show) {
        /** @deprecated Canonical parent sockets identify the attachment frame. */
        @Deprecated(forRemoval = false)
        public @Nullable String node() { return node; }

        /** @deprecated Canonical mount transforms come from parent sockets and attachment MOUNT. */
        @Deprecated(forRemoval = false)
        public Transform transform() { return transform; }

        /** @deprecated Use semantic optic eye frames on canonical attachments. */
        @Deprecated(forRemoval = false)
        public String aimNode() { return aimNode; }

        /** @deprecated Use semantic optic eye frames on canonical attachments. */
        @Deprecated(forRemoval = false)
        public Vector3fc aimOffset() { return aimOffset; }

        /** @deprecated Use semantic optic eye frames on canonical attachments. */
        @Deprecated(forRemoval = false)
        public Vector3fc aimRotate() { return aimRotate; }
    }

    /** {@code clip == "*"}: every animation of the model on one timeline. */
    public record Segment(String clip, float start, float end, float speed, boolean reverse) {
        public Segment(String clip, float start, float end, float speed) {
            this(clip, start, end, speed, false);
        }

        /** Time at which playback begins; reverse segments enter at their authored end. */
        public float playbackStart() {
            return reverse ? end : start;
        }

        /** Time at which playback finishes; reverse segments finish at their authored start. */
        public float playbackEnd() {
            return reverse ? start : end;
        }
    }

    public record Sound(ResourceLocation event, float volume, float pitch, float pitchRandom, float range,
                        float delay) {
    }

    public enum Crosshair implements Named {
        PLUS("plus"), CIRCLE("circle"), NONE("none");

        private final String key;

        Crosshair(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Flash implements Named {
        NONE("none"), PISTOL("pistol"), RIFLE("rifle"), SHOTGUN("shotgun"), MG("mg"), SNIPER("sniper"),
        LAUNCHER("launcher"), SUPPRESSED("suppressed");

        private final String key;

        Flash(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Action implements Named {
        OPEN("open"), CLOSED("closed"), MANUAL("manual");

        private final String key;

        Action(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum FireMode implements Named {
        SEMI("semi"), AUTO("auto"), BURST("burst");

        private final String key;

        FireMode(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
