package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.gun.MagLoad;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.client.MagLoadClient;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Main-hand magazine in first person: held up in the off hand, mouth up; {@link MagLoadClient}'s session packs it with
 * the main hand, one {@link MagPacking#stroke} per round. Main arm left => mirrored.
 */
public final class MagViewmodel {
    /** Boxless belt: hand under its top, m; links hanging out under the hand. */
    private static final float HOLD_LOOSE = 0.10F;
    private static final int LOOSE = 12;
    private static final float WORK_S = 0.2F, LEAVE_S = 0.35F, EQUIP_DROP = 0.6F;

    private static final PackingPose POSE = new PackingPose();
    private static final PackingSway SWAY = new PackingSway();
    private static final Matrix4f VIEW = new Matrix4f(), MOUTH = POSE.mouth, M = new Matrix4f(), UPPER = new Matrix4f(),
            LOWER = new Matrix4f(), LINK = new Matrix4f();
    private static final Vector3f[] WRIST = {new Vector3f(), new Vector3f()}, SHOULDER = {new Vector3f(), new Vector3f()};
    private static final Vector3f ELBOW = new Vector3f(), X = new Vector3f(), BODY = new Vector3f();

    @Nullable
    private static MagazineDef packedFor;
    private static MagPacking packing;
    /** Main hand's last working pose, mouth frame, and the round in it: carried off screen when the session ends. */
    private static final Vector3f LAST_HAND = new Vector3f(), LAST_BASE = new Vector3f();
    @Nullable
    private static ResourceLocation carried;
    /** {@link #carried} exists: magazine not full, player still has one. */
    private static boolean real;
    /** Rounds in at the last stroke: another count since => {@link #carried} is not in the hand. */
    private static int seen;
    private static float work, leave = 1;
    private static float drawnAt;

    private MagViewmodel() {
    }

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || e.isCanceled() || !(p.getMainHandItem().getItem() instanceof PackMagazineItem)) return;
        boolean main = e.getHand() == InteractionHand.MAIN_HAND;
        ItemStack stack = main ? e.getItemStack() : p.getMainHandItem();
        if (!(stack.getItem() instanceof PackMagazineItem item)) return;
        MagRig rig = item.def().display().model() == null ? null : GunModels.magRig(item.def());
        PlayerArms arms = PlayerArms.get();
        if (rig == null && item.def().belt() == null || arms == null) return;
        e.setCanceled(true);
        if (main) draw(e, p, stack, item.def(), rig, arms);
    }

    private static void draw(RenderHandEvent e, LocalPlayer p, ItemStack stack, MagazineDef def, @Nullable MagRig rig, PlayerArms arms) {
        float pt = e.getPartialTick(), dt = step(p.tickCount + pt);
        int light = e.getPackedLight();
        boolean mirrored = ThirdPersonArmAdapter.leftHanded(p);
        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, pt, VIEW);
        MagLoadClient.Active session = MagLoadClient.active();
        if (session != null && session.item() != stack.getItem()) session = null;
        work = Math.clamp(work + (session != null ? dt / WORK_S : -dt / LEAVE_S), 0, 1);
        MagContents c = MagFill.contents(stack);

        boolean belt = def.belt() != null;
        boolean pan = !belt && rig != null && rig.pan();
        boolean pressing = session != null && carried != null && packing != null;
        SWAY.step(dt, pressing ? session.preset() == null ? -0.35F * packing.push : packing.push : 0, pressing ? packing.meet : 0,
                pressing ? packing.out : 0);
        POSE.mouth(belt, pan, mirrored, MagPacking.smooth(work), -EQUIP_DROP * e.getEquipProgress(), SWAY);
        GemRenderGltfModel link = belt ? GunModels.model(def.belt().link()) : null;
        GemRenderGltfModel bare = belt ? GunModels.model(def.belt().empty()) : null;
        if (packedFor != def) {
            if (belt && link == null) return;
            packedFor = def;
            packing = belt ? new BeltPacking(Ammo.calibre(def.calibre()), def.belt().pitch(), rear(link))
                    : new MagPacking(Ammo.calibre(def.calibre()));
            if (rig != null && packing instanceof BeltPacking b) {
                b.depth(-rig.beltMouth.m31() * def.metresPerUnit());
            }
        }
        if (packing instanceof BeltPacking b) b.side = mirrored ? -1 : 1;
        BODY.set(0, -HOLD_LOOSE, 0);
        if (rig != null) BODY.set(rig.loadFrame(M.identity())).mul(def.metresPerUnit());
        int workArm = mirrored ? 1 : 0;
        POSE.hold(belt && !mirrored ? BODY.x : 0, -BODY.y, belt, pan, mirrored, arms.lengths, SHOULDER[1 - workArm], WRIST[1 - workArm]);
        boolean clip = rig != null && rig.clip;
        int stackTop = c.total();
        float pushed = 0;
        if (session != null) {
            boolean unload = session.preset() == null;
            float x = MagLoadClient.progress(pt);
            carried = unload ? c.top() : MagLoad.next(c, session.preset(), def.perLink());
            real = unload || stackTop < c.capacity(def.perLink()) && carried != null && new PlayerRounds(p).count(carried) > 0;
            int n = unload ? stackTop - 1 : stackTop;
            if (carried != null) {
                packing.stroke(n, unload ? 1 - x : x);
                pushed = packing.pushed;
                float below = clip ? rig.below(n) : 0;
                packing.hand.y += below;
                packing.base.y += below;
                float away = 1 - MagPacking.smooth(work);
                if (unload) {
                    // first round stays in the lips until the hand is there
                    if (work < 1) packing.seat(n, 0, packing.base).y += below;
                    packing.hand.lerp(park(mirrored), away);
                } else {
                    shift(packing, away, mirrored);
                }
                seen = c.total();
                LAST_HAND.set(packing.hand);
                if (packing.gripped) LAST_BASE.set(packing.base);
                else LAST_BASE.set(packing.hand).add(packing.rel);
                if (unload) stackTop--;
            }
            leave = 0;
        } else {
            leave = Math.min(1, leave + dt / LEAVE_S);
            if (leave >= 1 || !real || c.total() != seen) carried = null;
            Vector3f park = park(mirrored);
            float t = leave * leave * (3 - 2 * leave);
            X.set(park).sub(LAST_HAND).mul(t);
            packing.hand.set(LAST_HAND).add(X);
            packing.base.set(LAST_BASE).add(X);
        }

        if (rig != null) {
            rig.loadFrame(M.set(VIEW).mul(MOUTH).scale(def.metresPerUnit()));
            rig.held(stackTop);
            DirectRenderer.submitPalette(rig.model, rig.palette, rig.morphs, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                    DirectPass.HAND, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        }
        if (packing instanceof BeltPacking b) {
            float drawn = session != null && carried != null ? b.drawn : 0;
            int out = rig != null ? b.shown() : b.shown() + LOOSE, filled = Math.min(stackTop, out);
            for (int k = 0; k < filled; k++) link(link, b, k + drawn, 1, light);
            int empties = Math.min(def.perLink() - stackTop, BeltPacking.BARE + 1);
            for (int k = filled; k < Math.min(out, def.perLink() - empties); k++) link(bare, b, k + drawn, 1, light);
            for (int k = 1; k <= empties; k++) link(bare, b, drawn - k, k > BeltPacking.BARE ? drawn : 1, light);
        } else if (!clip) {
            for (int k = 0; k < 3 && k < stackTop; k++) {
                int n = stackTop - 1 - k;
                round(c.at(n), packing.seat(n, k + pushed, X), 0, light);
            }
        }
        boolean working = session != null && carried != null || leave < 1;
        if (working && carried != null && packing.held && (real || !packing.gripped)) round(carried, packing.base, packing.tilt, light);

        POSE.shoulder(mirrored, mirrored, SHOULDER[workArm]);
        Quaternionf hand = null;
        if (working) {
            hand = POSE.fit(packing, mirrored, arms.lengths, SHOULDER[workArm], WRIST[workArm]);
        } else WRIST[workArm].set(PackingPose.PARK).mul(mirrored ? -1 : 1, 1, 1);
        for (int side = 0; side < 2; side++) {
            Quaternionf q = side == workArm ? hand : null;
            float twist = ArmViewPose.solve(WRIST[side], q, SHOULDER[side],
                    POSE.pole(side == 1, mirrored), arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(q, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, light, 0xFFFFFFFF, p);
    }

    /** {@link PackingPose#PARK} in the mouth frame. */
    private static Vector3f park(boolean mirrored) {
        Vector3f at = new Vector3f(PackingPose.PARK).mul(mirrored ? -1 : 1, 1, 1);
        return M.set(MOUTH).invertAffine().transformPosition(at);
    }

    private static void shift(MagPacking s, float w, boolean mirrored) {
        X.set(park(mirrored)).sub(s.hand).mul(w);
        s.hand.add(X);
        s.base.add(X);
    }

    private static void round(ResourceLocation kind, Vector3fc base, float tilt, int light) {
        HeldRounds.chamber(kind, false, M.set(VIEW).mul(MOUTH).translate(base).rotateX(tilt).rotateY((float) Math.PI), light, DirectPass.HAND);
    }

    /** {@code k}: places in from the rim; {@code size}: last bare link growing in. */
    private static void link(@Nullable GemRenderGltfModel model, BeltPacking b, float k, float size, int light) {
        if (model == null || size <= 0) return;
        M.set(VIEW).mul(MOUTH).mul(b.link(k, LINK)).scale(size);
        DirectRenderer.submit(model, null, 0, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF, DirectPass.HAND, VariantUv.NONE,
                TextureSlots.NONE, DrawLook.BODY);
    }

    /** Link model's rearmost point: the cartridge base. */
    private static float rear(GemRenderGltfModel link) {
        float[] box = new float[6];
        float z = 0;
        for (int i = 0; i < link.bounds().size(); i++) {
            link.bounds().box(i, box);
            z = Math.max(z, box[5]);
        }
        return z;
    }

    /** Seconds since the last draw; {@code ticks}: player age. */
    private static float step(float ticks) {
        float dt = Math.clamp((ticks - drawnAt) / 20, 0, 0.1F);
        drawnAt = ticks;
        return dt;
    }
}
