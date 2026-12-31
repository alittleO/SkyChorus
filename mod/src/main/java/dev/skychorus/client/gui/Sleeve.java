package dev.skychorus.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skychorus.client.sky.Cover;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.RenderingHints;
import java.awt.TexturePaint;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;

/** 歌名旁边的小封面。没有封面的歌是一小块黄昏。按实际像素画一次就留着。 */
final class Sleeve {
    private static final int MOST = 6, FADE = 320;

    private record Key(Cover cover, int side) {}

    private static final Map<Key, DynamicTexture> BAKED = new LinkedHashMap<>(8, 0.75f, true);

    private Cover shown;
    private long since;

    /**
     * @param cover 没有时为 null
     * @param any   有没有选着歌。没有时暗一些
     * @param still 减少动态效果，换歌时直接换，不渐变
     */
    void draw(GuiGraphics g, Cover cover, float x, float y, float size, boolean any, boolean still) {
        long now = Util.getMillis();
        if (cover != shown) {
            shown = cover;
            since = now;
        }
        float part = cover == null ? 0 : still ? 1 : Math.min(1, (now - since) / (float)FADE);
        if (part < 1) Shapes.picture(g, baked(null, size), x, y, size, any ? 0xFFFFFFFF : 0x70FFFFFF);
        if (part > 0) Shapes.picture(g, baked(cover, size), x, y, size, Math.round(255 * part) << 24 | 0xFFFFFF);
    }

    private static DynamicTexture baked(Cover cover, float size) {
        int side = Math.max(1, Math.round(size * Shapes.scale()));
        var texture = BAKED.computeIfAbsent(new Key(cover, side), k -> bake(cover, side));
        if (BAKED.size() > MOST) {
            var oldest = BAKED.entrySet().iterator().next();
            oldest.getValue().close();
            BAKED.remove(oldest.getKey());
        }
        return texture;
    }

    private static DynamicTexture bake(Cover cover, int side) {
        var flat = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        if (cover == null) dusk(flat, side);
        else flat.setRGB(0, 0, side, side, cover.at(side), 0, side);
        var drawn = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = smooth(drawn);
        g.setPaint(new TexturePaint(flat, new Rectangle2D.Float(0, 0, side, side)));
        float round = 2 * Ui.R_FIELD * Shapes.scale();
        g.fill(new RoundRectangle2D.Float(0, 0, side, side, round, round));
        g.dispose();
        var image = new NativeImage(side, side, false);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
            int c = drawn.getRGB(x, y);
            image.setPixelRGBA(x, y, c & 0xFF00FF00 | c >> 16 & 255 | (c & 255) << 16);
        }
        return new DynamicTexture(image);
    }

    /** 和道具图标一样的一小块黄昏：靛蓝落到淡杏色，太阳沉了一半，左上一弯细月。 */
    private static void dusk(BufferedImage flat, int side) {
        Graphics2D g = smooth(flat);
        g.scale(side / 24.0, side / 24.0);
        g.setPaint(new LinearGradientPaint(0, 0, 0, 17, new float[] {0, 0.45f, 0.8f, 1},
                new Color[] {new Color(0x232845), new Color(0x54466B), new Color(0xA9707F), new Color(0xDDA38E)}));
        g.fill(new Rectangle2D.Float(0, 0, 24, 24));
        g.setColor(new Color(0xF6D3B0));
        g.fill(new Ellipse2D.Float(8.5f, 12.5f, 7, 7));
        g.setColor(new Color(0xD8D3E6));
        g.fill(new Ellipse2D.Float(4.5f, 4, 3.6f, 3.6f));
        // 月亮缺的那一块用天空的颜色补上。
        g.setPaint(new LinearGradientPaint(0, 0, 0, 17, new float[] {0, 0.45f, 0.8f, 1},
                new Color[] {new Color(0x232845), new Color(0x54466B), new Color(0xA9707F), new Color(0xDDA38E)}));
        g.fill(new Ellipse2D.Float(3.5f, 3.4f, 3.6f, 3.6f));
        g.setPaint(new LinearGradientPaint(0, 16.5f, 0, 24, new float[] {0, 1}, new Color[] {new Color(0x4A3A57), new Color(0x1E2038)}));
        g.fill(new Rectangle2D.Float(0, 16.5f, 24, 7.5f));
        // 水面上的一道落日。
        g.setColor(new Color(0xF6, 0xD3, 0xB0, 120));
        g.fill(new RoundRectangle2D.Float(9.2f, 17.8f, 5.6f, 0.9f, 0.9f, 0.9f));
        g.fill(new RoundRectangle2D.Float(10.4f, 20, 3.2f, 0.8f, 0.8f, 0.8f));
        g.dispose();
    }

    private static Graphics2D smooth(BufferedImage on) {
        Graphics2D g = on.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }
}
