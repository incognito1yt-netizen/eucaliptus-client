#version 150

// Shared with LiquidGlass.java: the whole draw is one instanced-less quad whose
// six vertices are generated from gl_VertexID, so the pipeline has no vertex
// attributes and all geometry data travels in this uniform block.
layout(std140) uniform LiquidGlassData {
    mat4 uProjection;   // ortho matrix of the scaled GUI space
    vec4 uRect;         // x, y, width, height (scaled GUI pixels, y down)
    vec4 uScreen;       // scaled GUI width, height
    vec4 uParams;       // corner radius, blur, distortion, shine
    vec4 uTint;         // rgb + adaptive tint weight
    vec4 uState;        // alpha, z, time, effect mode
};

out vec2 vLocal;        // 0..1 across the panel, for the rounded-rect SDF
out vec2 vRectSize;     // panel size in scaled GUI pixels
out vec2 vUv;           // backdrop texture coordinate of this vertex
out vec3 vTint;

void main() {
    // Constant branches avoid driver-sensitive dynamic indexing of local arrays.
    vec2 corner;
    if (gl_VertexID == 0 || gl_VertexID == 5) {
        corner = vec2(0.0, 0.0);
    } else if (gl_VertexID == 1) {
        corner = vec2(1.0, 0.0);
    } else if (gl_VertexID == 2 || gl_VertexID == 3) {
        corner = vec2(1.0, 1.0);
    } else {
        corner = vec2(0.0, 1.0);
    }

    vec2 pos = uRect.xy + corner * uRect.zw;
    vLocal = corner;
    vRectSize = uRect.zw;
    // Screen UV is y-flipped: the captured framebuffer texture has its origin at
    // the bottom-left, while the GUI projects y downwards.
    vUv = vec2(pos.x / uScreen.x, 1.0 - pos.y / uScreen.y);
    vTint = uTint.rgb;

    gl_Position = uProjection * vec4(pos, uState.y, 1.0);
}