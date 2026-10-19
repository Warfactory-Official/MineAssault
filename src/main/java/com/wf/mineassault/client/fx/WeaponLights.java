package com.wf.mineassault.client.fx;

import com.wf.gemrender.light.LightCookie;
import com.wf.gemrender.light.LightSink;
import com.wf.gemrender.light.Lights;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.client.view.WeaponPose;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.Flashlight;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.client.cam.FeedPass;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Weapon lights (gun or attachment {@code flashlight} frames, attachment without => {@code mount}) -> GemRender
 * shadowed spots, one frame late (lights are collected before the frame's draws). First
 * person: mount frames in main camera view space from the last hand frame, placed with this frame's camera (as
 * {@link LaserRender}). Third person: world frames from the last held-item draw. Holder not drawn last frame => eye +
 * look.
 */
public final class WeaponLights {
    /** Fallback source below / ahead of the eye, blocks. */
    static final float EYE_DROP = 0.25F, EYE_AHEAD = 0.4F;

    private record Beam(double x, double y, double z, Vector3f dir, Vector3f up, Flashlight light) {
    }

    private static List<Beam> viewNext = new ArrayList<>(), view = new ArrayList<>();
    private static Map<Integer, List<Beam>> worldNext = new HashMap<>(), world = new HashMap<>();
    private static final Map<ResourceLocation, LightCookie> COOKIES = new HashMap<>();
    private static final Matrix4f M = new Matrix4f();
    /** Harness: spots submitted by the last collect; by source. */
    static int submitted, fromView, fromWorld, fromEye;
    /** Harness overrides of the spill: strength (NaN = the client option), half angle (NaN = the default), shadowed. */
    public static volatile double spillTest = Double.NaN;
    public static volatile float spillOuterTest = Float.NaN;
    public static volatile boolean spillShadowTest = true;

    private WeaponLights() {
    }

    public static void register() {
        Lights.register(WeaponLights::collect);
    }

    public static void onFrame(RenderFrameEvent.Pre e) {
        List<Beam> v = view;
        view = viewNext;
        viewNext = v;
        viewNext.clear();
        Map<Integer, List<Beam>> w = world;
        world = worldNext;
        worldNext = w;
        worldNext.clear();
    }

    /** Hand frame: {@code toView} = model -> main camera view space (-Z forward), metres. */
    public static void view(SemanticRig rig, Matrix4f[] palette, Matrix4fc toView, Flashlight f) {
        beams(viewNext, rig, palette, toView, f, 0, 0, 0);
    }

    /** Held-item draw, main pass only: {@code toCamera} = model -> camera-relative world. */
    public static void world(int owner, SemanticRig rig, Matrix4f[] palette, Matrix4fc toCamera, Flashlight f) {
        if (FeedPass.active()) {
            return;
        }
        Vec3 c = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        beams(worldNext.computeIfAbsent(owner, k -> new ArrayList<>(1)), rig, palette, toCamera, f, c.x, c.y, c.z);
    }

    private static void beams(List<Beam> out, SemanticRig rig, Matrix4f[] palette, Matrix4fc to, Flashlight f,
                              double ox, double oy, double oz) {
        List<SemanticInterface> frames = rig.interfaces(RigRole.FLASHLIGHT);
        if (frames.isEmpty()) {
            out.add(beam(palette[rig.require(RigRole.MOUNT).nodeSlot()], to, f, ox, oy, oz));
        }
        for (SemanticInterface i : frames) {
            out.add(beam(palette[i.require(RigRole.FLASHLIGHT).nodeSlot()], to, f, ox, oy, oz));
        }
    }

    private static Beam beam(Matrix4f node, Matrix4fc to, Flashlight f, double ox, double oy, double oz) {
        M.set(to).mul(node);
        return new Beam(ox + M.m30(), oy + M.m31(), oz + M.m32(),
                M.transformDirection(new Vector3f(0, 0, -1)).normalize(),
                M.transformDirection(new Vector3f(0, 1, 0)).normalize(), f);
    }

    private static void collect(LightSink sink, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        submitted = fromView = fromWorld = fromEye = 0;
        if (!FeedPass.active()) {
            FlashlightFlare.clear();
        }
        if (mc.level == null || mc.player == null) {
            return;
        }
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        if (firstPerson && !view.isEmpty() && shining(mc.player.getMainHandItem())) {
            Camera eye = mc.gameRenderer.getMainCamera();
            Quaternionf q = WeaponPose.camera(eye.getYRot(), eye.getXRot(), eye.getRoll(), new Quaternionf());
            Vec3 e = eye.getPosition();
            for (Beam b : view) {
                Vector3f at = new Vector3f((float) b.x, (float) b.y, (float) b.z).rotate(q);
                submit(sink, e.x + at.x, e.y + at.y, e.z + at.z, new Vector3f(b.dir).rotate(q),
                        new Vector3f(b.up).rotate(q), b.light, false);
                fromView++;
            }
        }
        for (Player p : mc.level.players()) {
            boolean local = p == mc.player;
            if (local && firstPerson && fromView > 0 || !shining(p.getMainHandItem())) {
                continue;
            }
            List<Beam> beams = world.get(p.getId());
            if (beams != null) {
                for (Beam b : beams) {
                    submit(sink, b.x, b.y, b.z, b.dir, b.up, b.light, true);
                    fromWorld++;
                }
                continue;
            }
            Flashlight f = ((GunItem) p.getMainHandItem().getItem()).def().parts().flashlight();
            if (f == null) {
                f = first(Guns.state(p.getMainHandItem()).attachments());
            }
            Vec3 e = p.getEyePosition(partialTick);
            Vector3f look = p.getViewVector(partialTick).toVector3f();
            Vector3f up = p.getUpVector(partialTick).toVector3f();
            submit(sink, e.x + look.x * EYE_AHEAD - up.x * EYE_DROP, e.y + look.y * EYE_AHEAD - up.y * EYE_DROP,
                    e.z + look.z * EYE_AHEAD - up.z * EYE_DROP, look, up, f, true);
            fromEye++;
        }
        submitted = fromView + fromWorld + fromEye;
    }

    private static boolean shining(ItemStack stack) {
        return stack.getItem() instanceof GunItem g && WeaponLight.shining(g.def(), Guns.state(stack));
    }

    @Nullable
    private static Flashlight first(Map<Slot, Mount> level) {
        for (Mount m : level.values()) {
            Flashlight f = m.def().flashlight() != null ? m.def().flashlight() : first(m.children());
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    /** {@code flare}: a lamp other people see (not the first-person view's own, which shines away from the eye). */
    private static void submit(LightSink sink, double x, double y, double z, Vector3f dir, Vector3f up, Flashlight f,
                               boolean flare) {
        if (flare && !FeedPass.active()) {
            FlashlightFlare.add(x, y, z, dir, f);
        }
        sink.spot(x, y, z, dir, up, f.range(), f.inner(), f.outer(), f.color(), f.intensity(),
                COOKIES.computeIfAbsent(f.cookie(), Lights::cookie), true, f.ir());
        double spill = Double.isNaN(spillTest) ? com.wf.mineassault.client.ClientConfig.FLASHLIGHT_SPILL.get() : spillTest;
        if (spill > 0 && !f.ir()) {
            sink.spot(x, y, z, dir, up, Math.min(f.range(), Flashlight.SPILL_RANGE), 0,
                    Float.isNaN(spillOuterTest) ? Flashlight.SPILL_OUTER : spillOuterTest,
                    f.color(), (float) (f.intensity() * Flashlight.SPILL_FRACTION * spill), null, spillShadowTest, false,
                    Flashlight.SPILL_SOFTNESS);
        }
    }
}
