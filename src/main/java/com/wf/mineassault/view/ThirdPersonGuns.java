package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Rest;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunMotionTrack;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.PlayerRounds;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Third-person gun motion: per drawn player a {@link GunMotionTrack} (the body clip carries aim, sprint and kick) fed
 * with that player's gun steps ({@link GunFx}: own predicted steps at their offsets, others' stamped events) -> the
 * {@link GunRig} palette the held gun is drawn with and the hand targets {@link ThirdPersonArmAdapter} solves to; server
 * rig: {@code ServerGunMotion}. Render thread; one player posed at a time ({@link #pose} -> its draw).
 */
public final class ThirdPersonGuns {
    /** Entries of players not posed for this long are dropped, ticks. */
    private static final int STALE_TICKS = 100;
    private static final Map<Integer, Entry> ENTRIES = new HashMap<>();
    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final Matrix4f MAG_POSE = new Matrix4f();
    private static final Matrix4f MAG_MOUNT_INV = new Matrix4f();
    private static final Matrix4f DROP_POSE = new Matrix4f();
    private static final Vector3f DROP_SCALE = new Vector3f();
    private static final Matrix4f DRAW = new Matrix4f();
    private static final Vector3f ZERO = new Vector3f();
    private static int ticks;

    /** This draw's posed gun; null => idle appearance. */
    @Nullable
    private static Player posedFor;
    @Nullable
    private static GunRig posedRig;
    @Nullable
    private static MagRig posedMag;
    @Nullable
    private static MagDraw posedMagDraw;
    /** Seated magazine leaving on MAG_DROP while the incoming one shows at MAG_SOCKET; null => none. */
    @Nullable
    private static MagRig posedDrop;
    private static int posedDropRounds;
    @Nullable
    private static boolean[] posedHeld;
    @Nullable
    private static ResourceLocation posedIncoming;
    private static int posedRounds;
    private static float posedNow;
    private static double posedFeet;
    @Nullable
    private static BeltView posedBelt;
    @Nullable
    private static GunAction posedAction;
    @Nullable
    private static String posedClip;
    private static float posedClipTime;
    @Nullable
    private static List<Slot> posedUnderPath;
    private static Matrix4f[] posedUnderPalette;
    @Nullable
    private static ResourceLocation posedUnderRound;
    private static final Matrix4f posedUnderHeld = new Matrix4f();
    private static float posedUnderUnit;
    private static final Matrix4f UNDER_FRAME = new Matrix4f();

    private static final class Entry {
        GunItem held;
        GunMotionTrack track;
        Object fitted;
        GunRig fittedRig;
        PlacementNodes placed;
        final BeltView belt = new BeltView();
        int seen;
        @Nullable
        UnderbarrelRig under;
    }

    private ThirdPersonGuns() {
    }

    /** {@code e}'s gun step {@code a} starting at {@link GunFx#now} second {@code at}. */
    public static void play(Entity e, GunAction a, float at) {
        if (!(e instanceof Player p) || !(p.getMainHandItem().getItem() instanceof GunItem item)) {
            return;
        }
        entry(p, item, Guns.state(p.getMainHandItem()), at).track.play(a, at);
    }

    /** A shot of {@code e}: the fire overlay (bolt, trigger) at hip base. */
    public static void shot(Entity e, boolean last) {
        play(e, GunAnimator.shotAction(last, false), GunFx.now(0));
    }

    public static void onTick(ClientTickEvent.Post e) {
        ticks++;
        Iterator<Entry> it = ENTRIES.values().iterator();
        while (it.hasNext()) {
            if (ticks - it.next().seen > STALE_TICKS) {
                it.remove();
            }
        }
    }

    private static Entry entry(Player p, GunItem item, GunState s, float now) {
        Entry en = ENTRIES.computeIfAbsent(p.getId(), k -> new Entry());
        if (en.held != item) {
            en.held = item;
            en.track = new GunMotionTrack(item.def(), s, now);
        }
        en.seen = ticks;
        return en;
    }

    /** Start of a player's draw: nothing posed until {@link #pose}. */
    static void unpose() {
        posedFor = null;
    }

    /**
     * Poses {@code p}'s held gun for its draw this frame; false => no rig (model not loaded): the idle appearance
     * draws it.
     */
    static boolean pose(Player p, ItemStack stack, GunItem item, float pt) {
        GunDef def = item.def();
        GunRig rig = GunModels.rig(def);
        if (rig == null) {
            return false;
        }
        float now = GunFx.now(pt);
        GunState s = Guns.state(stack);
        Entry en = entry(p, item, s, now);
        en.track.sample(s, now, SAMPLE);
        if (s.attachments() != en.fitted || rig != en.fittedRig) {
            en.fitted = s.attachments();
            en.fittedRig = rig;
            en.placed = PlacementNodes.of(def, s, rig.table);
        }
        MagRef mag = s.mag().orElse(null);
        boolean reloading = SAMPLE.action != null && GunAnimator.reloading(SAMPLE.action);
        // own swap clip ended, server state not synced: incoming shown seated (LocalGun.swapPending)
        boolean swapping = !reloading && p == Minecraft.getInstance().player && LocalGun.swapPending();
        MagDraw.Incoming incoming = reloading || swapping ? incoming(p, mag) : null;
        int dropSlot = rig.roleSlot(RigRole.MAG_DROP);
        MagRig dropRig = mag != null && incoming != null && dropSlot >= 0
                && rig.hasMotionChannel(SAMPLE.clip, MotionChannel.MAGAZINE_DROP)
                ? GunModels.magRig(rig, mag.def()) : null;
        MagDraw md = MagDraw.of(def, mag == null ? null : mag.def(), mag == null ? 0 : mag.contents().total(),
                mag == null ? 0 : mag.half(), incoming, reloading || swapping,
                dropRig != null || swapping || MagDraw.inStep(SAMPLE.action));
        MagRig magRig = md != null && GunAnimator.showsMag(true, SAMPLE.action) && md.modelled()
                ? GunModels.magRig(rig, md.def()) : null;
        boolean shownIncoming = md != null && md.incoming();
        int rounds = shownIncoming ? md.rounds() : mag != null ? mag.live()
                : GunLogic.internalFeed(def) ? s.internal().total() : 0;
        int capacity = shownIncoming ? md.def().capacity() : mag != null ? mag.def().capacity()
                : def.feed() instanceof GunDef.Feed.Internal in ? in.capacity() : 0;
        boolean loading = mag == null && rounds < capacity
                && (SAMPLE.action == GunAction.LOAD_START || SAMPLE.action == GunAction.LOAD_LOOP);
        ResourceLocation incomingRound = loading ? incomingRound(p, def, s) : null;
        // HELD_ROUND carries the incoming round itself => round nodes count the fed ones only
        int shown = rounds + (incomingRound != null && rig.roleSlot(RigRole.HELD_ROUND) < 0 ? 1 : 0);
        boolean[] held = mag == null ? HeldRounds.of(rig, s.internal(), shown, incomingRound) : null;
        rig.grip(GunPoser.grip(def, s));
        rig.under(GunPoser.armed(def, s, GunModels::skeleton));
        rig.pose(SAMPLE, en.placed, md == null ? null : rig.magNodes.get(md.def().id()), magRig == null ? shown : 0,
                capacity - rounds, held);
        rig.mirrorMotion(ThirdPersonAnim.leftShoulder(), true, SAMPLE);
        if (magRig != null) {
            SemanticMount.seat(rig.palette[rig.roleSlot(RigRole.MAG_SOCKET)], magRig.mountFrame(), def.metresPerUnit(),
                    md.def().metresPerUnit(), MAG_POSE, MAG_MOUNT_INV);
        }
        if (dropRig != null && rig.palette[dropSlot].getScale(DROP_SCALE).x > 1e-6F) {
            SemanticMount.seat(rig.palette[dropSlot], dropRig.mountFrame(), def.metresPerUnit(),
                    mag.def().metresPerUnit(), DROP_POSE, MAG_MOUNT_INV);
            posedDropRounds = mag.contents().total();
        } else {
            dropRig = null;
        }
        rig.touch(0, ZERO, 0);
        rig.touch(1, ZERO, 0);
        rig.resolveArmTargets(IDENTITY, SAMPLE);
        posedFor = p;
        posedRig = rig;
        posedMag = magRig;
        posedMagDraw = md;
        posedDrop = dropRig;
        posedHeld = held;
        posedIncoming = incomingRound;
        posedRounds = rounds;
        posedAction = SAMPLE.action;
        posedClip = SAMPLE.clip;
        posedClipTime = SAMPLE.time;
        posedNow = now;
        posedFeet = Mth.lerp(pt, p.yOld, p.getY());
        posedBelt = en.belt;
        poseUnder(p, en, def, s);
        return true;
    }

    /** Fitted underbarrel with motions: its parts from the host sample ({@link #SAMPLE}), round held while keyed. */
    private static void poseUnder(Player p, Entry en, GunDef def, GunState s) {
        posedUnderPath = null;
        posedUnderRound = null;
        List<Slot> path = Underbarrel.path(s.attachments());
        AttachmentDef a = path == null ? null : Tree.mount(s.attachments(), path).def();
        GemRenderGltfModel model = a == null || a.weapon().animationFamily() == null ? null
                : GunModels.model(a.display().model());
        if (model == null) {
            return;
        }
        if (en.under == null || en.under.model != model || en.under.weapon != a.weapon()) {
            en.under = new UnderbarrelRig(model, a.weapon(), a.semanticRig());
        }
        posedUnderPath = path;
        posedUnderPalette = en.under.pose(SAMPLE, 0, posedRig, s.under());
        if (en.under.heldRound(posedUnderHeld)) {
            posedUnderRound = SAMPLE.action == GunAction.LOAD_START || SAMPLE.action == GunAction.LOAD_LOOP
                    ? incomingRound(p, a.weapon(), Underbarrel.armed(def, s).state())
                    : Underbarrel.armed(def, s).state().internal().isEmpty() ? null
                    : Underbarrel.armed(def, s).state().internal().at(0);
            posedUnderUnit = a.metresPerUnit(def.metresPerUnit());
        }
    }

    /**
     * Magazine {@code p}'s running reload seats: own = {@link LocalGun}'s prediction; others' inventories are not
     * synced => the seated one's type, full.
     */
    @Nullable
    private static MagDraw.Incoming incoming(Player p, @Nullable MagRef mag) {
        if (p == Minecraft.getInstance().player) {
            return LocalGun.incoming();
        }
        return mag == null ? null : new MagDraw.Incoming(mag.def(), mag.def().capacity());
    }

    /**
     * Round {@code p} loads into {@code def}'s internal feed: own = its inventory's; others' inventories are not synced
     * => the top fed one's, none fed => the first calibre's default.
     */
    @Nullable
    private static ResourceLocation incomingRound(Player p, GunDef def, GunState s) {
        if (p == Minecraft.getInstance().player) {
            return new PlayerRounds(p).first(d -> GunLogic.acceptsRound(def, d));
        }
        int n = s.internal().total();
        if (n > 0) {
            return s.internal().at(n - 1);
        }
        List<AmmoVariant> first = def.feed() instanceof GunDef.Feed.Internal in && !in.calibres().isEmpty()
                ? Ammo.variantsOf(in.calibres().getFirst()) : List.of();
        return first.isEmpty() ? null : first.getFirst().id();
    }

    /** Posed gun's sample plays a motion (reload, inspect, cycle, ...): idle / fire excluded. */
    static boolean acting() {
        GunAction a = SAMPLE.action;
        return a != null && a != GunAction.IDLE && a != GunAction.IDLE_EMPTY && a != GunAction.FIRE
                && a != GunAction.FIRE_LAST;
    }

    /** Posed gun's {@link GunPoser#rightWork}; grip_right -> {@code grip}, gun model space. 0 => none. */
    static float rightWork(Vector3f grip, boolean trigger) {
        GunRig rig = posedRig;
        return rig != null && rig.rightGrip(grip) ? rig.rightWork(trigger) : 0;
    }

    /** Posed gun's {@link GunPoser#leftWork}; grip_left -> {@code grip}, gun model space. 0 => none. */
    static float leftWork(Vector3f grip, boolean hold) {
        GunRig rig = posedRig;
        return rig != null && rig.leftGrip(grip) ? rig.leftWork(hold) : 0;
    }

    /** Hand {@code side} (0 right, 1 left) target of the posed gun, gun model space; null => none (authored arm). */
    @Nullable
    static Vector3fc hand(int side) {
        GunRig rig = posedRig;
        return rig != null && rig.playerArmOriented(side) ? rig.playerArmHandModel(side) : null;
    }

    /**
     * Third-person held gun draw ({@code ItemExtensions} item renderer): {@code true} => drawn here from the posed
     * palette at the appearance's placement, mounts included.
     */
    public static boolean draw(PackItemAppearance appearance, ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                               int light, int overlay) {
        GunRig rig = posedRig;
        if (rig == null || posedFor == null || ThirdPersonAnim.drawing() != posedFor
                || ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || appearance.model(stack, ctx) != rig.model) {
            return false;
        }
        pose.pushPose();
        pose.translate(0.5F, 0.5F, 0.5F);
        appearance.transform(stack, ctx, pose);
        Matrix4f m = pose.last().pose();
        DirectRenderer.submit(rig.model, rig.palette, rig.morphs, m, light, overlay, appearance.tint(stack, ctx),
                DirectPass.LEVEL, appearance.variant(stack, ctx), Paint.NONE, 0, null);
        if (posedDrop != null) {
            posedDrop.pose(posedDropRounds);
            DRAW.set(m).mul(DROP_POSE);
            DirectRenderer.submit(posedDrop.model, posedDrop.palette, posedDrop.morphs, DRAW, light, overlay,
                    0xFFFFFFFF, DirectPass.LEVEL, VariantUv.NONE, Paint.NONE, 0, null);
        }
        if (posedMag != null) {
            posedMag.pose(posedMagDraw.rounds());
            DRAW.set(m).mul(MAG_POSE);
            DirectRenderer.submit(posedMag.model, posedMag.palette, posedMag.morphs, DRAW, light, overlay,
                    0xFFFFFFFF, DirectPass.LEVEL, VariantUv.NONE, Paint.NONE, 0, null);
        }
        HeldRounds.draw(rig, posedHeld, posedIncoming, m, light, DirectPass.LEVEL);
        GunState s = Guns.state(stack);
        posedBelt.draw(posedMagDraw == null ? null : posedMagDraw.def(), rig, posedMag, MAG_POSE, m, posedRounds, CycleRate.nominal(rig.def, s), posedAction,
                posedClip, posedClipTime, Minecraft.getInstance().gameRenderer.getMainCamera(), posedNow, light, null, posedFeet,
                DirectPass.LEVEL, false);
        MountRender.animate(posedUnderPath, posedUnderPalette);
        var stance = AhfStance.get(posedFor);
        MountRender.deploy(stance != null && stance.rest() == Rest.BIPOD ? 1 : 0);
        MountRender.draw(appearance.gun(), s, SightControl.hinge(s, GunFx.now(0)), rig.palette, m, light, overlay,
                DirectPass.LEVEL, null);
        MountRender.deploy(0);
        if (posedUnderRound != null && MountRender.underFrame(appearance.gun(), s, rig.palette, UNDER_FRAME) != null) {
            HeldRounds.underbarrel(posedUnderRound, m, UNDER_FRAME.mul(posedUnderHeld), posedUnderUnit, light,
                    DirectPass.LEVEL);
        }
        MountRender.animate(null, null);
        appearance.held(stack, rig.palette);
        pose.popPose();
        return true;
    }
}
