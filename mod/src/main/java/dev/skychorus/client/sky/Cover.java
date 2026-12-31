package dev.skychorus.client.sky;

import java.awt.image.BufferedImage;
import java.io.IOException;

/** 界面里显示的封面，裁成正方形，缩到 SIDE 见方。不留原图，再大的封面也只占一点内存。 */
public final class Cover {
    static final int SIDE = 192;
    /** 透明的图片衬在这个颜色上。 */
    private static final int BACK = 0x15182A;
    private final int[] rgb;

    private Cover(int[] rgb) { this.rgb = rgb; }

    /** 读不懂图片时返回 null。较慢，在后台线程调用。 */
    public static Cover of(byte[] image) {
        try {
            BufferedImage read = Palette.shrink(image, 2 * SIDE);
            if (read == null) return null;
            int side = Math.min(read.getWidth(), read.getHeight()), x = (read.getWidth() - side) / 2, y = (read.getHeight() - side) / 2;
            int[] all = read.getRGB(x, y, side, side, null, 0, side);
            for (int i = 0; i < all.length; i++) all[i] = Palette.mix(BACK, all[i] & 0xFFFFFF, (all[i] >>> 24) / 255f);
            return new Cover(resize(all, side, SIDE));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 缩放到 side 见方，按行排列，每个像素是 0xRRGGBB。 */
    public int[] at(int side) { return resize(rgb, SIDE, side); }

    /** 每个新像素取它盖住的那一片的平均，缩小时不会起锯齿。先横着缩，再竖着缩。 */
    private static int[] resize(int[] from, int size, int side) {
        if (size == side) return from.clone();
        float[] wide = squeeze(split(from), size, size, side), tall = squeeze(wide, size, side, side);
        int[] out = new int[side * side];
        for (int i = 0; i < out.length; i++) out[i] = Math.round(tall[3 * i]) << 16 | Math.round(tall[3 * i + 1]) << 8 | Math.round(tall[3 * i + 2]);
        return out;
    }

    private static float[] split(int[] rgb) {
        float[] out = new float[3 * rgb.length];
        for (int i = 0; i < rgb.length; i++) for (int k = 0; k < 3; k++) out[3 * i + k] = rgb[i] >> 16 - 8 * k & 255;
        return out;
    }

    /** 把每行 size 个像素缩成 side 个，同时转置，做两次就回到原来的方向。 */
    private static float[] squeeze(float[] from, int size, int rows, int side) {
        float[] out = new float[3 * side * rows];
        double step = size / (double)side;
        for (int x = 0; x < side; x++) {
            double left = x * step, right = Math.min(size, left + step);
            for (int i = (int)left; i < Math.min(size, Math.ceil(right)); i++) {
                float part = (float)((Math.min(right, i + 1) - Math.max(left, i)) / (right - left));
                if (part <= 0) continue;
                for (int y = 0; y < rows; y++) for (int k = 0; k < 3; k++) out[3 * (x * rows + y) + k] += part * from[3 * (y * size + i) + k];
            }
        }
        return out;
    }
}
