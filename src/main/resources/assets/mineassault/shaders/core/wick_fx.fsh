#version 150

// One quad per element. data: r = kind (0 flame, .5 sparks, 1 smoke), g = seed, b = age, a = strength.
// Output is premultiplied: alpha covers the background (flame and sparks too, or a bright sky washes them white),
// colour beyond alpha adds light.

in vec2 p;
in vec4 data;

uniform float GameTime;

out vec4 fragColor;

float hash(vec2 v) {
    return fract(sin(dot(v, vec2(127.1, 311.7))) * 43758.5453);
}

float noise(vec2 v) {
    vec2 i = floor(v), f = fract(v);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + 1.0), f.x), f.y);
}

float fbm(vec2 v) {
    return 0.55 * noise(v) + 0.3 * noise(v * 2.1) + 0.15 * noise(v * 4.3);
}

void main() {
    float t = GameTime * 1200.0 + data.g * 37.0;
    if (data.r < 0.25) {
        // teardrop: narrow at the top, torn upward by scrolling noise
        float h = p.y * 0.5 + 0.5;
        // b = 1: a lighter's flame, steadier, with the blue foot of clean-burning fuel
        float lick = (fbm(vec2(p.x * 2.5, p.y * 2.0 - t * 7.0)) - 0.5) * (1.0 - 0.7 * data.b);
        float width = 0.62 * sqrt(clamp(1.0 - h, 0.0, 1.0)) * smoothstep(0.0, 0.3, h);
        float x = p.x + lick * 0.7 * h;
        float body = smoothstep(width, width * 0.35, abs(x));
        float core = body * smoothstep(mix(0.6, 0.95, data.b), 0.15, h);
        vec3 c = mix(vec3(1.0, 0.28, 0.03), vec3(1.0, 0.72, 0.18), body * (1.0 - h));
        c = mix(c, vec3(1.0, 0.96, 0.82), core);
        c = mix(c, vec3(0.22, 0.48, 1.0), data.b * smoothstep(0.45, 0.12, h));
        float glow = 0.18 * exp(-3.5 * dot(p, p));
        fragColor = vec4((c * body + vec3(1.0, 0.45, 0.1) * glow) * data.a, body * 0.9 * data.a);
    } else if (data.r < 0.75) {
        float r = length(p);
        float a = atan(p.y, p.x);
        float c = 0.0;
        // twelve rays, each re-thrown on its own short cycle
        for (int i = 0; i < 12; i++) {
            float n = float(i);
            float cycle = t * (5.0 + 3.0 * hash(vec2(n, 1.0))) + hash(vec2(n, 2.0));
            float age = fract(cycle);
            float dir = 6.2831853 * hash(vec2(n, floor(cycle)));
            float off = atan(sin(a - dir), cos(a - dir));
            float head = 0.15 + 0.85 * age;
            c += smoothstep(0.05, 0.0, abs(off) * r) * smoothstep(0.28, 0.0, abs(r - head)) * (1.0 - age);
        }
        float core = exp(-28.0 * r * r) * (0.75 + 0.25 * noise(vec2(t * 30.0, 0.0)));
        vec3 rgb = vec3(1.0, 0.72, 0.3) * c * 1.6 + vec3(1.0, 0.9, 0.65) * core + vec3(1.0, 0.4, 0.08) * exp(-6.0 * r * r) * 0.35;
        fragColor = vec4(rgb * data.a, clamp(c + core, 0.0, 1.0) * 0.85 * data.a);
    } else {
        float age = data.b;
        float n = fbm(p * 2.2 + vec2(data.g * 17.0, -t * 0.9));
        float body = smoothstep(1.0, 0.2, length(p) + (n - 0.5) * 1.1) * smoothstep(0.25, 0.75, n + 0.15);
        float alpha = body * data.a;
        vec3 c = mix(vec3(0.32, 0.30, 0.28), vec3(0.66, 0.66, 0.68), age) * (0.8 + 0.4 * n);
        fragColor = vec4(c * alpha, alpha);
    }
    // flame and sparks write depth: their faint fringe must not
    if (fragColor.a < (data.r < 0.75 ? 0.12 : 0.004)) {
        discard;
    }
}
