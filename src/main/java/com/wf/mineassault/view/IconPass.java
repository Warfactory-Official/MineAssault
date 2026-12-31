package com.wf.mineassault.view;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL33C;

/** Supersampled item picture -> atlas cells: box-filtered with dark tones lifted, and the coverage of a rim around it. */
final class IconPass {
    /** Supersampling per axis. */
    static final int SAMPLES = 4;
    /** Rim width, GUI px; at least {@link #MIN_RIM} screen px. */
    private static final float RIM = 0.25F;
    private static final float MIN_RIM = 0.75F;

    private static final String VERTEX = """
            #version 330 core
            void main() {
                gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
            }
            """;
    /** uRim: rim width, output px. uCoverage: rim coverage instead of the item (straight alpha). */
    private static final String FRAGMENT = """
            #version 330 core
            uniform sampler2D uItem;
            uniform ivec2 uOrigin;
            uniform float uRim;
            uniform bool uCoverage;
            out vec4 color;
            const int N = 4;
            const float FLOOR = 0.102;
            const float GAMMA = 0.62;
            void main() {
                ivec2 base = (ivec2(gl_FragCoord.xy) - uOrigin) * N;
                ivec2 top = textureSize(uItem, 0) - 1;
                if (uCoverage) {
                    int reach = int(ceil((uRim + 0.5) * float(N)));
                    float nearest = 1e6;
                    for (int y = -reach; y < N + reach; y++) {
                        for (int x = -reach; x < N + reach; x++) {
                            ivec2 p = base + ivec2(x, y);
                            if (all(greaterThanEqual(p, ivec2(0))) && all(lessThanEqual(p, top))
                                    && texelFetch(uItem, p, 0).a > 0.5) {
                                nearest = min(nearest, length(vec2(x, y) + 0.5 - 0.5 * float(N)) / float(N));
                            }
                        }
                    }
                    color = vec4(clamp(uRim + 0.5 - nearest, 0.0, 1.0));
                    return;
                }
                vec4 sum = vec4(0.0);
                for (int y = 0; y < N; y++) {
                    for (int x = 0; x < N; x++) {
                        sum += texelFetch(uItem, base + ivec2(x, y), 0);
                    }
                }
                sum /= float(N * N);
                float a = sum.a;
                vec3 item = a > 0.0 ? FLOOR + (1.0 - FLOOR) * pow(min(sum.rgb / a, 1.0), vec3(GAMMA)) : vec3(0.0);
                color = vec4(item, a);
            }
            """;

    private static int program;
    private static int vao;
    private static int origin;
    private static int rim;
    private static int coverage;

    private IconPass() {
    }

    /** Item at {@code (x, y)}, rim at {@code (x, rimY)}. {@code guiScale}: screen px per GUI px. Leaves {@code atlas} bound. */
    static void run(RenderTarget item, RenderTarget atlas, int x, int y, int rimY, int size, int guiScale) {
        if (program == 0) {
            create();
        }
        int previousProgram = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
        int previousVao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
        atlas.bindWrite(false);
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.activeTexture(GL33C.GL_TEXTURE0);
        RenderSystem.bindTexture(item.getColorTextureId());
        GL33C.glUseProgram(program);
        GL33C.glUniform1f(rim, Math.max(MIN_RIM, guiScale * RIM));
        GL33C.glBindVertexArray(vao);
        cell(x, y, size, false);
        cell(x, rimY, size, true);
        GL33C.glBindVertexArray(previousVao);
        GL33C.glUseProgram(previousProgram);
        RenderSystem.bindTexture(0);
        RenderSystem.enableDepthTest();
    }

    private static void cell(int x, int y, int size, boolean rimCoverage) {
        RenderSystem.viewport(x, y, size, size);
        GL33C.glUniform2i(origin, x, y);
        GL33C.glUniform1i(coverage, rimCoverage ? 1 : 0);
        GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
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
        rim = GL33C.glGetUniformLocation(program, "uRim");
        coverage = GL33C.glGetUniformLocation(program, "uCoverage");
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
