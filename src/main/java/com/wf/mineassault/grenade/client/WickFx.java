package com.wf.mineassault.grenade.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.platform.gfx.QuadShader;
import net.minecraft.client.renderer.MultiBufferSource;
import net.neoforged.bus.api.IEventBus;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Shader-drawn flame, sparks and smoke ({@code mineassault:wick_fx}) as camera-facing quads. Stateless: every element
 * is a function of time, so the same calls serve the viewmodel, a third-person hand and a thrown entity.
 */
public final class WickFx {
    private static final QuadShader SHADER = QuadShader.plain(MineAssault.id("wick_fx"));
    /** Smoke blends and leaves depth alone; flame and sparks write it, or what is drawn after paints over them. */
    private static final QuadShader.Pass SMOKY = SHADER.premultiplied("smoke", false);
    private static final QuadShader.Pass HOT = SHADER.premultiplied("flame", true);

    /** Flush what was put into a shared buffer source outside the hand / entity passes. */
    static void end(MultiBufferSource.BufferSource buffers) {
        SMOKY.end(buffers);
        HOT.end(buffers);
    }

    private static final float FLAME = 0, SPARKS = 0.5F, SMOKE = 1;
    private static final int PUFFS = 7;

    private WickFx() {
    }

    static void register(IEventBus modBus) {
        SHADER.register(modBus);
    }

    public static boolean ready() {
        return SHADER.ready();
    }

    /** A lighter's flame standing on {@code base}: blue at the foot; {@code size} = half height. */
    static void lighterFlame(MultiBufferSource buffers, Matrix4f pose, Vector3fc base, float size, float seed) {
        Vector3f at = new Vector3f(0, size * 0.85F, 0).add(base);
        quad(HOT.begin(buffers), pose, at, new Quaternionf(), size * 0.6F, size, FLAME, seed, 1, 1);
    }

    static void sparks(MultiBufferSource buffers, Matrix4f pose, Vector3fc at, float size, float seed) {
        quad(HOT.begin(buffers), pose, at, new Quaternionf(), size, size, SPARKS, seed, 0, 1);
    }

    /** A plain flame standing on {@code base}; {@code size} = half height. */
    private static void flame(VertexConsumer out, Matrix4f pose, Vector3fc base, Quaternionf face, float size,
                             float seed) {
        Vector3f up = face.transform(new Vector3f(0, size * 0.8F, 0));
        quad(out, pose, up.add(base), face, size * 0.6F, size, FLAME, seed, 0, 1);
    }

    /**
     * A burning wick at {@code tip}: flame, spitting sparks and a smoke trail along {@code trail} (unit, pose space),
     * all scaled by {@code size} (roughly the spark radius). {@code seconds} drives the puffs.
     */
    public static void burning(MultiBufferSource buffers, Matrix4f pose, Vector3fc tip, Quaternionf face, Vector3fc trail,
                               float size, float seconds, float seed) {
        Vector3f side = face.transform(new Vector3f(1, 0, 0));
        VertexConsumer smoke = SMOKY.begin(buffers);
        for (int i = 0; i < PUFFS; i++) {
            float age = frac(seconds * 0.9F + (float) i / PUFFS + seed);
            float sway = (float) Math.sin(age * 6 + i * 2.4F) * age * size * 1.2F;
            Vector3f at = new Vector3f(trail).mul(age * size * 7).add(tip).add(side.x * sway, side.y * sway,
                    side.z * sway);
            float r = size * (0.5F + 1.9F * age);
            quad(smoke, pose, at, face, r, r, SMOKE, frac(seed + i * 0.137F), age,
                    0.55F * (1 - age) * Math.min(1, age * 6));
        }
        VertexConsumer out = HOT.begin(buffers);
        flame(out, pose, tip, face, size * 0.7F, seed);
        quad(out, pose, tip, face, size, size, SPARKS, seed, 0, 1);
    }

    private static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    private static void quad(VertexConsumer out, Matrix4f pose, Vector3fc at, Quaternionf face, float halfW,
                             float halfH, float kind, float seed, float age, float strength) {
        Vector3f x = face.transform(new Vector3f(halfW, 0, 0));
        Vector3f y = face.transform(new Vector3f(0, halfH, 0));
        for (int i = 0; i < 4; i++) {
            int u = i == 1 || i == 2 ? 1 : -1;
            int v = i >= 2 ? 1 : -1;
            QuadShader.vertex(out, pose, at.x() + x.x * u + y.x * v, at.y() + x.y * u + y.y * v,
                    at.z() + x.z * u + y.z * v, u, v, kind, seed, age, strength);
        }
    }
}
