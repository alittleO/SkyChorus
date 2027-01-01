package dev.skychorus.client.sky;

import dev.skychorus.client.sky.GlyphCache.Glyphs;
import dev.skychorus.client.sky.SkyLayout.Direction;
import dev.skychorus.client.sky.SkyLayout.Dome;
import dev.skychorus.client.sky.SkyLayout.Plane;
import dev.skychorus.client.sky.SkyLayout.Surface;
import dev.skychorus.common.timeline.Scene;
import dev.skychorus.common.timeline.Scene.Cue;
import dev.skychorus.common.timeline.Scene.Echo;
import dev.skychorus.common.timeline.Scene.Glow;
import dev.skychorus.common.timeline.Scene.Mote;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 把一刻画面变成顶点。只做算术，不碰显卡和游戏对象，可以单测。 */
final class SkyMesh {
    /** 位置 3，像素偏移 2，纹理坐标 2，样式 4（类别、不透明度、暖色、高光到达的横坐标或虚化半径。星尘的后两项是面片与芯子之比、星芒的强弱（微芒尾巴上的碎点另加 2），微芒的是有多高、亮光跑到几成高），颜色 3，露出多少 1，正在唱的字有多亮、亮在哪个横坐标 2。 */
    static final int STRIDE = 17;
    /** 清晰的字分三次画：先是整行的护字晕，再是双数和单数的字。其余是星点、虚化的字、星尘、微光、微芒。 */
    static final int HALO = -2, ODD = -1, TEXT = 0, STAR = 1, SOFT = 2, MOTE = 3, GLOW = 4, BAR = 5;
    /** 每个字约 7 度。十个字的主句约占 16:9、70 度视野宽度的一半。行距是字高的倍数。 */
    static final float GLYPH = 0.122f, ROW_PITCH = 1.44f;
    /** 下方小字的行距。它不带字顶的光，排得紧一些，折成两行也不沉到地平线以下。 */
    static final float PREVIEW_PITCH = 1.24f;
    /** 下面几行字顶的光最高升到这里，从这一行的中线算起。再往上是上一行里 g、y 这些字母的尾巴。 */
    static final float UNDER = ROW_PITCH - 0.62f;
    /**
     * 换句时旧句抬起多高。同时有一道软边从最下面扫到最上面，扫过的地方就化掉，新句升到哪里，哪里已经空出来了。
     * SOFT_EDGE 是软边的宽度，SKIRT 是字的上下为字尾和护字晕多算的一截，都是字高的倍数。
     */
    /** 估计唱到哪里时，颜色前沿的半宽，单位为字形图里的像素。和 sky.frag 里的一致。 */
    private static final float LOOSE = 115;
    private static final float LIFT = 0.115f, SOFT_EDGE = 0.6f, SKIRT = 0.35f;
    static final float PREVIEW_SCALE = 0.5f, PREVIEW_GAP = 0.0435f, PREVIEW_ALPHA = 0.66f, PREVIEW_DAYLIGHT = 0.94f;
    /** 下一句的预告比主句里还没唱到的字更淡一些，译文照上面的来。 */
    static final float NEXT_ALPHA = 0.46f, NEXT_DAYLIGHT = 0.74f;
    /**
     * 主句最后一行停在锚点上方一点，多出的行往上长，预告因此总在同一处等着。
     * 按初始仰角 12 度算，两行的预告也不会沉到平坦的地平线以下。
     */
    static final float BASE = 0.044f, PREVIEW_TOP = BASE - GLYPH / 2 - PREVIEW_GAP;
    private static final float PIXEL = GLYPH / TextBlock.FONT;
    /** 每条字带上下各裁掉一点，缩小显示时不会采到邻行。 */
    static final int TRIM = 14;
    /** 有字时星点让出的区域，按最长的一行、两行主句加两行预告算。范围固定，换句时星星不会忽隐忽现。 */
    private static final float CLEAR_X = 0.07f, CLEAR_BOTTOM = -0.23f, CLEAR_TOP = 0.28f;
    /** 放大的译文最低停在平坦的地平线以上多高。长行的两端还会再垂下一点。 */
    private static final float ABOVE_GROUND = 0.03f;
    /** 回响词最虚时的半径，单位为字形图里的像素。约字宽的二十分之一，只带一点景深，笔画始终认得出。 */
    private static final float SOFTEST = 7;
    /** 每个字往两旁多取这么多字宽，伸到邻字上方的笔画才不会被切掉。 */
    private static final float OVERHANG = 0.35f;
    /** 下面几行字顶的星尘最高只升这么多字高，贴着自己这一行，不挤到上一行的字脚下。 */
    static final float LOW = 0.13f;
    /** 微芒四周留给光晕的宽度，以它底部的半宽为单位。 */
    static final float REACH = 3.2f;
    /** 微芒的尾巴约拖多长，字高的倍数。 */
    static final float TAIL = 0.2f;
    private static final int WARM = 0xFFF0CF, COOL_STAR = 0xBFDBFF, WARM_STAR = 0xFFE8C2;
    private static final SkyLayout.Star[] STARS = SkyLayout.stars();

    /** 一次绘制调用。星点不需要纹理。 */
    record Batch(int texture, int first, int count) {}

    /**
     * 除了歌词本身，画面还取决于这些。
     *
     * @param words      这段时间有没有歌词，决定星点是否让出中间
     * @param plane      主句所在的远幕
     * @param eye        此刻的视线。回响词照着它水平摆放
     * @param curve      天空曲率。0 把字放在一块平面上，1 贴合天盖，1.5 最弯
     * @param radius     天盖的半径，单位为格
     * @param daylight   天空有多亮，0 为黄昏以后，1 为正午。越亮，字周围的护字暗晕越重
     * @param yaw        星空朝哪个方位铺开。歌词跟随视角时，星星仍停在原处
     * @param size       主句大小，1 为原始字号
     * @param starLevel  平时的星光强度，由昼夜、天气和亮度设置决定
     * @param starCount  画多少颗星，0 为关闭
     * @param starTint   星星染上主题色的程度
     * @param sung       唱过的字和字顶的光用的色盘
     * @param height     画面高度，星芒大小随它缩放
     * @param widest     一行最多排多少个字宽
     * @param focal      远幕上一个单位在画面正中占多少像素，由画面高度和视野决定
     * @param sides      绕着人一共挂几份歌词。主句每一份相同，回响词各有各的
     * @param gloss      译文的字号，与主句之比。下一句的预告不跟着变
     */
    record View(boolean words, Plane plane, Plane eye, float curve, float radius, float daylight, float yaw, float size, float starLevel, int starCount, float starTint,
            Palette palette, Palette sung, double seconds, int height, int widest, float focal, int sides, float gloss) {
        /** 整片天空用同一个色盘，译文是平常大小。 */
        View(boolean words, Plane plane, Plane eye, float curve, float radius, float daylight, float yaw, float size, float starLevel, int starCount, float starTint,
                Palette palette, double seconds, int height, int widest, float focal, int sides) {
            this(words, plane, eye, curve, radius, daylight, yaw, size, starLevel, starCount, starTint, palette, palette, seconds, height, widest, focal, sides, PREVIEW_SCALE);
        }
    }

    private float[] data = new float[STRIDE * 6 * (STARS.length + 8)];
    private int size;
    /** 正在画的那一份歌词贴着的天盖。 */
    private Dome dome;
    private Dome[] sides = new Dome[0];
    /** 每一份只占自己那一扇天空，回响词的边缘越过边界这么多度以后完全淡去。 */
    private static final float SEAM = 9;
    private final List<Batch> batches = new ArrayList<>();

    float[] data() { return data; }
    int size() { return size; }
    List<Batch> batches() { return batches; }

    /** 取一段字的字形，face 是用第几款字体，为负时和主句相同。没准备好时给 null。 */
    interface Shelf { Glyphs get(String text, int face); }

    void build(Scene scene, Shelf glyphs, View view) {
        size = 0;
        batches.clear();
        sides = new Dome[view.sides];
        for (int i = 0; i < sides.length; i++) sides[i] = Dome.of(view.plane.turn(360f * i / sides.length), view.curve, view.radius, view.size, view.widest);
        own = Palette.awake(view.sung.wing());
        near = Palette.awake(view.sung.other());
        beyond = Palette.awake(view.sung.beyond());
        stars(scene, view);
        finish(0, 0);
        // 回响词在主句后面，先画。其中越虚的越靠后，已经排好了先后。
        for (Echo echo : scene.echoes()) {
            // 刚改过方向数时，旧的排布可能多出几面。
            if (echo.side() >= sides.length) continue;
            Glyphs g = glyphs.get(echo.text(), echo.face());
            if (g == null) continue;
            int first = size;
            echo(view, sides[echo.side()].plane(), echo, g);
            finish(g.texture(), first);
        }
        // 微光垫在字的后面，不冲淡笔画。
        if (scene.glow() != null) {
            Glyphs g = glyphs.get(scene.glow().text(), -1);
            int first = size;
            if (g != null) for (Dome side : sides) {
                dome = side;
                glow(view, scene.glow(), g.block(), g.fade());
            }
            finish(0, first);
        }
        for (Cue cue : scene.cues()) {
            Glyphs g = glyphs.get(cue.text(), -1);
            if (g == null) continue;
            int first = size;
            for (Dome side : sides) {
                dome = side;
                text(view, cue, g);
            }
            finish(g.texture(), first);
        }
        int first = size;
        for (Mote mote : scene.motes()) {
            Glyphs g = glyphs.get(mote.text(), -1);
            if (g != null) for (Dome side : sides) {
                dome = side;
                if (mote.bar()) bar(view, mote, g.block(), g.fade());
                else dust(view, mote, g.block(), g.fade());
            }
        }
        finish(0, first);
    }

    private void stars(Scene scene, View view) {
        float calm = view.starLevel * (1 - scene.dim()), bloom = scene.bloom();
        for (int i = 0; i < Math.min(view.starCount, STARS.length); i++) {
            SkyLayout.Star star = STARS[i];
            Direction d = SkyLayout.turn(star.direction(), view.yaw);
            // 亮星不从笔画中穿过。歌词滑过来时，路上的星星渐渐让开。
            float room = 1;
            if (view.words) for (Dome side : sides) {
                if (view.curve < 1) room = Math.min(room, room(view, side.plane().locate(d)));
                if (view.curve > 0) room = Math.min(room, room(view, side.locate(d)));
            }
            if (room <= 0) continue;
            float idle = calm * (0.76f + 0.24f * (float)Math.sin(view.seconds * 0.9 + star.seed()));
            float alpha = room * Math.min(1, idle + Math.max(0, 0.92f - idle) * bloom);
            if (alpha < 0.004f) continue;
            float radius = 13f * star.size() * view.height / 1080f * (1 + 0.8f * bloom);
            tint(Palette.mix(Palette.mix(COOL_STAR, WARM_STAR, 0.5f + 0.5f * (float)Math.sin(star.seed() * 3)),
                    view.palette.star(), view.starTint));
            point(d, radius, STAR, alpha);
        }
    }

    /** 离歌词有多远。压在字上为 0，完全让开为 1。 */
    private static float room(View view, float[] spot) {
        if (spot == null) return 1;
        float x = Math.abs(spot[0]) - (view.widest * GLYPH / 2 + CLEAR_X) * view.size;
        // 译文调大后往下占得更多，两行也让得开。
        float low = Math.min(CLEAR_BOTTOM, PREVIEW_TOP - GLYPH * (1 + PREVIEW_PITCH) * view.gloss - 0.03f);
        float y = Math.max(low * view.size - spot[1], spot[1] - CLEAR_TOP * view.size);
        return Math.clamp(Math.max(x, y) / 0.05f, 0, 1);
    }

    private void echo(View view, Plane side, Echo echo, Glyphs g) {
        TextBlock block = g.block();
        if (block.rows() != 1) return;
        Direction at = side.away(echo.bearing(), echo.distance());
        Plane plane = Plane.facing(at, view.eye);
        float scale = echo.scale() * view.size * PIXEL / 2, halfWidth = block.width() * scale, halfHeight = TextBlock.ROW * scale;
        // 亮天下深色和半透明的字都会陷进天空里，颜色提亮一些，淡的也画得实一些。
        tint(Palette.mix(Palette.mix(view.palette.wing(), view.palette.other(), echo.hue()), 0xFFFFFF, 0.35f * view.daylight));
        float alpha = (float)Math.pow(echo.alpha(), 1 - 0.35f * view.daylight) * g.fade() * within(side, at, halfWidth, view.sides);
        if (alpha < 0.004f) return;
        // 不跟着天盖倾斜。从哪个方向看过去都是端正水平的。
        strip(plane::at, 1, -halfWidth, halfWidth, -halfHeight, halfHeight, 0, 1, 1, 0, SOFT, alpha, 0, 1.5f + (SOFTEST - 1.5f) * echo.blur());
    }

    /** 这个词是不是还在自己那一扇天空里。只有一份歌词时整个天空都是它的。 */
    private static float within(Plane side, Direction at, float half, int sides) {
        if (sides == 1) return 1;
        double flat = Math.hypot(at.x(), at.z());
        double away = Math.abs(Math.atan2(at.dot(side.right()), at.x() * side.right().z() - at.z() * side.right().x()));
        double left = Math.toDegrees((Math.PI / sides - away) * flat - half);
        return (float)Math.clamp(left / SEAM + 1, 0, 1);
    }

    /** 唱到这一句的第 at 个字时，横坐标在哪里。 */
    private static float head(TextBlock block, float at, float phase, int widest) {
        int i = Math.clamp((int)at, 0, block.text().length() - 1), row = block.rowOf(i);
        float gap = block.gap(row, phase, widest), from = block.x()[i] + block.shift(i, row, gap);
        float to = i + 1 < block.end(row) ? block.x()[i + 1] + block.shift(i + 1, row, gap) : block.rightEdge()[i] + block.shift(i, row, gap);
        return (from + (to - from) * Math.min(1, at - i) - block.width() / 2f) * PIXEL;
    }

    /** 贴着字顶的一小抹柔光，约两个字宽。只在天色暗时看得见，很淡，托住上面的光点而不盖过它们。 */
    private void glow(View view, Glow glow, TextBlock block, float fade) {
        float alpha = 0.06f * (1 - view.daylight) * glow.alpha() * fade;
        if (alpha < 0.004f) return;
        int row = block.rowOf(Math.clamp((int)glow.at(), 0, block.text().length() - 1));
        float glyph = GLYPH * block.size(), middle = BASE + (block.rows() - 1 - row) * glyph * ROW_PITCH;
        float x = head(block, glow.at(), glow.phase(), view.widest), y = middle + glyph * 0.50f, w = glyph * 1.15f, h = glyph * 0.42f;
        float s = view.size;
        tint(spark(view, glow.tone(), glow.at(), 0, block));
        quad(dome.at((x - w) * s, (y - h) * s, middle * s), dome.at((x + w) * s, (y - h) * s, middle * s),
                dome.at((x + w) * s, (y + h) * s, middle * s), dome.at((x - w) * s, (y + h) * s, middle * s), 0, -1, -1, 1, 1, GLOW, alpha, 0, 0);
    }

    /**
     * 一根微芒：底下是短而亮的一截，往上断成几粒碎点，连尾巴一起不到字高的四成。
     * 横坐标从头到尾不动，先从字顶长出来，再缓缓升高，最后亮的一截先熄，碎点散开一点再灭。
     * 高矮、粗细、明暗、快慢和碎点的疏密，每一根都各掷各的：多数很短，近乎一粒光，少数高挑。
     */
    private void bar(View view, Mote mote, TextBlock block, float fade) {
        int at = Math.clamp((int)mote.at(), 0, block.text().length() - 1), row = block.rowOf(at);
        float glyph = GLYPH * block.size(), middle = BASE + (block.rows() - 1 - row) * glyph * ROW_PITCH;
        float age = mote.age(), hold = mote.hold(), lived = mote.seconds();
        float a = part(mote, 13), b = part(mote, 29), c = part(mote, 53), d = part(mote, 97), e = part(mote, 173), f = part(mote, 263);
        // 露头时由短变长，收尾时越缩越短越细，而不是由淡变浓再变淡，否则会夹着灰影。
        float grown = Math.min(1, lived * (7 + 9 * e)), end = Math.clamp((0.95f - age) * 6, 0, 1), shown = mote.alpha() * fade;
        if (shown < 0.004f) return;
        // 夜里有远有近，细的几根暗一些，退到后面。亮天下淡了就看不见，一律用足。
        shown *= 1 - 0.4f * (1 - f) * (1 - f) * (1 - view.daylight);
        float alpha = Math.min(1, grown * 3) * Math.min(1, end * 2.5f) * shown;
        // 下面几行夹在两行字中间，几乎不往上升，也短一些，最高也碰不到上一行。
        boolean under = row > 0;
        float climb = (0.05f + 0.42f * b * (float)Math.sqrt(b) + 0.10f * hold) * (1 - (float)Math.pow(1 - age, 1.2 + 1.8 * e));
        float rise = under ? 0.50f + 0.12f * climb : 0.51f + 0.17f * c + climb;
        // 长短跟着两个不合拍的节奏伸缩，有的几乎不动，有的跳得厉害。
        float beat = 1 - (0.06f + 0.4f * d) * (0.5f + 0.5f * (float)(Math.sin(lived * (5 + 9 * d) + 6.28f * c) * Math.sin(lived * (3.1f + 5 * a) + 6.28f * e)));
        float fit = under ? 0.6f : 1, tall = glyph * (0.012f + (0.06f * a + 0.11f * a * a * a + 0.03f * hold * b) * Math.min(1, lived * 4) * beat * end) * fit;
        // 半宽先按屏幕像素定下限，再换回远幕上的长度。
        float pixels = view.size * view.focal;
        float wide = Math.max(0.95f * view.height / 1080f, glyph * pixels * (0.018f + 0.017f * f) * (1 + 0.15f * view.daylight)) * (0.5f + 0.5f * grown) / pixels;
        float x = head(block, mote.at(), mote.phase(), view.widest), low = middle + glyph * rise, edge = wide * REACH, s = view.size;
        // 亮光从底下一遍遍往上跑，跑出亮的一截以后把碎点一粒粒点亮。单位是从底下到尾巴尖的长度。
        float tail = glyph * fit * TAIL, shine = (lived * (0.7f + 1.3f * d) + c) % 1 * 1.6f - 0.2f;
        tint(spark(view, mote.tone(), mote.at(), hold, block));
        if (alpha >= 0.004f) quad(dome.at((x - edge) * s, (low - edge) * s, middle * s), dome.at((x + edge) * s, (low - edge) * s, middle * s),
                dome.at((x + edge) * s, (low + tall + edge) * s, middle * s), dome.at((x - edge) * s, (low + tall + edge) * s, middle * s),
                0, -REACH, -REACH, REACH, tall / wide + REACH, BAR, alpha, tall / wide, shine * (tall + tail) / tall);
        float loose = Math.clamp(age * 4 - 3, 0, 1), up = 0.8f * wide;
        // 高挑的少拖几粒，夹在两行中间的也是，免得太长。
        int specks = Math.min(e < 0.2f ? 1 : e < 0.55f ? 2 : e < 0.85f ? 3 : 4, under || a > 0.75f ? 2 : 4);
        for (int k = 0; k < specks; k++) {
            float n = part(mote, 331 + 38 * k), m = part(mote, 411 + 46 * k), big = 0.42f + 0.43f * part(mote, 523 + 62 * k);
            // 碎点一粒一粒长出来，有大有小，隔得有远有近，但总是断开的。亮的一截熄了以后才散。
            float half = Math.max(0.55f * view.height / 1080f / pixels, wide * big * 1.15f);
            up += half + glyph * fit * (0.007f + 0.05f * n * n);
            float out = Math.clamp((lived - 0.05f - 0.06f * k) * (6 + 8 * m), 0, 1), left = Math.min(1, (1 - age) * (7 - k));
            float over = up + glyph * fit * 0.05f * loose * m, aside = wide * (2 * m - 1) * (0.35f + 0.4f * k + 1.6f * loose);
            float near = (tall + over) / (tall + tail) - shine, own = (float)Math.pow(0.5 + 0.5 * Math.sin(lived * (5 + 11 * n) + 6.28f * m), 3);
            float glint = Math.max(own, (float)Math.exp(-40 * near * near)), lit = out * Math.min(1, left * 2) * (0.6f + 0.4f * glint) * shown;
            up += half;
            if (lit < 0.004f) continue;
            float core = Math.max(0.55f * view.height / 1080f, wide * pixels * big * (0.8f + 0.35f * glint) * (0.4f + 0.6f * left)), reach = 6;
            Direction spot = dome.at((x + aside) * s, (low + tall + over) * s, middle * s);
            quad(spot, spot, spot, spot, core * reach, -1, -1, 1, 1, MOTE, lit, reach, 2 + glint);
        }
    }

    /**
     * 一粒星尘。从字顶冒出来，停在原处缓缓升高，一秒上下就散，尾迹只有短短一截，总在正唱着的字旁边。长音里升得更缓，散得更宽。
     * 每粒各闪各的，闪到最亮时露出细细的十字光。大小跟着字走，字小时也还是一粒一粒的。
     */
    private void dust(View view, Mote mote, TextBlock block, float fade) {
        int at = Math.clamp((int)mote.at(), 0, block.text().length() - 1), row = block.rowOf(at);
        float glyph = GLYPH * block.size(), middle = BASE + (block.rows() - 1 - row) * glyph * ROW_PITCH, top = middle + glyph * 0.50f;
        float age = mote.age(), hold = mote.hold(), lived = mote.seconds();
        float a = part(mote, 13), b = part(mote, 29), c = part(mote, 53), d = part(mote, 97), turn = 6.28f * d;
        // 同一刻冒出的几粒一开始就散在一个字的宽度里，不会挤成一团。
        boolean under = row > 0;
        float drift = (0.36f + 0.45f * hold) * (under ? 1.5f : 1) * (2 * a - 1) * (0.80f + 0.20f * Math.min(1, lived * 1.6f)) - 0.09f * lived
                + 0.05f * Math.min(1, lived * 2) * (float)Math.sin(lived * (2.4f + 2 * c) + turn);
        float rise = 0.04f + 0.18f * c + (0.28f + 0.40f * b) * lived * (1 - 0.14f * lived) * (1 - 0.35f * hold);
        // 下面几行夹在两行字中间，压得低低的，改往两旁散开。
        if (under) rise = LOW * (1.4f * d - 0.4f) * (1 - (float)Math.exp(-rise / LOW));
        float glint = (float)Math.pow(Math.max(0, Math.sin(lived * (6.5f + 5.5f * a) + turn)), 5);
        // 冒出来时由小变大，散去时越来越小，而不是由淡变浓再变淡，否则会夹着一片片灰圆点。
        float grown = Math.min(1, lived * 11), left = 1 - age * age, alpha = Math.min(1, 4 * grown) * Math.min(1, 3 * left) * (0.86f + 0.14f * glint) * mote.alpha() * fade;
        if (alpha < 0.004f) return;
        boolean spark = b < 0.11f && !under;
        float core = Math.max(0.9f * view.height / 1080f, glyph * view.size * view.focal * (0.030f + 0.024f * c * c)
                * (spark ? 1.25f : under ? 0.8f : 1) * (1 + 0.2f * view.daylight) * (0.85f + 0.4f * glint) * (0.35f + 0.65f * left) * (0.4f + 0.6f * grown));
        float reach = spark ? 9 : 5;
        tint(spark(view, mote.tone(), mote.at(), hold, block));
        Direction spot = dome.at((head(block, mote.at(), mote.phase(), view.widest) + glyph * drift) * view.size, (top + glyph * rise) * view.size, middle * view.size);
        quad(spot, spot, spot, spot, core * reach, -1, -1, 1, 1, MOTE, alpha, reach, spark ? 0.45f + 0.55f * glint : (under ? 0.4f : 0.75f) * glint);
    }

    /** 由它的 seed 得到几个互不相干的散布值。 */
    private static float part(Mote mote, int k) {
        int h = Float.floatToIntBits(mote.seed()) * 0x9E3779B9 + k * 0x85EBCA6B;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        h = (h ^ h >>> 12) * 0x297A2D39;
        return ((h ^ h >>> 15) >>> 8) / (float)(1 << 24);
    }

    private void finish(int texture, int first) {
        if (size > first) batches.add(new Batch(texture, first / STRIDE, (size - first) / STRIDE));
    }

    /**
     * 译文画多大。上沿不动，只往下长。锚点低、又折成两行时放大得少一些，不沉到平坦的地平线以下，但不会比平常小。
     *
     * @param tall 这段译文和主句一样大时有多高
     */
    private static float gloss(View view, float tall) {
        float up = view.plane.forward().y(), horizon = up / (float)Math.sqrt(1 - up * up) / view.size;
        return Math.min(view.gloss, Math.max(PREVIEW_SCALE, (horizon + PREVIEW_TOP - ABOVE_GROUND) / tall));
    }

    private void text(View view, Cue cue, Glyphs g) {
        TextBlock block = g.block();
        // 第一行到最后一行的中心相隔 span。预告上沿对齐，主句最后一行对齐。
        float glyph = GLYPH * block.size(), more = (block.rows() - 1) * glyph, tall = glyph + more * PREVIEW_PITCH;
        float rise = cue.rise(), least = cue.sung() < 0 ? gloss(view, tall) : PREVIEW_SCALE, scale = least + (1 - least) * rise;
        // 正午天色亮，小字要更实一些才读得到。
        float dark = cue.sung() < 0 ? PREVIEW_ALPHA : NEXT_ALPHA, bright = cue.sung() < 0 ? PREVIEW_DAYLIGHT : NEXT_DAYLIGHT, small = dark + (bright - dark) * view.daylight;
        float alpha = cue.alpha() * (small + (1 - small) * rise) * (1 - cue.leave()) * g.fade();
        if (alpha < 0.004f) return;
        float slot = PREVIEW_TOP - tall * least / 2, home = BASE + more * ROW_PITCH / 2;
        // 小字升上去变成主句时，两行之间慢慢拉开。
        float pitch = glyph * (PREVIEW_PITCH + (ROW_PITCH - PREVIEW_PITCH) * rise), span = (block.rows() - 1) * pitch;
        float center = slot + (home - slot) * rise + LIFT * cue.leave();
        // 软边现在扫到哪里，从这一句的中心算起。还没离场时在字的下面，什么都不遮。
        float half = (span + glyph) / 2, from = -half - (SKIRT + SOFT_EDGE) * glyph, edge = from + (half + SKIRT * glyph - from) * cue.gone();
        // 有逐字时间时高光只到唱过的位置，否则整句一起变暖。
        boolean worded = cue.sung() >= 0;
        // 加上 2 告诉着色器前沿要放柔。
        float warm = (worded ? 1 : 0.65f) * rise + (cue.loose() ? 2 : 0);
        // 护字晕全部垫在下面，哪个字的晕都不会压在别的字上。
        for (int kind : new int[] {HALO, TEXT}) for (int row = 0; row < block.rows(); row++) {
            float y = center + (span / 2 - row * pitch) * scale, line = y * view.size;
            float halfHeight = (TextBlock.ROW - 2 * TRIM) * PIXEL * 0.5f * scale;
            if (cue.leave() > 0) {
                veilLow = (y - halfHeight - center - edge) / (SOFT_EDGE * glyph);
                veilHigh = (y + halfHeight - center - edge) / (SOFT_EDGE * glyph);
            }
            float top = (row * TextBlock.ROW + TRIM) / (float)block.height();
            float bottom = ((row + 1) * TextBlock.ROW - TRIM) / (float)block.height();
            float lit = worded ? block.litTo(row, cue.sung()) / block.width() : 9;
            if (cue.loose() && worded) {
                // 柔的前沿很宽。每一行从字的左边外面起，走到右边外面，开头不会先亮半个字，末尾也染得满。
                float left = block.x()[block.rowStarts()[row]], right = block.rightEdge()[block.end(row) - 1];
                lit += LOOSE / block.width() * Math.clamp(2 * (lit * block.width() - left) / Math.max(1, right - left) - 1, -1, 1);
            }
            // 刚唱到的地方最亮。换到下一行以后，上一行末尾的亮光顺着往外走，不会一下子熄掉。
            int first = block.rowStarts()[row], now = Math.clamp((int)cue.sung(), 0, block.text().length() - 1), on = block.rowOf(now);
            heat = worded && on >= row ? cue.voice() * rise : 0;
            heatAt = (block.x()[now] + (block.rightEdge()[now] - block.x()[now]) * Math.min(1, cue.sung() - now)
                    + (on > row ? block.rightEdge()[block.end(row) - 1] - block.x()[block.rowStarts()[on]] : 0)) / block.width();
            float gap = block.gap(row, cue.phase(), view.widest), zoom = PIXEL * scale * view.size;
            Surface surface = (a, b) -> dome.at(a, b, line);
            int end = block.end(row);
            for (int at = first, to; at < end; at = to) {
                for (to = at + 1; to < end && block.unit()[to] == block.unit()[at]; ) to++;
                float left = block.x()[at], right = block.rightEdge()[to - 1], move = block.shift(at, row, gap) - block.width() / 2f;
                if (right <= left) continue;
                // 唱过的部分是带主题色的暖白，沿着句子慢慢换颜色。没唱到的底色始终干净。
                tint(Palette.mix(WARM, flow(cue.tone(), at / (float)block.text().length()), 0.68f));
                boolean opening = at == first, closing = to == end || block.rightEdge()[end - 1] <= right;
                float a = left, b = right, from0, to0;
                if (kind == HALO) {
                    // 晕要连成一片，所以每一格连同两旁张开的空隙一起铺满。
                    from0 = a - (opening ? 0 : gap / 2);
                    to0 = b + (closing ? 0 : gap / 2);
                    if (opening) from0 -= left - (a = left - TextBlock.MARGIN);
                    if (closing) to0 += (b = right + TextBlock.MARGIN) - right;
                } else {
                    float reach = OVERHANG * TextBlock.FONT * block.size();
                    a -= opening ? reach : Math.min(reach, (left - block.x()[at - 1]) / 2);
                    b += closing ? reach : Math.min(reach, (block.rightEdge()[to] - right) / 2);
                    from0 = a;
                    to0 = b;
                }
                int parts = view.curve > 0 ? Math.max(1, Math.round((to0 - from0) / TextBlock.FONT)) : 1;
                strip(surface, parts, (from0 + move) * zoom, (to0 + move) * zoom, (y - halfHeight) * view.size, (y + halfHeight) * view.size,
                        a / block.width(), bottom, b / block.width(), top, kind == HALO ? HALO : (block.unit()[at] & 1) == 0 ? TEXT : ODD, alpha, warm, lit);
            }
        }
        veilLow = veilHigh = 1;
        heat = heatAt = 0;
    }

    private void point(Direction d, float radius, int kind, float alpha) {
        quad(d, d, d, d, radius, -1, -1, 1, 1, kind, alpha, 0, 0);
    }

    /** 一条字带，横向切成 parts 段，段与段之间共用边线。 */
    private void strip(Surface surface, int parts, float left, float right, float low, float high,
            float u0, float v0, float u1, float v1, float kind, float alpha, float warm, float lit) {
        Direction a = surface.at(left, low), d = surface.at(left, high);
        for (int i = 1; i <= parts; i++) {
            float x = left + (right - left) * i / parts, from = u0 + (u1 - u0) * (i - 1) / parts, to = u0 + (u1 - u0) * i / parts;
            Direction b = surface.at(x, low), c = surface.at(x, high);
            quad(a, b, c, d, 0, from, v0, to, v1, kind, alpha, warm, lit);
            a = b;
            d = c;
        }
    }

    /** 主色和它两边的邻近色。 */
    private int own, near, beyond;

    /** 一句话里的颜色怎样流动。从 tone 起，在主色两边慢慢来回，part 是走到这一句的几成。 */
    private int flow(float tone, float part) {
        float swing = (float)Math.sin(2 * Math.PI * (tone + 0.42f * part));
        return Palette.mix(own, swing > 0 ? near : beyond, Math.abs(swing));
    }

    /** 字顶的光和它下面那个字同色，掺一点原来的冷光。长音越拖，颜色走得越远。 */
    private int spark(View view, float tone, float at, float hold, TextBlock block) {
        return Palette.mix(view.sung.dust(), flow(tone, at / block.text().length() + 0.4f * hold), 0.72f);
    }

    private float red, green, blue;
    /** 之后几个面片的下沿和上沿露出多少。小于 0 看不见，大于 1 全露出来，中间由着色器过渡。 */
    private float veilLow = 1, veilHigh = 1;
    /** 之后几个面片上正在唱的字有多亮，亮在字形图的哪个横坐标。 */
    private float heat, heatAt;

    /** 之后几个面片的颜色。 */
    private void tint(int rgb) {
        red = (rgb >> 16 & 255) / 255f;
        green = (rgb >> 8 & 255) / 255f;
        blue = (rgb & 255) / 255f;
    }

    private void quad(Direction a, Direction b, Direction c, Direction d, float radius,
            float u0, float v0, float u1, float v1, float kind, float alpha, float warm, float lit) {
        if (size + STRIDE * 6 > data.length) data = Arrays.copyOf(data, data.length * 2);
        vertex(a, -radius, -radius, u0, v0, kind, alpha, warm, lit, veilLow);
        vertex(b, radius, -radius, u1, v0, kind, alpha, warm, lit, veilLow);
        vertex(c, radius, radius, u1, v1, kind, alpha, warm, lit, veilHigh);
        vertex(a, -radius, -radius, u0, v0, kind, alpha, warm, lit, veilLow);
        vertex(c, radius, radius, u1, v1, kind, alpha, warm, lit, veilHigh);
        vertex(d, -radius, radius, u0, v1, kind, alpha, warm, lit, veilHigh);
    }

    private void vertex(Direction p, float ox, float oy, float u, float v,
            float kind, float alpha, float warm, float lit, float veil) {
        float[] d = data;
        int i = size;
        d[i] = p.x(); d[i + 1] = p.y(); d[i + 2] = p.z();
        d[i + 3] = ox; d[i + 4] = oy;
        d[i + 5] = u; d[i + 6] = v;
        d[i + 7] = kind; d[i + 8] = alpha; d[i + 9] = warm; d[i + 10] = lit;
        d[i + 11] = red; d[i + 12] = green; d[i + 13] = blue;
        d[i + 14] = veil;
        d[i + 15] = heat; d[i + 16] = heatAt;
        size = i + STRIDE;
    }
}
