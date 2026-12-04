#version 150

// Liquid glass click-GUI material.
//
// The sheet is deliberately *subtle*: a thin, translucent film of glass, not a milky white
// panel. The world underneath keeps its colours and stays clearly visible; the glass adds a
// soft blur, a gentle cool sheen and - most importantly - a thick refractive rim that bends
// what is behind the border. One pass does all of it:
//  * a rounded-rect SDF gives the exact silhouette (anti-aliased, same radius as the widgets);
//  * the backdrop is sampled through a lens warp that follows the *border normal* and is
//    strongest in a band along the rim, so the border reads as a real glass edge;
//  * a low-frequency, time-animated flow warp adds the "living liquid" shimmer;
//  * the final alpha is low on the face and rises at the rim, so the fill is transparent and
//    only the thick edge becomes dense.
layout(std140) uniform LiquidGlassData {
    mat4 uProjection;
    vec4 uRect;
    vec4 uScreen;
    vec4 uParams;   // radius, blur, distortion, shine
    vec4 uTint;     // rgb, accent-tint weight
    vec4 uState;    // alpha, z, time, effect mode
};

uniform sampler2D Sampler0;

in vec2 vLocal;
in vec2 vRectSize;
in vec2 vUv;
in vec3 vTint;

out vec4 fragColor;

float roundedBoxSDF(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Smooth value noise for the animated liquid flow.
float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

// Two octaves of flowing noise, animated by time, returning a signed warp vector.
vec2 liquidFlow(vec2 uv, float t) {
    vec2 p = uv * 4.4;
    float nx = vnoise(p + vec2(t * 0.16, t * 0.11))
             + 0.5 * vnoise(p * 2.1 + vec2(-t * 0.23, t * 0.19));
    float ny = vnoise(p.yx + vec2(-t * 0.13, t * 0.17) + 7.3)
             + 0.5 * vnoise(p.yx * 2.1 + vec2(t * 0.21, -t * 0.27) + 3.1);
    return vec2(nx, ny) / 1.5 - 0.5;
}

// Dense, rotated disk blur used by the strong-blur mode.
vec3 diskBlur(vec2 uv, vec2 texel, float radius) {
    const int TAPS = 32;
    float rotation = hash12(gl_FragCoord.xy) * 6.2831853;
    vec3 sum = vec3(0.0);
    float weightSum = 0.0;
    for (int i = 0; i < TAPS; i++) {
        float t = (float(i) + 0.5) / float(TAPS);
        float r = sqrt(t);
        float phi = float(i) * 2.39996323 + rotation;
        vec2 offset = vec2(cos(phi), sin(phi)) * (r * radius) * texel;
        float weight = exp(-2.2 * r * r);
        sum += texture(Sampler0, clamp(uv + offset, vec2(0.0), vec2(1.0))).rgb * weight;
        weightSum += weight;
    }
    return sum / max(weightSum, 0.0001);
}

// Cheaper frosted blur for the normal glass body.
vec3 glassBlur(vec2 uv, vec2 texel, float radius) {
    const int GLASS_TAPS = 24;
    vec3 sum = texture(Sampler0, clamp(uv, vec2(0.0), vec2(1.0))).rgb * 1.35;
    float weightSum = 1.35;
    for (int i = 0; i < GLASS_TAPS; i++) {
        float t = (float(i) + 0.5) / float(GLASS_TAPS);
        float r = sqrt(t);
        float phi = float(i) * 2.39996323;
        float weight = 1.0 - r * 0.42;
        vec2 offset = vec2(cos(phi), sin(phi)) * r * radius * texel;
        sum += texture(Sampler0, clamp(uv + offset, vec2(0.0), vec2(1.0))).rgb * weight;
        weightSum += weight;
    }
    return sum / max(weightSum, 0.0001);
}

void main() {
    vec2 halfSize = vRectSize * 0.5;
    vec2 centerPos = vLocal * vRectSize - halfSize;
    float radius = min(uParams.x, min(halfSize.x, halfSize.y));
    float dist = roundedBoxSDF(centerPos, halfSize, radius);
    float smoothing = max(fwidth(dist) * 1.15, 1.15);
    float shapeAlpha = 1.0 - smoothstep(-smoothing, smoothing, dist);

    if (shapeAlpha < 0.01) {
        discard;
    }

    // Mode -1: plain solid sheet (used for the full-screen darkening scrim).
    if (uState.w < -0.5) {
        float a = shapeAlpha * clamp(uState.x, 0.0, 1.0) * clamp(uTint.a, 0.0, 1.0);
        fragColor = vec4(vTint, a);
        return;
    }

    // Border normal: axis-aligned along the flat edges, radial through the rounded corners.
    // This is what makes the rim bend like a frame instead of bulging from the centre.
    vec2 inner = max(halfSize - radius, vec2(0.0));
    vec2 nearest = clamp(centerPos, -inner, inner);
    vec2 edgeNormal = normalize(centerPos - nearest + vec2(0.0001, 0.0001));

    float t = uState.z;

    // --- whole-face liquid warp ---------------------------------------------
    // This is the effect that must cover the *entire* sheet. A purely radial lens only
    // magnifies the backdrop, which keeps straight lines through the centre straight and
    // bends them just near the edges. A domain-warped noise field instead displaces the
    // backdrop by an amount that varies across the face, so straight world lines bow and
    // smear everywhere - dead centre included. Two octaves give broad bends plus finer ripple.
    vec2 flow = liquidFlow(vLocal, t) + 0.55 * liquidFlow(vLocal * 2.7 + 11.0, t * 1.35);

    // --- global barrel lens --------------------------------------------------
    // A nonlinear radial pull on top of that adds the "thick glass" magnification across the
    // whole face (it also makes the warp stronger toward the corners).
    vec2 rel = centerPos / max(halfSize, vec2(0.0001));
    float relLen = length(rel);
    vec2 lensDir = relLen > 0.0001 ? rel / relLen : vec2(0.0);
    float faceLens = pow(clamp(relLen, 0.0, 1.0), 1.35) * 2.6;

    // --- refractive rim band -------------------------------------------------
    // A frame-shaped band along the border adds the strongest edge refraction; around the
    // rounded corners the border normal rotates, so the world wraps the corner.
    float shortSide = min(halfSize.x, halfSize.y);
    float edgeBand = min(clamp(radius * 2.6 + shortSide * 0.12, 6.0, 150.0), shortSide * 0.78);
    float edgeDistance = abs(dist);
    float rim = 1.0 - smoothstep(0.0, edgeBand, edgeDistance);
    float tEdge = clamp(edgeDistance / edgeBand, 0.0, 1.0);
    float bulge = sin(tEdge * 3.14159265);
    float rimAmount = bulge * 5.2 + (1.0 - tEdge) * 1.1;

    // Combine: noise warp everywhere, barrel pull toward the corners, extra rim refraction.
    float warpPx = uParams.z * (3.6 + rim * 1.8);
    vec2 distortion = flow * warpPx / uScreen.xy;
    distortion += lensDir * (uParams.z * faceLens) / uScreen.xy;
    distortion += edgeNormal * (uParams.z * rimAmount) / uScreen.xy;
    distortion.y = -distortion.y;

    float blurPx = max(0.0, uParams.y);
    vec2 texel = vec2(1.0 / uScreen.x, 1.0 / uScreen.y);
    vec2 sampleUv = clamp(vUv + distortion, vec2(0.0), vec2(1.0));

    vec3 color = (uState.w > 0.5)
        ? diskBlur(sampleUv, texel, blurPx)
        : glassBlur(sampleUv, texel, blurPx);

    // Mode 1 is a plain strong backdrop blur without the glass material.
    if (uState.w > 0.5 && uState.w < 1.5) {
        float inside = 1.0 - smoothstep(-1.0, 0.0, dist);
        fragColor = vec4(color, inside * clamp(uState.x, 0.0, 1.0));
        return;
    }

    // Chromatic aberration follows the whole warp field, so even a smooth backdrop shows the
    // glass bending light: red and blue are displaced by slightly different amounts everywhere,
    // not only at the rim. This is the "colour splitting" cue that reads on flat skies/gradients.
    vec2 caDir = (length(distortion) > 1e-6) ? normalize(distortion) : edgeNormal;
    float caPx = 1.0 + min(8.0, length(distortion * uScreen.xy) * 0.16 + rim * 1.6);
    color.r = mix(color.r, texture(Sampler0, clamp(sampleUv + caDir * caPx * texel, vec2(0.0), vec2(1.0))).r, 0.34);
    color.b = mix(color.b, texture(Sampler0, clamp(sampleUv - caDir * caPx * texel, vec2(0.0), vec2(1.0))).b, 0.34);

    // --- keep the world readable, do not paint over it ---------------------
    // Flatten busy colour a little so text stays legible, but keep the backdrop's hue.
    float lum = dot(color, vec3(0.2126, 0.7152, 0.0722));
    float sat = max(color.r, max(color.g, color.b)) - min(color.r, min(color.g, color.b));
    float bright = smoothstep(0.12, 0.86, lum);
    float vivid = smoothstep(0.08, 0.45, sat);

    // Keep the backdrop's own colours instead of greying them out, so they read through the glass.
    color = mix(color, vec3(lum), 0.05 + vivid * 0.04);
    // A slight saturation lift makes the world behind the pane pop through the film.
    color = mix(vec3(lum), color, 1.12);

    // Frost strength. `smoke` (packed into uScreen.z) is 0 for the clear click-GUI sheet and
    // above 0 for HUD cards: they sit directly on the bright world with no scrim, so they need a
    // darker body for their light text to stay readable.
    float smoke = clamp(uScreen.z, 0.0, 1.0);

    // Barely-there cool frost: just enough to read as glass, never as white paint.
    float frost = mix(0.012, 0.05, bright) * (1.0 - smoke * 0.85);
    color = mix(color, vec3(0.92, 0.94, 0.985), frost);
    color *= 0.95 + 0.05 * (1.0 - bright);

    // A whisper of the configured accent.
    color = mix(color, vTint, clamp(uTint.a, 0.0, 1.0) * 0.10);

    // Smoked body: keep the milky rim, but pull the fill down so HUD text reads on any sky.
    vec3 smoked = color * mix(0.16, 0.30, bright) + vec3(0.014, 0.016, 0.021);
    color = mix(color, smoked, smoke);

    // Frosted top light - very gentle, the panel must not glare.
    float topLight = pow(max(0.0, 1.0 - vLocal.y), 3.0) * 0.05;
    color += vec3(0.90, 0.93, 1.0) * topLight;

    // Liquid caustic shimmer: barely visible brightness drifting with the flow field.
    float caustic = smoothstep(0.18, 0.58, liquidFlow(vLocal * 1.25 + 2.0, t * 1.15).x);
    color += vec3(0.90, 0.94, 1.0) * caustic * 0.02;

    // Bevel shading + a very soft specular sheen, lit from the upper-left.
    float bevel = 1.0 - smoothstep(0.0, max(3.0, radius * 0.9), edgeDistance);
    float lightFacing = clamp(0.60 - edgeNormal.x * 0.62 - edgeNormal.y * 0.62, 0.0, 1.0);
    color += vec3(0.97, 0.98, 1.0) * bevel * bevel * lightFacing * 0.07 * uParams.w;

    // --- the rim -----------------------------------------------------------
    float edge = abs(dist);
    float line = 1.0 - smoothstep(0.0, 1.5, edge);
    float innerHalo = 1.0 - smoothstep(0.0, 8.0, edge);
    float glow = 1.0 - smoothstep(0.0, edgeBand * 1.05, edge);
    float pulse = 0.96 + 0.04 * sin(t * 0.7);

    // A soft darkening just inside the line gives the slab thickness without any white glow.
    color *= 1.0 - innerHalo * 0.07;

    // Thin cool specular line, kept well below white so it does not dazzle.
    vec3 rimColor = vec3(0.86, 0.91, 1.0);
    color = mix(color, rimColor, line * 0.55 * uParams.w);
    color += rimColor * (line * 0.10 + glow * glow * 0.045) * pulse * uParams.w;

    // Final opacity: clear through the face, denser at the rim (the thickness cue).
    float glassAlpha = mix(0.50, 0.90, rim);
    // Smoked HUD cards need a denser body so the world does not wash out their text.
    glassAlpha = mix(glassAlpha, 0.92, smoke * 0.65);
    float alpha = shapeAlpha * clamp(uState.x, 0.0, 1.0) * glassAlpha;
    fragColor = vec4(color, alpha);
}