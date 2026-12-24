package com.wf.mineassault.grenade.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Shader-drawn flame, sparks and smoke ({@code mineassault:wick_fx}) as camera-facing quads. Stateless: every element
 * is a function of time, so the same calls serve the viewmodel, a third-person hand and a thrown entity.
 */
public final class WickFx extends RenderType {
    @Nullable
    private static ShaderInstance shader;
    private static final TransparencyStateShard PREMULTIPLIED = new TransparencyStateShard("wick_premultiplied", () -> {
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
    }, () -> {
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
    });
    /** Smoke blends and leaves depth alone; flame and sparks write it, or what is drawn after paints over them. */
    private static final RenderType SMOKY = type("mineassault_wick_smoke", COLOR_WRITE);
    private static final RenderType HOT = type("mineassault_wick_flame", COLOR_DEPTH_WRITE);

    private static RenderType type(String name, WriteMaskStateShard write) {
        return RenderType.create(name, DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 1536, false,
                false, RenderType.CompositeState.builder()
                        .setShaderState(new RenderStateShard.ShaderStateShard(() -> shader))
                        .setTransparencyState(PREMULTIPLIED)
                        .setWriteMaskState(write)
                        .setCullState(NO_CULL)
                        .createCompositeState(false));
    }

    /** Flush what was put into a shared buffer source outside the hand / entity passes. */
    static void end(MultiBufferSource.BufferSource buffers) {
        buffers.endBatch(SMOKY);
        buffers.endBatch(HOT);
    }

    private static final float FLAME = 0, SPARKS = 0.5F, SMOKE = 1;
    private static final int PUFFS = 7;

    private WickFx() {
        super("", DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 0, false, false, () -> {
        }, () -> {
        });
    }

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterShadersEvent.class, e -> {
            try {
                e.registerShader(new ShaderInstance(e.getResourceProvider(), MineAssault.id("wick_fx"),
                        DefaultVertexFormat.POSITION_TEX_COLOR), s -> shader = s);
            } catch (Exception x) {
                LogUtils.getLogger().error("wick_fx shader unavailable", x);
            }
        });
    }

    public static boolean ready() {
        return shader != null;
    }

    /** A lighter's flame standing on {@code base}: blue at the foot; {@code size} = half height. */
    static void lighterFlame(MultiBufferSource buffers, Matrix4f pose, Vector3fc base, float size, float seed) {
        Vector3f at = new Vector3f(0, size * 0.85F, 0).add(base);
        quad(buffers.getBuffer(HOT), pose, at, new Quaternionf(), size * 0.6F, size, FLAME, seed, 1, 1);
    }

    static void sparks(MultiBufferSource buffers, Matrix4f pose, Vector3fc at, float size, float seed) {
        quad(buffers.getBuffer(HOT), pose, at, new Quaternionf(), size, size, SPARKS, seed, 0, 1);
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
        VertexConsumer smoke = buffers.getBuffer(SMOKY);
        for (int i = 0; i < PUFFS; i++) {
            float age = frac(seconds * 0.9F + (float) i / PUFFS + seed);
            float sway = (float) Math.sin(age * 6 + i * 2.4F) * age * size * 1.2F;
            Vector3f at = new Vector3f(trail).mul(age * size * 7).add(tip).add(side.x * sway, side.y * sway,
                    side.z * sway);
            float r = size * (0.5F + 1.9F * age);
            quad(smoke, pose, at, face, r, r, SMOKE, frac(seed + i * 0.137F), age,
                    0.55F * (1 - age) * Math.min(1, age * 6));
        }
        VertexConsumer out = buffers.getBuffer(HOT);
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
            out.addVertex(pose, at.x() + x.x * u + y.x * v, at.y() + x.y * u + y.y * v, at.z() + x.z * u + y.z * v)
                    .setUv(u, v).setColor(kind, seed, age, strength);
        }
    }
}
