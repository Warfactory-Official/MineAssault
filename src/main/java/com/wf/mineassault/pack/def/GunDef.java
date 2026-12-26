package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.barrel.api.BarrelSpec;
import com.wf.wflib.recoil.api.RecoilProfile;
import com.wf.wflib.recoil.api.RecoilResponse;
import com.wf.wflib.view.api.ArmLimits;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code magazines}: {@code feed.accepts} with tags expanded, pack order; empty for {@link Feed.Internal}.
 * {@code coopReload}: explicit, else belt feed or every accepted round explosive.
 * {@code poseSet}: third-person body animation set ({@code thirdPerson.animation}); null => {@code PoseSets.of} (hold / rig).
 * {@code flash}: muzzle effect preset at MUZZLE.
 * {@code crosshair}: pack override; null => derived from the round ({@code Crosshair.shape}).
 * {@code mechanics}: delivery, trigger, per-mode overrides, alt fire, one-hand, features. {@code disposable}: spent after
 * its last round, null = reloadable.
 * {@code sprint}: {@code animations.sprint} mask + clock.
 * {@code pose}: first-person corrections ({@code WeaponPose}).
 * {@code barrelMm}: as quoted (chamber not separated; revolver: barrel only); 0 = the load's reference barrel ({@code BarrelVelocity}).
 * {@code barrel}: heat / jam / wear model; {@code barrel.type} = quick-change family.
 * {@code cycle}: cyclic rate shaping around {@code rpm} ({@link Cycle}).
 * {@code maintenance}: part wear; resolved at load ({@link Maintenance#resolve}).
 */
public record GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                     int burst, float rpm, float velocityFactor, float damageFactor, float barrelMm, Spread spread,
                     Recoil recoil,
                     Ads ads, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                     Map<GunAction, List<Segment>> animations, Map<String, SoundSpec> sounds, float massKg,
                     boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                     Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                     Mechanics mechanics, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                     @Nullable SemanticRig semanticRig, Map<String, AnimationLayer> layers,
                     @Nullable MassProperties massProperties, List<GunOperation> operations,
                     @Nullable ResourceLocation animationFamily, Map<GunAction, Float> commits,
                     Map<GunAction, Float> tails, BarrelSpec barrel, Cycle cycle, Maintenance maintenance) {
    public GunDef {
        operations = List.copyOf(operations);
    }

    /** Unresolved upkeep ({@link Maintenance#NONE}): parser, tests. */
    public GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                  int burst, float rpm, float velocityFactor, float damageFactor, float barrelMm, Spread spread,
                  Recoil recoil,
                  Ads ads, List<String> hide, Map<String, Rail> rails, Map<Slot, SlotDef> slots,
                  Map<GunAction, List<Segment>> animations, Map<String, SoundSpec> sounds, float massKg,
                  boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash, Parts parts,
                  Effects effects, @Nullable Crosshair crosshair, List<ResourceLocation> magazines,
                  Mechanics mechanics, @Nullable Disposable disposable, Sprint sprint, Pose pose,
                  @Nullable SemanticRig semanticRig, Map<String, AnimationLayer> layers,
                  @Nullable MassProperties massProperties, List<GunOperation> operations,
                  @Nullable ResourceLocation animationFamily, Map<GunAction, Float> commits,
                  Map<GunAction, Float> tails, BarrelSpec barrel, Cycle cycle) {
        this(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread, recoil,
                ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts, effects,
                crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties, operations,
                animationFamily, commits, tails, barrel, cycle, Maintenance.NONE);
    }

    public GunDef withMaintenance(Maintenance m) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, m);
    }

    /**
     * Actions with an authored {@code commit}, s into their clip. Reloads, barrel changes: state applies there. Mag
     * check / inspect: ammo readout shown there, client only.
     */
    public static final Set<GunAction> COMMITS = EnumSet.of(GunAction.RELOAD_TACTICAL,
            GunAction.RELOAD_EMPTY, GunAction.RELOAD_QUICK, GunAction.MAG_IN_TACTICAL, GunAction.MAG_IN_EMPTY,
            GunAction.MAG_CHECK, GunAction.INSPECT, GunAction.INSPECT_EMPTY, GunAction.BARREL_CHANGE,
            GunAction.BARREL_ASSIST);

    public static final int MAX_ANIMATION_LAYERS = 8;
    /** Round keys one shot ack carries. */
    public static final int MAX_PELLETS = 256;

    public GunDef withSemanticRig(SemanticRig rig) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, rig, layers, massProperties, operations,
                animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withRecoil(Recoil r) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                r, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withMassProperties(@Nullable MassProperties properties) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, properties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withAnimationFamily(@Nullable ResourceLocation family) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, family, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withAnimations(Map<GunAction, List<Segment>> animations) {
        return withAnimations(animations, commits, tails);
    }

    /** {@code tails}: action -> s its clip keeps playing under the end-of-action fade (fade length = tail). */
    public GunDef withAnimations(Map<GunAction, List<Segment>> animations, Map<GunAction, Float> commits,
                                 Map<GunAction, Float> tails) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withCycle(Cycle cycle) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withMechanics(Mechanics m) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, m, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    public GunDef withSprint(Sprint sprint) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, barrelMm, spread,
                recoil, ads, hide, rails, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash, parts,
                effects, crosshair, magazines, mechanics, disposable, sprint, pose, semanticRig, layers, massProperties,
                operations, animationFamily, commits, tails, barrel, cycle, maintenance);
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

    /** MUZZLE -> BUTT (stockless: GRIP_RIGHT), m; 0 without a rig. */
    public float swayLeverM() {
        if (semanticRig == null || !semanticRig.has(RigRole.MUZZLE)) {
            return 0;
        }
        RigRole rear = semanticRig.has(RigRole.BUTT) ? RigRole.BUTT : RigRole.GRIP_RIGHT;
        return semanticRig.has(rear) ? at(RigRole.MUZZLE).distance(at(rear)) * metresPerUnit() : 0;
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
                effects, crosshair, List.copyOf(magazines), mechanics, disposable, sprint, pose, semanticRig, layers,
                massProperties, operations, animationFamily, commits, tails, barrel, cycle, maintenance);
    }

    /** Lock-on launcher ({@code delivery.type = guided}); null = none. */
    @Nullable
    public GuidedDef guided() {
        return mechanics.delivery() instanceof Mechanics.Delivery.Guided g ? g.def() : null;
    }

    /** Feed is a swappable energy cell / fluid canister ({@link Feed.Cell}). */
    public boolean cellFeed() {
        return feed instanceof Feed.Cell;
    }

    /**
     * {@code nodes} empty: sprint clip = base pose; else layer over the base on exactly these nodes, weight = sprint.
     * {@code move}: clip clock = horizontal blocks moved sprinting on ground, {@link #MOVE_S_PER_BLOCK} s per block
     * (MW {@code SPRINT_LOOP}).
     */
    public record Sprint(List<String> nodes, boolean move, boolean driven) {
        public static final Sprint BASE = new Sprint(List.of(), false, false);
        /** Family motion: masked to the nodes the bound clip drives, stride clock, carry replaced by the clip. */
        public static final Sprint FAMILY = new Sprint(List.of(), true, true);
        public static final float MOVE_S_PER_BLOCK = 0.2F;

        public Sprint(List<String> nodes, boolean move) {
            this(nodes, move, false);
        }

        public boolean masked() {
            return driven || !nodes.isEmpty();
        }
    }

    /**
     * {@code hipOffset}: added to the hip pocket, view m; {@code hold}: null => by body length + stock; {@code arms}:
     * first-person elbow / twist limits.
     */
    public record Pose(Vector3fc hipOffset, @Nullable Hold hold, ArmLimits arms) {
        public static final Pose NONE = new Pose(new Vector3f(), null, ArmLimits.DEFAULT);
        /** Bound per axis, m. */
        public static final float HIP_OFFSET_MAX = 0.1F;
    }

    /** Persistent animation motion activated by state independently of shot and reload operations. */
    public record AnimationLayer(@Nullable Segment enter, @Nullable Segment loop, @Nullable Segment exit,
                                 LayerActivation activation, LayerBlend blend, float fadeIn, float fadeOut) {
    }

    public enum LayerActivation implements Named {
        // TODO: Add deploy and heat activations when the matching client state is modeled.
        TRIGGER_HELD("trigger_held"),
        /** {@code loop} scrubbed by trigger readiness 0..1 (pull / charge fraction, spin); owner only. */
        TRIGGER_PROGRESS("trigger_progress"),
        /** Held alternate firing trigger; owner only. */
        ALT_TRIGGER_HELD("alt_trigger_held");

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
        PISTOL("pistol"), SHOULDER("shoulder"),
        /** Carried low by the right grip (minigun: top handle); ADS only through a fitted sight. */
        HIP("hip");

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
                        @Nullable Flashlight flashlight, Map<String, Jiggle> jiggle) {
        public static final Parts NONE = new Parts(null, Map.of(), Map.of(), Map.of(), null, null, Map.of());
    }

    /**
     * Loose part swinging about its node origin: tip (subtree mesh centre) = damped spring toward its animated place,
     * {@code hz} natural frequency, {@code damping} ratio, {@code limit} deg off it; {@code axis} (node-local, unit) =>
     * hinge, else free cone; {@code gravity} x g on the tip. {@code open}: a lid, loose only while opened off its
     * reference pose. {@code belt}: deg about {@code axis} a one-piece belt's fired links hold it open; swings only past that,
     * without them only past shut. 0 => not over the belt. {@code feed}: held by the loaded belt at its entry instead.
     */
    public record Jiggle(float hz, float damping, float limit, @Nullable Vector3fc axis, float gravity, boolean open, float belt, boolean feed) {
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

        record Internal(int capacity, List<ResourceLocation> calibres, boolean perRound, boolean cylinder) implements Feed {
        }

        /**
         * One swappable container item ({@code accepts}) holding units, spent {@code perShot} per round launched /
         * {@code perSecond} while a held delivery emits. {@code round}: what a round delivery launches.
         */
        sealed interface Cell extends Feed {
            Accepts accepts();

            long perShot();

            long perSecond();

            @Nullable
            ResourceLocation round();

            /** {@code inventory}: no reload; a dry cell is swapped for the best accepted item carried. */
            boolean inventory();

            /** Items of one stack a reload seats together; the source reads the stack as one cell. */
            int count();

            /** Shots cost nothing: no cell, never dry, no reload. */
            default boolean endless() {
                return perShot() == 0 && perSecond() == 0;
            }
        }

        /** Energy units, {@code EnergySources}. */
        record Energy(Accepts accepts, long perShot, long perSecond, @Nullable ResourceLocation round,
                      boolean inventory, int count) implements Cell {
        }

        /** Fluid mB of {@code fluids} (tag; null = any), {@code FluidSources}. */
        record Fluid(Accepts accepts, @Nullable ResourceLocation fluids, long perShot, long perSecond,
                     @Nullable ResourceLocation round, boolean inventory, int count) implements Cell {
        }
    }

    /** Exactly one of {@code tag}, {@code ids}. */
    public record Accepts(@Nullable ResourceLocation tag, List<ResourceLocation> ids) {
    }

    /**
     * Cyclic rate around {@link GunDef#rpm}. {@code modes}: rpm by fire mode, absent => {@code rpm}. {@code heat}: rate
     * fraction gained at the barrel's max temperature, linear from ambient (negative => slows). {@code load}: rate
     * fraction lost per 100 rounds on the feed (belt weight). {@code jitter}: per-shot uniform {@code +-} fraction.
     * {@code leadRpm} / {@code leadShots}: AUTO string's first {@code leadShots} at {@code leadRpm} (AN-94), 0 = none.
     */
    public record Cycle(Map<FireMode, Float> modes, float heat, float load, float jitter, float leadRpm, int leadShots) {
        public static final Cycle NONE = new Cycle(Map.of(), 0, 0, 0);

        public Cycle(Map<FireMode, Float> modes, float heat, float load, float jitter) {
            this(modes, heat, load, jitter, 0, 0);
        }
        /** Rate factor bounds after heat + load. */
        public static final float MIN_FACTOR = 0.25F, MAX_FACTOR = 4F;

        public Cycle {
            modes = Map.copyOf(modes);
        }
    }

    /** Degrees, cone half-angle. */
    public record Spread(float stand, float kneel, float prone, float move, float ads) {
    }

    /**
     * {@code physics}: facts {@code profile} + {@code visual} are built from at link
     * ({@link com.wf.mineassault.aim.RecoilPhysics}; parsed => {@link #UNLINKED}). {@code rested} / {@code bipod}:
     * camera + lead + drift factors by rest; {@code visual}: client viewmodel only.
     */
    public record Recoil(Physics physics, RecoilProfile profile, float ads, float kneel, float pronePitch,
                         float proneYaw, float rested, float bipod, Visual visual, Human human) {
        public static final float RESTED = 0.7F;
        public static final float BIPOD = 0.4F;
        public static final float KNEEL = 0.75F;
        public static final RecoilProfile UNLINKED = new RecoilProfile(
                List.of(new RecoilProfile.CurveKey(0, 0, 0)), List.of(new RecoilProfile.CurveKey(0, 0, 0)), 0, 0, 1, 1,
                RecoilProfile.Flip.NONE, List.of());

        public Recoil linked(Physics p, RecoilProfile built, Visual v) {
            return new Recoil(p, built, ads, kneel, pronePitch, proneYaw, rested, bipod, v, human);
        }
    }

    /**
     * {@code brace} null => {@code pose.hold}, else the rig ({@code butt} => shoulder, else pistol). {@code character}: recoil def (unit
     * shape / drift); null => physics only. {@code feel}: factor on the built climb. {@code visual}: authored override
     * of the built viewmodel kick. {@code refImpulse} N s / {@code refMassKg}: reference shot the profile is built for
     * (per-shot factor = J / refImpulse x sqrt(refMassKg / loaded mass)); 0 until linked.
     */
    public record Physics(Mechanism mechanism, Device device, @Nullable Brace brace, @Nullable ResourceLocation character,
                          float feel, float wander, @Nullable Visual visual, float refImpulse, float refMassKg) {
        public Physics reference(Brace resolved, float impulse, float massKg) {
            return new Physics(mechanism, device, resolved, character, feel, wander, visual, impulse, massKg);
        }
    }

    /** Operating system: shapes the force-time pulse ({@link com.wf.mineassault.aim.RecoilPhysics}). */
    public enum Mechanism implements Named {
        MANUAL("manual"), REVOLVER("revolver"), LONG_STROKE("long_stroke"), SHORT_STROKE("short_stroke"),
        DIRECT_GAS("direct_gas"), DELAYED("delayed"), BLOWBACK("blowback"), SHORT_RECOIL("short_recoil"),
        GAS_PISTOL("gas_pistol"), LONG_RECOIL("long_recoil"), BALANCED("balanced"), SHIFTED_PULSE("shifted_pulse"),
        RECOILLESS("recoilless");

        private final String key;

        Mechanism(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    /** Built-in muzzle device; a fitted one ({@link AttachmentDef#device}) replaces it. */
    public enum Device implements Named {
        BARE("bare"), FLASH_HIDER("flash_hider"), BOOSTER("booster"), SLANT_COMP("slant_comp"),
        AK74_BRAKE("ak74_brake"), BRAKE("brake"), BIG_BRAKE("big_brake"), SUPPRESSOR("suppressor");

        private final String key;

        Device(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Brace implements Named {
        SHOULDER("shoulder"), PISTOL("pistol"), MOUNTED("mounted");

        private final String key;

        Brace(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    /**
     * Shooter-side shaping. {@code fatigue}: factor {@code 1 + fatigue * f} unbraced. {@code firstExtra}: factor
     * {@code 1 + firstExtra * smoothstep(gap / firstSettle)} on the gap since the previous shot.
     */
    public record Human(float fatigue, float firstExtra, float firstSettle) {
        public static final Human DEFAULT = new Human(1, 0, 0.6F);
    }

    /** Gains per degree of peak climb. {@code shake}: camera roll deg, render only. */
    public record Visual(Kick kick, Roll roll, RecoilResponse shake) {
        public static final Visual DEFAULT = new Visual(
                new Kick(new RecoilResponse(0.02F, new RecoilResponse.Pulse(0.006F, 0.08F), 0.08F), 0.25F, 50),
                new Roll(new RecoilResponse(1.44F, new RecoilResponse.Spring(22, 0.35F), 4.8F), 0.4F),
                new RecoilResponse(0.8F, new RecoilResponse.Spring(125, 0.12F), 2));

        /**
         * Back m, pulse (TACZ shoot clips: back by 17 ms, held ~0.1 s); {@code rise} vertical share; {@code tilt}
         * viewmodel muzzle-up deg per m back (aim unchanged).
         */
        public record Kick(RecoilResponse back, float rise, float tilt) {
        }

        /** deg; per-shot weight {@code 1 +- jitter}. */
        public record Roll(RecoilResponse response, float jitter) {
        }
    }

    /**
     * {@code zeros}: m, ascending; {@code [0]} initial. {@code ladder}: round the irons' steps are calibrated for; zero
     * step tilts the weapon. {@code drum}: deg per zero step, empty = none; SIGHT_LEAF turned that far about its X
     * (aperture star / drum), {@code sight_rear} fixed beside it, slid onto the ladder line.
     */
    public record Ads(float time, float zoom, List<Float> zeros, @Nullable ResourceLocation ladder, List<Float> drum) {
        public static final List<Float> DEFAULT_ZEROS = List.of(100F, 200F, 300F, 400F, 500F, 600F, 700F, 800F);

        public Ads(float time, float zoom, List<Float> zeros, @Nullable ResourceLocation ladder) {
            this(time, zoom, zeros, ladder, List.of());
        }

        public Ads {
            drum = List.copyOf(drum);
        }
    }

    /**
     * Gameplay on the model rail interface of the same id. {@code eye}: ADS eye plane along the rail, mm from
     * {@code rail_start} (null: the picked cheek point; face limit {@link GunDef#railEyeMm}); {@code seat}: default fit
     * position, mm from {@code rail_start}.
     */
    public record Rail(@Nullable Float eye, @Nullable Float seat) {
        public static final float PITCH_MM = 10;
    }

    /**
     * {@code rail} null: fixed slot at the parent's {@code mount_socket} interface keyed by the slot. {@code excludes}:
     * sibling slots that must stay empty while this one is filled (shared space), either side declaring suffices.
     * {@code hide}: parent nodes hidden while anything is fitted (factory muzzle device).
     */
    public record SlotDef(List<ResourceLocation> accepts, @Nullable ResourceLocation defaultAttachment,
                          Map<ResourceLocation, Placement> placement, @Nullable String rail, List<Slot> excludes,
                          List<String> hide) {
        public SlotDef(List<ResourceLocation> accepts, @Nullable ResourceLocation defaultAttachment,
                       Map<ResourceLocation, Placement> placement, @Nullable String rail) {
            this(accepts, defaultAttachment, placement, rail, List.of(), List.of());
        }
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
        SEMI("semi"), AUTO("auto"), BURST("burst"), TOP("top"), DIRECT("direct");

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
