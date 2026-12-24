package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.pack.MotionResolver;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObserver.BeltHidden;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.belt.api.client.BeltRenderer;
import net.minecraft.client.Camera;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.texture.VariantUv;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.List;

/**
 * Belt links of one drawn belt-magazine gun by {@link Stage}; box mouth derived per gun x box (shared boxes seat at
 * different sockets). No box => hanging from the feed, routed by guides.
 * <p>
 * One-piece belt: fired links hang joined from {@code belt_exit}; its root follows the loaded belt off the tray
 * ({@code belt.held}) and the box out of its seat, so it leaves with them.
 */
final class BeltView {
    /**
     * {@code LOOSE}: box reload, or a belt clip before its {@code belt.held} => lead hangs out of the mouth; no box =>
     * not drawn (belt still in the pouch / already off). {@code HELD}: inside {@code belt.held} (from the source clip's
     * own belt, {@code motion.belt_held}) => lead taken from the mouth over {@link #GRAB_S} (no box: appears in the
     * hand), in the off-hand, onto the tray over the last {@link #LAY_S}; {@code FED}: feed -> mouth / free hang.
     * {@code UNLOAD} (belt leaves with the box): {@code FED} before {@code belt.held}, root dragged tray -> mouth
     * inside ({@code HELD}), {@code LOOSE} after; stowed box (scale 0) => not drawn. Boxless {@code beltRemove}
     * {@code LOOSE}: dropped from the hand ({@link #DROP_M} / {@link #DROP_S}), then not drawn.
     */
    enum Stage {LOOSE, HELD, FED}

    /** Free hang cap; loose lead out of a box's mouth. */
    private static final int HANG = 96, STUB = 4;
    /**
     * Authored {@link RigRole#BELT_MOUTH}: loose lead, links: just the end, the hand pulls the rest out; "gravity" on it this far (rad) about the mouth's Z from
     * its +Y => it always drapes over the box's -X side. World gravity FORBIDDEN: a lead leaving the box upward is a
     * pole on its end, flips sides as the gun rolls.
     */
    private static final int LEAD = 2;
    private static final float DRAPE = (float) Math.toRadians(150);
    private static final Vector3fc ORIGIN = new Vector3f(), UP = new Vector3f(0, 1, 0), CARTRIDGE = new Vector3f(0, 0, 1),
            PULL = new Vector3f(-(float) Math.sin(DRAPE), (float) Math.cos(DRAPE), 0).mul(9.81F);
    private static final Matrix4fc UNMOVED = new Matrix4f();
    /** Anchored: links drawn past the mouth along it, into the box (belt end otherwise visible at the opening). */
    private static final int TAIL = 4;
    /**
     * Mouth -> hand, hand -> tray blends, s. Cover angle / hand distance as triggers FORBIDDEN: vary per gun. Lay = source
     * lead on the tray (TACZ M249 1.6 -> 1.9 s); retargeted hand ends 45-55 mm off the tray => 0.1 s lay snapped.
     */
    private static final float GRAB_S = 0.1F, LAY_S = 0.3F;
    /** Boxless {@code beltRemove} past release: belt let go, root falls this far (m) over this long, then hidden. */
    private static final float DROP_M = 0.4F, DROP_S = 0.3F;
    /** Feed stroke / fire interval; pending advance cap, pitches. */
    private static final float STROKE = 0.5F, LAG = 2;
    /** Belt/stub count ramp-in after a stage/identity change (hand drapes it, not a snap to full length), s. */
    private static final float DRAG_S = 0.3F;
    private static final int OFF_HAND = 1;
    /** Box off its seat, m: empty tail's root starts / ends the move from the exit to the belt's own root. */
    private static final float PULL_FROM = 0.02F, PULL_TO = 0.12F;
    /** Mouth search: droop steps BEND -> 0. */
    private static final int DROOPS = 4;
    /**
     * Sim space = gun pose space; inertial frame (world axes, origin {@link #origin}) = T(cam - origin) * R(cam) *
     * modelview; gravity + clip through it.
     */
    private static final Matrix4f FRAME = new Matrix4f(), WORLD = new Matrix4f(), WORLD_INV = new Matrix4f(),
            BOX = new Matrix4f();
    private static final Vector3f FEED_AT = new Vector3f(), OUT = new Vector3f(), AXIS = new Vector3f(),
            END = new Vector3f(), INTO = new Vector3f(), G = new Vector3f(), HAND_AT = new Vector3f(),
            ROOT = new Vector3f(), ROOT_OUT = new Vector3f(), ROOT_AXIS = new Vector3f(), LO = new Vector3f(),
            HI = new Vector3f(), C = new Vector3f(), FEED_X = new Vector3f(), TAIL_Y = new Vector3f(),
            TAIL_AT = new Vector3f(), EXIT_AT = new Vector3f(), EXIT_OUT = new Vector3f(), EMPTY_ROOT = new Vector3f(),
            EMPTY_OUT = new Vector3f(), EMPTY_AXIS = new Vector3f(), SEAT_AT = new Vector3f();
    private static final float[] AABB = new float[6];
    private static final Matrix4f TAIL_POSE = new Matrix4f(), SEAT = new Matrix4f(), SEAT_INV = new Matrix4f();
    private static final List<Vector3f> EXIT_GUIDE = new ArrayList<>();
    private static final Vector3f EXIT_VIA = new Vector3f();
    private static final List<Vector3f> GUIDES = new ArrayList<>(), GUIDE_POOL = new ArrayList<>();

    private Vec3 origin = Vec3.ZERO;
    @Nullable
    private BeltChain chain;
    /** Fired links of a one-piece belt. */
    @Nullable
    private BeltChain empty;
    private boolean exiting;
    /** Off arm drawn with the gun, {@code m}'s space; no elbow => none known. */
    private final Vector3f armElbow = new Vector3f(), armWrist = new Vector3f();
    private boolean armKnown;
    /** Shared: first and third person draw one gun through different views. */
    private static final BeltSpent SPENT = new BeltSpent();
    /** Loose lead of an authored mouth, mouth space; {@link #strand}: it on its way to the tray. */
    @Nullable
    private BeltChain lead;
    private final BeltStrand strand = new BeltStrand();
    @Nullable
    private MagazineDef mag;
    private float at, shift, resetAt;
    private int rounds;
    private Stage stage = Stage.FED;
    /** Derived mouth of {@link #mouthRig} x {@link #mouthMag}, box model space. */
    @Nullable
    private GunRig mouthRig;
    @Nullable
    private MagRig mouthMag;
    private final Vector3f mouthAt = new Vector3f(), mouthInto = new Vector3f();

    /** Forearm the fired belt falls over; before each {@link #draw}. */
    void arm(Matrix4fc pose, Vector3fc elbow, Vector3fc wrist) {
        pose.transformPosition(elbow, armElbow);
        pose.transformPosition(wrist, armWrist);
        armKnown = true;
    }

    /** Last draw: fired links hang from the gun's exit. */
    boolean leaving() {
        return empty != null && exiting;
    }

    /** Last draw: loaded belt lies in the feed and reaches past {@code reach} m from it. */
    boolean entered(float reach) {
        return chain != null && stage == Stage.FED && chain.links() > 0
                && chain.position(chain.links() - 1).distance(chain.position(0)) > reach;
    }

    @Nullable
    BeltChain chain() {
        return chain;
    }

    /**
     * {@code m}: gun pose; {@code magPose}: {@code magRig} -> gun model space; {@code action}, {@code clip},
     * {@code clipTime}: animator sample's;
     * {@code clip}: free hang cut (clip space), null => none; {@code floor}: free hang ends above this world y, NaN =>
     * none; {@code debug} => {@link ViewObservers} fed.
     */
    void draw(@Nullable MagazineDef mag, GunRig rig, @Nullable MagRig magRig, Matrix4fc magPose, Matrix4fc m, int rounds,
              float rpm, long serial, @Nullable GunAction action, @Nullable String clipKey, float clipTime, Camera cam, float now,
              int light, @Nullable Matrix4fc clip,
              double floor, DirectPass pass, boolean debug) {
        MagazineDef.Belt b = mag == null ? null : mag.belt();
        int feed = rig.roleSlot(RigRole.BELT_FEED);
        int exit = rig.roleSlot(RigRole.BELT_EXIT);
        int fired = 0;
        if (b == null) SPENT.forget(serial);
        else fired = SPENT.fired(serial, mag.id(), rounds, action != null && GunAnimator.reloading(action));
        GemRenderGltfModel link = b == null || feed < 0 || rounds == 0 ? null : GunModels.model(b.link());
        // asked before the first shot: a disintegrating gun's link must be built when it is shed
        GemRenderGltfModel bare = b == null ? null : GunModels.model(b.empty());
        GemRenderGltfModel loose = feed < 0 || exit < 0 || fired == 0 || b == null || b.disintegrating() ? null : bare;
        if (link == null && loose == null) {
            if (debug) {
                ViewObservers.get().beltHidden(mag == null ? BeltHidden.NO_MAG : b == null ? BeltHidden.NOT_BELT
                                : feed < 0 ? BeltHidden.NO_FEED_NODE : rounds == 0 ? BeltHidden.EMPTY
                                : BeltHidden.NO_LINK_MODEL, rig.def.id(), mag == null ? null : mag.id(),
                        b == null ? null : b.link(), rounds);
            }
            chain = null;
            empty = null;
            return;
        }
        boolean boxed = magRig != null;
        if (boxed && magPose.getScale(C).x < 1e-6F) {
            if (debug) {
                ViewObservers.get().beltHidden(BeltHidden.STOWED, rig.def.id(), mag.id(), b.link(), rounds);
            }
            chain = null;
            empty = null;
            return;
        }
        FRAME.set(m).mul(rig.palette[feed]);
        FRAME.getTranslation(FEED_AT);
        FRAME.getColumn(0, OUT).normalize();
        FRAME.getColumn(2, AXIS).normalize();
        m.transformPosition(rig.playerArmHandModel(OFF_HAND), HAND_AT);
        MotionDef motion = MotionResolver.byClipKey(MineAssault.content(), clipKey);
        boolean drawn = motion != null && motion.beltDrawn() != null && clipTime < motion.beltDrawn().to();
        MotionDef.Held held = motion == null ? null : drawn ? motion.beltDrawn() : motion.beltHeld();
        // belt.drawn => the old belt has its own window, belt.held lays the new one
        boolean lift = drawn || action == GunAction.UNLOAD
                || action == GunAction.RELOAD_TACTICAL && (motion == null || motion.beltDrawn() == null);
        Stage stage = action == null ? Stage.FED
                : held != null ? clipTime < held.from() ? lift ? Stage.FED : Stage.LOOSE
                : clipTime < held.to() ? Stage.HELD : lift ? Stage.LOOSE : Stage.FED
                : boxed && GunAnimator.reloading(action) && action != GunAction.CHARGE ? Stage.LOOSE : Stage.FED;
        float drop = action == GunAction.BELT_REMOVE && !boxed && held != null ? held.from() - clipTime : -1;
        if (!boxed && stage == Stage.LOOSE && !(drop >= 0 && drop < DROP_S)) {
            if (debug) {
                ViewObservers.get().beltHidden(BeltHidden.NOT_HELD, rig.def.id(), mag.id(), b.link(), rounds);
            }
            chain = null;
            empty = null;
            return;
        }
        if (boxed) mouth(rig, magRig, mag.metresPerUnit(), magPose, m, b.pitch());
        boolean authored = boxed && magRig.beltMouth != null;
        // HELD <-> FED: same belt carried on (beltRemove reverses beltFeed)
        if (authored && (lead == null || this.mag != mag)) lead = new BeltChain(b.pitch());
        if (chain == null && empty == null || this.mag != mag || stage != this.stage && this.stage != Stage.HELD
                && !(this.stage == Stage.FED && stage == Stage.HELD) || now < at
                || debug && ViewObservers.get().beltResetPending()) {
            chain = null;
            if (this.mag != mag || now < at) empty = null;
            origin = cam.getPosition();
            this.mag = mag;
            at = now;
            resetAt = now;
            shift = 0;
            this.rounds = rounds;
        }
        if (link == null) {
            chain = null;
        } else if (chain == null) {
            chain = new BeltChain(b.pitch());
            if (debug) {
                ViewObservers.get().beltChain(chain);
            }
        }
        this.stage = stage;
        float dt = now - at;
        boolean fed = stage == Stage.FED;
        shift = rounds < this.rounds && fed ? Math.min(shift + this.rounds - rounds, LAG)
                : rounds > this.rounds ? 0 : Math.max(shift - dt * rpm / (60 * STROKE), 0);
        this.rounds = rounds;
        Vec3 c = cam.getPosition();
        WORLD.translation((float) (c.x - origin.x), (float) (c.y - origin.y), (float) (c.z - origin.z))
                .rotate(cam.rotation()).mul(RenderSystem.getModelViewMatrix());
        WORLD.invertAffine(WORLD_INV).transformDirection(G.set(0, -9.81F, 0));
        GUIDES.clear();
        if (authored) {
            BOX.set(m).mul(magPose).mul(magRig.beltMouth).normalize3x3();
        }
        switch (authored ? Stage.FED : stage) { // authored: fed belt solved under the strand, carried on when laid
            case FED -> {
                ROOT.set(FEED_AT);
                ROOT_OUT.set(OUT);
                ROOT_AXIS.set(AXIS);
                // box: guides >= half a pitch before the mouth plane; later ones route the box-less hang (M60: 90 mm
                // below); nearer => end segment < a pitch, belt short of the mouth (M249 guide 3 mm over it)
                for (int i = 0; i < rig.beltGuides.length; i++) {
                    if (GUIDE_POOL.size() == i) GUIDE_POOL.add(new Vector3f());
                    Vector3f g = FRAME.set(m).mul(rig.palette[rig.beltGuides[i]]).getTranslation(GUIDE_POOL.get(i));
                    if (boxed && C.set(g).sub(END).dot(INTO) > -b.pitch() / 2) break;
                    GUIDES.add(g);
                }
            }
            case LOOSE -> {
                if (boxed) {
                    ROOT.set(END);
                    ROOT_OUT.set(INTO).negate();
                } else {
                    ROOT_OUT.set(G).normalize();
                    ROOT.set(HAND_AT).fma(DROP_M * smooth(drop / DROP_S), ROOT_OUT);
                }
            }
            case HELD -> {
                float g = smooth((clipTime - held.from()) / GRAB_S), u = smooth((clipTime - held.to()) / LAY_S + 1);
                if (lift) {
                    float d = smooth((clipTime - held.from()) / (held.to() - held.from()));
                    ROOT.set(FEED_AT).lerp(END, d);
                    ROOT_OUT.set(INTO).negate().lerp(OUT, 1 - d).normalize();
                } else if (boxed) {
                    ROOT.set(END).lerp(HAND_AT, g).lerp(FEED_AT, u);
                    ROOT_OUT.set(END).sub(ROOT).normalize().lerp(OUT, u).normalize();
                } else {
                    ROOT.set(HAND_AT).lerp(FEED_AT, u);
                    ROOT_OUT.set(OUT);
                }
            }
        }
        if (stage != Stage.FED && !authored) ROOT_AXIS.set(AXIS).fma(-AXIS.dot(ROOT_OUT), ROOT_OUT).normalize();
        at = now;
        if (loose == null) {
            empty = null;
        } else {
            float pulled = boxed ? smooth((leftSeat(rig, magRig, mag.metresPerUnit(), magPose) - PULL_FROM)
                    / (PULL_TO - PULL_FROM)) : 0;
            float lifted = held == null || stage == Stage.FED ? 0
                    : lift ? stage == Stage.LOOSE ? 1 : smooth((clipTime - held.from()) / (held.to() - held.from()))
                    : boxed ? 0 : stage == Stage.LOOSE ? 1 : 1 - smooth((clipTime - held.to()) / LAY_S + 1);
            exiting = Math.max(lifted, pulled) < 0.5F;
            drawEmpty(loose, b, rig, m, exit, fired, Math.max(lifted, pulled), pulled, dt, light, clip, floor, pass);
        }
        if (link != null) {
            drawLoaded(link, b, rig, mag, held, lift, clipTime, authored, fed, boxed, rounds, dt, now, light, clip, floor, pass, debug);
        }
    }

    private void drawLoaded(GemRenderGltfModel link, MagazineDef.Belt b, GunRig rig, MagazineDef mag,
                            @Nullable MotionDef.Held held, boolean lift, float clipTime, boolean authored, boolean fed,
                            boolean boxed, int rounds, float dt, float now, int light, @Nullable Matrix4fc clip,
                            double floor, DirectPass pass, boolean debug) {
        boolean draped = authored && stage == Stage.LOOSE, stranded = authored && !fed;
        int tail = authored ? 1 : TAIL; // authored mouth = the opening itself, box may be shallow under it (MK108 drum)
        double above = WORLD.transformPosition(C.set(ROOT)).y + origin.y - floor;
        int hang = Double.isNaN(floor) ? HANG : Math.clamp((long) (above / b.pitch()), 0, HANG);
        boolean anchored = boxed && stage != Stage.LOOSE;
        // anchored ramp FORBIDDEN: short count => free hang, kept as a hook into the mouth for seconds (fresh 3P PKM)
        float rampT = anchored ? 1 : Math.min(1F, (now - resetAt) / DRAG_S);
        int count = Math.min(rounds, Math.round((!boxed ? hang : stage == Stage.LOOSE && !authored ? STUB : rounds) * rampT));
        if (!draped) chain.update(ROOT, ROOT_OUT, ROOT_AXIS, GUIDES, anchored ? END : null, anchored ? INTO : null, count,
                G, WORLD, dt);
        if (stranded) {
            drape(lead, Math.min(LEAD, rounds), dt);
            float g = 0, taut = 0, u = 0;
            if (!draped && lift) u = 1 - smooth((clipTime - held.from()) / (held.to() - held.from()));
            else if (!draped) {
                g = smooth((clipTime - held.from()) / GRAB_S);
                taut = smooth((clipTime - held.from()) / Math.max(held.to() - held.from() - LAY_S, GRAB_S));
                u = smooth((clipTime - held.to()) / LAY_S + 1);
            }
            strand.lay(lead, BOX, INTO, HAND_AT, g, taut, chain, OUT, u);
            int n = Math.min(strand.links() + tail, rounds);
            for (int k = 0; k < n; k++) DirectRenderer.submit(link, null, 0, strand.link(k, TAIL_POSE), light,
                    OverlayTexture.NO_OVERLAY, ViewObservers.get().tint(ViewObserver.Part.BELT), pass, VariantUv.NONE,
                    TextureSlots.NONE, DrawLook.BODY);
            if (debug) {
                ViewObservers.get().beltDrawn(draped ? lead : chain, rig.def.id(), mag.id(), b.link(), false, anchored,
                        boxed, rounds, count, 0, n, ROOT, null, HAND_AT, rig.playerArmMotionTargetSlot(OFF_HAND) >= 0,
                        ROOT_OUT, ROOT_AXIS, GUIDES, anchored ? END : null, anchored ? INTO : null);
            }
            return;
        }
        int submitted = BeltRenderer.submit(link, chain, chain.links(), fed ? shift : 0, FRAME.identity(),
                anchored ? null : clip, light, OverlayTexture.NO_OVERLAY, ViewObservers.get().tint(ViewObserver.Part.BELT), pass);
        int last = chain.links() - 1;
        if (anchored && last >= 0) {
            // along INTO, not the last link's heading: unconverged chain => tail out through the box wall
            Vector3f z = chain.link(last, TAIL_POSE).getColumn(2, C).fma(-C.dot(INTO), INTO).normalize(),
                    y = z.cross(INTO, TAIL_Y);
            TAIL_POSE.set(INTO.x, INTO.y, INTO.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, 0, 0, 0, 1);
            for (int k = 1, n = Math.min(tail, rounds - last - 1); k <= n; k++) {
                TAIL_POSE.setTranslation(TAIL_AT.set(INTO).mul(b.pitch() * (k + (fed ? shift : 0)))
                        .add(chain.position(last)));
                DirectRenderer.submit(link, null, 0, TAIL_POSE, light, OverlayTexture.NO_OVERLAY,
                        ViewObservers.get().tint(ViewObserver.Part.BELT), pass, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY);
            }
        }
        if (debug) {
            ViewObservers.get().beltDrawn(chain, rig.def.id(), mag.id(), b.link(), fed, anchored, boxed, rounds, count,
                    shift, submitted, ROOT, anchored ? null : clip, HAND_AT, rig.playerArmMotionTargetSlot(OFF_HAND) >= 0,
                    ROOT_OUT, ROOT_AXIS, GUIDES, anchored ? END : null, anchored ? INTO : null);
        }
    }

    /**
     * Fired links of a one-piece belt: from the exit ({@code k = 0}) to the loaded belt's {@link #ROOT} ({@code 1}), in
     * between routed back over the exit until the box is {@code pulled} away.
     */
    private void drawEmpty(GemRenderGltfModel link, MagazineDef.Belt b, GunRig rig, Matrix4fc m, int exit, int fired,
                           float k, float pulled, float dt, int light, @Nullable Matrix4fc clip, double floor,
                           DirectPass pass) {
        FRAME.set(m).mul(rig.palette[exit]);
        FRAME.getTranslation(EXIT_AT);
        FRAME.getColumn(0, EXIT_OUT).normalize();
        FRAME.getColumn(2, EMPTY_AXIS).normalize();
        EMPTY_ROOT.set(EXIT_AT).lerp(ROOT, k);
        Vector3f via = EXIT_VIA.set(EXIT_AT).lerp(EMPTY_ROOT, pulled);
        boolean routed = via.distance(EMPTY_ROOT) > b.pitch();
        if (routed) EMPTY_OUT.set(via).sub(EMPTY_ROOT).normalize();
        else EMPTY_OUT.set(EXIT_OUT).lerp(C.set(G).normalize(), k).normalize();
        EMPTY_AXIS.fma(-EMPTY_AXIS.dot(EMPTY_OUT), EMPTY_OUT).normalize();
        double above = WORLD.transformPosition(C.set(EMPTY_ROOT)).y + origin.y - floor;
        int count = emptyLinks(fired, above, b.pitch());
        if (routed) route(EXIT_GUIDE, EMPTY_ROOT, via, count);
        else if (exiting) BeltDrape.over(armKnown ? armElbow : null, armWrist, EMPTY_ROOT, EMPTY_OUT, C.set(G).normalize().negate(), EXIT_GUIDE);
        else EXIT_GUIDE.clear();
        if (empty == null) empty = new BeltChain(b.pitch());
        empty.update(EMPTY_ROOT, EMPTY_OUT, EMPTY_AXIS, EXIT_GUIDE, null, null, count, G, WORLD, dt);
        // advance: the new link leaves the port
        BeltRenderer.submit(link, empty, empty.links(), -shift, FRAME.identity(), clip, light,
                OverlayTexture.NO_OVERLAY, ViewObservers.get().tint(ViewObserver.Part.BELT), pass);
    }

    /**
     * {@code from -> to} as guides for a chain of {@code count}. One guide per 12 links: wflib sizes its link stations by
     * the guide count and overruns them on fewer. TODO drop once a wflib sizing stations by {@code count} is pinned
     */
    static void route(List<Vector3f> guides, Vector3fc from, Vector3fc to, int count) {
        int n = count / 12 + 1;
        guides.clear();
        for (int i = 1; i <= n; i++) guides.add(new Vector3f(from).lerp(to, i / (float) n));
    }

    /** {@code above}: root height over the floor, m; NaN => no floor. */
    static int emptyLinks(int fired, double above, float pitch) {
        int hang = Double.isNaN(above) ? HANG : Math.clamp((long) (above / pitch), 0, HANG);
        return Math.min(fired, hang);
    }

    /** Box origin's distance from its seat on the gun, m. */
    private static float leftSeat(GunRig rig, MagRig magRig, float magMetres, Matrix4fc magPose) {
        int root = rig.roleSlot(RigRole.ROOT);
        SemanticMount.seat(rig.reference[rig.roleSlot(RigRole.MAG_SOCKET)], magRig.mountFrame(),
                rig.def.metresPerUnit(), magMetres, SEAT);
        SEAT.mulLocal(rig.reference[root].invertAffine(SEAT_INV)).mulLocal(rig.palette[root]);
        return SEAT.getTranslation(SEAT_AT).distance(magPose.getTranslation(C)) * rig.def.metresPerUnit();
    }

    private static float smooth(float x) {
        float t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /**
     * {@link #END} / {@link #INTO} (sim space): box's {@link RigRole#BELT_MOUTH}, else derived once per gun x box at the
     * reference seat ({@link #mouth(Vector3fc, Vector3fc, Vector3fc, Vector3fc, float, Vector3f, Vector3f)}) and carried
     * by the box. Per-frame derivation FORBIDDEN: whole-pitch hang hits flip between links as the box moves (M60
     * beltFeed: mouth hopped 27 mm, 5 <-> 6 links).
     */
    private void mouth(GunRig rig, MagRig magRig, float magMetres, Matrix4fc magPose, Matrix4fc m, float pitch) {
        if (magRig.beltMouth != null) {
            opening(BOX.set(magPose).mul(magRig.beltMouth), END, INTO);
            m.transformPosition(END);
            m.transformDirection(INTO).normalize();
            return;
        }
        if (mouthRig != rig || mouthMag != magRig) {
            Matrix4f seat = SemanticMount.seat(rig.reference[rig.roleSlot(RigRole.MAG_SOCKET)], magRig.mountFrame(),
                    rig.def.metresPerUnit(), magMetres, new Matrix4f());
            var bounds = magRig.model.bounds();
            LO.set(Float.POSITIVE_INFINITY);
            HI.set(Float.NEGATIVE_INFINITY);
            for (int i = 0; i < bounds.size(); i++) {
                bounds.box(i, AABB);
                BOX.set(seat).mul(magRig.palette[bounds.slot(i)]);
                for (int k = 0; k < 8; k++) {
                    BOX.transformPosition(C.set(AABB[(k & 1) * 3], AABB[1 + (k >> 1 & 1) * 3], AABB[2 + (k >> 2 & 1) * 3]));
                    LO.min(C);
                    HI.max(C);
                }
            }
            Matrix4f feed = rig.reference[rig.roleSlot(RigRole.BELT_FEED)];
            mouth(feed.getTranslation(C), feed.getColumn(0, FEED_X).normalize(), LO, HI,
                    pitch / rig.def.metresPerUnit(), END, INTO);
            seat.invertAffine();
            seat.transformPosition(mouthAt.set(END));
            seat.transformDirection(mouthInto.set(INTO));
            mouthRig = rig;
            mouthMag = magRig;
        }
        BOX.set(m).mul(magPose);
        BOX.transformPosition(END.set(mouthAt));
        BOX.transformDirection(INTO.set(mouthInto)).normalize();
    }

    /** Loose lead solved mouth-local: however the box moves, none of it reaches the solver. */
    static void drape(BeltChain chain, int count, float dt) {
        chain.update(ORIGIN, UP, CARTRIDGE, List.of(), null, null, count, PULL, UNMOVED, dt);
    }

    /** Seated {@link RigRole#BELT_MOUTH} frame -> {@code end} = origin, {@code into} = -Y. */
    static void opening(Matrix4fc mouth, Vector3f end, Vector3f into) {
        mouth.getTranslation(end);
        mouth.getColumn(1, into).negate().normalize();
    }

    /**
     * Gun model space: belt hangs from the tray (link 1 {@link BeltChain#TRAY}, then {@link BeltChain#BEND} per joint
     * toward -Y, one {@code pitch} per link); first link point inside the box bounds {@code lo} / {@code hi} =
     * {@code end}, {@code into} = its direction. Hang under a box beside the tray => less droop, down to straight
     * (short span held taut). Whole links from the feed => reachable; up to one pitch inside the box
     * (hidden). Hang misses the box => the bounds point nearest the feed, {@code into} toward the box centre: unreachable
     * shape, belt gate flags it. Fixed rules FORBIDDEN: point under the feed => hook back; fixed tangent => hump over
     * shallow boxes; fractional span => end gap.
     */
    static void mouth(Vector3fc feed, Vector3fc out, Vector3fc lo, Vector3fc hi, float pitch, Vector3f end,
                      Vector3f into) {
        for (int droop = DROOPS; droop >= 0; droop--) {
            float px = feed.x(), py = feed.y(), pz = feed.z(), dx = out.x(), dy = out.y(), dz = out.z();
            for (int k = 0; k < HANG && py >= lo.y(); k++) {
                float h = (float) Math.hypot(dx, dz), down = (float) Math.atan2(-dy, h);
                down = Math.min(down + (k == 0 ? BeltChain.TRAY : BeltChain.BEND * droop / DROOPS), (float) Math.PI / 2);
                float sx = h > 1e-5F ? dx / h : 0, sz = h > 1e-5F ? dz / h : 0, nh = (float) Math.cos(down);
                dx = sx * nh;
                dy = -(float) Math.sin(down);
                dz = sz * nh;
                px += dx * pitch;
                py += dy * pitch;
                pz += dz * pitch;
                if (px >= lo.x() && px <= hi.x() && py >= lo.y() && py <= hi.y() && pz >= lo.z() && pz <= hi.z()) {
                    end.set(px, py, pz);
                    into.set(dx, dy, dz).normalize();
                    return;
                }
            }
        }
        end.set(Math.clamp(feed.x(), lo.x(), hi.x()), Math.clamp(feed.y(), lo.y(), hi.y()),
                Math.clamp(feed.z(), lo.z(), hi.z()));
        into.set(lo).add(hi).mul(0.5F).sub(end);
        if (into.lengthSquared() < 1e-12F) into.set(0, -1, 0);
        into.normalize();
    }
}
