#version 150
uniform sampler2D atlas;
in vec2 uv;
out vec4 color;

void main() {
    // 贴图有多不透明，就挡掉多少。光影在线性空间里混合，薄的地方看着比贴图写的更透，厚的地方更实，这里照着加大一点差别：
    // 染色玻璃的面透过七成多，窗框只透过不到三成，冰和粘液块透过一两成。
    color = vec4(1.0 - smoothstep(0.15, 0.9, texture(atlas, uv).a));
}
