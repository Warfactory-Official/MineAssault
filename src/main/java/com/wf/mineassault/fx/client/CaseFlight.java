package com.wf.mineassault.fx.client;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.particle.*;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.wflib.cam.api.client.FeedPass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Spent cases in free flight, drawn rigid until their first contact (any spin axis; the {@link CaseKind} body tumbles
 * about a horizontal axis only and spawns upright), then handed to that particle for bounce, rest and fade.
 * Client thread; clock = {@link ParticleClock}.
 */
final class CaseFlight {
    static final int MAX = 96;
    /** Not drawn past this (blocks); landing still handed over. */
    static final double DRAW_REACH = 64;
    /** Handover spinPhase search steps over [0, 2 pi). */
    static final int PHASE_STEPS = 48;

    /** {@code w}: world angular velocity (rad/s); {@code q0}: case +Y = mouth. */
    private record Flight(CaseKind kind, float t0, double x, double y, double z, Vector3f v, Quaternionf q0, Vector3f w,
                          ParticleCollision.Contact c, ParticleStyle style) {
    }

    private static final List<Flight> FLIGHTS = new ArrayList<>();
    /** {@code restPalette} allocates per call; keys freed with the model (reload). */
    private static final Map<GemRenderGltfModel, Matrix4f[]> PALETTES = new WeakHashMap<>();
    private static final Matrix4f M = new Matrix4f(), CENTRE = new Matrix4f();
    private static final Quaternionf Q = new Quaternionf();
    private static final Vector3f P = new Vector3f(), Y = new Vector3f(), V = new Vector3f();
    /** Harness: cases handed over, last handover attitude error (rad). */
    static int landed;
    static float lastHandoverError;

    private CaseFlight() {
    }

    /** False => full: caller spawns the particle at once. */
    static boolean launch(CaseKind kind, ParticleStyle style, double x, double y, double z, Vector3f v, Quaternionf q0,
                          Vector3f w, ParticleCollision.Contact c) {
        if (FLIGHTS.size() >= MAX) {
            return false;
        }
        FLIGHTS.add(new Flight(kind, ParticleClock.seconds(), x, y, z, v, q0, w, c, style));
        return true;
    }

    static void reset() {
        FLIGHTS.clear();
    }

    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || FLIGHTS.isEmpty()) {
            return;
        }
        ClientLevel level = FxWorld.currentLevel();
        if (level == null) {
            FLIGHTS.clear();
            return;
        }
        boolean main = !FeedPass.active();
        float now = ParticleClock.seconds();
        Vec3 cam = e.getCamera().getPosition();
        for (int i = 0; i < FLIGHTS.size(); ) {
            Flight f = FLIGHTS.get(i);
            float age = now - f.t0;
            boolean over = age >= f.c.contactAge() || age >= f.c.life();
            if (main && over) {
                FLIGHTS.remove(i);
                if (f.c.hits()) {
                    land(level, f);
                }
                continue;
            }
            i++;
            if (over) {
                continue;
            }
            ParticleMotion.position(f.style, P.zero(), f.v, Math.max(0, age), P);
            double px = f.x + P.x, py = f.y + P.y, pz = f.z + P.z;
            if (cam.distanceToSqr(px, py, pz) > DRAW_REACH * DRAW_REACH) {
                continue;
            }
            GemRenderGltfModel model = f.kind.model();
            if (model == null) {
                continue;
            }
            attitude(f, Math.max(0, age), Q);
            M.translation((float) (px - cam.x), (float) (py - cam.y), (float) (pz - cam.z)).rotate(Q)
                    .scale(CaseKind.SCALE).mul(f.kind.centred(CENTRE));
            int light = LevelRenderer.getLightColor(level, BlockPos.containing(px, py, pz));
            DirectRenderer.submitPalette(model, PALETTES.computeIfAbsent(model, GemRenderGltfModel::restPalette), null, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                    DirectPass.LEVEL, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        }
    }

    private static Quaternionf attitude(Flight f, float age, Quaternionf out) {
        float rate = f.w.length();
        return rate < 1e-6F ? out.set(f.q0)
                : out.rotationAxis(rate * age, f.w.x / rate, f.w.y / rate, f.w.z / rate).mul(f.q0);
    }

    /** Contact reached: the particle from the impact point on its rebound, phase nearest the flight attitude. */
    private static void land(ClientLevel level, Flight f) {
        float t = f.c.contactAge();
        ParticleMotion.position(f.style, P.zero(), f.v, t, P);
        double x = f.x + P.x, y = f.y + P.y, z = f.z + P.z;
        ParticleEmitter em = FxWorld.emitter(f.kind, x, y, z);
        if (em == null) {
            return;
        }
        ParticleMotion.velocity(f.style, f.v, t, V);
        ParticleCollision.reflect(V, f.c.normal(), f.style.restitution, f.style.friction, V);
        attitude(f, t, Q).transform(Y.set(0, 1, 0));
        float phase = phase(V.x, V.z, Y);
        lastHandoverError = (float) Math.acos(Math.min(1, bodyY(V.x, V.z, phase, P).dot(Y)));
        landed++;
        em.spawn(LevelContactProbe.of(level), x, y, z, V.x, V.y, V.z, CaseKind.LIFE - t, CaseKind.SCALE,
                phase, 1, f.kind.radius() * CaseKind.SCALE,
                ParticleLook.lit(level, x, y, z, ParticleLook.WHITE));
    }

    /** BODY spinPhase whose spawn +Y lies nearest {@code y} for spawn heading {@code (vx, vz)}. */
    static float phase(float vx, float vz, Vector3f y) {
        float best = 0, dot = -2;
        Vector3f s = new Vector3f();
        for (int i = 0; i < PHASE_STEPS; i++) {
            float p = (float) (i * 2 * Math.PI / PHASE_STEPS);
            float d = bodyY(vx, vz, p, s).dot(y);
            if (d > dot) {
                dot = d;
                best = p;
            }
        }
        return best;
    }

    /** {@code gemrender_bodyBasis} +Y at age 0. */
    static Vector3f bodyY(float vx, float vz, float phase, Vector3f out) {
        float len = (float) Math.sqrt(vx * vx + vz * vz);
        float hx = len > 1e-6F ? vx / len : 0, hz = len > 1e-6F ? vz / len : 1;
        float c = (float) Math.cos(phase), s = (float) Math.sin(phase);
        float fx = hx * c - hz * s, fz = hx * s + hz * c;
        float a = 2 * phase, ca = (float) Math.cos(a), sa = (float) Math.sin(a);
        return out.set(fx * sa, ca, fz * sa);
    }
}
