package dev.skychorus.client.gui;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

/**
 * 面板的底是一小块黄昏。歌唱到哪里，落日就走到哪里，快唱完时天色慢慢沉下去，星星一颗颗亮起来。没有歌在放的时候是夜里。
 * 几个界面共用同一片天色，从一个换到另一个时不会重新天亮。
 */
final class Dusk {
    /** 从上到下四处的颜色，以及各自的高度。前一组是夜里，后一组是日落时。 */
    private static final int[] NIGHT = {0xF50A0D18, 0xF50D111E, 0xF6121627, 0xF6171A2C}, SUNSET = {0xF2141A30, 0xF2221F3A, 0xF33A2B45, 0xF4543A4B};
    private static final float[] AT = {0, 0.42f, 0.80f, 1};
    private static final int STARS = 54;
    /** 天色变化要用几秒。 */
    private static final float SECONDS = 1.3f;

    private static float light;
    private static long last;

    private Dusk() {}

    /**
     * @param part  歌放到几成。没有歌时为负
     * @param sunX  落日的位置，也就是进度条上的那一点
     * @param tint  歌的主题色，染在落日周围
     * @param still 减少动态效果，星星不闪
     */
    static void render(GuiGraphics g, float x, float y, float w, float h, float part, float sunX, float sunY, int tint, boolean still) {
        long now = Util.getMillis();
        float wanted = part < 0 ? 0 : 1 - 0.88f * smooth((part - 0.3f) / 0.7f);
        light += (wanted - light) * (now - last > 3_000 && part < 0 ? 1 : 1 - (float)Math.exp(-Math.min(100, now - last) / 1000f / SECONDS));
        last = now;

        int[] colors = new int[AT.length];
        for (int i = 0; i < colors.length; i++) colors[i] = mix(NIGHT[i], i < 2 ? SUNSET[i] : mix(SUNSET[i], 0xFF000000 | tint, 0.10f), light);
        Shapes.shade(g, x, y, w, h, Ui.R_PANEL, colors, AT);

        for (int i = 0; i < STARS; i++) {
            float across = noise(i * 3), down = noise(i * 3 + 1), own = noise(i * 3 + 2);
            float shown = (0.16f + 0.5f * own * own) * (1 - down) * (1 - 0.55f * light);
            if (!still) shown *= 0.62f + 0.38f * Mth.sin(now / 1000f * (0.5f + 0.9f * own) + 40 * across);
            Ui.dot(g, x + 6 + (w - 12) * across, y + 4 + (h * 0.62f) * down, 0.7f + 0.7f * own, Math.round(255 * shown) << 24 | 0xE9E4FF);
        }

        if (light > 0.02f && part >= 0) {
            g.enableScissor(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h));
            Shapes.glow(g, sunX, sunY, 150, 74, Math.round(74 * light) << 24 | mix(0xF2A98E, tint, 0.45f) & 0xFFFFFF);
            Shapes.glow(g, sunX, sunY, 34, 24, Math.round(96 * light) << 24 | 0xFFD9B8);
            g.disableScissor();
        }
        Shapes.grain(g, x + 2, y + 2, w - 4, h - 4);
    }

    /** 天有多亮，0 是夜里。 */
    static float light() { return light; }

    private static float smooth(float t) {
        t = Math.clamp(t, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    static int mix(int from, int to, float part) {
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int a = from >>> shift & 255, b = to >>> shift & 255;
            out |= Math.round(a + (b - a) * part) << shift;
        }
        return out;
    }

    private static float noise(int n) {
        long k = (n + 11L) * 0x9E3779B97F4A7C15L;
        k = (k ^ k >>> 32) * 0xD6E8FEB86659FD93L;
        return ((k ^ k >>> 32) >>> 40) / (float)(1 << 24);
    }
}
