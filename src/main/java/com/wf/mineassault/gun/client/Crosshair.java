package com.wf.mineassault.gun.client;

import com.wf.ahf.stance.AhfStance;
import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.aim.client.FreeLook;
import com.wf.mineassault.fire.ShotRules;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import com.wf.mineassault.pack.client.ClientConfig;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Hip crosshair sized by the current spread cone ({@code ShotRules.cone}): plus (gap = cone radius) or circle
 * (radius = cone radius), at the barrel vanishing point. GUI px.
 */
public final class Crosshair {
    /** Plus gap / circle radius floor: ticks never merge. */
    static final float MIN_GAP = 2;
    static final float TICK = 4;
    static final float TAU_S = 0.08F;
    private static final int FILL = 0xE6F2F2EA;
    private static final int RIM = 0x99141412;

    /** Server rule ({@link ServerRulesEvent}); true until the server says otherwise. */
    static boolean hipAllowed = true;
    @Nullable
    private static GunState shapeState;
    private static GunDef.Crosshair shape = GunDef.Crosshair.PLUS;
    /** {@link #shapeState}'s armed weapon. */
    @Nullable
    private static Underbarrel.Armed armed;
    @Nullable
    private static Round shapeRound;
    private static float radius = -1;
    /** Third-person reticle: block / entity reach of the shot ray, blocks; beyond => the ray's far point. */
    static final double REACH = 512;
    /** Miss: projected this far along the ray, blocks; camera parallax there under 0.01 deg. */
    static final double FAR = 8192;
    private static final float[] AT = new float[2];
    private static long lastNanos;

    private Crosshair() {
    }

    static void onRules(ServerRulesEvent r) {
        hipAllowed = r.hipCrosshair();
    }

    /** Pack override, else circle for pellets or an unpowered explosive, else plus (rifles, rockets). */
    static GunDef.Crosshair shape(@Nullable GunDef.Crosshair pack, int pellets, boolean motor, boolean explosive) {
        if (pack != null) {
            return pack;
        }
        return pellets > 1 || explosive && !motor ? GunDef.Crosshair.CIRCLE : GunDef.Crosshair.PLUS;
    }

    /** Screen radius of a cone of half-angle {@code deg} at vertical FOV {@code fovDeg}, {@code height} px tall. */
    static float px(float deg, float fovDeg, float height) {
        return (float) (Math.tan(Math.toRadians(deg)) / Math.tan(Math.toRadians(fovDeg) / 2) * height / 2);
    }

    static float approach(float cur, float target, float dt) {
        return cur < 0 ? target : target + (cur - target) * (float) Math.exp(-dt / TAU_S);
    }

    /**
     * At hip in first person when the server allows it, at the barrel ray's vanishing point
     * ({@link ViewPort#vanish}; none this frame => centre, none under free look; shots blocked => none). Third person
     * rear: {@link #thirdPerson} per {@link ClientConfig#THIRD_PERSON_RETICLE}, aimed or not; server hip rule ignored.
     */
    public record Hip() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float bx, float by, float bw, float bh) {
                    Minecraft mc = Minecraft.getInstance();
                    GunItem held = LocalGun.held();
                    LocalPlayer p = mc.player;
                    if (mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK) {
                        if (held != null && p != null && ClientConfig.THIRD_PERSON_RETICLE.get()
                                && p.getMainHandItem().getItem() == held
                                && !ViewPort.get().offAim(LocalGun.sprint(ev.partialTick), LocalGun.shouldered(ev.partialTick))) {
                            thirdPerson(ev.canvas, p, held.def(), LocalGun.state(p.getMainHandItem()), ev.partialTick);
                        }
                        return;
                    }
                    float[] c = ViewPort.get().vanish();
                    if (held == null || p == null || !hipAllowed || LocalGun.shouldered(ev.partialTick) > 0 || c[2] < 0
                            || c[2] == 0 && FreeLook.away() > 0
                            || !mc.options.getCameraType().isFirstPerson() || p.getMainHandItem().getItem() != held) {
                        return;
                    }
                    var win = mc.getWindow();
                    double k = win.getGuiScale();
                    float x = c[2] == 0 ? win.getGuiScaledWidth() / 2F : (float) (c[0] / k);
                    float y = c[2] == 0 ? win.getGuiScaledHeight() / 2F : (float) (c[1] / k);
                    Crosshair.draw(ev.canvas, p, held.def(), LocalGun.state(p.getMainHandItem()), ev.partialTick, x, y);
                }
            };
        }
    }

    /**
     * Third person: the camera is off the shot line (orbit + shoulder shift), so the reticle is where the next shot's
     * ray ({@link LocalGun#shotRay}, from the clipped muzzle) meets a block or entity, projected; miss => far point.
     */
    private static void thirdPerson(Canvas c, LocalPlayer p, GunDef def, GunState s, float pt) {
        Vec3[] ray = LocalGun.shotRay(p, def, s, pt);
        Vec3 eye = p.getEyePosition(pt);
        Vec3 from = ShotRules.clip(p, eye, ray[0]);
        Vec3 to = from.add(ray[1].scale(REACH));
        HitResult block = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = block.getType() == HitResult.Type.MISS ? null : block.getLocation();
        Vec3 reach = end == null ? to : end;
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p.level(), p, from, reach,
                new AABB(from, reach).inflate(1), e -> !e.isSpectator() && e.isPickable() && e != p.getVehicle(), 0F);
        Vec3 point = hit != null ? hit.getLocation() : end != null ? end : from.add(ray[1].scale(FAR));
        if (!ViewPort.get().project(point, AT)) {
            return;
        }
        double k = Minecraft.getInstance().getWindow().getGuiScale();
        draw(c, p, def, s, pt, (float) (AT[0] / k), (float) (AT[1] / k));
    }

    /** At GUI {@code (x, y)}; {@code def} + {@code s} = host gun, shape + spread of its armed weapon. */
    static void draw(Canvas c, LocalPlayer p, GunDef def, GunState s, float pt, float x, float y) {
        if (s != shapeState) {
            shapeState = s;
            armed = Underbarrel.armed(def, s);
            Round r = next(armed.def(), armed.state());
            shapeRound = r;
            shape = shape(armed.def().crosshair(), r == null ? 1 : r.pellets(), r != null && r.motor() != null,
                    r != null && r.explosive() != null);
        }
        if (shape == GunDef.Crosshair.NONE) {
            return;
        }
        float cone = ShotRules.cone(armed.def(), armed.state(), shapeRound, AhfStance.posture(p), LocalGun.ads(pt),
                ShotRules.moving(p.getX() - p.xo, p.getZ() - p.zo), LocalGun.air(), p.level().getGameTime(),
                Durability.client(), !p.getOffhandItem().isEmpty());
        var win = Minecraft.getInstance().getWindow();
        float target = Math.max(px(cone, ViewPort.get().worldFov(), win.getHeight()) / (float) win.getGuiScale(),
                MIN_GAP);
        long now = System.nanoTime();
        radius = approach(radius, target, Mth.clamp((now - lastNanos) / 1e9F, 0, 0.25F));
        lastNanos = now;
        if (shape == GunDef.Crosshair.CIRCLE) {
            c.ring(x, y, radius, 2, RIM);
            c.ring(x, y, radius, 1, FILL);
        } else {
            for (int i = 0; i < 4; i++) {
                float dx = i == 0 ? 1 : i == 1 ? -1 : 0, dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                c.line(x + dx * (radius - 0.5F), y + dy * (radius - 0.5F), x + dx * (radius + TICK + 0.5F),
                        y + dy * (radius + TICK + 0.5F), 2, RIM);
                c.line(x + dx * radius, y + dy * radius, x + dx * (radius + TICK), y + dy * (radius + TICK), 1, FILL);
            }
        }
    }

    /** Round of the next shot, else chambered, else top of the feed; none loaded => null. */
    @Nullable
    private static Round next(GunDef def, GunState s) {
        GunLogic.Shot sh = GunLogic.consume(def, s);
        ResourceLocation id = sh != null ? sh.round() : s.chamber().orElse(null);
        if (id == null) {
            MagContents feed = s.mag().map(MagRef::contents).orElse(s.internal());
            id = feed.isEmpty() ? null : feed.top();
        }
        return id == null ? null : Round.orNull(id);
    }
}
