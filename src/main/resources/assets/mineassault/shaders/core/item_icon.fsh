#version 150

// Items in the lower half, rim coverage in the upper.
uniform sampler2D Sampler0;
// Target as it was before the icon.
uniform sampler2D Sampler1;
uniform vec4 ColorModulator;

in vec2 uv;
out vec4 fragColor;

const int REACH = 6;
const vec4 LIGHT_RIM = vec4(0.588, 0.612, 0.651, 0.85);
const vec4 DARK_RIM = vec4(0.07, 0.075, 0.085, 0.85);
// Equally far from both rims; vanilla slot = 0.545 => dark.
const float SWITCH = 0.34;

float background() {
    ivec2 at = ivec2(gl_FragCoord.xy);
    ivec2 top = textureSize(Sampler1, 0) - 1;
    vec3 sum = vec3(0.0);
    for (int y = -REACH; y <= REACH; y += 3) {
        for (int x = -REACH; x <= REACH; x += 3) {
            sum += texelFetch(Sampler1, clamp(at + ivec2(x, y), ivec2(0), top), 0).rgb;
        }
    }
    return dot(sum / 25.0, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec4 color = texture(Sampler0, uv);
    float coverage = texture(Sampler0, uv + vec2(0.0, 0.5)).r;
    if (coverage > 0.0 && color.a < 1.0) {
        vec4 rim = mix(LIGHT_RIM, DARK_RIM, smoothstep(SWITCH - 0.03, SWITCH + 0.03, background()));
        float under = rim.a * coverage * (1.0 - color.a);
        float alpha = color.a + under;
        color = vec4((color.rgb * color.a + rim.rgb * under) / max(alpha, 1e-4), alpha);
    }
    color *= ColorModulator;
    if (color.a < 0.1) {
        discard;
    }
    fragColor = color;
}
