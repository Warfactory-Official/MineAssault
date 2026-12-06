package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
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
     * person).
     */
    record Feed(Supplier<MagIncoming> incoming, boolean unloadPending, boolean swapPending, boolean dropAtSwap,
                Rounds rounds) {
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
    @Nullable
    private ResourceLocation incomingRound;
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

    /** HELD_ROUND carries the incoming round itself => only fed ones counted, else +1. */
    static int shownRounds(int rounds, boolean incomingRound, boolean heldRoundNode) {
        return rounds + (incomingRound && !heldRoundNode ? 1 : 0);
    }

    /** Spent cases drawn chambered behind the live rounds of a cylinder: none from {@code ejectDelay} into a load on. */
    static int cases(GunDef def, GunState s, @Nullable GunAction a, float elapsed) {
        boolean dumped = a == GunAction.LOAD_LOOP || a == GunAction.LOAD_END || a == GunAction.UNLOAD
                || a == GunAction.LOAD_START && elapsed >= def.effects().ejectDelay();
        return GunLogic.cylinder(def) && !dumped ? s.spent() : 0;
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
     * round nodes.
     */
    record Plan(@Nullable MagRef mag, boolean drop, @Nullable MagDraw md, boolean shownMag, int rounds, int capacity,
                @Nullable ResourceLocation incomingRound, int shown) {
    }

    static Plan plan(GunDef def, GunState s, @Nullable GunAction action, Feed feed, boolean dropSlot,
                     boolean dropChannel, boolean heldRoundNode) {
        MagRef mag = s.mag().orElse(null);
        boolean reloading = action != null && GunAnimator.reloading(action);
        if (mag != null && !reloading && feed.unloadPending()) {
            mag = null;
        }
        boolean swapping = !reloading && feed.swapPending();
        MagIncoming incoming = reloading || swapping ? feed.incoming().get() : null;
        boolean drop = dropping(reloading, swapping, feed.dropAtSwap(), mag != null, incoming != null, dropSlot,
                dropChannel);
        MagDraw md = MagDraw.of(def, mag == null ? null : mag.def(), mag == null ? 0 : mag.contents().total(),
                mag == null ? 0 : mag.half(), incoming, reloading || swapping,
                drop || swapping || MagDraw.inStep(action));
        boolean shownMag = md != null && GunAnimator.showsMag(true, action) && md.modelled();
        boolean shownIncoming = md != null && md.incoming();
        int rounds = shownIncoming ? md.rounds() : mag != null ? mag.live()
                : GunLogic.internalFeed(def) ? s.internal().total() : 0;
        int capacity = shownIncoming ? md.def().capacity() : mag != null ? mag.def().capacity()
                : def.feed() instanceof GunDef.Feed.Internal in ? in.capacity() : 0;
        ResourceLocation round = loading(mag != null, rounds, capacity, action) ? feed.rounds().next(def, s) : null;
        return new Plan(mag, drop, md, shownMag, rounds, capacity, round, shownRounds(rounds, round != null,
                heldRoundNode));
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
    void assemble(GunDef def, GunState s, GunRig rig, GunAnimator.Sample sample, PlacementNodes placed, Feed feed) {
        dropSlot = rig.roleSlot(RigRole.MAG_DROP);
        Plan plan = plan(def, s, sample.action, feed, dropSlot >= 0,
                rig.hasMotionChannel(sample.clip, MotionChannel.MAGAZINE_DROP), rig.roleSlot(RigRole.HELD_ROUND) >= 0);
        mag = plan.mag();
        md = plan.md();
        dropRig = plan.drop() ? GunModels.magRig(rig, mag.def()) : null;
        magRig = plan.shownMag() ? GunModels.magRig(rig, md.def()) : null;
        rounds = plan.rounds();
        int capacity = plan.capacity();
        int shown = plan.shown();
        incomingRound = plan.incomingRound();
        held = mag == null ? HeldRounds.of(rig, s.internal(), shown, incomingRound) : null;
        action = sample.action;
        clip = sample.clip;
        clipTime = sample.time;
        rig.grip(GunPoser.grip(def, s));
        rig.under(GunPoser.armed(def, s, GunModels::skeleton));
        rig.pose(sample, placed, md == null ? null : rig.magNodes.get(md.def().id()), magRig == null ? shown : 0,
                capacity - rounds, magRig == null ? cases(def, s, action, sample.actionElapsed) : 0, held);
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
        HeldRounds.draw(rig, held, incomingRound, m, light, pass);
    }

    void drawDrop(Matrix4fc m, int light, int overlay, int tint, DirectPass pass) {
        if (dropRig != null) {
            dropRig.pose(mag.contents().total());
            DRAW.set(m).mul(dropPose);
            DirectRenderer.submit(dropRig.model, dropRig.palette, dropRig.morphs, DRAW, light, overlay, tint, pass,
                    VariantUv.NONE, Paint.NONE, 0, null);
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
        DirectRenderer.submit(magRig.model, magRig.palette, magRig.morphs, DRAW, light, overlay, tint, pass,
                VariantUv.NONE, Paint.NONE, 0, null);
        return DRAW;
    }

    void drawBelt(BeltView belt, GunDef def, GunState s, GunRig rig, Matrix4fc m, Camera cam, float now, int light,
                  @Nullable Matrix4fc clipMatrix, double floor, DirectPass pass, boolean debug) {
        belt.draw(md == null ? null : md.def(), rig, magRig, magPose, m, rounds, CycleRate.nominal(def, s), action, clip,
                clipTime, cam, now, light, clipMatrix, floor, pass, debug);
    }

    void drawUnderRound(GunDef gun, GunState s, GunRig rig, Matrix4fc m, int light, DirectPass pass) {
        if (underRound != null && MountRender.underFrame(gun, s, rig.palette, UNDER_FRAME) != null) {
            HeldRounds.underbarrel(underRound, m, UNDER_FRAME.mul(underHeld), underUnit, light, pass);
        }
    }
}
