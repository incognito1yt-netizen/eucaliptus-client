#version 330

#moj_import <minecraft:dynamictransforms.glsl>

in vec3 vSkyDirection;

out vec4 fragColor;

// The dynamic uniform block has no free scalars left, so SkyNebulaRenderer packs
// the extra options into the otherwise unused texture matrix:
// TextureMat[0].x = pattern scale, .y = glow, .z = twinkle, .w = star density.
float gPatternScale = 1.0;
float gGlow = 1.0;
float gTwinkle = 1.0;
float gStarDensity = 1.0;

// ------------------------------------------------------------------ noise

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float hash13(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);

    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));

    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(vec2 p) {
    float sum = 0.0;
    float amplitude = 0.5;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);

    for (int i = 0; i < 5; i++) {
        sum += amplitude * valueNoise(p);
        p = rot * p * 2.03 + 17.17;
        amplitude *= 0.5;
    }

    return sum;
}

// ------------------------------------------------------------------ styles

vec3 nebulaSky(vec3 dir, float phase, vec3 tint) {
    // Project the view direction onto the noise plane instead of feeding
    // atan/asin spherical UVs. The equirectangular mapping had a hard seam on
    // the +-PI meridian (the whole sky was cut in half) and pinched the noise
    // into a starburst at the zenith; dir.xz has neither singularity, so the
    // pattern stays continuous over the entire dome.
    vec2 uv = vec2(dir.x * 2.2, dir.z * 2.2 + dir.y * 1.2) * gPatternScale;
    uv.x += phase * 0.035;

    vec2 q = vec2(
        fbm(uv + vec2(phase * 0.021, -phase * 0.013)),
        fbm(uv + vec2(5.2, 1.3) + vec2(-phase * 0.017, phase * 0.024))
    );

    vec2 r = vec2(
        fbm(uv + 3.4 * q + vec2(1.7, 9.2) + vec2(phase * 0.026, 0.0)),
        fbm(uv + 3.4 * q + vec2(8.3, 2.8) - vec2(0.0, phase * 0.019))
    );

    float f = fbm(uv + 3.2 * r);
    float swirl = fbm(vec2(uv.x * 1.7 - uv.y * 0.6, uv.y * 1.4 + uv.x * 0.4) + 5.0 * q + phase * 0.03);

    vec3 deep = vec3(0.030, 0.006, 0.062);
    vec3 violet = vec3(0.28, 0.05, 0.42);
    vec3 magenta = vec3(0.92, 0.12, 0.72);
    vec3 ember = vec3(1.00, 0.42, 0.20);

    vec3 color = mix(deep, violet, smoothstep(0.18, 0.72, f));
    color = mix(color, magenta, smoothstep(0.42, 0.88, swirl) * 0.85);
    color = mix(color, ember, smoothstep(0.62, 1.0, length(r)) * 0.55);
    color += tint * smoothstep(0.55, 1.0, q.x) * 0.35;

    float glow = smoothstep(0.12, 0.95, f) * (0.55 + 0.65 * q.y);
    // The dome is opaque and covers the whole sphere, so the nebula needs its own
    // dark base instead of relying on the vanilla sky colour underneath.
    vec3 base = mix(vec3(0.010, 0.008, 0.024), tint * 0.16,
            pow(1.0 - clamp(abs(dir.y), 0.0, 1.0), 3.0));
    return base + color * glow * gGlow;
}

vec3 auroraCurtains(vec3 dir, vec2 sph, float phase, vec3 low, vec3 high, vec3 ice, float drift) {
    float elevation = sph.y;

    // Sample the curtain noise on the azimuth circle instead of raw radians so
    // the pattern wraps seamlessly around the -PI/+PI seam.
    vec2 azimuthCircle = vec2(cos(sph.x), sin(sph.x));

    float n1 = fbm(azimuthCircle * (1.9 * gPatternScale) + vec2(elevation * 1.3 + 3.0 + phase * 0.05 + drift, elevation * 0.7));
    float n2 = fbm(azimuthCircle * (5.4 * gPatternScale) + vec2(elevation * 3.2 + 8.0 - phase * 0.08 + drift, -elevation * 1.6));

    float curtain = smoothstep(0.30, 0.66, n1) * smoothstep(0.14, 0.50, n2);
    // The curtains have to reach the horizon. With the old narrow band the lower sky
    // was left as a flat colour as soon as the player flew high enough to see it.
    float band = smoothstep(-0.22, 0.06, dir.y) * (1.0 - 0.75 * smoothstep(0.45, 1.0, dir.y));
    curtain *= band;

    vec3 color = mix(low, high, smoothstep(0.2, 0.9, n1));
    color += ice * smoothstep(0.55, 1.0, n2) * 0.7;

    // Extra haze hugging the horizon, textured by the same noise so the lowest part
    // of the sky keeps moving instead of reading as one solid gradient.
    float haze = (1.0 - smoothstep(0.0, 0.32, abs(elevation))) * (0.30 + 0.70 * n2);

    // Glow only affects the curtains, the low haze keeps its fixed strength so
    // the fog colour at dir.y = 0 stays matched even when Glow is pushed up.
    return color * curtain * 1.6 * gGlow + color * haze * 0.35;
}

vec3 auroraSky(vec3 dir, vec2 sph, float phase, vec3 tint) {
    float elevation = sph.y;
    vec3 base = mix(vec3(0.010, 0.008, 0.024), tint * 0.10,
            pow(1.0 - clamp(abs(elevation), 0.0, 1.0), 2.0));
    vec3 curtains = auroraCurtains(dir, sph, phase,
            vec3(0.26, 0.04, 0.52), vec3(0.85, 0.18, 0.86), vec3(0.20, 0.55, 0.72), 0.0);
    return base + curtains;
}

vec3 polarSky(vec3 dir, vec2 sph, float phase, vec3 tint) {
    float elevation = sph.y;
    vec3 base = mix(vec3(0.004, 0.014, 0.010), vec3(0.020, 0.090, 0.060) + tint * 0.015,
            pow(1.0 - clamp(abs(elevation), 0.0, 1.0), 2.0));
    // Classic polar aurora: deep green low curtains with a teal and ice highlight.
    vec3 curtains = auroraCurtains(dir, sph, phase,
            vec3(0.02, 0.28, 0.16), vec3(0.34, 1.00, 0.62), vec3(0.24, 0.64, 0.86), 11.0);
    return base + curtains * 1.35;
}

vec3 galaxySky(vec3 dir, float phase, vec3 tint) {
    // A milky way band around a tilted great circle, with a bright core and dust lanes.
    vec3 axis = normalize(vec3(0.35, 0.55, -0.75));
    float band = exp(-dot(dir, axis) * dot(dir, axis) * (16.0 * gPatternScale));

    vec2 uv = vec2(dir.x * 1.7 + dir.z * 0.35, dir.y * 2.1 + dir.z * 0.5) * gPatternScale;
    float dust = fbm(uv * 2.4 + vec2(phase * 0.010, phase * 0.004));
    float lanes = fbm(uv * 6.0 - vec2(phase * 0.020, 0.0));

    float core = pow(max(0.0, dot(dir, normalize(vec3(-0.55, 0.15, 0.82)))), 6.0) * band;

    vec3 horizon = mix(vec3(0.010, 0.012, 0.030), tint * 0.05,
            pow(1.0 - clamp(abs(dir.y), 0.0, 1.0), 2.0));
    // Slow moving intergalactic haze so even the darkest patches have some life.
    float fill = 0.72 + 0.55 * fbm(vec2(dir.x * 3.0 + dir.z, dir.y * 3.0 - dir.z) + phase * 0.005);
    vec3 base = horizon * fill;

    vec3 milky = mix(vec3(0.10, 0.10, 0.22), vec3(0.62, 0.58, 0.80), dust);
    milky *= band * (0.30 + 0.90 * smoothstep(0.30, 0.78, dust));
    milky *= 0.65 + 0.35 * smoothstep(0.35, 0.80, lanes);

    vec3 glow = vec3(1.00, 0.82, 0.60) * core * 0.85 * gGlow;
    return base + milky * 0.55 + glow;
}

vec3 sunsetSky(vec3 dir, float phase, vec3 tint) {
    vec3 horizon = mix(vec3(1.00, 0.52, 0.22), tint, 0.35);
    vec3 mid = mix(vec3(0.45, 0.14, 0.32), tint * 0.5, 0.25);
    vec3 zenith = vec3(0.035, 0.045, 0.145);

    vec3 color = mix(horizon, mid, smoothstep(0.02, 0.35, dir.y));
    color = mix(color, zenith, smoothstep(0.30, 0.95, dir.y));

    float sun = pow(max(0.0, dot(dir, normalize(vec3(0.45, 0.045, 0.89)))), 5.0);
    color += vec3(1.00, 0.55, 0.22) * sun * 0.85 * gGlow;

    float streak = fbm(vec2(atan(dir.z, dir.x) * (2.6 * gPatternScale) + phase * 0.015,
            dir.y * (16.0 * gPatternScale) - phase * 0.020));
    color += vec3(0.30, 0.10, 0.05) * smoothstep(0.58, 0.95, streak)
            * (1.0 - smoothstep(0.0, 0.38, dir.y)) * 0.7 * gGlow;

    // Under the horizon keep a dim ember glow, so looking down from high altitude
    // still blends into the terrain instead of cutting off.
    return mix(horizon * 0.45, color, smoothstep(-0.30, 0.0, dir.y));
}

vec3 emberSky(vec3 dir, float phase, vec3 tint) {
    vec2 uv = vec2(dir.x * 2.3 + phase * 0.020, dir.z * 2.3 + dir.y * 1.4) * gPatternScale;
    vec2 q = vec2(fbm(uv + vec2(phase * 0.015, 0.0)),
            fbm(uv + vec2(4.7, 2.1) - vec2(0.0, phase * 0.018)));
    float f = fbm(uv + 2.6 * q - vec2(0.0, phase * 0.010));
    float smoke = fbm(uv * 1.5 + vec2(3.1, 5.2) + vec2(0.0, phase * 0.012));

    vec3 deep = vec3(0.012, 0.004, 0.006);
    vec3 red = vec3(0.42, 0.045, 0.035);
    vec3 orange = vec3(0.95, 0.34, 0.06);
    vec3 spark = vec3(1.00, 0.72, 0.28);

    vec3 color = mix(deep, red, smoothstep(0.20, 0.80, f));
    color = mix(color, orange, smoothstep(0.52, 0.92, q.x) * 0.8);
    color = mix(color, spark, smoothstep(0.75, 1.00, q.y) * 0.5);
    // Dark smoke rolls between the embers so the sky never reads as one flat sheet.
    color *= 0.55 + 0.65 * smoothstep(0.18, 0.85, smoke);

    float glow = pow(1.0 - clamp(abs(dir.y), 0.0, 1.0), 6.0);
    color += vec3(1.00, 0.32, 0.06) * glow * 0.30 * gGlow;
    color += tint * 0.03;
    return color;
}

vec3 starField(vec3 dir, float phase, float amount) {
    if (amount <= 0.0) {
        return vec3(0.0);
    }

    vec3 p = dir * 240.0;
    vec3 cell = floor(p);
    vec3 local = fract(p) - 0.5;

    float h = hash13(cell);
    // Star Density shifts the per-cell threshold: 1.0 keeps the original sky,
    // higher values light up more cells, lower values thin the field out.
    float threshold = 1.0 - 0.015 * clamp(gStarDensity, 0.0, 4.0);
    float star = step(threshold, h) * smoothstep(0.42, 0.0, length(local));
    // Twinkle = 0 freezes the field, 1 is the original shimmer, 3 blinks fast.
    float twinkleWave = sin(phase * (1.2 + gTwinkle * 0.8) + h * 35.0);
    float twinkle = 1.0 - clamp(gTwinkle, 0.0, 1.0) * (0.4 - 0.4 * twinkleWave);
    float visibility = smoothstep(-0.02, 0.25, dir.y);

    return vec3(0.85, 0.92, 1.0) * star * twinkle * amount * visibility;
}

// ------------------------------------------------------------------ main

void main() {
    vec3 dir = normalize(vSkyDirection);

    float phase = ColorModulator.x;
    float intensity = ColorModulator.y;
    float starAmount = ColorModulator.z;
    float style = ColorModulator.w;
    vec3 tint = ModelOffset;

    gPatternScale = max(TextureMat[0][0], 0.05);
    gGlow = max(TextureMat[0][1], 0.0);
    gTwinkle = max(TextureMat[0][2], 0.0);
    gStarDensity = max(TextureMat[0][3], 0.0);

    vec2 sph = vec2(atan(dir.z, dir.x), asin(clamp(dir.y, -1.0, 1.0)));

    // Style ids mirror Sky.getStyleId(): 0 nebula, 1 aurora, 2 galaxy,
    // 3 sunset, 4 polar, 5 ember.
    int styleId = int(style + 0.5);
    vec3 color;
    if (styleId == 1) {
        color = auroraSky(dir, sph, phase, tint);
    } else if (styleId == 2) {
        color = galaxySky(dir, phase, tint);
    } else if (styleId == 3) {
        color = sunsetSky(dir, phase, tint);
    } else if (styleId == 4) {
        color = polarSky(dir, sph, phase, tint);
    } else if (styleId == 5) {
        color = emberSky(dir, phase, tint);
    } else {
        color = nebulaSky(dir, phase, tint);
    }

    color *= intensity;
    // The sunset dome is already bright day/dusk sky; stars would break the look.
    color += starField(dir, phase, starAmount) * (styleId == 3 ? 0.15 : 1.0);

    // No horizon fade: the dome is opaque, so it must paint the sky all the way
    // down. Fading out here used to expose the vanilla clear colour as a bright
    // band under the dark sky whenever the player flew above the terrain.
    fragColor = vec4(color, 1.0);
}
