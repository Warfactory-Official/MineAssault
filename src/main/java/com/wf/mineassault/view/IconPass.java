package com.wf.mineassault.view;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL33C;

/** Supersampled item picture -> atlas cell: exposed to one brightness, lit from the upper left, thin dark contour. */
final class IconPass {
    /** Supersampling per axis. */
    static final int SAMPLES = 4;
    /** Width of the lit edge and of the contour, GUI px; at least one screen px. */
    private static final float EDGE = 0.4F;

    /** vGamma: brings the item's mean brightness to TARGET; bright items stay as they are. */
    private static final String VERTEX = """
            #version 330 core
            uniform sampler2D uItem;
            flat out float vGamma;
            const float TARGET = 0.5;
            const float MIN_GAMMA = 0.42;
            void main() {
                gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
                ivec2 size = textureSize(uItem, 0);
                vec2 sum = vec2(0.0);
                for (int y = 1; y < size.y; y += 3) {
                    for (int x = 1; x < size.x; x += 3) {
                        vec4 c = texelFetch(uItem, ivec2(x, y), 0);
                        sum += c.a * vec2(max(c.r, max(c.g, c.b)), 1.0);
                    }
                }
                float mean = clamp(sum.x / max(sum.y, 1.0), 0.01, 0.95);
                vGamma = clamp(log(TARGET) / log(mean), MIN_GAMMA, 1.0);
            }
            """;
    /** uEdge: lit edge and contour width, output px. Straight alpha out. */
    private static final String FRAGMENT = """
            #version 330 core
            uniform sampler2D uItem;
            uniform ivec2 uOrigin;
            uniform float uEdge;
            flat in float vGamma;
            out vec4 color;
            const int N = 4;
            const float FLOOR = 0.06;
            const float LIT = 0.7;
            const float SHADED = 0.25;
            const float CONTOUR = 0.8;
            const vec3 CONTOUR_COLOR = vec3(0.03);

            vec4 item(ivec2 p) {
                return any(lessThan(p, ivec2(0))) || any(greaterThanEqual(p, textureSize(uItem, 0))) ? vec4(0.0)
                        : texelFetch(uItem, p, 0);
            }

            /** Brightest channel through the curve, hue and saturation kept: a per-channel lift washes colours out. */
            vec3 exposed(vec3 c) {
                float v = max(max(c.r, max(c.g, c.b)), 1e-3);
                return c * (FLOOR + (1.0 - FLOOR) * pow(v, vGamma)) / v;
            }

            void main() {
                ivec2 base = (ivec2(gl_FragCoord.xy) - uOrigin) * N;
                int steps = max(1, int(round(uEdge * float(N))));
                vec4 sum = vec4(0.0);
                for (int y = 0; y < N; y++) {
                    for (int x = 0; x < N; x++) {
                        ivec2 p = base + ivec2(x, y);
                        vec4 c = item(p);
                        if (c.a <= 0.0) {
                            continue;
                        }
                        float lit = 0.0;
                        float shaded = 0.0;
                        for (int k = 1; k <= steps; k++) {
                            int d = int(round(float(k) * 0.7071));
                            lit += max(c.a - item(p + ivec2(-d, d)).a, 0.0);
                            shaded += max(c.a - item(p + ivec2(d, -d)).a, 0.0);
                        }
                        vec3 rgb = exposed(c.rgb);
                        rgb = mix(rgb, min(rgb * 1.9 + 0.12, 1.0), LIT * lit / float(steps));
                        rgb *= 1.0 - SHADED * shaded / float(steps);
                        sum += vec4(rgb * c.a, c.a);
                    }
                }
                sum /= float(N * N);
                int reach = int(ceil((uEdge + 0.5) * float(N)));
                float nearest = 1e6;
                for (int y = -reach; y < N + reach; y++) {
                    for (int x = -reach; x < N + reach; x++) {
                        if (item(base + ivec2(x, y)).a > 0.5) {
                            nearest = min(nearest, length(vec2(x, y) + 0.5 - 0.5 * float(N)) / float(N));
                        }
                    }
                }
                // Barrels thinner than a pixel stay solid.
                float a = pow(sum.a, 0.65);
                float contour = CONTOUR * clamp(uEdge + 0.5 - nearest, 0.0, 1.0) * (1.0 - a);
                vec3 rgb = sum.a > 0.0 ? sum.rgb / sum.a : vec3(0.0);
                float outA = a + contour;
                color = outA > 0.0 ? vec4((rgb * a + CONTOUR_COLOR * contour) / outA, outA) : vec4(0.0);
            }
            """;

    private static int program;
    private static int vao;
    private static int origin;
    private static int edge;

    private IconPass() {
    }

    /** {@code guiScale}: screen px per GUI px. Leaves {@code atlas} bound for writing. */
    static void run(RenderTarget item, RenderTarget atlas, int x, int y, int size, int guiScale) {
        if (program == 0) {
            create();
        }
        int previousProgram = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
        int previousVao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
        atlas.bindWrite(false);
        RenderSystem.viewport(x, y, size, size);
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0);
        RenderSystem.bindTexture(item.getColorTextureId());
        GL33C.glUseProgram(program);
        GL33C.glUniform2i(origin, x, y);
        GL33C.glUniform1f(edge, Math.max(1, guiScale * EDGE));
        GL33C.glBindVertexArray(vao);
        GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
        GL33C.glBindVertexArray(previousVao);
        GL33C.glUseProgram(previousProgram);
        RenderSystem.bindTexture(0);
        RenderSystem.enableDepthTest();
    }

    private static void create() {
        int vertex = shader(GL33C.GL_VERTEX_SHADER, VERTEX);
        int fragment = shader(GL33C.GL_FRAGMENT_SHADER, FRAGMENT);
        program = GL33C.glCreateProgram();
        GL33C.glAttachShader(program, vertex);
        GL33C.glAttachShader(program, fragment);
        GL33C.glLinkProgram(program);
        if (GL33C.glGetProgrami(program, GL33C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("item icon program: " + GL33C.glGetProgramInfoLog(program));
        }
        GL33C.glDeleteShader(vertex);
        GL33C.glDeleteShader(fragment);
        // uItem stays at its default, unit 0.
        origin = GL33C.glGetUniformLocation(program, "uOrigin");
        edge = GL33C.glGetUniformLocation(program, "uEdge");
        vao = GL33C.glGenVertexArrays();
    }

    private static int shader(int type, String source) {
        int id = GL33C.glCreateShader(type);
        GL33C.glShaderSource(id, source);
        GL33C.glCompileShader(id);
        if (GL33C.glGetShaderi(id, GL33C.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("item icon shader: " + GL33C.glGetShaderInfoLog(id));
        }
        return id;
    }
}
