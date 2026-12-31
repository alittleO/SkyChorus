package dev.skychorus.client.sky;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * 点缀用的四种颜色。回响词在 wing 与 other 之间取色，dust 给星尘和唱过的字，star 给星空。
 * 主句底色不跟着变，保证好读。
 */
public record Palette(int wing, int other, int dust, int star) {
    public static final Palette ROSE = new Palette(0xEC84A6, 0xC495DE, 0xA9BCFF, 0xEBD2E6);
    public static final Palette SUNSET = new Palette(0xF2A06C, 0xE98691, 0xFFCE73, 0xFFDDBE);
    public static final Palette NIGHT = new Palette(0x86A8F2, 0xAC98F0, 0x9FE0FF, 0xCDDEFF);
    public static final Palette PLAIN = new Palette(0xE8EBF0, 0xCDD5DF, 0xFFFFFF, 0xE8F0FF);
    /** 正午没有主题色时，唱过的字在淡黄、杏色和旧玫瑰色之间流动。只染字，两翼仍是素白。 */
    static final Palette NOON = new Palette(0xF0B08C, 0xE797AE, 0xFFFFFF, 0xE8F0FF);
    /** 取出的颜色收进这个饱和度和明度范围。太艳会抢走主句，太暗在夜空里看不见。素淡的封面就素淡着，只留一点认得出的颜色。 */
    static final float MIN_SATURATION = 0.18f, MAX_SATURATION = 0.50f;
    private static final int GRID = 48, HUES = 24;
    /** 找小块鲜艳颜色时取样更密。彩度过了 VIVID 才算鲜艳，占到 PATCH 才算一块，噪点和零星的火花都够不着。 */
    private static final int FINE = 120;
    private static final float VIVID = 0.4f, PATCH = 0.008f;

    /** 从封面取两种主色。读不懂图片时返回 null。较慢，在后台线程调用。 */
    public static Palette of(byte[] image) {
        try {
            BufferedImage small = shrink(image, 160);
            return small == null ? null : of(small);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 解码时就隔行抽取，几千像素见方的封面也不会占很多内存。短边不会小于 least，除非原图就这么小。 */
    static BufferedImage shrink(byte[] image, int least) throws IOException {
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if ((long)width * height > 100_000_000L) return null;
                var param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.min(width, height) / least);
                param.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    static Palette of(BufferedImage image) {
        double[] weight = new double[HUES], sin = new double[HUES], cos = new double[HUES], sat = new double[HUES];
        double colorful = 0, total = 0;
        for (int y = 0; y < GRID; y++) for (int x = 0; x < GRID; x++) {
            int rgb = image.getRGB(x * image.getWidth() / GRID, y * image.getHeight() / GRID);
            float[] c = hsl(rgb);
            // 中间明度的颜色最能代表封面，接近黑白的像素几乎不算。
            double w = c[1] * (1 - Math.abs(2 * c[2] - 1));
            total++;
            colorful += w;
            int bin = Math.min(HUES - 1, (int)(c[0] * HUES));
            weight[bin] += w;
            sin[bin] += w * Math.sin(c[0] * 2 * Math.PI);
            cos[bin] += w * Math.cos(c[0] * 2 * Math.PI);
            sat[bin] += w * c[1];
        }
        double[] vivid = vivid(image);
        int spot = peak(vivid, -1);
        boolean patch = spot >= 0 && near(vivid, spot) >= PATCH;
        float accent = (spot + 0.5f) / HUES;
        // 黑白封面配素白，不从噪点里硬挑颜色。大片黑白里有一小块鲜艳的，就用那一点颜色，配上更淡的邻近色。
        if (colorful / total < 0.025) return !patch ? PLAIN : new Palette(rgb(accent, MAX_SATURATION, 0.74f), rgb((accent + 0.09f) % 1, 0.85f * MAX_SATURATION, 0.76f),
                rgb((accent + 0.09f) % 1, 0.6f * MAX_SATURATION, 0.85f), rgb(accent, 0.6f * MAX_SATURATION, 0.90f));
        int first = peak(weight, -1), second = peak(weight, first);
        float hue = hue(sin[first], cos[first]), s = clamp((float)(sat[first] / weight[first]));
        // 只有一种颜色时，第二色取它的邻近色。
        boolean alone = second < 0 || weight[second] < 0.12 * weight[first];
        float hue2 = alone ? (hue + 0.09f) % 1 : hue(sin[second], cos[second]);
        float s2 = alone ? s * 0.85f : clamp((float)(sat[second] / weight[second]));
        // 大面积的颜色里藏着一小块更鲜艳的，第二色让给它。原来的第二色自己就鲜艳时不换。
        if (patch && apart(accent, hue) > 0.075f && apart(accent, hue2) > 0.075f && near(vivid, Math.min(HUES - 1, (int)(hue2 * HUES))) < near(vivid, spot) / 2) {
            hue2 = accent;
            s2 = MAX_SATURATION;
        }
        return new Palette(rgb(hue, s, 0.74f), rgb(hue2, Math.max(MIN_SATURATION, s2), 0.74f),
                rgb(hue2, Math.min(MAX_SATURATION, s * 1.15f), 0.83f), rgb(hue, s * 0.8f, 0.90f));
    }

    /** 每个色相里鲜艳的像素占整张封面的几成。 */
    private static double[] vivid(BufferedImage image) {
        double[] share = new double[HUES];
        for (int y = 0; y < FINE; y++) for (int x = 0; x < FINE; x++) {
            float[] c = hsl(image.getRGB(x * image.getWidth() / FINE, y * image.getHeight() / FINE));
            if (c[1] * (1 - Math.abs(2 * c[2] - 1)) > VIVID) share[Math.min(HUES - 1, (int)(c[0] * HUES))] += 1.0 / (FINE * FINE);
        }
        return share;
    }

    /** 这个色相连同两旁一共占几成。 */
    private static double near(double[] share, int i) { return share[i] + share[(i + 1) % HUES] + share[(i + HUES - 1) % HUES]; }

    /** 两个色相隔多远，整圈为 1。 */
    private static float apart(float a, float b) { return Math.abs((a - b + 1.5f) % 1 - 0.5f); }

    private static float clamp(float s) { return Math.clamp(s, MIN_SATURATION, MAX_SATURATION); }

    private static float hue(double sin, double cos) { return (float)((Math.atan2(sin, cos) / (2 * Math.PI) + 1) % 1); }

    /** 相邻三格合起来最重的色相。给出 other 时要离它至少四十五度。 */
    private static int peak(double[] weight, int other) {
        int best = -1;
        double most = 0;
        for (int i = 0; i < HUES; i++) {
            int apart = Math.abs(i - other);
            if (other >= 0 && Math.min(apart, HUES - apart) < 3 || weight[i] <= 0) continue;
            double w = weight[i] + 0.5 * (weight[(i + 1) % HUES] + weight[(i + HUES - 1) % HUES]);
            if (w > most) {
                most = w;
                best = i;
            }
        }
        return best;
    }

    /** 随太阳高度过渡。白天素白，黄昏晚霞，入夜后是星海。angle 以正午为 0，日落 0.25，午夜 0.5。 */
    static Palette daylight(float angle) { return daylight(angle, PLAIN); }

    /** 没有主题色时，唱过的字用什么颜色。和 daylight 一样随太阳走，只是白天也有颜色。 */
    static Palette sung(float angle) { return daylight(angle, NOON); }

    private static Palette daylight(float angle, Palette noon) {
        float a = angle > 0.5f ? 1 - angle : angle;
        if (a < 0.17f) return noon;
        if (a < 0.23f) return noon.mix(SUNSET, (a - 0.17f) / 0.06f);
        if (a < 0.27f) return SUNSET.mix(ROSE, (a - 0.23f) / 0.04f);
        return ROSE.mix(NIGHT, (a - 0.27f) / 0.05f);
    }

    /** 太素的颜色提到看得出变化的程度，只用在正在唱的字上。近白的不动，素白色盘仍是素白。 */
    static int awake(int rgb) {
        float[] c = hsl(rgb);
        return c[1] >= 0.32f || c[2] > 0.86f ? rgb : rgb(c[0], 0.32f, c[2]);
    }

    /** 日出日落时的朝霞，和白天的蓝天。只取大概，用来避开相近的颜色。 */
    private static final int GLOWING = 0xE9A070, CLEAR = 0x9CC4F2;
    /** 天是暖的就往冷白里让，天是蓝的就往暖白里让。 */
    private static final int COOL = 0xFAF6FF, MILD = 0xFFF6E6;
    /** 色相相隔这么近时才让，最多让几成。 */
    private static final float ALIKE = 0.16f, YIELD = 0.78f;

    /** 和此刻天色相近的颜色提亮一些、换到冷暖的另一头，免得唱过的字化进朝霞或蓝天里。 */
    Palette against(float dawn, float daylight) {
        if (dawn <= 0 && daylight <= 0) return this;
        return new Palette(against(wing, dawn, daylight), against(other, dawn, daylight), against(dust, dawn, daylight), star);
    }

    private static int against(int rgb, float dawn, float daylight) { return apartFrom(apartFrom(rgb, GLOWING, COOL, dawn), CLEAR, MILD, daylight); }

    private static int apartFrom(int rgb, int sky, int to, float strength) {
        float[] c = hsl(rgb);
        // 近乎无色的字不会和天色混在一起。
        return mix(rgb, to, YIELD * strength * Math.clamp(1 - apart(c[0], hsl(sky)[0]) / ALIKE, 0f, 1f) * Math.min(1, c[1] / 0.25f));
    }

    /** 主色另一边的邻近色，和 other 正好相对。 */
    int beyond() {
        float[] c = hsl(wing);
        float apart = (hsl(other)[0] - c[0] + 1.5f) % 1 - 0.5f;
        return rgb((c[0] + (apart > 0 ? -0.08f : 0.08f) + 1) % 1, c[1], c[2]);
    }

    Palette mix(Palette to, float t) {
        t = Math.clamp(t, 0f, 1f);
        return new Palette(mix(wing, to.wing, t), mix(other, to.other, t), mix(dust, to.dust, t), mix(star, to.star, t));
    }

    static int mix(int a, int b, float t) {
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int from = a >> shift & 255, to = b >> shift & 255;
            out |= Math.round(from + (to - from) * t) << shift;
        }
        return out;
    }

    static float[] hsl(int rgb) {
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), l = (max + min) / 2, d = max - min;
        if (d == 0) return new float[] {0, 0, l};
        float h = max == r ? (g - b) / d : max == g ? 2 + (b - r) / d : 4 + (r - g) / d;
        return new float[] {(h / 6 + 1) % 1, d / (1 - Math.abs(2 * l - 1)), l};
    }

    static int rgb(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s;
        int out = 0;
        for (int offset : new int[] {0, 4, 2}) {
            float t = (h * 6 + offset) % 6, v = Math.clamp(Math.abs(t - 3) - 1, 0f, 1f);
            out = out << 8 | Math.round(255 * (l - c / 2 + c * v));
        }
        return out;
    }
}
