#version 150
in vec3 position;
in vec2 offsetPx;
in vec2 texCoord;
in vec4 style;
in vec3 color3;
in float veil;
in vec2 heat;
uniform mat4 viewProjection;
uniform vec2 viewport;
out vec2 uv;
flat out vec4 info;
flat out vec3 tint;
out float shown;
flat out vec2 hot;

void main() {
    // 只取方向，齐次坐标为 0。走动和视角晃动里的平移不会让远处的字漂移。
    // 星芒尺寸按实际帧缓冲像素计算。
    vec4 p = viewProjection * vec4(position, 0.0);
    p.xy += 2.0 * offsetPx / viewport * p.w;
    gl_Position = vec4(p.xy, 0.5 * p.w, p.w);
    uv = texCoord;
    info = style;
    tint = color3;
    shown = veil;
    hot = heat;
}
