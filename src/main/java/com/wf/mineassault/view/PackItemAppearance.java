package com.wf.mineassault.view;

import com.wf.wflib.carry.api.client.CarryGrips;
import com.wf.wflib.carry.api.client.CarryLook;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.texture.Paint;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.ItemAppearance;
import com.wf.gemrender.asset.ModelCache;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.GunContent;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.*;
import com.wf.wflib.skin.api.Skinnable;
import com.wf.wflib.skin.api.Skins;
import com.wf.wflib.skin.api.client.SkinModels;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Every non-first-person context of a pack item with a glTF: gun = idle pose, seated magazine model at MAG_SOCKET.
 * Display transforms in MW enhanced order ({@code RenderGunEnhanced.drawThirdGun}):
 * {@code T(pos) S(0.1 size) Ry(-y) Rx(-x) Rz(-z)}; GUI fits the posed body ({@link #fit}) to the cell. Parts parked
 * off the body in the idle pose hidden here.
 */
public final class PackItemAppearance implements ItemAppearance {
    /** {@link HeldPose} scratch; render thread. */
    private static final Matrix4f HELD = new Matrix4f();
    private static final float APART_REACH_M = 0.25F;
    private static final Vector3f SOCKET = new Vector3f();

    private final Display display;
    private final List<Skinnable.Skin> skins;
    @Nullable
    private List<ModelCache.Handle<GemRenderGltfModel>> looks;
    @Nullable
    private final GunDef gun;
    private final PackItemClips clips;
    @Nullable
    private SemanticRig semanticGun;
    @Nullable
    private GemRenderGltfModel cached;
    /** Idle-pose body box, model space: min xyz, max xyz. */
    private final float[] body = new float[6];
    /** {@link #groundBox} of model {@code groundBoxOf} (a reload swaps the model). */
    @Nullable
    private float[] groundBox;
    @Nullable
    private GemRenderGltfModel groundBoxOf;
    /** Idle palette ({@link #mounts} frames); null => model not loaded. */
    @Nullable
    private Matrix4f[] idlePalette;
    /** Null => not a gun / model not loaded. */
    @Nullable
    private PackItemFx fx;
    @Nullable
    private PackItemMounts mounts;
    /** {@link #emptyRoundNodes}: slots + counts. */
    private int[] roundSlots = {}, roundCounts = {};
    /** {@link #carried} grips of model {@code carriedOf}; gun model -> load frame. */
    @Nullable
    private CarryLook.Load grips;
    @Nullable
    private GemRenderGltfModel carriedOf;
    @Nullable
    private Matrix4f carriedFrame;
    /** Pose of the last {@link #transform}: gun model space for {@link #mounts}. */
    private final Matrix4f placed = new Matrix4f();
    private static final float ICON_TILT = 35;
    /** Over the untilted icon. */
    private static final float ICON_MAX_SCALE = 1.45F;

    public PackItemAppearance(Display display, @Nullable GunDef gun) {
        this(display, gun, null, List.of());
    }

    /**
     * {@code grenadeNodes}: {@code [pin, spoon]} node names (spoon may be null). {@code skins}: the item's opted-in
     * looks (skin i's model per stack {@link Skins#index}); empty => the model as authored.
     */
    public PackItemAppearance(Display display, @Nullable GunDef gun, @Nullable String[] grenadeNodes,
                              List<Skinnable.Skin> skins) {
        this.display = display;
        this.gun = gun;
        this.clips = new PackItemClips(gun, grenadeNodes);
        this.skins = skins;
    }

    @Nullable
    @Override
    public GemRenderGltfModel model(ItemStack stack, ItemDisplayContext ctx) {
        if (skins.isEmpty()) {
            return base();
        }
        if (gun != null) {
            GemRenderGltfModel m = base();
            return m == null ? null : skinned(stack, m);
        }
        // Skin models share skin 0's nodes: prepared once on it, not per stack's skin.
        var models = SkinModels.plain(display.model(), skins);
        GemRenderGltfModel first = models.getFirst().get();
        if (first != null && first != cached) {
            prepare(first);
        }
        GemRenderGltfModel m = first == null ? null : models.get(Skins.index(stack)).get();
        if (m == null) {
            GunModels.missed();
        }
        return GunModels.staged(m);
    }

    /** Model as authored. */
    @Nullable
    GemRenderGltfModel base() {
        GemRenderGltfModel m = GunModels.model(display.model());
        if (m != null && m != cached) {
            prepare(m);
        }
        return m;
    }

    /** Gun {@code base} in {@code stack}'s look (same nodes, palette and morphs); {@code base} while it loads. */
    GemRenderGltfModel skinned(ItemStack stack, GemRenderGltfModel base) {
        if (skins.isEmpty()) {
            return base;
        }
        int i = Skins.index(stack);
        if (skins.get(i).glow() == null && base.textures().contains(skins.get(i).texture())) {
            return base;
        }
        if (looks == null) {
            looks = SkinModels.plain(display.model(), skins);
        }
        GemRenderGltfModel look = looks.get(i).get();
        if (look == null) {
            GunModels.missed();
            return base;
        }
        GemRenderGltfModel m = GunModels.staged(look);
        return m == null ? base : m;
    }

    private void prepare(GemRenderGltfModel m) {
        cached = m;
        NodeTable t = m.layout().nodeTable();
        semanticGun = gun == null ? null : gun.semanticRig();
        int magSlot = gun == null ? -1 : role(t, RigRole.MAG_SOCKET);
        idlePalette = clips.load(m, gun == null ? -1 : role(t, RigRole.HELD_ROUND), body);
        if (gun != null) {
            Matrix4f muzzle = new Matrix4f(idlePalette[role(t, RigRole.MUZZLE)]);
            int port = role(t, RigRole.EJECT);
            fx = new PackItemFx(gun, idlePalette, muzzle, port >= 0 ? new Matrix4f(idlePalette[port]) : null, magSlot,
                    r -> role(t, r));
            mounts = new PackItemMounts(gun, semanticGun, idlePalette, magSlot);
            emptyRoundNodes(t);
        }
    }

    /** Round nodes without meshes of their own (children), as {@link GunRig} tells them. */
    private void emptyRoundNodes(NodeTable t) {
        int[] parents = t.parentSlots();
        List<int[]> empty = new ArrayList<>();
        gun.parts().roundNodes().forEach((name, count) -> {
            int slot = t.slotOfName(name);
            if (slot >= 0 && Arrays.stream(parents).noneMatch(p -> p == slot)) {
                empty.add(new int[]{slot, count});
            }
        });
        roundSlots = empty.stream().mapToInt(e -> e[0]).toArray();
        roundCounts = empty.stream().mapToInt(e -> e[1]).toArray();
    }

    /** Last {@link #transform} pose: gun model -> pose space. */
    public Matrix4fc placed() {
        return placed;
    }

    /** Idle node globals, model space; null => model not loaded. */
    @Nullable
    public Matrix4f[] idlePalette() {
        return idlePalette;
    }

    /**
     * Semantic role frame on the idle palette the held gun is drawn with, model units; null => no such role. Grip roles:
     * armed {@link Underbarrel}'s own when it has them; launcher's left => host magazine hold; else left =>
     * {@link GunPoser#grip} override.
     */
    @Nullable
    public Matrix4f idleFrame(ItemStack stack, ItemDisplayContext ctx, RigRole role, Matrix4f out) {
        GemRenderGltfModel m = model(stack, ctx);
        if (m == null || semanticGun == null || !semanticGun.has(role)) return null;
        out.set(idlePalette[role(m.layout().nodeTable(), role)]);
        GunState s = Guns.state(stack);
        List<Slot> under = (role == RigRole.GRIP_RIGHT || role == RigRole.GRIP_LEFT)
                ? Underbarrel.selected(s) : null;
        if (under != null && Tree.mount(s.attachments(), under).def().semanticRig().has(role)) {
            MountRender.under(gun, s, idlePalette, out, role);
        } else if (role == RigRole.GRIP_LEFT && under != null && MountRender.launcherHold(s)
                && semanticGun.has(RigRole.MAG_SOCKET)) {
            out.setTranslation(MountRender.magHold(idlePalette[role(m.layout().nodeTable(), RigRole.MAG_SOCKET)],
                    gun.metresPerUnit(), SOCKET));
        } else if (role == RigRole.GRIP_LEFT) {
            GunPoser.Grip grip = GunPoser.grip(gun, s);
            if (grip != null) out.mul(grip.delta());
        }
        return out;
    }

    private int role(NodeTable table, RigRole role) {
        if (!semanticGun.has(role)) {
            return -1;
        }
        int slot = table.slotOfName(semanticGun.require(role).gltfNodeName());
        if (slot < 0) {
            throw new IllegalStateException(gun.id() + ": semantic " + role.key() + " absent from loaded model");
        }
        return slot;
    }

    @Nullable
    @Override
    public GltfAnimation clip(ItemStack stack, ItemDisplayContext ctx) {
        return clips.clip(stack);
    }

    @Override
    public float seconds(ItemStack stack, ItemDisplayContext ctx, float partialTick) {
        return clips.idleTime();
    }

    /** Fitted attachments and loaded chambers of the idle gun, at the pose {@link #transform} just placed it. */
    public void mounts(ItemStack stack, ItemDisplayContext ctx, int light, int overlay) {
        if (mounts != null) {
            mounts.draw(stack, ctx, light, overlay, placed);
            chambers(stack, ctx, light);
        }
    }

    /** Rounds and cases on the empty round nodes (cylinders, launcher tubes); the held round stays hidden. */
    private void chambers(ItemStack stack, ItemDisplayContext ctx, int light) {
        if (roundSlots.length == 0 || !GunLogic.internalFeed(gun)) {
            return;
        }
        GunState s = Guns.state(stack);
        if (s.mag().isPresent()) {
            return;
        }
        int cases = GunLogic.cylinder(gun) ? s.spent() : 0;
        HeldRounds.idle(roundSlots, roundCounts, idlePalette, s.internal(), cases,
                cases == 0 ? null : MuzzleFx.defaultRound(gun, s), placed, light, PackItemMounts.pass(ctx));
    }

    /** Idle gun with its attachments and magazine carried in both hands; null => not a gun / model not loaded. */
    @Nullable
    public CarryLook.Load carried(ItemStack stack) {
        GemRenderGltfModel m = gun == null ? null : base();
        if (m == null) {
            return null;
        }
        if (carriedOf != m) {
            carriedOf = m;
            Matrix4f frame = new Matrix4f().rotateY((float) Math.PI).scale(gun.metresPerUnit());
            grips = CarryGrips.load(m, idlePalette, frame, (pose, buffers, light, hand) -> { });
            carriedFrame = frame;
        }
        return new CarryLook.Load(grips.front(), grips.rear(), (pose, buffers, light, hand) -> {
            ItemDisplayContext ctx = hand ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIXED;
            placed.set(pose.last().pose()).mul(carriedFrame);
            Float apart = stack.get(GunContent.APART.get());
            DirectRenderer.submitPalette(skinned(stack, m), apart == null ? idlePalette : apart(m, apart), null, placed, light, OverlayTexture.NO_OVERLAY,
                    tint(stack, ctx), PackItemMounts.pass(ctx), variant(stack, ctx), TextureSlots.NONE, DrawLook.BODY,
                    Paint.NONE, 0, null);
            if (apart == null) {
                mounts(stack, ctx, light, OverlayTexture.NO_OVERLAY);
            }
        });
    }

    private Matrix4f[] apart(GemRenderGltfModel m, float share) {
        Vector3f still = idlePalette[role(m.layout().nodeTable(), RigRole.BREECH)].getTranslation(new Vector3f());
        Matrix4f[] out = Arrays.stream(idlePalette).map(Matrix4f::new).toArray(Matrix4f[]::new);
        float[] box = new float[6];
        for (int i = 0; i < m.bounds().size(); i++) {
            m.bounds().box(i, box);
            Matrix4f node = out[m.bounds().slot(i)];
            Vector3f away = node.transformPosition(new Vector3f(box[0] + box[3], box[1] + box[4], box[2] + box[5]).mul(0.5F))
                    .sub(still);
            away.mul(share * Math.min(1, APART_REACH_M / (away.length() * gun.metresPerUnit())));
            node.translateLocal(away.x, away.y, away.z);
        }
        return out;
    }

    /** Debug node overlay of the idle gun at the last {@link #transform}; nothing until a gun model is loaded. */
    public void nodes(ItemStack stack, ViewObserver view) {
        if (mounts != null) {
            mounts.nodes(stack, cached.layout().nodeTable(), placed, view);
        }
    }

    @Nullable
    public GunDef gun() {
        return gun;
    }

    /** Third-person posed draw ({@code ThirdPersonGuns}): lasers + weapon lights from {@code palette} at the last {@link #transform}. */
    public void held(ItemStack stack, Matrix4f[] palette) {
        mounts.lasers(stack, palette, placed);
    }

    @Override
    public void transform(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        transformInner(stack, ctx, pose);
        placed.set(pose.last().pose());
        DrawProbe probe = DrawProbe.PROBE.get();
        if (probe.on() && (ctx == ItemDisplayContext.GROUND || ctx == ItemDisplayContext.FIXED)) {
            probe.placed(ctx == ItemDisplayContext.FIXED, placed, body);
        }
    }

    private void transformInner(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        switch (ctx) {
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                Entity drawn = ThirdPersonAnim.drawing();
                Matrix4fc seat = ThirdPersonArmAdapter.seat(drawn instanceof Player p ? p : null);
                if (seat != null && gun != null) {
                    pose.last().pose().set(seat);
                    pose.last().normal().set(seat).normal();
                } else if (stack.getItem() instanceof PackMagazineItem mag && display.thirdPerson() != null) {
                    boolean left = ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                    MagRig rig = GunModels.magRig(mag.def());
                    if (rig == null) return;
                    HeldPose.arm(left, HELD.identity());
                    rig.inFist(left, HeldPose.MW_UNIT * HeldPose.THIRD_PERSON_SCALE * display.thirdPerson().scale().x(), HELD);
                    pose.mulPose(HELD);
                } else {
                    transformHeldPose(ctx, pose);
                }
                if (fx != null && drawn != null) {
                    fx.drawn(drawn, stack, pose.last().pose());
                }
                grip(pose.last().pose());
            }
            case GROUND -> mw(pose, display.ground());
            case FIXED -> {
                if (display.frame() == null && stack.getItem() instanceof PackMagazineItem) {
                    fit(pose, display.gui());
                } else {
                    mw(pose, display.frame());
                }
            }
            default -> fit(pose, display.gui());
        }
    }

    /** Apply just the third-person weapon transform, without rendering side effects (FX and rig probes). */
    public void transformHeldPose(ItemDisplayContext ctx, PoseStack pose) {
        if (ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND) return;
        pose.mulPose(HeldPose.thirdPerson(display.thirdPerson(), ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                HELD.identity()));
    }

    /** Rigging test: held body box. Entity pose stack = camera-relative. */
    private void grip(Matrix4f at) {
        DrawProbe probe = DrawProbe.PROBE.get();
        if (!(ThirdPersonAnim.drawing() instanceof Player p)) {
            return;
        }
        probe.hands(p, at);
        if (!probe.on()) {
            return;
        }
        probe.held(p, at, body);
    }

    /** Idle body box through the {@code GROUND} transform (min xyz, max xyz); null => model not loaded yet. */
    @Nullable
    public float[] groundBox(ItemStack stack) {
        GemRenderGltfModel m = model(stack, ItemDisplayContext.GROUND);
        if (m == null) {
            return null;
        }
        if (groundBoxOf != m) {
            PoseStack p = new PoseStack();
            mw(p, display.ground());
            groundBox = PackItemBody.box(p.last().pose(), body);
            groundBoxOf = m;
        }
        return groundBox;
    }

    private static void mw(PoseStack pose, @Nullable Transform t) {
        pose.mulPose(HeldPose.display(t, HELD.identity()));
    }

    /** Slot icon: {@link #ICON_TILT}, muzzle up, sized and centred so gun, attachments and magazine fit the cell. */
    void tilt(ItemStack stack, PoseStack pose) {
        if (model(stack, ItemDisplayContext.GUI) == null) {
            return;
        }
        PoseStack at = new PoseStack();
        at.mulPose(Axis.ZP.rotationDegrees(ICON_TILT));
        fit(at, display.gui());
        Matrix4f m = at.last().pose();
        float[] b = PackItemBody.box(m, body);
        mounts.grow(stack, m, b);
        float k = Math.min(ICON_MAX_SCALE, 1 / Math.max(b[3] - b[0], b[4] - b[1]));
        pose.scale(k, k, k);
        pose.translate(-(b[0] + b[3]) / 2, -(b[1] + b[4]) / 2, 0);
        pose.mulPose(Axis.ZP.rotationDegrees(ICON_TILT));
    }

    /** Body box centred, longest side = {@link PackItemBody#GUI_FILL} of the cell, then the gui transform about the centre. */
    /** GUI context: body width, height in cells; null => model not loaded yet. */
    @Nullable
    public float[] guiSize() {
        if (idlePalette == null) {
            return null;
        }
        PoseStack at = new PoseStack();
        fit(at, display.gui());
        float[] b = PackItemBody.box(at.last().pose(), body);
        return new float[]{b[3] - b[0], b[4] - b[1]};
    }

    private void fit(PoseStack pose, @Nullable Transform t) {
        if (t != null) {
            pose.translate(t.translate().x(), t.translate().y(), t.translate().z());
            pose.mulPose(Axis.XP.rotationDegrees(t.rotate().x()));
            pose.mulPose(Axis.YP.rotationDegrees(t.rotate().y()));
            pose.mulPose(Axis.ZP.rotationDegrees(t.rotate().z()));
            pose.scale(t.scale().x(), t.scale().y(), t.scale().z());
        }
        float k = PackItemBody.guiScale(body);
        pose.scale(k, k, k);
        pose.translate(-(body[0] + body[3]) / 2, -(body[1] + body[4]) / 2, -(body[2] + body[5]) / 2);
    }
}
