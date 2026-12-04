#version 150

uniform sampler2D Sampler0;

in vec2 vUv;

out vec4 fragColor;

void main() {
    fragColor = texture(Sampler0, vUv);
}