package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.pack.MotionResolver;
import com.wf.mineassault.MineAssault;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.client.Camera;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.List;
import java.util.function.Supplier;

/**
 * Everything a gun draw shows besides the gun mesh, assembled once per (sample, {@link GunState}, rig): seated /
 * incoming / dropping magazine, fed + held rounds, belt, underbarrel. Shared by first and third person; they differ
 * only in {@link Feed}. One instance per drawn gun (underbarrel rig cache is per instance).
 * Order: {@link #assemble} -> rig mirror -> {@link #seat} -> {@link #poseUnder} -> draw*.
 */
final class GunDrawState {
    interface Rounds {
        /** Round loaded into {@code weapon}'s internal feed next; null => none. */
        @Nullable
        ResourceLocation next(GunDef weapon, GunState state);
    }

    /**
     * {@code incoming}: queried only while a reload runs or {@code swapPending}. {@code unloadPending}: seated mag
     * predicted gone (first person). {@code dropAtSwap}: dropping mag also shown while {@code swapPending} (third
     * person). {@code shooter}: entity id of the holder (its fired cases); -1 none.
     */
    record Feed(Supplier<MagIncoming> incoming, boolean unloadPending, boolean swapPending, boolean dropAtSwap,
                Rounds rounds, int shooter) {
        Feed(Supplier<MagIncoming> incoming, boolean unloadPending, boolean swapPending, boolean dropAtSwap,
             Rounds rounds) {
            this(incoming, unloadPending, swapPending, dropAtSwap, rounds, -1);
        }
    }

    private static final Vector3f SCALE = new Vector3f();
    private static final Matrix4f MOUNT_INV = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();
    private static final Matrix4f UNDER_FRAME = new Matrix4f();

    @Nullable
    private MagRef mag;
    @Nullable
    private MagDraw md;
    @Nullable
    private MagRig magRig;
    @Nullable
    private MagRig dropRig;
    private int dropSlot;
    @Nullable
    private boolean[] held;
    /** Round drawn at the held seat. */
    @Nullable
    private ResourceLocation carried;
    private final GunRig.Drawn drawn = new GunRig.Drawn();
    private static final long EPOCH = System.nanoTime();
    private final FeedLead lead = new FeedLead();
    private final ChamberView chamber = new ChamberView();
    @Nullable
    private ChamberView.Shown chambered;
    /** {@link #chambered}'s case length, ride to the ejection point and action opening (unmirrored pose), m. */
    private float caseLength, ejectAt, opening;
    private int rounds;
    @Nullable
    private GunAction action;
    @Nullable
    private String clip;
    private float clipTime;
    private final Matrix4f magPose = new Matrix4f();
    private final Matrix4f dropPose = new Matrix4f();

    @Nullable
    private UnderbarrelRig underRig;
    @Nullable
    private List<Slot> underPath;
    private Matrix4f[] underPalette;
    @Nullable
    private ResourceLocation underRound;
    private final Matrix4f underHeld = new Matrix4f();
    private float underUnit;
    private static final Matrix4f CHAMBER = new Matrix4f();
    /** Internal rounds when the running load began; -1 none. */
    private int loadBase = -1;

    /** HELD_ROUND carries the incoming round itself => only fed ones counted, else +1. */
    static int shownRounds(int rounds, boolean incomingRound, boolean heldRoundNode) {
        return rounds + (incomingRound && !heldRoundNode ? 1 : 0);
    }

    /** Spent cases drawn behind the live rounds of a cylinder: none from {@code ejectDelay} into a load / unload on. */
    static int cases(GunDef def, GunState s, @Nullable GunAction a, float elapsed) {
        boolean dumped = a == GunAction.LOAD_LOOP || a == GunAction.LOAD_END
                || (a == GunAction.LOAD_START || a == GunAction.UNLOAD) && elapsed >= def.effects().ejectDelay();
        return GunLogic.cylinder(def) && !dumped ? s.spent() : 0;
    }

    /** Cylinder unload past the eject stroke: the live rounds left too ({@code byHand}: the clip takes them out). */
    static boolean unloaded(GunDef def, @Nullable GunAction a, float elapsed, boolean byHand) {
        return GunLogic.cylinder(def) && a == GunAction.UNLOAD && !byHand && elapsed >= def.effects().ejectDelay();
    }

    /**
     * A cylinder load / unload has something for the extractor to push out: spent cases; unloading, the live rounds too
     * unless {@code byHand} (the clip takes them out). A top-up has nothing.
     */
    static boolean ejects(GunDef def, GunState s, @Nullable GunAction a, boolean byHand) {
        return GunLogic.cylinder(def) && (a == GunAction.LOAD_START || a == GunAction.UNLOAD)
                && (s.spent() > 0 || a == GunAction.UNLOAD && !byHand && !s.internal().isEmpty());
    }

    /**
     * Round the hand shows while {@code a} moves one. Loading: {@code incoming}. Else, unloading or {@code inMetres} (a
     * WFLib cartridge): an inspect takes the chambered one out; unloading / none chambered => the feed's top, else
     * {@code next}.
     */
    @Nullable
    static ResourceLocation carried(GunState s, @Nullable GunAction a, @Nullable ResourceLocation incoming,
                                    boolean inMetres, Supplier<ResourceLocation> next) {
        if (incoming != null) return incoming;
        boolean unload = a == GunAction.UNLOAD;
        if (!inMetres && !unload) return null;
        if (!unload && s.chamber().isPresent()) return s.chamber().get();
        MagContents in = s.internal();
        return !in.isEmpty() ? in.at(in.total() - 1) : next.get();
    }

    /** Internal load playing with room left => the incoming round shown. */
    static boolean loading(boolean magSeated, int rounds, int capacity, @Nullable GunAction a) {
        return !magSeated && rounds < capacity && (a == GunAction.LOAD_START || a == GunAction.LOAD_START_EMPTY
                || a == GunAction.LOAD_LOOP);
    }

    /** Seated magazine leaves while the incoming one shows. */
    static boolean dropping(boolean reloading, boolean swapping, boolean dropAtSwap, boolean magSeated,
                            boolean hasIncoming, boolean hasSlot, boolean hasChannel) {
        return (reloading || dropAtSwap && swapping) && magSeated && hasIncoming && hasSlot && hasChannel;
    }

    /**
     * Pure magazine / round decisions. {@code mag}: seated after unload prediction. {@code drop}: seated mag drawn
     * leaving. {@code shownMag}: {@code md} drawn as own model at MAG_SOCKET. {@code shown}: rounds on the gun's own
     * round nodes. {@code next}: round a breech stroke chambers ({@link #next}).
     */
    record Plan(@Nullable MagRef mag, boolean drop, @Nullable MagDraw md, boolean shownMag, int rounds, int capacity,
                @Nullable ResourceLocation incomingRound, int shown, @Nullable ResourceLocation next) {
    }

    /**
     * Top of the feed a breech stroke chambers from. A swap's magazine shows ({@code shownIncoming}), or nothing is fed
     * and one is coming ({@code incoming}): its top; the server seats it only after the stroke.
     */
    @Nullable
    static ResourceLocation next(@Nullable MagContents feed, boolean shownIncoming, @Nullable MagIncoming incoming) {
        boolean fed = feed != null && !feed.isEmpty();
        return incoming != null && (shownIncoming || !fed) ? incoming.top() : fed ? feed.top() : null;
    }

    static Plan plan(GunDef def, GunState s, @Nullable GunAction action, Feed feed, boolean dropSlot,
                     boolean dropChannel, boolean heldRoundNode) {
        return plan(def, s, action, feed, dropSlot, dropChannel, heldRoundNode, 0, false);
    }

    /**
     * {@code seated}: internal rounds the running load has put in, shown before the server's count catches up.
     * {@code swapped}: past the clip's {@link MotionDef#swap}.
     */
    static Plan plan(GunDef def, GunState s, @Nullable GunAction action, Feed feed, boolean dropSlot,
                     boolean dropChannel, boolean heldRoundNode, int seated, boolean swapped) {
        MagRef mag = s.mag().orElse(null);
        boolean reloading = action != null && GunAnimator.reloading(action);
        if (mag != null && !reloading && feed.unloadPending()) {
            mag = null;
        }
        boolean swapping = !reloading && feed.swapPending();
        // an internal feed seats none: the source still holds the last swap's magazine
        MagIncoming incoming = (reloading || swapping) && !GunLogic.internalFeed(def) ? feed.incoming().get() : null;
        boolean drop = dropping(reloading, swapping, feed.dropAtSwap(), mag != null, incoming != null, dropSlot,
                dropChannel);
        MagDraw md = MagDraw.of(def, mag == null ? null : mag.def(), mag == null ? 0 : mag.contents().total(),
                mag == null ? 0 : mag.half(), incoming, reloading || swapping,
                drop || swapping || swapped || MagDraw.inStep(action));
        boolean shownMag = md != null && GunAnimator.showsMag(true, action) && md.modelled();
        boolean shownIncoming = md != null && md.incoming();
        int rounds = shownIncoming ? md.rounds() : mag != null ? mag.live()
                : GunLogic.internalFeed(def) ? s.internal().total() : 0;
        int capacity = shownIncoming ? md.def().capacity() : mag != null ? mag.def().capacity()
                : def.feed() instanceof GunDef.Feed.Internal in ? in.capacity() : 0;
        if (mag == null) rounds = Math.max(rounds, Math.min(seated, capacity));
        ResourceLocation round = loading(mag != null, rounds, capacity, action) ? feed.rounds().next(def, s) : null;
        return new Plan(mag, drop, md, shownMag, rounds, capacity, round, shownRounds(rounds, round != null,
                heldRoundNode), next(GunLogic.feed(def, s), shownIncoming, incoming));
    }

    /** Round the underbarrel's held-round node shows; LOAD_* => next from {@code feed}, else top internal, then chamber if {@code chamberFallback}. */
    @Nullable
    static ResourceLocation underRound(GunDef def, GunState s, @Nullable GunAction underAction,
                                       boolean chamberFallback, Rounds feed) {
        Underbarrel.Armed armed = Underbarrel.armed(def, s);
        return underAction == GunAction.LOAD_START || underAction == GunAction.LOAD_LOOP
                ? feed.next(armed.def(), armed.state())
                : !armed.state().internal().isEmpty() ? armed.state().internal().at(0)
                : chamberFallback ? armed.state().chamber().orElse(null) : null;
    }

    /** Decides magazine / round state of {@code sample}; poses {@code rig} (grip, underbarrel arming, nodes). */
    void assemble(GunDef def, GunState synced, GunRig rig, GunAnimator.Sample sample, PlacementNodes placed, Feed feed) {
        boolean byHand = rig.hasMotionChannel(sample.clip, MotionChannel.ROUND);
        boolean emptied = unloaded(def, sample.action, sample.actionElapsed, byHand);
        boolean gone = emptied || sample.action == GunAction.UNLOAD && drawn.unloadTaken;
        GunState s = lead.step(def, synced, sample.action, sample.actionElapsed, gone,
                (System.nanoTime() - EPOCH) * 1e-9F, feed.rounds());
        dropSlot = rig.roleSlot(RigRole.MAG_DROP);
        // count before the first insert + inserts finished; an underbarrel's load is not the host's feed
        GunAction a = sample.action;
        boolean hostLoad = (a == GunAction.LOAD_START || a == GunAction.LOAD_START_EMPTY || a == GunAction.LOAD_LOOP
                || a == GunAction.LOAD_END) && GunLogic.internalFeed(def) && Underbarrel.armed(def, s).def() == def;
        if (!hostLoad) loadBase = -1;
        else if (loadBase < 0 && sample.loaded == 0) loadBase = s.internal().total();
        MotionDef motion = MotionResolver.byClipKey(MineAssault.content(), sample.clip);
        Plan plan = plan(def, s, a, feed, dropSlot >= 0,
                rig.hasMotionChannel(sample.clip, MotionChannel.MAGAZINE_DROP), rig.roleSlot(RigRole.HELD_ROUND) >= 0,
                loadBase < 0 ? 0 : loadBase + sample.loaded,
                motion != null && motion.swap() != null && sample.time >= motion.swap());
        mag = plan.mag();
        md = plan.md();
        dropRig = plan.drop() ? GunModels.magRig(rig, mag.def()) : null;
        magRig = plan.shownMag() ? GunModels.magRig(rig, md.def()) : null;
        rounds = plan.rounds();
        int capacity = plan.capacity();
        int shown = plan.shown();
        ResourceLocation incoming = plan.incomingRound();
        action = sample.action;
        clip = sample.clip;
        clipTime = sample.time;
        int cases = magRig == null ? cases(def, s, action, sample.actionElapsed) : 0;
        held = mag == null ? HeldRounds.of(rig, s.internal(), shown, cases, incoming, i -> {
            ResourceLocation fired = MuzzleFx.fired(feed.shooter(), def.id(), s.wear().serial(), i);
            return fired != null ? fired : MuzzleFx.defaultRound(def, null);
        }) : null;
        carried = !rig.carrying(sample) ? null
                : carried(s, action, incoming, rig.heldInMetres(), () -> feed.rounds().next(def, s));
        if (drawn.follow(rig, feed.shooter(), action)) {
            chamber.reset();
        }
        drawn.carries = carried != null && rig.heldInMetres() && HeldRounds.built(carried);
        drawn.emptied = emptied;
        drawn.extract(action, ejects(def, s, action, byHand));
        rig.grip(GunPoser.grip(def, s));
        rig.under(GunPoser.armed(def, s, GunModels::skeleton));
        rig.pose(sample, placed, md == null ? null : rig.magNodes.get(md.def().id()), magRig == null ? shown : 0,
                capacity - rounds, cases, held, drawn);
        chamber(def, s, rig, sample, feed.shooter(), incoming, plan.next());
    }

    /**
     * {@link ChamberView} frame off the posed (unmirrored) {@code rig}. {@code s}: the drawn gun's, so its serial keys
     * the fired case (a gun being put away is no longer in the main hand).
     */
    private void chamber(GunDef def, GunState s, GunRig rig, GunAnimator.Sample sample, int shooter,
                         @Nullable ResourceLocation incoming, @Nullable ResourceLocation next) {
        chambered = null;
        ChamberRig seat = rig.chamber;
        if (seat == null || !ChamberView.eligible(def)) {
            return;
        }
        ResourceLocation round = s.chamber().orElse(null);
        long gun = s.wear().serial();
        ResourceLocation fired = MuzzleFx.fired(shooter, def.id(), gun, 0);
        if (fired == null) {
            fired = MuzzleFx.defaultRound(def, s);
        }
        ResourceLocation sized = round != null ? round : fired;
        AmmoVariant v = sized == null ? null : Ammo.variant(sized);
        if (v == null) {
            return;
        }
        Calibre c = Ammo.calibre(v.calibre());
        caseLength = c.caseLengthMm() / 1000;
        ejectAt = Math.max(seat.ejectBehind, caseLength);
        opening = seat.open(rig.palette);
        chambered = chamber.step(new ChamberView.In(sample.action,
                !GunAnimator.firing(sample.action) ? sample.actionElapsed : sample.fireClip == null ? 0 : sample.fireTime,
                ChamberView.content(s, MuzzleFx.gone(shooter, def.id(), gun)), round, next, fired, incoming, opening,
                rig.heldShown(), c.overallMm() / 1000, ejectAt));
    }

    void drawChamber(GunRig rig, Matrix4fc m, int light, DirectPass pass) {
        if (chambered != null && chambered.content() != ChamberView.Content.NONE && chambered.round() != null) {
            HeldRounds.chamber(chambered.round(), chambered.content() == ChamberView.Content.SPENT,
                    DRAW.set(m).mul(rig.chamber.frame(rig.palette, chambered.back(), chambered.lift(), CHAMBER)), light,
                    pass);
        }
    }

    /** The bolt let go of the chambered case / round this frame: its centre, model space -> {@code out}. */
    boolean letGo(GunRig rig, Vector3f out) {
        if (chambered == null || !chambered.eject()) {
            return false;
        }
        rig.chamber.frame(rig.palette, Math.min(opening, ejectAt), 0, CHAMBER)
                .transformPosition(out.set(0, 0, caseLength / 2));
        return true;
    }

    /** Magazine / dropping mount poses against the posed (and mirrored) {@code rig}. */
    void seat(GunDef def, GunRig rig) {
        if (magRig != null) {
            SemanticMount.seat(rig.palette[rig.roleSlot(RigRole.MAG_SOCKET)], magRig.mountFrame(), def.metresPerUnit(),
                    md.def().metresPerUnit(), magPose, MOUNT_INV);
        }
        if (dropRig != null && rig.palette[dropSlot].getScale(SCALE).x > 1e-6F) {
            SemanticMount.seat(rig.palette[dropSlot], dropRig.mountFrame(), def.metresPerUnit(),
                    mag.def().metresPerUnit(), dropPose, MOUNT_INV);
        } else {
            dropRig = null;
        }
    }

    /**
     * Fitted underbarrel posed: motion family => by {@code host}; else armed ({@code own} != null) => by {@code own}
     * at {@code now}; model not loaded => none ({@link #underPath} null). {@code underAction}: its clip's action;
     * picks the held round: loading => next from {@code feed}, else top internal round, then (chamberFallback)
     * chambered.
     */
    void poseUnder(GunDef def, GunState s, GunRig rig, GunAnimator.Sample host, @Nullable GunAnimator own,
                   GunAnimator.Sample ownScratch, float now, float aperture, @Nullable GunAction underAction,
                   boolean chamberFallback, Rounds feed) {
        underPath = null;
        underRound = null;
        List<Slot> path = Underbarrel.path(s.attachments());
        AttachmentDef a = path == null ? null : Tree.mount(s.attachments(), path).def();
        boolean motions = a != null && a.weapon().animationFamily() != null;
        GemRenderGltfModel model = motions || a != null && own != null ? GunModels.model(a.display().model()) : null;
        if (model == null) {
            return;
        }
        if (underRig == null || underRig.model != model || underRig.weapon != a.weapon()) {
            underRig = new UnderbarrelRig(model, a.weapon(), a.semanticRig());
        }
        underPath = path;
        underPalette = underRig.pose(motions ? host : own.sample(now, 0, ownScratch), aperture, rig, s.under());
        if (rig.mirrored && MountRender.underFrame(def, s, rig.palette, UNDER_FRAME) != null) {
            rig.mirrorUnder(underRig, UNDER_FRAME, a.metresPerUnit(rig.def.metresPerUnit()));
        }
        if (underRig.heldRound(underHeld)) {
            underRound = underRound(def, s, underAction, chamberFallback, feed);
            underUnit = a.metresPerUnit(rig.def.metresPerUnit());
        }
    }

    @Nullable
    List<Slot> underPath() {
        return underPath;
    }

    Matrix4f[] underPalette() {
        return underPalette;
    }

    @Nullable
    MagDraw magDraw() {
        return md;
    }

    @Nullable
    MagRig magRig() {
        return magRig;
    }

    Matrix4f magPose() {
        return magPose;
    }

    void drawHeldRounds(GunRig rig, Matrix4fc m, int light, DirectPass pass) {
        HeldRounds.draw(rig, held, carried, m, light, pass);
    }

    void drawDrop(Matrix4fc m, int light, int overlay, int tint, DirectPass pass) {
        if (dropRig != null) {
            dropRig.pose(mag.contents().total());
            DRAW.set(m).mul(dropPose);
            DirectRenderer.submitPalette(dropRig.model, dropRig.palette, dropRig.morphs, DRAW, light, overlay, tint, pass,
                    VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        }
    }

    /** Draws the seated / incoming model; returns its model-to-view matrix (shared scratch), null => none. */
    @Nullable
    Matrix4f drawMag(Matrix4fc m, int light, int overlay, int tint, DirectPass pass) {
        if (magRig == null) {
            return null;
        }
        magRig.pose(md.rounds());
        DRAW.set(m).mul(magPose);
        DirectRenderer.submitPalette(magRig.model, magRig.palette, magRig.morphs, DRAW, light, overlay, tint, pass,
                VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        return DRAW;
    }

    void drawBelt(BeltView belt, GunDef def, GunState s, GunRig rig, Matrix4fc m, Camera cam, float now, int light,
                  @Nullable Matrix4fc clipMatrix, double floor, DirectPass pass, boolean debug) {
        belt.draw(md == null ? null : md.def(), rig, magRig, magPose, m, rounds, CycleRate.nominal(def, s),
                s.wear().serial(), action, clip,
                clipTime, cam, now, light, clipMatrix, floor, pass, debug);
    }

    void drawUnderRound(GunDef gun, GunState s, GunRig rig, Matrix4fc m, int light, DirectPass pass) {
        if (underRound != null && MountRender.underFrame(gun, s, rig.palette, UNDER_FRAME) != null) {
            HeldRounds.underbarrel(underRound, m, UNDER_FRAME.mul(underHeld), underUnit, light, pass);
        }
    }
}
