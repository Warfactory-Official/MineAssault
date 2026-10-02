package com.wf.mineassault.client.item;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.ItemAppearance;
import com.wf.mineassault.client.fx.MuzzleFx;
import com.wf.mineassault.client.third.RigCheck;
import com.wf.mineassault.client.third.ThirdPersonAnim;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfAnimation;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeHide;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.PoseDriver;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.client.view.GunModels;
import com.wf.mineassault.client.view.MagRig;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.client.view.MountRender;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Transform;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Every non-first-person context of a pack item with a glTF: gun = idle pose with MW default-hidden nodes (flash;
 * magazine only while seated; a modeled magazine uses semantic MOUNT/MAG_SOCKET frames when present, otherwise
 * {@code ammoModel}). Display transforms in MW enhanced order ({@code RenderGunEnhanced.drawThirdGun}):
 * {@code T(pos) S(0.1 size) Ry(-y) Rx(-x) Rz(-z)}; GUI fits the posed body ({@link #fit}) to the cell. Parts parked
 * off the body in the idle pose (reload spares, e.g. {@code wz.g17 ammoModel_1} at y -65) hidden here.
 */
public final class PackItemAppearance implements ItemAppearance {
    static final float MW_UNIT = 0.1F;

    private final Display display;
    @Nullable
    private final GunDef gun;
    @Nullable
    private SemanticRig semanticGun;
    @Nullable
    private GemRenderGltfModel cached;
    @Nullable
    private GltfAnimation withMag;
    @Nullable
    private GltfAnimation withoutMag;
    private float idleTime;
    /** Idle-pose body box, model space: min xyz, max xyz. */
    private final float[] body = new float[6];
    /** {@link #groundBox} of model {@code groundBoxOf} (a reload swaps the model). */
    @Nullable
    private float[] groundBox;
    @Nullable
    private GemRenderGltfModel groundBoxOf;
    /** Cell fraction the body's longest side spans. */
    static final float GUI_FILL = 0.95F;
    /** Idle palette ({@link #mounts} frames); null => model not loaded. */
    @Nullable
    private Matrix4f[] idlePalette;
    /** Idle-pose muzzle / ejection sockets; null => none. */
    @Nullable
    private Matrix4f muzzle;
    @Nullable
    private Matrix4f eject;
    /** Magazine node ({@code ammoModel}) slot; -1 => none. */
    private int magSlot = -1;
    private int semanticMagSlot = -1;
    private final Matrix4f magPose = new Matrix4f();
    private final Matrix4f magMountInverse = new Matrix4f();
    /** Idle-pose {@code rightArmModel} node (rigging test grip); null => none. */
    @Nullable
    private Matrix4f rightArm;
    private final Matrix4f scratch = new Matrix4f();
    /** Pose of the last {@link #transform}: gun model space for {@link #mounts}. */
    private final Matrix4f placed = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    /** Socket farther than this from the drawn entity => not a world draw (inventory preview): no FX. */
    static final double FX_REACH = 4;
    private static final Vector3f GRIP = new Vector3f();

    public PackItemAppearance(Display display, @Nullable GunDef gun) {
        this.display = display;
        this.gun = gun;
    }

    @Nullable
    @Override
    public GemRenderGltfModel model(ItemStack stack, ItemDisplayContext ctx) {
        GemRenderGltfModel m = GunModels.model(display.model());
        if (m != null && m != cached) {
            prepare(m);
        }
        return m;
    }

    private void prepare(GemRenderGltfModel m) {
        cached = m;
        NodeTable t = m.layout().nodeTable();
        semanticGun = gun == null ? null : MineAssault.content().semanticRigs().get(gun.id());
        semanticMagSlot = semanticGun != null && semanticGun.has(RigRole.MAG_SOCKET)
                ? t.slotOfName(semanticGun.require(RigRole.MAG_SOCKET).gltfNodeName()) : -1;
        if (semanticGun != null && semanticGun.has(RigRole.MAG_SOCKET) && semanticMagSlot < 0) {
            throw new IllegalStateException(gun.id() + ": semantic mag_socket absent from loaded model");
        }
        GltfAnimation idle = null;
        idleTime = 0;
        List<PoseDriver> hide = new ArrayList<>();
        List<PoseDriver> hideMag = new ArrayList<>();
        if (gun != null) {
            List<GunDef.Segment> segs = gun.animations().get(GunAction.IDLE);
            if (segs != null) {
                GunDef.Segment s = segs.getFirst();
                idle = s.clip().equals("*") ? null : m.animation(s.clip());
                idleTime = s.playbackStart();
            }
            for (String n : gun.hide()) {
                hide.add(NodeHide.of(t, t.slotOfName(n)));
            }
            int flash = t.slotOfName("flashModel");
            if (flash >= 0) {
                hide.add(NodeHide.of(t, flash));
            }
            hideMag.addAll(hide);
            int mag = t.slotOfName("ammoModel");
            magSlot = mag;
            if (mag >= 0) {
                hideMag.add(NodeHide.of(t, mag));
            }
        }
        var palette = m.newPalette();
        GltfPose.evaluate(m.layout(), with(idle, hide), idleTime, palette);
        for (int slot : body(m.bounds(), palette, t, body)) {
            if (!t.isPosable(slot)) {
                continue; // skin palette slot or fixed node: no scale channel
            }
            hide.add(NodeHide.of(t, slot));
            hideMag.add(NodeHide.of(t, slot));
        }
        withMag = with(idle, hide);
        withoutMag = with(idle, hideMag);
        GltfPose.evaluate(m.layout(), withMag, idleTime, palette);
        idlePalette = palette;
        muzzle = null;
        eject = null;
        rightArm = null;
        if (gun != null) {
            int socket = roleOrLegacy(t, RigRole.MUZZLE, "socket_muzzle");
            if (socket >= 0) {
                muzzle = new Matrix4f(palette[socket]);
            }
            int port = roleOrLegacy(t, RigRole.EJECT, "socket_eject");
            if (port >= 0) {
                eject = new Matrix4f(palette[port]);
            }
            int arm = t.slotOfName("rightArmModel");
            rightArm = arm >= 0 ? new Matrix4f(palette[arm]) : null;
        }
    }

    private int roleOrLegacy(NodeTable table, RigRole role, String legacyName) {
        if (semanticGun == null) {
            return table.slotOfName(legacyName);
        }
        if (!semanticGun.has(role)) {
            return -1;
        }
        int slot = table.slotOfName(semanticGun.require(role).gltfNodeName());
        if (slot < 0) {
            throw new IllegalStateException(gun.id() + ": semantic " + role.key() + " absent from loaded model");
        }
        return slot;
    }

    /**
     * Posed boxes connected to the largest one (gaps under a quarter of its diagonal bridged) = the body; {@code out}
     * = its box (min xyz, max xyz). Returns the slots whose every box lies off the body (parked parts). {@code socket_*}
     * boxes left out (TACZ hand markers: meshes TACZ never draws).
     */
    static List<Integer> body(SkinnedBounds b, Matrix4f[] palette, NodeTable t, float[] out) {
        int n = b.size();
        float[][] lo = new float[n][3];
        float[][] hi = new float[n][3];
        float[] box = new float[6];
        Vector3f c = new Vector3f();
        int main = 0;
        float best = -1;
        for (int i = 0; i < n; i++) {
            if (t.nodeName(b.slot(i)).startsWith("socket_")) {
                continue; // lo = hi = 0: empty, neither body nor parked
            }
            java.util.Arrays.fill(lo[i], Float.POSITIVE_INFINITY);
            java.util.Arrays.fill(hi[i], Float.NEGATIVE_INFINITY);
            b.box(i, box);
            for (int k = 0; k < 8; k++) {
                palette[b.slot(i)].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                        box[(k & 4) != 0 ? 5 : 2], c);
                for (int a = 0; a < 3; a++) {
                    lo[i][a] = Math.min(lo[i][a], c.get(a));
                    hi[i][a] = Math.max(hi[i][a], c.get(a));
                }
            }
            float d = diag(lo[i], hi[i]);
            if (d > best) {
                best = d;
                main = i;
            }
        }
        float margin = best / 4;
        float[] ulo = lo[main].clone();
        float[] uhi = hi[main].clone();
        boolean[] in = new boolean[n];
        in[main] = true;
        for (boolean grew = true; grew; ) {
            grew = false;
            for (int i = 0; i < n; i++) {
                if (in[i] || diag(lo[i], hi[i]) < 1e-6F) {
                    continue;
                }
                boolean touches = true;
                for (int a = 0; a < 3; a++) {
                    touches &= lo[i][a] <= uhi[a] + margin && hi[i][a] >= ulo[a] - margin;
                }
                if (touches) {
                    in[i] = grew = true;
                    for (int a = 0; a < 3; a++) {
                        ulo[a] = Math.min(ulo[a], lo[i][a]);
                        uhi[a] = Math.max(uhi[a], hi[i][a]);
                    }
                }
            }
        }
        System.arraycopy(ulo, 0, out, 0, 3);
        System.arraycopy(uhi, 0, out, 3, 3);
        java.util.Set<Integer> onBody = new java.util.HashSet<>();
        java.util.Set<Integer> off = new java.util.TreeSet<>();
        for (int i = 0; i < n; i++) {
            if (in[i]) {
                onBody.add(b.slot(i));
            } else if (diag(lo[i], hi[i]) >= 1e-6F) {
                off.add(b.slot(i));
            }
        }
        off.removeAll(onBody);
        return new ArrayList<>(off);
    }

    private static float diag(float[] lo, float[] hi) {
        float x = hi[0] - lo[0];
        float y = hi[1] - lo[1];
        float z = hi[2] - lo[2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    @Nullable
    private static GltfAnimation with(@Nullable GltfAnimation clip, List<PoseDriver> extra) {
        if (extra.isEmpty()) {
            return clip;
        }
        PoseDriver[] d = extra.toArray(PoseDriver[]::new);
        return clip == null ? GltfAnimation.procedural("hide", d) : clip.with(d);
    }

    @Nullable
    @Override
    public GltfAnimation clip(ItemStack stack, ItemDisplayContext ctx) {
        MagRef m = gun == null ? null : Guns.state(stack).mag().orElse(null);
        return gun != null && (m == null || modelled(m)) ? withoutMag : withMag;
    }

    /** Seated magazine drawn from its own model at a semantic socket or legacy magazine node. */
    private boolean modelled(MagRef m) {
        return m.def().display().model() != null && (magSlot >= 0 || SemanticMount.canSeat(semanticGun,
                MineAssault.content().semanticRigs().get(m.def().id())));
    }

    @Override
    public float seconds(ItemStack stack, ItemDisplayContext ctx, float partialTick) {
        return idleTime;
    }

    /** Fitted attachments on the idle gun, at the pose {@link #transform} just placed it. */
    public void mounts(ItemStack stack, ItemDisplayContext ctx, int light, int overlay) {
        if (gun == null || cached == null || idlePalette == null) {
            return;
        }
        DirectPass pass = switch (ctx) {
            case GUI -> DirectPass.GUI;
            case FIRST_PERSON_LEFT_HAND, FIRST_PERSON_RIGHT_HAND -> DirectPass.HAND;
            default -> DirectPass.LEVEL;
        };
        MountRender.draw(gun, Guns.state(stack), cached.layout().nodeTable(), idlePalette, placed, light, overlay,
                pass, null);
        MagRef m = Guns.state(stack).mag().orElse(null);
        MagRig r = m != null && modelled(m) ? GunModels.magRig(m.def()) : null;
        if (r != null) {
            r.pose(m.contents().total());
            if (SemanticMount.canSeat(semanticGun, r.semantic)) {
                SemanticMount.seat(idlePalette[semanticMagSlot],
                        r.mountFrame(), scratch, magMountInverse);
                magPose.set(placed).mul(scratch);
            } else {
                magPose.set(placed).mul(idlePalette[magSlot]);
                GunDef.MagRender mr = gun.parts().magazineRender().get(m.def().id());
                if (mr != null && !mr.transforms().isEmpty()) {
                    MountRender.mw(magPose, mr.transforms().get(m.half()));
                }
            }
            DirectRenderer.submit(r.model, r.palette, r.morphs, magPose, light, overlay, 0xFFFFFFFF, pass,
                    VariantUv.NONE, Paint.NONE, 0, null);
        }
    }

    @Override
    public void transform(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        transformInner(stack, ctx, pose);
        placed.set(pose.last().pose());
        if (RigCheck.on() && (ctx == ItemDisplayContext.GROUND || ctx == ItemDisplayContext.FIXED)) {
            RigCheck.placed(ctx == ItemDisplayContext.FIXED, placed, body);
        }
    }

    private void transformInner(ItemStack stack, ItemDisplayContext ctx, PoseStack pose) {
        switch (ctx) {
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                // Back to the arm frame: undo ItemInHandLayer's Rx(-90) Ry(180) T(+-1/16, 0.125, -0.625).
                boolean left = ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                pose.translate((left ? 1 : -1) / 16F, -0.125F, 0.625F);
                pose.mulPose(Axis.YP.rotationDegrees(-180));
                pose.mulPose(Axis.XP.rotationDegrees(90));
                mw(pose, display.thirdPerson());
                fx(stack, pose.last().pose());
                grip(pose.last().pose());
            }
            case GROUND -> mw(pose, display.ground());
            case FIXED -> mw(pose, display.frame());
            default -> fit(pose, display.gui());
        }
    }

    /**
     * Rigging test: world point of the hand in the gun's {@code rightArmModel} frame, the vanilla right-arm cube's
     * hand end (px (-1, 10, 0)) through {@code ViewmodelRenderer.ARM_MAP}. Entity pose stack = camera-relative.
     */
    private void grip(Matrix4f at) {
        if (!RigCheck.on() || !(ThirdPersonAnim.drawing() instanceof Player p)) {
            return;
        }
        RigCheck.held(p, at, body);
        if (rightArm == null) {
            return;
        }
        Vector3f g = scratch.set(at).mul(rightArm).transformPosition(GRIP.set(10, 0.7F, 0));
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        RigCheck.grip(p, cam.add(g.x, g.y, g.z));
    }

    /** Muzzle FX of the entity being drawn ({@link ThirdPersonAnim#drawing}); {@code at}: camera-relative. */
    private void fx(ItemStack stack, Matrix4f at) {
        Entity e = ThirdPersonAnim.drawing();
        if (gun == null || cached == null || e == null) {
            return;
        }
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        Vec3 mz = socket(at, muzzle, cam);
        Vec3 ej = socket(at, eject, cam);
        Vec3 body = e.getPosition(pt);
        if (mz != null && mz.distanceToSqr(body) > FX_REACH * FX_REACH
                || ej != null && ej.distanceToSqr(body) > FX_REACH * FX_REACH) {
            return;
        }
        MuzzleFx.drawn(e, gun, Guns.state(stack), mz, ej, e.getViewVector(pt),
                Vec3.directionFromRotation(0, e.getViewYRot(pt) + 90), pt);
    }

    @Nullable
    private static Vec3 socket(Matrix4f at, @Nullable Matrix4f node, Vec3 cam) {
        if (node == null) {
            return null;
        }
        Vector3f p = at.transformPosition(node.getTranslation(TIP));
        return cam.add(p.x, p.y, p.z);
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
            groundBox = box(p.last().pose(), body);
            groundBoxOf = m;
        }
        return groundBox;
    }

    /** Axis-aligned box of {@code b} (min xyz, max xyz) through {@code m}. */
    public static float[] box(Matrix4f m, float[] b) {
        float[] out = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        Vector3f c = new Vector3f();
        for (int k = 0; k < 8; k++) {
            m.transformPosition(b[(k & 1) != 0 ? 3 : 0], b[(k & 2) != 0 ? 4 : 1], b[(k & 4) != 0 ? 5 : 2], c);
            for (int a = 0; a < 3; a++) {
                out[a] = Math.min(out[a], c.get(a));
                out[a + 3] = Math.max(out[a + 3], c.get(a));
            }
        }
        return out;
    }

    private static void mw(PoseStack pose, @Nullable Transform t) {
        if (t == null) {
            pose.scale(MW_UNIT, MW_UNIT, MW_UNIT);
            return;
        }
        pose.translate(t.translate().x(), t.translate().y(), t.translate().z());
        pose.scale(MW_UNIT * t.scale().x(), MW_UNIT * t.scale().y(), MW_UNIT * t.scale().z());
        pose.mulPose(Axis.YP.rotationDegrees(-t.rotate().y()));
        pose.mulPose(Axis.XP.rotationDegrees(-t.rotate().x()));
        pose.mulPose(Axis.ZP.rotationDegrees(-t.rotate().z()));
    }

    /** Body box centred, longest side = {@link #GUI_FILL} of the cell, then the gui transform about the centre. */
    private void fit(PoseStack pose, @Nullable Transform t) {
        if (t != null) {
            pose.translate(t.translate().x(), t.translate().y(), t.translate().z());
            pose.mulPose(Axis.XP.rotationDegrees(t.rotate().x()));
            pose.mulPose(Axis.YP.rotationDegrees(t.rotate().y()));
            pose.mulPose(Axis.ZP.rotationDegrees(t.rotate().z()));
            pose.scale(t.scale().x(), t.scale().y(), t.scale().z());
        }
        float longest = Math.max(body[3] - body[0], Math.max(body[4] - body[1], body[5] - body[2]));
        float k = longest > 0 ? GUI_FILL / longest : 1;
        pose.scale(k, k, k);
        pose.translate(-(body[0] + body[3]) / 2, -(body[1] + body[4]) / 2, -(body[2] + body[5]) / 2);
    }
}
