#version 150
uniform sampler2D glyphs;
uniform sampler2D nearDepth;
uniform sampler2D farDepth;
uniform sampler2D cloudDepth;
// 天空前面的玻璃让多少光透过来
uniform sampler2D panes;
uniform int depthCount;
uniform vec2 emptyDepth;
uniform vec2 viewport;
uniform vec2 nearScale;
uniform vec2 farScale;
// 天空有多亮。黄昏以后为 0，正午为 1
uniform float daylight;
// 太阳贴着地平线时天空又亮又艳，为 1。天黑和太阳升高以后为 0
uniform float dawn;
// 不为 0 时只画被云盖住的地方
uniform int overClouds;
// 不为 0 时前面有玻璃
uniform int glazed;
in vec2 uv;
// 类别、不透明度、暖色、高光到达的横坐标或虚化半径。星尘的后两项是面片与芯子之比、星芒的强弱（微芒尾巴上的碎点另加 2），微芒的是有多高、亮光跑到几成高
flat in vec4 info;
flat in vec3 tint;
// 换句时旧句从下往上化掉，0 是已经化掉的地方。其他东西一直是 1
in float shown;
// 正在唱的字有多亮，亮在哪个横坐标
flat in vec2 hot;
out vec4 color;

// 两个投影的远平面并不相同。按各自的清屏值检查，不以宽松阈值吞掉远山。
bool emptyAt(sampler2D tex, vec2 coord, float clearValue) {
    ivec2 size = textureSize(tex, 0);
    ivec2 xy = clamp(ivec2(coord * vec2(size)), ivec2(0), size - 1);
    return texelFetch(tex, xy, 0).r == clearValue;
}

float skyAt(vec2 screen) {
    if (depthCount > 0 && !emptyAt(nearDepth, screen * nearScale, emptyDepth.x)) return 0.0;
    if (depthCount > 1 && !emptyAt(farDepth, screen * farScale, emptyDepth.y)) return 0.0;
    return 1.0;
}

// 隔着玻璃还剩几成。光影的时间抗锯齿让窗框的边是软的，这里也跟着柔一个像素。
float throughPanes() {
    ivec2 at = ivec2(gl_FragCoord.xy), last = textureSize(panes, 0) - 1;
    float sum = 0.0;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
        sum += texelFetch(panes, clamp(at + ivec2(x, y), ivec2(0), last), 0).r * float((2 - abs(x)) * (2 - abs(y)));
    }
    return sum / 16.0;
}

// 一个屏幕像素盖住字形图里多少个像素。
float texels() { return max(length(fwidth(uv) * vec2(textureSize(glyphs, 0))) * 0.7, 1.0); }

// 相邻两个字的笔画分在红蓝两个通道，合起来才是完整的一行。绿色是模糊遮罩。
vec2 whole(vec3 t) { return vec2(min(1.0, t.r + t.b), t.g); }

// 三圈取样近似高斯。先按半径选一级缩小图，取样点之间就不会露出重影。
vec2 softened(float radius) {
    vec2 px = radius / vec2(textureSize(glyphs, 0));
    // 缩小显示时至少从和屏幕一样粗细的那一级取，细笔画才不会断断续续地闪。
    float level = max(max(log2(radius * 0.42), log2(texels()) - 0.5), 0.0);
    vec2 sum = whole(textureLod(glyphs, uv, level).rgb);
    float total = 1.0;
    for (int ring = 1; ring <= 3; ring++) {
        float r = float(ring) / 3.0, weight = exp(-2.6 * r * r);
        for (int i = 0; i < 8; i++) {
            float a = (float(i) + 0.5 * float(ring)) * 0.785398;
            sum += weight * whole(textureLod(glyphs, uv + r * px * vec2(cos(a), sin(a)), level).rgb);
            total += weight;
        }
    }
    return sum / total;
}

// 笔画外面的一圈。亮天下是一层淡淡的青紫色影子，和浅色天空、亮云分开。由近到远慢慢化开，不会看成灰黑的描边。
// 天色暗下来以后换成同色的微光。返回预乘颜色和不透明度。
vec4 aura(float spread, float body, vec3 ink, float dark, float glow) {
    float outside = 1.0 - body;
    // 日出日落的天空也亮，柔光加不上去，同样要靠影子衬着。天越亮影子散得越开，也越软。
    float bright = max(daylight, 0.95 * dawn);
    float shade = dark * mix(1.0, 0.88, bright) * (1.0 - exp(-mix(2.8, 4.8, bright) * spread)) * mix(0.12, 1.0, bright) * outside;
    float light = spread * glow * (1.0 - daylight) * (1.0 - 0.55 * dawn) * outside;
    return vec4(vec3(0.15,0.165,0.34) * shade + ink * light, shade + 0.35 * light);
}

void main() {
    vec2 screen = gl_FragCoord.xy / viewport;
    float open = skyAt(screen);
    if (open == 0.0 || shown <= 0.0) discard;
    if (overClouds != 0 && emptyAt(cloudDepth, screen, 1.0)) discard;
    if (depthCount > 0) {
        // 时间抗锯齿让深度边缘逐帧挪动不到一个像素。在天空一侧约两个像素内渐隐，
        // 边缘不会一明一暗，也始终不越过实体。
        vec2 px = 1.0 / viewport;
        float around = 4.0 * open;
        for (int i = 0; i < 4; i++) {
            vec2 side = i < 2 ? vec2(float(i * 2 - 1), 0.0) : vec2(0.0, float(i * 2 - 5));
            vec2 corner = side + vec2(-side.y, side.x);
            around += 2.0 * skyAt(screen + side * px) + skyAt(screen + corner * px)
                    + skyAt(screen + 2.0 * side * px);
        }
        open = clamp((around / 20.0 - 0.5) * 2.0, 0.0, 1.0);
    }

    if (glazed != 0) open *= throughPanes();
    open *= smoothstep(0.0, 1.0, shown);

    // 星点、文字、软晕、微芒、星尘和微光共用上面的裁切。输出预乘透明度，保留背景。
    if (info.x > 4.5) {
        // 微芒亮的一截。uv 以底部的半宽为单位，原点在最下面，两端是圆的。尾巴上的碎点另外画。
        // 底部最宽最白，往上稍稍收细、带上主题色。边缘只留抗锯齿的一个像素，外面只有很窄很淡的一线光。
        float px = fwidth(uv.x), soft = 0.5 * px, up = clamp(uv.y / max(info.z, 0.01), 0.0, 1.0);
        float wide = max(mix(1.0, 0.76, up), 0.6 * px), r = length(uv - vec2(0.0, up * info.z)) - wide;
        float core = 1.0 - smoothstep(-soft, soft, r), shine = exp(-9.0 * (up - info.w) * (up - info.w));
        float level = min(1.0, mix(1.0, 0.74, up) + 0.45 * shine), white = clamp(1.0 - 0.6 * up + 0.6 * shine, 0.0, 1.0);
        float rim = exp(-2.6 * max(r, 0.0)) * (1.0 - core) * level;
        // 暗天下光晕叠加在天空上，越叠越亮。亮天下加不上去，改用更浓的主题色衬着白芯。
        vec3 glow = pow(tint, vec3(mix(1.7, 3.0, daylight))) * vec3(0.92, 0.76, 1.0);
        vec3 light = mix(mix(glow, vec3(1.0), 0.25), vec3(1.0), white) * core * level + glow * rim * 0.42;
        color = vec4(light, core * level + rim * mix(0.12, 0.42, daylight)) * info.y * open;
    } else if (info.x > 3.5) {
        float r = length(uv), a = info.y * exp(-3.6 * r * r) * smoothstep(1.0, 0.6, r);
        color = vec4(mix(tint, vec3(1.0), 0.6 * daylight) * a, a) * open;
    } else if (info.x > 2.5) {
        // 一粒星尘。芯子小而实，近乎纯白。紧贴着它有一圈主题色，再往外就是干净的天空，挨在一起也不会糊成一片。
        // 微芒尾巴上的碎点更小，边缘利落，平时是主题色，亮光经过的一瞬才变白、露出一点星芒。
        float fine = step(1.5, info.w), flash = info.w - 2.0 * fine;
        vec2 p = uv * info.z;
        float r = length(p), soft = max(mix(0.35, 0.15, fine), 0.5 * fwidth(p.x));
        float core = 1.0 - smoothstep(1.0 - soft, 1.0 + soft, r);
        float rim = exp(-mix(0.55, 0.9, fine) * r * r) * (1.0 - core);
        // 闪到最亮时的十字光。细到不足一个像素时按一个像素画，移动时不会忽有忽无。
        float thin = max(0.30, 0.55 * fwidth(p.x));
        vec2 arm = exp(-p * p / (thin * thin)) * pow(vec2(max(0.0, 1.0 - abs(uv.y)), max(0.0, 1.0 - abs(uv.x))), vec2(2.2));
        float ray = mix(flash, 0.55 * smoothstep(0.72, 1.0, flash), fine) * max(arm.x, arm.y) * (1.0 - core);
        // 暗天下光晕叠加在天空上，越叠越亮。亮天下加不上去，改用更浓的主题色衬着白芯。
        vec3 glow = mix(tint, tint * tint, 0.7 * daylight);
        // 平时带一点主题色，闪起来才是纯白。
        vec3 white = mix(tint, vec3(1.0), max(mix(0.62, 0.9, daylight), smoothstep(0.0, 0.5, flash)));
        white = mix(white, mix(pow(tint, vec3(1.7)) * vec3(0.92, 0.76, 1.0), vec3(1.0), mix(0.3, 0.5, daylight) + 0.6 * flash), fine);
        vec3 light = white * core + glow * rim * 0.8 + mix(glow, vec3(1.0), 0.65) * ray;
        color = vec4(light, core + rim * mix(0.25, 0.8, daylight) + ray * mix(0.3, 1.0, daylight));
        color = min(color, vec4(1.0)) * info.y * open;
    } else if (info.x > 1.5) {
        // 细笔画虚化后会淡得看不见，按虚化程度补回来，留下一团看得出字形的柔影。
        vec2 masks = softened(info.w);
        float body = min(1.0, masks.r * (1.1 + 0.022 * info.w));
        color = (vec4(tint * body, body) + aura(masks.g, body, tint, 0.34, 0.30)) * info.y * open;
    } else if (info.x > 0.5) {
        float r = length(uv);
        float crossLight = exp(-28.0 * min(abs(uv.x), abs(uv.y))) * max(1.0 - r, 0.0);
        float a = info.y * min(1.0, exp(-32.0*r*r) + 0.35*crossLight + 0.12*exp(-6.0*r*r));
        color = vec4(tint * a, a) * open;
    } else {
        // 字离得远、画得小的时候，细笔画会被周围冲淡，取得锐一些，再按缩小的程度补亮。
        vec3 taken = texture(glyphs, uv, -0.5).rgb;
        float body = min(1.0, (info.x < -0.5 ? taken.b : taken.r) * clamp(1.0 + 0.16 * (texels() - 1.0), 1.0, 1.5));
        // 还没唱到的字半透明，等着被点亮。唱过的部分染成主题色，稳稳地亮着，前沿约三分之一个字宽。
        // 唱到哪里只是估计时，info.z 多出 2，前沿放宽到近一个字。
        float loose = step(1.5, info.z), edge = mix(44.0, 115.0, loose) / float(textureSize(glyphs, 0).x);
        float sung = 1.0 - smoothstep(info.w - edge, info.w + edge, uv.x);
        float warm = info.z - 2.0 * loose;
        // 刚唱到的一两个字最亮，往回很快落到平常。以字宽为单位，前面只探出一点点。
        float away = (hot.y - uv.x) * float(textureSize(glyphs, 0).x) / 144.0;
        float now = hot.x * smoothstep(mix(-0.30, -0.55, loose), 0.05, away) * exp(-mix(0.85, 0.5, loose) * max(away, 0.0) * max(away, 0.0));
        // 天亮时半透明的字容易化进天空里，压得少一些。预告自己已经够淡，不再压。
        float bright = max(daylight, 0.7 * dawn), firm = mix(mix(1.0, mix(0.48, 0.55, bright), warm), 0.95, sung);
        firm = mix(firm, 1.0, now);
        // 主题色本来比近白暗，提亮一点，唱过的字才稳稳压过没唱的。
        vec3 lit = mix(tint, vec3(1.0), mix(0.10, 0.26, bright)), ink = mix(mix(vec3(0.90,0.945,1.0), lit, warm * sung), vec3(1.0), 0.72 * now);
        // 日出日落时预告的小字也要实一些。
        float given = min(1.0, info.y * (1.0 + 0.45 * dawn * (1.0 - warm)));
        // 先垫一层护字晕，再一个字一个字地画上去。字被晕衬着，晕不盖住字。正在唱的字外面多一圈贴着笔画的柔光。
        color = (info.x < -1.5 ? aura(taken.g, 0.0, ink, 0.72 + 0.16 * now, 0.42 * firm + 0.75 * now) : vec4(ink * body, body) * firm) * given * open;
    }
}
