package com.wf.mineassault.client.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.client.ClientConfig;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.client.SightControl;
import com.wf.mineassault.client.fx.MuzzleFx;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;
import java.util.Map;

/**
 * First-person gun: {@link RenderHandEvent} main hand cancelled, gun submitted to GemRender's HAND pass (flushed at
 * the tail of {@code renderHandsWithItems}), vanilla arms at the gun's arm nodes. Allocation-free per frame.
 */
public final class ViewmodelRenderer {
    /**
     * Vanilla arm cube (px, part at origin, vertices /16) -> MW arm-node mesh frame: mesh X = arm length (vanilla Y),
     * mesh Y = -0.7 vanilla X, mesh Z = 0.7 vanilla Z. Fitted from the stripped MW meshes' UVs; 36/47 MW guns share
     * these bounds.
     */
    static final Matrix4f ARM_MAP = new Matrix4f(
            0, -0.7F * 16, 0, 0,
            16, 0, 0, 0,
            0, 0, 0.7F * 16, 0,
            0, 0, 0, 1);

    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f VM = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector4f P = new Vector4f();
    private static final PoseStack ARM = new PoseStack();
    private static final float[] OFFSET = new float[2];
    private static final int[] HIDE = new int[32];
    // Placement hides of the fitted tree; recomputed when the tree or rig changes.
    @Nullable
    private static Map<Slot, Mount> fitted;
    @Nullable
    private static GunRig fittedRig;
    private static int hideCount;
    private static final MountRender.Aims AIMS = new MountRender.Aims();
    /** {@link #AIMS} on {@link GunRig#reference}: alignment (animations move the gun off it). */
    private static final MountRender.Aims REF_AIMS = new MountRender.Aims();
    private static final SightAlign ALIGN = new SightAlign();
    /** This frame's {@link GunRig#reference} / {@link GunRig#referenceEmpty}, by the animator's base. */
    private static Matrix4f[] reference;
    private static final Matrix4f VIEW_ALIGN = new Matrix4f();
    private static final Vector3f OFF = new Vector3f();
    private static final Vector3f ROT = new Vector3f();
    private static final Vector3f[] POINT = {new Vector3f(), new Vector3f()};
    private static final Matrix4f[] FRAME = {new Matrix4f(), new Matrix4f()};
    private static final int NONE = 0, POINT_ONLY = 1, ORIENTED = 2;
    private static final int[] AIM = new int[2];
    private static final float[] CANT = new float[2];
    /** This frame's world {@code bobView} inverse (view space); identity with the option off. */
    private static final Matrix4f UNBOB = new Matrix4f();
    private static float swayAction = 1;
    private static float swayAt;

    /** Eye to muzzle, blocks, for first-person FX (arm's length; the viewmodel has no metric scale). */
    static final float MUZZLE_DEPTH = 0.8F;
    /** This frame's view-space muzzle socket (FX); valid while {@link #muzzleValid}. */
    public static final Matrix4f MUZZLE = new Matrix4f();
    public static boolean muzzleValid;
    /** World / hand projection FOV, degrees, this frame. */
    private static float worldFov = 70;
    private static float handFov = 70;

    private ViewmodelRenderer() {
    }

    /** Hand event is skipped in third person, F1, sleeping => muzzle cleared per frame, set only by a drawn hand. */
    public static void onFrame(RenderFrameEvent.Pre e) {
        muzzleValid = false;
    }

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        GunItem held = LocalGun.held();
        if (p == null || held == null || !(p.getMainHandItem().getItem() instanceof GunItem)) {
            return;
        }
        e.setCanceled(true);
        // Hotbar change between ticks: held (tick) != stack (frame) => skip until LocalGun re-equips.
        if (e.getHand() == InteractionHand.OFF_HAND || p.getMainHandItem().getItem() != held) {
            return;
        }
        GunDef def = held.def();
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = LocalGun.animator();
        if (rig == null || anim == null) {
            return;
        }
        float pt = e.getPartialTick();
        float now = LocalGun.now(pt);
        float ads = ViewmodelMath.ease(LocalGun.ads(pt));
        float sprint = ViewmodelMath.ease(LocalGun.sprint(pt));
        ItemStack stack = p.getMainHandItem();
        GunState s = LocalGun.state(stack);

        anim.sample(now, ads, 0, SAMPLE);
        if (s.attachments() != fitted || rig != fittedRig) {
            fitted = s.attachments();
            fittedRig = rig;
            hideCount = placementHides(rig, def, s);
        }
        rig.pose(SAMPLE, GunAnimator.showsMag(s.mag().isPresent(), SAMPLE.action), HIDE, hideCount);
        MountRender.draw(def, s, rig.table, rig.palette, null, 0, 0, DirectPass.HAND, AIMS);
        reference = anim.base() == GunAnimator.Base.IDLE_EMPTY ? rig.referenceEmpty : rig.reference;
        MountRender.draw(def, s, rig.table, reference, null, 0, 0, DirectPass.HAND, REF_AIMS);

        Matrix4f m = VIEW.set(e.getPoseStack().last().pose());
        counterVanilla(p, pt, m);
        boolean bobView = mc.options.bobView().get();
        float walk = p.walkDist + (p.walkDist - p.walkDistO) * pt;
        float bob = Mth.lerp(pt, p.oBob, p.bob);
        UNBOB.identity();
        if (bobView) {
            ViewBob.unbob(walk, bob, m);
            ViewBob.unbob(walk, bob, UNBOB);
        }
        swayAction = ViewBob.approach(swayAction, ViewBob.actionTarget(SAMPLE.action),
                Mth.clamp(now - swayAt, 0, 0.25F));
        swayAt = now;
        ViewBob.sway(walk, ViewBob.amplitude(bobView, bob, ads, swayAction), sprint, m);
        LocalGun.offset(mc, pt, OFFSET);
        m.rotateY(ViewmodelMath.rad(-ViewmodelMath.handAngle(OFFSET[0], worldFov, handFov)))
                .rotateX(ViewmodelMath.rad(-ViewmodelMath.handAngle(OFFSET[1], worldFov, handFov)));
        align(def, s, rig, ads, sprint, now, m);

        int light = e.getPackedLight();
        DirectRenderer.submit(rig.model, rig.palette, rig.morphs, m, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
        MountRender.draw(def, s, rig.table, rig.palette, m, light, OverlayTexture.NO_OVERLAY, DirectPass.HAND, null);
        PipScope.hand(def, s, rig, m, handFov, AIMS);
        if (rig.muzzle >= 0) {
            MUZZLE.set(m).mul(rig.palette[rig.muzzle]);
            muzzleValid = true;
        }
        arms(p, rig, m, e.getMultiBufferSource(), light);
        Camera cam = mc.gameRenderer.getMainCamera();
        Vec3 muzzle = null;
        Vec3 eject = null;
        if (muzzleValid) {
            float depth = MUZZLE_DEPTH / MUZZLE.getTranslation(TIP).length();
            muzzle = toWorld(cam, TIP, depth);
            if (rig.eject >= 0) {
                VM.set(m).mul(rig.palette[rig.eject]);
                float k = MuzzleFx.firstPersonCase(VM.getColumn(0, TIP).length() * depth);
                eject = toWorld(cam, VM.getTranslation(TIP), depth * k);
            }
        }
        Vector3f left = cam.getLeftVector();
        MuzzleFx.drawn(p, def, s, muzzle, eject, new Vec3(cam.getLookVector()), new Vec3(-left.x, -left.y, -left.z),
                pt);
    }

    /**
     * Hand-pass point (camera-relative, world axes: 1.21 {@code renderItemInHand} pose = camera rotation) -> world
     * point drawn at the same pixel: view x, y scaled {@code tan(worldFov/2) / tan(handFov/2)}, then scaled
     * {@code depth} toward the eye (pixel kept; hand units are not metric: M4 muzzle 28 hand units out), then world
     * bob undone. Hurt tilt ignored (both passes apply it).
     */
    static Vec3 toWorld(Camera cam, Vector3f p, float depth) {
        Quaternionf q = cam.rotation();
        q.transformInverse(p);
        float k = (float) (Math.tan(Math.toRadians(worldFov) / 2) / Math.tan(Math.toRadians(handFov) / 2));
        p.mul(k * depth, k * depth, depth);
        UNBOB.transformPosition(p);
        q.transform(p);
        return cam.getPosition().add(p.x, p.y, p.z);
    }

    /** Undoes {@code renderHandsWithItems}' xBob/yBob lag. */
    private static void counterVanilla(LocalPlayer p, float pt, Matrix4f m) {
        float xBob = Mth.lerp(pt, p.xBobO, p.xBob);
        float yBob = Mth.lerp(pt, p.yBobO, p.yBob);
        m.rotateY(ViewmodelMath.rad(-(p.getViewYRot(pt) - yBob) * 0.1F))
                .rotateX(ViewmodelMath.rad(-(p.getViewXRot(pt) - xBob) * 0.1F));
    }

    /**
     * Viewmodel + sight alignment ({@link SightAlign}) on the reference pose: active sight's aim frame onto the view
     * axis, upright (aim point only: point on the axis, view rolled by its cant), blended from the previous sight over
     * {@link SightControl#SWITCH_S}. Aim: mounted sight {@code sight.aimNode}, else gun {@code ads.aimNode}; top-level
     * sight placement {@code aimOffset} / {@code aimRotate} on top (MW, TACZ).
     */
    private static void align(GunDef def, GunState s, GunRig rig, float ads, float sprint, float now, Matrix4f m) {
        List<Sights.Sight> list = SightControl.list(def, s);
        int prev = SightControl.previous();
        float w = prev < 0 || prev >= list.size() ? 1 : SightControl.blend(now);
        OFF.zero();
        ROT.zero();
        for (int k = 0; k < 2; k++) {
            int i = k == 0 ? Math.min(Math.max(SightControl.active(), 0), list.size() - 1) : prev;
            float wk = k == 0 ? w : 1 - w;
            AIM[k] = NONE;
            CANT[k] = 0;
            if (wk == 0 || i < 0 || i >= list.size()) {
                continue;
            }
            Sights.Sight sight = list.get(i);
            CANT[k] = sight.cant();
            GunDef.Placement pl = topPlacement(def, s, sight);
            if (pl != null && pl.aimOffset() != null) {
                OFF.fma(wk, pl.aimOffset());
            }
            if (pl != null && pl.aimRotate() != null) {
                ROT.fma(wk, pl.aimRotate());
            }
            AIM[k] = aim(rig, list, i, FRAME[k], POINT[k]);
        }
        ViewmodelMath.viewmodel(def.viewmodel(), ads, sprint, OFF, ROT, VM);
        ALIGN.blend(VM, AIM[0] == ORIENTED ? FRAME[0] : null, AIM[0] == POINT_ONLY ? POINT[0] : null, CANT[0],
                AIM[1] == ORIENTED ? FRAME[1] : null, AIM[1] == POINT_ONLY ? POINT[1] : null, CANT[1], w);
        m.mul(ALIGN.apply(VM, ads, VIEW_ALIGN));
    }

    /**
     * Sight {@code i} at full ADS, no sprint, no switch blend: gun model space -> aligned view ({@link PipScope}
     * frame F). {@link #REF_AIMS} = this frame's.
     */
    static Matrix4f aligned(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i, Matrix4f out) {
        Sights.Sight sight = list.get(i);
        GunDef.Placement pl = topPlacement(def, s, sight);
        ViewmodelMath.viewmodel(def.viewmodel(), 1, 0, pl == null ? null : pl.aimOffset(),
                pl == null ? null : pl.aimRotate(), VM);
        int kind = aim(rig, list, i, FRAME[0], POINT[0]);
        ALIGN.solve(VM, kind == ORIENTED ? FRAME[0] : null, kind == POINT_ONLY ? POINT[0] : null, sight.cant());
        return ALIGN.apply(VM, 1, out);
    }

    /**
     * Aim of sight {@code i} on the reference pose, gun model space. Iron: gun {@code ads.aimNode} frame. Mounted:
     * its {@link #REF_AIMS} point with the gun frame's axes rolled by the sight's cant (no gun frame: the point alone);
     * no point (placement {@code aimOffset} view) => {@link #NONE}. -> {@link #ORIENTED} ({@code frame}),
     * {@link #POINT_ONLY} ({@code point}) or {@link #NONE}.
     */
    private static int aim(GunRig rig, List<Sights.Sight> list, int i, Matrix4f frame, Vector3f point) {
        Sights.Sight sight = list.get(i);
        if (sight.path() == null) {
            if (rig.aim < 0) {
                return NONE;
            }
            frame.set(reference[rig.aim]);
            return ORIENTED;
        }
        int a = i - (list.getFirst().path() == null ? 1 : 0);
        if (a >= REF_AIMS.count || !REF_AIMS.valid[a]) {
            return NONE;
        }
        if (rig.aim < 0) {
            point.set(REF_AIMS.points[a]);
            return POINT_ONLY;
        }
        SightAlign.mounted(reference[rig.aim], REF_AIMS.points[a], sight.cant(), frame);
        return ORIENTED;
    }

    @Nullable
    private static GunDef.Placement topPlacement(GunDef def, GunState s, Sights.Sight sight) {
        return sight.path() != null && sight.path().size() == 1 ? placement(def, s, sight.path().getFirst()) : null;
    }

    @Nullable
    private static GunDef.Placement placement(GunDef def, GunState s, Slot slot) {
        Mount fitted = s.attachments().get(slot);
        GunDef.SlotDef sd = def.slots().get(slot);
        return fitted == null || sd == null ? null : sd.placement().get(fitted.def().id());
    }

    /** Placement {@code hide} of fitted attachments; {@code show} not yet (TODO: default-hidden nodes). */
    private static int placementHides(GunRig rig, GunDef def, GunState s) {
        int n = 0;
        for (var en : s.attachments().entrySet()) {
            GunDef.SlotDef sd = def.slots().get(en.getKey());
            if (sd == null) {
                continue;
            }
            GunDef.Placement pl = sd.placement().get(en.getValue().def().id());
            if (pl == null) {
                continue;
            }
            for (String node : pl.hide()) {
                int slot = rig.slot(node);
                if (slot >= 0 && n < HIDE.length) {
                    HIDE[n++] = slot;
                }
            }
        }
        return n;
    }

    /** Both arms, then both sleeves: one RenderType switch (each switch ends a batch). */
    private static void arms(LocalPlayer p, GunRig rig, Matrix4f m, MultiBufferSource buffers, int light) {
        if (!(Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer r)) {
            return;
        }
        PlayerModel<AbstractClientPlayer> model = r.getModel();
        boolean slim = p.getSkin().model() == net.minecraft.client.resources.PlayerSkin.Model.SLIM;
        ResourceLocation skin = p.getSkin().texture();
        int right = slim && rig.rightArmSlim >= 0 ? rig.rightArmSlim : rig.rightArm;
        int left = slim && rig.leftArmSlim >= 0 ? rig.leftArmSlim : rig.leftArm;
        VertexConsumer solid = buffers.getBuffer(RenderType.entitySolid(skin));
        arm(model.rightArm, right, rig, m, solid, light);
        arm(model.leftArm, left, rig, m, solid, light);
        VertexConsumer sleeves = buffers.getBuffer(RenderType.entityTranslucent(skin));
        if (p.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE)) {
            arm(model.rightSleeve, right, rig, m, sleeves, light);
        }
        if (p.isModelPartShown(PlayerModelPart.LEFT_SLEEVE)) {
            arm(model.leftSleeve, left, rig, m, sleeves, light);
        }
    }

    private static void arm(ModelPart part, int node, GunRig rig, Matrix4f m, VertexConsumer vc, int light) {
        if (node < 0) {
            return;
        }
        PoseStack.Pose pose = ARM.last();
        pose.pose().set(m).mul(rig.palette[node]).mul(ARM_MAP);
        pose.pose().normalize3x3(pose.normal());
        draw(part, vc, light);
    }

    /** Part posed at the origin, restored after. */
    private static void draw(ModelPart part, VertexConsumer vc, int light) {
        float x = part.x, y = part.y, z = part.z, xr = part.xRot, yr = part.yRot, zr = part.zRot;
        float xs = part.xScale, ys = part.yScale, zs = part.zScale;
        boolean vis = part.visible;
        part.setPos(0, 0, 0);
        part.setRotation(0, 0, 0);
        part.xScale = part.yScale = part.zScale = 1;
        part.visible = true;
        part.render(ARM, vc, light, OverlayTexture.NO_OVERLAY);
        part.setPos(x, y, z);
        part.setRotation(xr, yr, zr);
        part.xScale = xs;
        part.yScale = ys;
        part.zScale = zs;
        part.visible = vis;
    }

    /** World zoom (configured FOV) and viewmodel FOV (hand projection); both recorded for {@link ViewmodelMath#handAngle}. */
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (LocalGun.held() == null) {
            return;
        }
        float pt = (float) e.getPartialTick();
        if (e.usedConfiguredFov()) {
            e.setFOV(e.getFOV() / LocalGun.zoom(pt));
            worldFov = (float) e.getFOV();
        } else {
            float ads = ViewmodelMath.ease(LocalGun.ads(pt));
            double fov = Mth.lerp(ads, ClientConfig.VIEWMODEL_FOV.get(), ClientConfig.ADS_VIEWMODEL_FOV.get());
            e.setFOV(e.getFOV() * fov / 70.0);
            handFov = (float) e.getFOV();
        }
    }
}
