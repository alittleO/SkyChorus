package dev.skychorus.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.sky.Pen;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;

/** 界面里用歌词字体写的字：标题、正在唱的那一句、单子里每款字体自己的样子。后台画好才出现，画的是实际像素，不放大也不缩小。 */
final class Lettering {
    /** 标题和小标题用的仿宋。 */
    static final Pen.Look TITLE = new Pen.Look(Config.Font.ZHUQUE, "");
    private static final int MOST = 96;

    private record Key(Pen.Look look, String text, int size) {}

    private static final class Entry {
        CompletableFuture<Pen.Line> work;
        DynamicTexture texture;
        int w, h, pad;
        float width, baseline;
    }

    private static final Map<Key, Entry> ENTRIES = new LinkedHashMap<>(64, 0.75f, true);

    private Lettering() {}

    private static Entry entry(Pen.Look look, String text, float size) {
        int pixels = Math.max(6, Math.round(size * Shapes.scale()));
        Entry e = ENTRIES.computeIfAbsent(new Key(look, text, pixels), k -> new Entry());
        if (e.work == null) e.work = Pen.write(look, text, pixels);
        if (e.texture == null && e.work.isDone() && !e.work.isCompletedExceptionally()) upload(e, e.work.join());
        if (ENTRIES.size() > MOST) {
            var oldest = ENTRIES.entrySet().iterator().next();
            if (oldest.getValue().texture != null) oldest.getValue().texture.close();
            ENTRIES.remove(oldest.getKey());
        }
        return e;
    }

    private static void upload(Entry e, Pen.Line line) {
        BufferedImage drawn = line.image();
        byte[] ink = ((DataBufferByte)drawn.getRaster().getDataBuffer()).getData();
        e.w = drawn.getWidth();
        e.h = drawn.getHeight();
        e.pad = line.pad();
        e.width = line.width();
        e.baseline = line.baseline();
        var image = new NativeImage(e.w, e.h, false);
        for (int y = 0; y < e.h; y++) for (int x = 0; x < e.w; x++) image.setPixelRGBA(x, y, (ink[y * e.w + x] & 255) << 24 | 0xFFFFFF);
        e.texture = new DynamicTexture(image);
    }

    /** 写出来有多宽。还没画好时为 -1。 */
    static float width(Pen.Look look, String text, float size) {
        Entry e = entry(look, text, size);
        return e.texture == null ? -1 : e.width / Shapes.scale();
    }

    /**
     * @param base 基线的位置
     * @param room 最多写多宽，放不下时右端渐渐淡去
     * @return 有没有画好
     */
    static boolean draw(GuiGraphics g, Pen.Look look, String text, float x, float base, float size, float room, int color) {
        Entry e = entry(look, text, size);
        if (e.texture == null) return false;
        float s = Shapes.scale(), left = Math.round(x * s) - e.pad, top = Math.round(base * s - e.baseline);
        Shapes.strip(g, e.texture, left / s, top / s, e.w / s, e.h / s, e.width / s <= room ? e.w / s : room + e.pad / s, color);
        return true;
    }
}
