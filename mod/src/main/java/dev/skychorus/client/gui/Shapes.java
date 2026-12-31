package dev.skychorus.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix4f;

/** 圆角方块和图标。按实际像素画一次就留着，边缘平滑，不会露出方块游戏的大像素。 */
final class Shapes {
    /** 图标画在 24 见方的格子里，线条同样粗细。 */
    enum Icon {
        PLAY(g -> {
            var p = new Path2D.Float();
            p.moveTo(8, 5.5);
            p.lineTo(18.5, 12);
            p.lineTo(8, 18.5);
            p.closePath();
            g.fill(p);
            g.draw(p);
        }),
        PAUSE(g -> {
            g.fill(new RoundRectangle2D.Float(6.5f, 5, 4, 14, 2, 2));
            g.fill(new RoundRectangle2D.Float(13.5f, 5, 4, 14, 2, 2));
        }),
        STOP(g -> g.fill(new RoundRectangle2D.Float(6, 6, 12, 12, 3, 3))),
        PREVIOUS(g -> {
            var p = new Path2D.Float();
            p.moveTo(17.5, 6.5);
            p.lineTo(9.5, 12);
            p.lineTo(17.5, 17.5);
            p.closePath();
            g.fill(p);
            g.draw(p);
            line(g, 6, 6.5f, 6, 17.5f);
        }),
        NEXT(g -> {
            var p = new Path2D.Float();
            p.moveTo(6.5, 6.5);
            p.lineTo(14.5, 12);
            p.lineTo(6.5, 17.5);
            p.closePath();
            g.fill(p);
            g.draw(p);
            line(g, 18, 6.5f, 18, 17.5f);
        }),
        /** 下面五个依次是 PlayMode 里的五种。 */
        LOOP(Icon::ring),
        SHUFFLE(g -> {
            line(g, 3.5f, 7, 7.5f, 7, 15, 17, 20, 17);
            line(g, 3.5f, 17, 7.5f, 17, 9.6f, 14.2f);
            line(g, 12.9f, 9.8f, 15, 7, 20, 7);
            line(g, 17.5f, 4.5f, 20, 7, 17.5f, 9.5f);
            line(g, 17.5f, 14.5f, 20, 17, 17.5f, 19.5f);
        }),
        REPEAT(g -> {
            ring(g);
            line(g, 11, 10.6f, 12.4f, 9.8f, 12.4f, 14.2f);
        }),
        ORDER(g -> {
            line(g, 4, 6.5f, 12.5f, 6.5f);
            line(g, 4, 12, 12.5f, 12);
            line(g, 4, 17.5f, 9.5f, 17.5f);
            line(g, 17, 6, 17, 18);
            line(g, 14, 15, 17, 18, 20, 15);
        }),
        ONCE(g -> {
            line(g, 4, 12, 14.5f, 12);
            line(g, 10.5f, 8, 14.5f, 12, 10.5f, 16);
            line(g, 19, 6.5f, 19, 17.5f);
        }),
        SEARCH(g -> {
            g.draw(new Ellipse2D.Float(4, 4, 13, 13));
            g.draw(new Line2D.Float(15.5f, 15.5f, 20, 20));
        }),
        LEFT(g -> line(g, 14.5f, 6, 8.5f, 12, 14.5f, 18)),
        RIGHT(g -> line(g, 9.5f, 6, 15.5f, 12, 9.5f, 18)),
        DOWN(g -> line(g, 6, 9.5f, 12, 15.5f, 18, 9.5f)),
        CHECK(g -> line(g, 5, 12.5f, 10, 17.5f, 19.5f, 7)),
        PLUS(g -> {
            line(g, 12, 5.5f, 12, 18.5f);
            line(g, 5.5f, 12, 18.5f, 12);
        });

        private final Consumer<Graphics2D> paint;
        Icon(Consumer<Graphics2D> paint) { this.paint = paint; }

        /** 首尾相接的两个箭头。 */
        private static void ring(Graphics2D g) {
            var p = new Path2D.Float();
            p.moveTo(4.5, 11);
            p.lineTo(4.5, 10);
            p.quadTo(4.5, 6.5, 8, 6.5);
            p.lineTo(18.5, 6.5);
            p.moveTo(19.5, 13);
            p.lineTo(19.5, 14);
            p.quadTo(19.5, 17.5, 16, 17.5);
            p.lineTo(5.5, 17.5);
            g.draw(p);
            line(g, 16, 4, 18.5f, 6.5f, 16, 9);
            line(g, 8, 15, 5.5f, 17.5f, 8, 20);
        }

        private static void line(Graphics2D g, float... at) {
            var p = new Path2D.Float();
            p.moveTo(at[0], at[1]);
            for (int i = 2; i < at.length; i += 2) p.lineTo(at[i], at[i + 1]);
            g.draw(p);
        }
    }

    private static final Map<Integer, DynamicTexture> CORNERS = new HashMap<>();
    private static final Map<Integer, DynamicTexture> ICONS = new HashMap<>(), MOONS = new HashMap<>();
    private static final int GRAIN = 128, GLOW = 96;
    private static DynamicTexture grain, glow;

    private Shapes() {}

    static float scale() { return (float)Minecraft.getInstance().getWindow().getGuiScale(); }

    /** @param r 圆角半径。大到超过一半时就是胶囊或圆点 */
    static void round(GuiGraphics g, float x, float y, float w, float h, float r, int color) {
        float s = scale();
        int x0 = Math.round(x * s), y0 = Math.round(y * s), x1 = Math.round((x + w) * s), y1 = Math.round((y + h) * s);
        int round = Math.min(Math.round(r * s), Math.min(x1 - x0, y1 - y0) / 2), side = 2 * round + 1;
        if (x1 <= x0 || y1 <= y0) return;
        var corner = corner(round);
        float[] xs = {x0, x0 + round, x1 - round, x1}, ys = {y0, y0 + round, y1 - round, y1};
        float[] uv = {0, round / (float)side, (round + 1f) / side, 1};
        BufferBuilder b = begin(g, corner, color);
        Matrix4f at = g.pose().last().pose();
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            if (xs[i + 1] > xs[i] && ys[j + 1] > ys[j]) quad(b, at, xs[i] / s, ys[j] / s, xs[i + 1] / s, ys[j + 1] / s, uv[i], uv[j], uv[i + 1], uv[j + 1]);
        }
        finish(b);
    }

    /** 以 (cx, cy) 为中心，size 见方。 */
    static void icon(GuiGraphics g, Icon icon, float cx, float cy, float size, int color) {
        float s = scale();
        int side = Math.max(4, Math.round(size * s));
        var texture = ICONS.computeIfAbsent(icon.ordinal() << 16 | side, k -> bake(side, p -> {
            p.scale(side / 24.0, side / 24.0);
            // 小图标的线条不能细过一个半像素。
            p.setStroke(new BasicStroke(Math.max(1.9f, 1.5f * 24 / side), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            icon.paint.accept(p);
        }));
        stamp(g, texture, cx * s - side / 2f, cy * s - side / 2f, side, color);
    }

    /** 一张按 size 画好的方图，左上角在 (x, y)。 */
    static void picture(GuiGraphics g, DynamicTexture texture, float x, float y, float size, int color) {
        float s = scale();
        stamp(g, texture, x * s, y * s, Math.max(1, Math.round(size * s)), color);
    }

    /** 贴一张 side 像素见方的图，对齐到实际像素。 */
    private static void stamp(GuiGraphics g, DynamicTexture texture, float left, float top, int side, int color) {
        float s = scale(), x = Math.round(left) / s, y = Math.round(top) / s;
        BufferBuilder b = begin(g, texture, color);
        quad(b, g.pose().last().pose(), x, y, x + side / s, y + side / s, 0, 0, 1, 1);
        finish(b);
    }

    /** 上下渐变的圆角块。colors 从上到下，at 是各自的高度，从 0 到 1。 */
    static void shade(GuiGraphics g, float x, float y, float w, float h, float r, int[] colors, float[] at) {
        float s = scale();
        int x0 = Math.round(x * s), y0 = Math.round(y * s), x1 = Math.round((x + w) * s), y1 = Math.round((y + h) * s);
        int round = Math.min(Math.round(r * s), Math.min(x1 - x0, y1 - y0) / 2);
        if (x1 <= x0 || y1 <= y0) return;
        var cuts = new TreeSet<Integer>(List.of(y0, y0 + round, y1 - round, y1));
        for (float a : at) cuts.add(Math.round(y0 + (y1 - y0) * a));
        BufferBuilder b = tinted(g, corner(round));
        Matrix4f pose = g.pose().last().pose();
        float side = 2 * round + 1;
        float[] xs = {x0, x0 + round, x1 - round, x1}, us = {0, round / side, (round + 1) / side, 1};
        Integer top = null;
        for (int low : cuts) {
            if (top != null) {
                float v0 = v(top, y0, y1, round, false) / side, v1 = v(low, y0, y1, round, true) / side;
                int from = colorAt(colors, at, (top - y0) / (float)(y1 - y0)), to = colorAt(colors, at, (low - y0) / (float)(y1 - y0));
                for (int i = 0; i < 3; i++) if (xs[i + 1] > xs[i]) quad(b, pose, xs[i] / s, top / s, xs[i + 1] / s, low / s, us[i], v0, us[i + 1], v1, from, from, to, to);
            }
            top = low;
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    /** 这一行像素对应圆角图里的哪一行。中间一大段都取正中那一行。 */
    private static float v(int y, int y0, int y1, int round, boolean end) {
        if (y <= y0 + round && !(y == y0 + round && !end)) return y - y0;
        if (y >= y1 - round && !(y == y1 - round && end)) return 2 * round + 1 - (y1 - y);
        return end ? round + 1 : round;
    }

    private static int colorAt(int[] colors, float[] at, float y) {
        for (int i = 1; i < at.length; i++) if (y <= at[i]) return Dusk.mix(colors[i - 1], colors[i], (y - at[i - 1]) / (at[i] - at[i - 1]));
        return colors[colors.length - 1];
    }

    /** 一团柔光，w 和 h 是半径。 */
    static void glow(GuiGraphics g, float cx, float cy, float w, float h, int color) {
        if (glow == null) {
            glow = plain(GLOW, (x, y) -> {
                double dx = 2 * (x + 0.5) / GLOW - 1, dy = 2 * (y + 0.5) / GLOW - 1, r = dx * dx + dy * dy;
                return (int)Math.round(255 * Math.max(0, Math.exp(-4.2 * r) - Math.exp(-4.2)) / (1 - Math.exp(-4.2)));
            });
            glow.setFilter(true, false);
        }
        BufferBuilder b = begin(g, glow, color);
        quad(b, g.pose().last().pose(), cx - w, cy - h, cx + w, cy + h, 0, 0, 1, 1);
        finish(b);
    }

    /** 薄薄一层颗粒，像洗出来的旧照片，也让深色的渐变看不出一道道的分界。 */
    static void grain(GuiGraphics g, float x, float y, float w, float h) {
        if (grain == null) {
            // 亮的和暗的一样多，盖上去整体不变亮，边上也就看不出一圈框。
            var dice = new Random(7);
            var image = new NativeImage(GRAIN, GRAIN, false);
            for (int j = 0; j < GRAIN; j++) for (int i = 0; i < GRAIN; i++) image.setPixelRGBA(i, j, dice.nextInt(15) << 24 | (dice.nextBoolean() ? 0xFFFFFF : 0));
            grain = new DynamicTexture(image);
        }
        float s = scale(), step = GRAIN / s;
        BufferBuilder b = begin(g, grain, 0xFFFFFFFF);
        for (float i = 0; i < w; i += step) for (float j = 0; j < h; j += step) {
            float wide = Math.min(step, w - i), tall = Math.min(step, h - j);
            quad(b, g.pose().last().pose(), x + i, y + j, x + i + wide, y + j + tall, 0, 0, wide / step, tall / step);
        }
        finish(b);
    }

    /** 一弯或一轮月亮，full 从 0 到 1 是从月牙到满月。 */
    static void moon(GuiGraphics g, float cx, float cy, float size, float full, int color) {
        float s = scale();
        int side = Math.max(6, Math.round(size * s)), phase = Math.round(Math.clamp(full, 0f, 1f) * 12);
        var texture = MOONS.computeIfAbsent(phase << 16 | side, k -> bake(side, p -> {
            double r = side / 2.0, lit = 0.24 + 0.76 * phase / 12, reach = r * Math.abs(1 - 2 * lit);
            var disc = new Area(new Ellipse2D.Double(0, 0, side, side));
            var shape = new Area(disc);
            shape.intersect(new Area(new Rectangle2D.Double(r, 0, r, side)));
            var edge = new Area(new Ellipse2D.Double(r - reach, 0, 2 * reach, side));
            if (lit < 0.5) shape.subtract(edge);
            else shape.add(edge);
            // 斜斜地挂着。
            p.rotate(Math.toRadians(-28), r, r);
            p.fill(shape);
        }));
        stamp(g, texture, cx * s - side / 2f, cy * s - side / 2f, side, color);
    }

    /** 一条图，只露出左边 shown 这么宽。露不全时右端渐渐淡去。 */
    static void strip(GuiGraphics g, DynamicTexture texture, float x, float y, float w, float h, float shown, int color) {
        BufferBuilder b = tinted(g, texture);
        Matrix4f at = g.pose().last().pose();
        if (shown >= w) quad(b, at, x, y, x + w, y + h, 0, 0, 1, 1, color, color, color, color);
        else {
            float soft = Math.min(shown, 14), solid = shown - soft;
            int gone = color & 0xFFFFFF;
            quad(b, at, x, y, x + solid, y + h, 0, 0, solid / w, 1, color, color, color, color);
            quad(b, at, x + solid, y, x + shown, y + h, solid / w, 0, shown / w, 1, color, gone, gone, color);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    /** 每个顶点各有颜色的画法。这个着色器会丢掉淡过一成的像素，浅底色不要用它。 */
    private static BufferBuilder tinted(GuiGraphics g, DynamicTexture texture) {
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderTexture(0, texture.getId());
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
    }

    /** 四个颜色依次是左上、右上、右下、左下。 */
    private static void quad(BufferBuilder b, Matrix4f at, float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1, int c0, int c1, int c2, int c3) {
        b.addVertex(at, x0, y0, 0).setUv(u0, v0).setColor(c0);
        b.addVertex(at, x0, y1, 0).setUv(u0, v1).setColor(c3);
        b.addVertex(at, x1, y1, 0).setUv(u1, v1).setColor(c2);
        b.addVertex(at, x1, y0, 0).setUv(u1, v0).setColor(c1);
    }

    private static DynamicTexture plain(int side, IntBinaryOperator alpha) {
        var image = new NativeImage(side, side, false);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) image.setPixelRGBA(x, y, alpha.applyAsInt(x, y) << 24 | 0xFFFFFF);
        return new DynamicTexture(image);
    }

    private static DynamicTexture corner(int round) {
        int side = 2 * round + 1;
        return CORNERS.computeIfAbsent(round, k -> bake(side, p -> p.fill(new RoundRectangle2D.Float(0, 0, side, side, 2 * round, 2 * round))));
    }

    private static BufferBuilder begin(GuiGraphics g, DynamicTexture texture, int color) {
        // 先前攒着的字要先落下去，前后才不会颠倒。
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // 带顶点颜色的那个着色器会丢掉很淡的像素，浅浅的底色就没了。
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor((color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, (color >>> 24) / 255f);
        RenderSystem.setShaderTexture(0, texture.getId());
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
    }

    private static void finish(BufferBuilder b) {
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.setShaderColor(1, 1, 1, 1);
    }

    private static void quad(BufferBuilder b, Matrix4f at, float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1) {
        b.addVertex(at, x0, y0, 0).setUv(u0, v0);
        b.addVertex(at, x0, y1, 0).setUv(u0, v1);
        b.addVertex(at, x1, y1, 0).setUv(u1, v1);
        b.addVertex(at, x1, y0, 0).setUv(u1, v0);
    }

    private static DynamicTexture bake(int side, Consumer<Graphics2D> paint) {
        var drawn = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = drawn.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(Color.WHITE);
        paint.accept(g);
        g.dispose();
        var image = new NativeImage(side, side, false);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) image.setPixelRGBA(x, y, drawn.getRGB(x, y) | 0xFFFFFF);
        return new DynamicTexture(image);
    }
}
