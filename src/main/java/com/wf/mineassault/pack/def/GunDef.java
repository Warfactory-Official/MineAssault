package com.wf.mineassault.pack.def;

import com.wf.wflib.audio.SoundSpec;
import com.wf.wflib.barrel.BarrelSpec;
import net.minecraft.resources.ResourceLocation;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.SemanticMount;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.List;
import java.util.Map;

/**
 * {@code magazines}: {@code feed.accepts} with tags expanded, pack order; empty for {@link Feed.Internal}.
 * {@code coopReload}: explicit, else belt feed or every accepted round explosive.
 * {@code poseSet}: third-person body animation set ({@code thirdPerson.animation}, {@code PoseSets}).
 * {@code flash}: muzzle effect preset at MUZZLE.
 * {@code crosshair}: pack override; null => derived from the round ({@code Crosshair.shape}).
 * {@code guided}: lock-on launcher, null = none. {@code disposable}: spent after its last round, null = reloadable.
 * {@code sprint}: {@code animations.sprint} mask + clock.
 * {@code pose}: first-person corrections ({@code WeaponPose}).
 * {@code barrelMm}: breech face -> muzzle; 0 = the calibre's reference barrel ({@code BarrelVelocity}).
 * {@code barrel}: heat / jam / wear model; {@code barrel.type} = quick-change family.
 */
public record GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                     int burst, float rpm, float velocityFactor, float damageFactor, float barrelMm, Spread spread,
                     Recoil recoil,
                     Ads ads, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                     Map<GunAction, List<Segment>> animations, Map<String, SoundSpec> sounds, float massKg,
                     boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                     Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                     @Nullable GuidedDef guided, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                     @Nullable SemanticRig semanticRig, Map<String, AnimationLayer> layers,
                     @Nullable MassProperties massProperties, List<GunOperation> operations,
                     @Nullable ResourceLocation animationFamily, Map<GunAction, Float> commits,
                     Map<GunAction, Float> tails, BarrelSpec barrel) {
    public GunDef {
        operations = List.copyOf(operations);
    }

    /** Reload actions with an authored {@code commit}: state applies this far into their clip, s. */
    public static final java.util.Set<GunAction> COMMITS = java.util.EnumSet.of(GunAction.RELOAD_TACTICAL,
            GunAction.RELOAD_EMPTY, GunAction.RELOAD_QUICK, GunAction.MAG_IN_TACTICAL, GunAction.MAG_IN_EMPTY);

    public static final int MAX_ANIMATION_LAYERS = 8;

    public GunDef withSemanticRig(SemanticRig rig) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, rig, layers, massProperties, operations,
                animationFamily, commits, tails, barrel);
    }

    public GunDef withMassProperties(@Nullable MassProperties properties) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, semanticRig, layers, properties,
                operations, animationFamily, commits, tails, barrel);
    }

    public GunDef withAnimationFamily(@Nullable ResourceLocation family) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, family, commits, tails, barrel);
    }

    public GunDef withAnimations(Map<GunAction, List<Segment>> animations) {
        return withAnimations(animations, commits, tails);
    }

    /** {@code tails}: action -> s its clip keeps playing under the end-of-action fade (fade length = tail). */
    public GunDef withAnimations(Map<GunAction, List<Segment>> animations, Map<GunAction, Float> commits,
                                 Map<GunAction, Float> tails) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, guided, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel);
    }

    /** MW model unit (0.1 block) in the first-person player arm frame (0.9375). */
    public static final float MODEL_METRES_PER_UNIT = 0.09375F;

    /** Default end-of-action fade length, s; {@code tails} overrides per action. */
    public static final float DEFAULT_FADE_S = 0.15F;

    public float metresPerUnit() {
        return MODEL_METRES_PER_UNIT * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }

    public float railLengthMm(String id) {
        return SemanticMount.railLengthMm(semanticRig.interfaceById(id), metresPerUnit());
    }

    public int railNotches(String id) {
        return (int) Math.floor(railLengthMm(id) / Rail.PITCH_MM + 1e-4) + 1;
    }

    /** CHEEK -> CHEEK_END, mm; 0 without CHEEK_END. */
    public float cheekLengthMm() {
        if (semanticRig == null || !semanticRig.has(RigRole.CHEEK_END)) {
            return 0;
        }
        return at(RigRole.CHEEK).distance(at(RigRole.CHEEK_END)) * metresPerUnit() * 1000;
    }

    /** ADS eye positions CHEEK -> CHEEK_END, {@link Rail#PITCH_MM} apart; 1 => CHEEK only. */
    public int cheekNotches() {
        return (int) Math.floor(cheekLengthMm() / Rail.PITCH_MM + 1e-4) + 1;
    }

    /**
     * Face limit on gun rail {@code id}, mm from {@code rail_start}: its {@code eye}, else the frontmost of CHEEK /
     * CHEEK_END on the rail axis; null => unchecked (no cheek).
     */
    @Nullable
    public Float railEyeMm(String id) {
        Rail r = rails.get(id);
        if (r != null && r.eye() != null) {
            return r.eye();
        }
        if (semanticRig == null || !semanticRig.has(RigRole.CHEEK)) {
            return null;
        }
        SemanticInterface rail = semanticRig.interfaceById(id);
        Vector3f start = rail.require(RigRole.RAIL_START).referenceTransform().getTranslation(new Vector3f());
        Vector3f axis = rail.require(RigRole.RAIL_END).referenceTransform().getTranslation(new Vector3f()).sub(start)
                .normalize();
        float eye = at(RigRole.CHEEK).sub(start).dot(axis);
        if (semanticRig.has(RigRole.CHEEK_END)) {
            eye = Math.max(eye, at(RigRole.CHEEK_END).sub(start).dot(axis));
        }
        return eye * metresPerUnit() * 1000;
    }

    private Vector3f at(RigRole role) {
        return semanticRig.require(role).referenceTransform().getTranslation(new Vector3f());
    }

    public GunDef resolved(List<ResourceLocation> magazines, boolean coopReload) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, List.copyOf(magazines), guided, disposable, sprint, pose, semanticRig, layers,
                massProperties, operations, animationFamily, commits, tails, barrel);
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

    /** {@code hipOffset}: added to the hip pocket, view m; {@code hold}: null => by body length + stock. */
    public record Pose(Vector3fc hipOffset, @Nullable Hold hold) {
        public static final Pose NONE = new Pose(new org.joml.Vector3f(), null);
        /** Bound per axis, m. */
        public static final float HIP_OFFSET_MAX = 0.1F;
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
     * {@code magazineRender}: per accepted magazine, gun nodes hidden / shown while seated. {@code flashlight}:
     * integrated weapon light on the gun's {@code flashlight} frames.
     */
    public record Parts(@Nullable Camera camera, Map<String, Integer> roundNodes, Map<String, Integer> shellNodes,
                        Map<ResourceLocation, MagRender> magazineRender, @Nullable Laser laser,
                        @Nullable Flashlight flashlight) {
        public static final Parts NONE = new Parts(null, Map.of(), Map.of(), Map.of(), null, null);
    }

    /** {@code scale}: fraction of the node's rotation applied to the camera. */
    public record Camera(String node, float scale) {
    }

    public record MagRender(List<String> hide, List<String> show) {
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

    /**
     * {@code zeros}: m, ascending; {@code [0]} initial. {@code ladder}: round the irons' steps are calibrated for; zero
     * step tilts the weapon ({@link com.wf.mineassault.fire.Zeroing#ladder}).
     */
    public record Ads(float time, float zoom, List<Float> zeros, @Nullable ResourceLocation ladder) {
        public static final List<Float> DEFAULT_ZEROS = List.of(100F, 200F, 300F, 400F, 500F, 600F, 700F, 800F);
    }

    /**
     * Gameplay on the model rail interface of the same id. {@code eye}: ADS eye plane along the rail, mm from
     * {@code rail_start} (null: the picked cheek point; face limit {@link GunDef#railEyeMm}); {@code seat}: default fit
     * position, mm from {@code rail_start}.
     */
    public record Rail(@Nullable Float eye, @Nullable Float seat) {
        public static final float PITCH_MM = 10;
    }

    /** {@code rail} null: fixed slot at the parent's {@code mount_socket} interface keyed by the slot. */
    public record SlotDef(List<ResourceLocation> accepts, @Nullable ResourceLocation defaultAttachment,
                          Map<ResourceLocation, Placement> placement, @Nullable String rail) {
    }

    /** Parent nodes hidden / shown while this attachment is fitted. */
    public record Placement(List<String> hide, List<String> show) {
    }

    /** {@code clip == "*"}: every animation of the model on one timeline. */
    public record Segment(String clip, float start, float end, float speed, boolean reverse) {
        public Segment(String clip, float start, float end, float speed) {
            this(clip, start, end, speed, false);
        }

        /** segment[] playback length, s. */
        public static float seconds(List<Segment> segments) {
            float t = 0;
            for (Segment s : segments) {
                t += s.start() == s.end() ? 1 / s.speed() : Math.abs(s.end() - s.start()) / s.speed();
            }
            return t;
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
