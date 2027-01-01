package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.Rest;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.texture.Paint;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.anim.GunMotionTrack;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.anim.GunSeat;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.client.MagSelect;
import com.wf.mineassault.gun.client.BipodSurface;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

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
    private static final Vector4f GROUND = new Vector4f();
    private static final GunAnimator.Sample UNDER_SAMPLE = new GunAnimator.Sample();
    private static final Vector3f ZERO = new Vector3f(), LET_GO = new Vector3f();
    private static int ticks;

    /** This draw's posed gun; null => idle appearance. */
    private record Posed(Player player, GunRig rig, GunDrawState state, float now, double feet, BeltView belt,
                         Jiggle.State jiggle, double exact) {
    }

    @Nullable
    private static Posed posed;

    private static final class Entry {
        GunItem held;
        GunMotionTrack track;
        Object fitted;
        GunRig fittedRig;
        PlacementNodes placed;
        final BeltView belt = new BeltView();
        final Jiggle.State jiggle = new Jiggle.State();
        int seen;
        final GunDrawState state = new GunDrawState();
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
        posed = null;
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
        // own swap clip ended, server state not synced: incoming shown seated (LocalGun.swapPending)
        boolean swapPending = p == Minecraft.getInstance().player && LocalGun.swapPending();
        GunDrawState.Rounds rounds = (weapon, state) -> incomingRound(p, weapon, state);
        GunDrawState ds = en.state;
        ds.assemble(def, s, rig, SAMPLE, en.placed,
                new GunDrawState.Feed(() -> incoming(p, mag), false, swapPending, true, rounds, p.getId()));
        rig.mirrorMotion(ThirdPersonAnim.leftShoulder(), true, SAMPLE);
        ds.seat(def, rig);
        rig.touch(0, ZERO, 0);
        rig.touch(1, ZERO, 0);
        rig.resolveArmTargets(IDENTITY, SAMPLE);
        ds.poseUnder(def, s, rig, SAMPLE, null, UNDER_SAMPLE, now, 0, SAMPLE.action, false, rounds);
        posed = new Posed(p, rig, ds, now, Mth.lerp(pt, p.yOld, p.getY()), en.belt, en.jiggle, GunFx.exactNow(pt));
        return true;
    }

    /**
     * Magazine {@code p}'s running reload seats: own = {@link LocalGun}'s prediction; others' inventories are not
     * synced => the seated one's type, full.
     */
    @Nullable
    private static MagIncoming incoming(Player p, @Nullable MagRef mag) {
        if (p == Minecraft.getInstance().player) {
            return LocalGun.incoming();
        }
        return mag == null ? null : new MagIncoming(mag.def(), mag.def().capacity(),
                mag.contents().isEmpty() ? null : mag.contents().top());
    }

    /**
     * Round {@code p} loads into {@code def}'s internal feed: own = its inventory's; others' inventories are not synced
     * => the top fed one's, none fed => the first calibre's default.
     */
    @Nullable
    private static ResourceLocation incomingRound(Player p, GunDef def, GunState s) {
        if (p == Minecraft.getInstance().player) {
            return GunActions.nextRound(p, def, MagSelect.preferred(def));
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
        return GunSeat.acting(SAMPLE.action);
    }

    /** Posed gun's {@link GunSeat#kick}. */
    static float kick() {
        return GunSeat.kick(SAMPLE.action, SAMPLE.actionElapsed);
    }

    /** Posed gun's solved poser; null => none. */
    @Nullable
    static GunPoser poser() {
        return posed == null ? null : posed.rig();
    }

    /**
     * Third-person held gun draw ({@code ItemExtensions} item renderer): {@code true} => drawn here from the posed
     * palette at the appearance's placement, mounts included.
     */
    public static boolean draw(PackItemAppearance appearance, ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                               int light, int overlay) {
        Posed ps = posed;
        if (ps == null || ThirdPersonAnim.drawing() != ps.player()
                || ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || appearance.base() != ps.rig().model) {
            return false;
        }
        GunRig rig = ps.rig();
        GunDrawState ds = ps.state();
        pose.pushPose();
        pose.translate(0.5F, 0.5F, 0.5F);
        appearance.transform(stack, ctx, pose);
        Matrix4f m = pose.last().pose();
        Jiggle.apply(rig, ps.jiggle(), m, Minecraft.getInstance().gameRenderer.getMainCamera(), ps.belt(), ps.exact());
        DirectRenderer.submitPalette(appearance.skinned(stack, rig.model), rig.palette, rig.morphs, m, light, overlay, appearance.tint(stack, ctx),
                DirectPass.LEVEL, appearance.variant(stack, ctx), TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        ds.drawDrop(m, light, overlay, 0xFFFFFFFF, DirectPass.LEVEL);
        ds.drawMag(m, light, overlay, 0xFFFFFFFF, DirectPass.LEVEL);
        ds.drawHeldRounds(rig, m, light, DirectPass.LEVEL);
        ds.drawChamber(rig, m, light, DirectPass.LEVEL);
        if (ds.letGo(rig, LET_GO)) {
            m.transformPosition(LET_GO);
            Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            MuzzleFx.rode(ps.player().getId(), rig.def.id(), eye.add(LET_GO.x, LET_GO.y, LET_GO.z));
        }
        GunState s = Guns.state(stack);
        ds.drawBelt(ps.belt(), rig.def, s, rig, m, Minecraft.getInstance().gameRenderer.getMainCamera(), ps.now(), light,
                null, ps.feet(), DirectPass.LEVEL, false);
        MountRender.animate(ds.underPath(), ds.underPalette());
        var stance = AhfStance.get(ps.player());
        double seat = stance != null && stance.rest() == Rest.BIPOD ? BipodSurface.HOOK.get().y(ps.player()) : Double.NaN;
        // Level pose space: world axes, camera-relative.
        MountRender.deploy(stance != null && stance.rest() == Rest.BIPOD ? 1 : 0, Double.isNaN(seat) ? null : GROUND.set(0, 1, 0,
                (float) (Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().y - seat)));
        MountRender.draw(appearance.gun(), s, SightControl.hinge(s, GunFx.now(0)), rig.palette, m, light, overlay,
                DirectPass.LEVEL, null);
        MountRender.deploy(0);
        ds.drawUnderRound(appearance.gun(), s, rig, m, light, DirectPass.LEVEL);
        MountRender.animate(null, null);
        appearance.held(stack, rig.palette);
        pose.popPose();
        return true;
    }
}
