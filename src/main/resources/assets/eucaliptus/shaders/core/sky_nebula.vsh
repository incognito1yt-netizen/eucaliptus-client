#version 330

#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in vec3 Position;

out vec3 vSkyDirection;

void main() {
    vSkyDirection = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
