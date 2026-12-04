#version 150

// Full-screen pass-through quad generated from gl_VertexID. Used to copy the
// main framebuffer's colour attachment into the liquid-glass source texture.
out vec2 vUv;

void main() {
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

    vUv = corner;
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}