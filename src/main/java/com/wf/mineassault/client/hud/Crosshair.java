package com.wf.mineassault.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.view.ViewmodelRenderer;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.net.ServerRules;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.round.Round;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Hip crosshair sized by the current spread cone ({@code ServerFire.spread}): plus (gap = cone radius) or circle
 * (radius = cone radius), at the barrel vanishing point. GUI px.
 */
public final class Crosshair {
    /** Plus gap / circle radius floor: ticks never merge. */
    static final float MIN_GAP = 2;
    static final float TICK = 4;
    static final float TAU_S = 0.08F;
    static final int SEGMENTS = 48;
    private static final int FILL = 0xE6F2F2EA;
    private static final int RIM = 0x99141412;

    /** Server rule ({@link ServerRules}); true until the server says otherwise. */
    static boolean hipAllowed = true;
    @Nullable
    private static GunState shapeState;
    private static GunDef.Crosshair shape = GunDef.Crosshair.PLUS;
    private static float radius = -1;
    private static long lastNanos;

    private Crosshair() {
    }

    public static void onRules(ServerRules r) {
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

    /** At GUI {@code (x, y)}. */
    static void draw(GuiGraphics g, LocalPlayer p, GunDef def, GunState s, float pt, float x, float y) {
        if (s != shapeState) {
            shapeState = s;
            Round r = next(def, s);
            shape = shape(def.crosshair(), r == null ? 1 : r.pellets(), r != null && r.motor() != null,
                    r != null && r.explosive() != null);
        }
        if (shape == GunDef.Crosshair.NONE) {
            return;
        }
        boolean moving = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) > ServerFire.MOVING;
        float cone = ServerFire.spread(def, s, AhfStance.posture(p), LocalGun.ads(pt), moving);
        var win = Minecraft.getInstance().getWindow();
        float target = Math.max(px(cone, ViewmodelRenderer.worldFovNow(), win.getHeight()) / (float) win.getGuiScale(),
                MIN_GAP);
        long now = System.nanoTime();
        radius = approach(radius, target, Mth.clamp((now - lastNanos) / 1e9F, 0, 0.25F));
        lastNanos = now;
        VertexConsumer vc = g.bufferSource().getBuffer(RenderType.gui());
        Matrix4f m = g.pose().last().pose();
        if (shape == GunDef.Crosshair.CIRCLE) {
            ring(vc, m, x, y, radius - 1, radius + 1, RIM);
            ring(vc, m, x, y, radius - 0.5F, radius + 0.5F, FILL);
        } else {
            for (int i = 0; i < 4; i++) {
                float dx = i == 0 ? 1 : i == 1 ? -1 : 0, dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                tick(vc, m, x, y, dx, dy, radius - 0.5F, radius + TICK + 0.5F, 1, RIM);
                tick(vc, m, x, y, dx, dy, radius, radius + TICK, 0.5F, FILL);
            }
        }
        g.flush();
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

    /** Bar along {@code (dx, dy)} from {@code r0} to {@code r1}, half-width {@code w}. */
    private static void tick(VertexConsumer vc, Matrix4f m, float x, float y, float dx, float dy, float r0, float r1,
                             float w, int c) {
        float nx = -dy * w, ny = dx * w;
        quad(vc, m, x + dx * r0 + nx, y + dy * r0 + ny, x + dx * r1 + nx, y + dy * r1 + ny,
                x + dx * r1 - nx, y + dy * r1 - ny, x + dx * r0 - nx, y + dy * r0 - ny, c);
    }

    private static void ring(VertexConsumer vc, Matrix4f m, float x, float y, float r0, float r1, int c) {
        for (int i = 0; i < SEGMENTS; i++) {
            float a0 = Mth.TWO_PI * i / SEGMENTS, a1 = Mth.TWO_PI * (i + 1) / SEGMENTS;
            float c0 = Mth.cos(a0), s0 = Mth.sin(a0), c1 = Mth.cos(a1), s1 = Mth.sin(a1);
            quad(vc, m, x + c0 * r0, y + s0 * r0, x + c1 * r0, y + s1 * r0, x + c1 * r1, y + s1 * r1,
                    x + c0 * r1, y + s0 * r1, c);
        }
    }

    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1, float x2, float y2,
                             float x3, float y3, int c) {
        vc.addVertex(m, x0, y0, 0).setColor(c);
        vc.addVertex(m, x1, y1, 0).setColor(c);
        vc.addVertex(m, x2, y2, 0).setColor(c);
        vc.addVertex(m, x3, y3, 0).setColor(c);
    }
}
