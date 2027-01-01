#version 150
in vec3 position;
in vec2 texCoord;
uniform mat4 viewProjection;
uniform vec3 shift;
out vec2 uv;

void main() {
    gl_Position = viewProjection * vec4(position + shift, 1.0);
    uv = texCoord;
}
