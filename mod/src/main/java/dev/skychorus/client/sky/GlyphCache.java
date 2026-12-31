package dev.skychorus.client.sky;

import static org.lwjgl.opengl.GL33C.*;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.sky.TextRaster.Style;
import dev.skychorus.common.Told;
import dev.skychorus.common.timeline.Scene.Need;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 歌词字形按句缓存，一句一张纹理。同一段字用几款字体画，就有几张。排版和栅格化在后台线程，渲染线程只上传。
 * 重载资源不影响这些纹理，整首歌期间反复出现的句子不必重画。
 */
final class GlyphCache {
    /**
     * 够放当前、预告、译文、前后几句和满天的回响词。最长的一行约 3 MB，一个词不到它的十分之一。
     * 几面天空各有各的词时会多出来，这时只丢 STALE 这么久没用过的，但总数不超过 MOST。
     */
    static final int LIMIT = 80, MOST = 320;
    private static final long STALE = 12_000_000_000L;
    private static final float FADE_NANOS = 150e6f;

    /** 可以画的一句。fade 从上传那一刻起很快升到 1，晚到的字不会突然跳出来。 */
    record Glyphs(TextBlock block, int texture, float fade) {}

    private static final class Entry {
        /** 正在画的。画好并上传以后为 null。 */
        CompletableFuture<TextBlock> work;
        TextBlock block;
        int texture, widest;
        long uploaded, used;

        /** 换成另一个行宽以后，这一句是不是照旧。 */
        boolean fits(int widest) { return this.widest == widest || block != null && work == null && block.rows() == 1 && block.size() == 1 && block.rowWidths()[0] <= widest * TextBlock.FONT; }
    }

    private record Key(String text, Style style) {}

    private final Map<Key, Entry> entries = new HashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        var thread = new Thread(r, "SkyChorus Glyphs");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private Style style;
    private List<Style> faces = List.of();
    private int widest = 24;

    /** 首次枚举系统字体可能要一秒以上，启动时就在后台做掉。 */
    GlyphCache(Style style) { load(style); }

    private void load(Style style) {
        this.style = style;
        TextRaster.of(style, worker).whenComplete((r, e) -> {
            if (e == null) SkyChorus.LOG.info("[SkyChorus] 歌词字体 {}{}", r.mainFont(), r.missing() == null ? "" : "（" + r.missing() + "）");
            else SkyChorus.LOG.error("[SkyChorus] 字体不可用，天空里不会有字", e);
        });
    }

    /** 换字体。旧字形全部丢掉，正在显示的句子重画好后淡入。只在渲染线程调用。 */
    void restyle(Style next) {
        if (next.equals(style)) return;
        entries.entrySet().removeIf(e -> {
            if (!e.getKey().style.equals(style)) return false;
            delete(e.getValue());
            return true;
        });
        // 刚才打不开的字体文件，再选一次就重新读。
        TextRaster.forget(next);
        load(next);
    }

    /** 回响词可以挑的字体。为空时都和主句一样。只在渲染线程调用。 */
    void faces(List<Style> next) { faces = next; }

    private Style style(int face) { return face < 0 || faces.isEmpty() ? style : faces.get(face % faces.size()); }

    /** 换一行最多排多少个字宽。只重排受影响的句子，画好以前仍显示原来的样子。只在渲染线程调用。 */
    void measure(int widest) { this.widest = widest; }

    private static void delete(Entry entry) {
        if (entry.texture != 0) glDeleteTextures(entry.texture);
    }

    /** 实际用上的字体，选好后回调。在后台线程回调。 */
    void whenReady(Consumer<String> report) {
        TextRaster.of(style).thenAccept(r -> report.accept(r.missing() == null ? Told.say("glyph.font", r.mainFont()) : Told.say("glyph.instead", r.missing(), r.mainFont())));
    }

    /** 提前准备这一句。后台一画好就上传，轮到它出场时已经在显卡里。只在渲染线程调用。 */
    void prepare(Need need) { ready(entry(need.text(), need.face())); }

    private Entry entry(String text, int face) {
        Style look = style(face);
        Entry entry = entries.computeIfAbsent(new Key(text, look), t -> new Entry());
        if (!entry.fits(widest)) {
            int limit = widest;
            entry.work = TextRaster.of(look).thenApplyAsync(r -> r.render(text, limit), worker).whenComplete((b, e) -> {
                if (e != null) SkyChorus.LOG.warn("[SkyChorus] 这一句画不出来，已跳过：{}", text, e);
            });
        }
        entry.widest = widest;
        entry.used = System.nanoTime();
        return entry;
    }

    /** 还没准备好，或这一句画不出来时返回 null。只在渲染线程调用。 */
    Glyphs get(String text, int face) {
        Entry entry = entry(text, face);
        if (!ready(entry)) return null;
        return new Glyphs(entry.block, entry.texture, Math.min(1, (entry.used - entry.uploaded) / FADE_NANOS));
    }

    private static boolean ready(Entry entry) {
        if (entry.work == null || !entry.work.isDone() || entry.work.isCompletedExceptionally()) return entry.texture != 0;
        TextBlock block = entry.work.join();
        entry.work = null;
        boolean first = entry.texture == 0;
        delete(entry);
        entry.texture = upload(block);
        // 像素已经在显卡里，只留排版信息。
        entry.block = new TextBlock(block.text(), block.width(), block.height(), block.size(),
                block.rowStarts(), block.rowWidths(), block.x(), block.rightEdge(), block.unit(), null);
        if (first) entry.uploaded = entry.used;
        return true;
    }

    /** 超出上限时丢掉最久没用的。每帧画完后调用。 */
    void trim() {
        while (entries.size() > LIMIT) {
            var oldest = entries.entrySet().stream().min(Comparator.comparingLong(e -> e.getValue().used)).orElseThrow();
            if (entries.size() <= MOST && System.nanoTime() - oldest.getValue().used < STALE) return;
            delete(oldest.getValue());
            entries.remove(oldest.getKey());
        }
    }

    String describe() {
        long ready = entries.values().stream().filter(e -> e.texture != 0).count();
        long failed = entries.values().stream().filter(e -> e.texture == 0 && e.work != null && e.work.isCompletedExceptionally()).count();
        return Told.say("glyph.ready", ready, entries.size() - ready - failed, failed == 0 ? "" : Told.say("glyph.failed", failed));
    }

    private static int upload(TextBlock block) {
        int[] names = {GL_UNPACK_ROW_LENGTH, GL_UNPACK_SKIP_ROWS, GL_UNPACK_SKIP_PIXELS, GL_UNPACK_ALIGNMENT};
        int[] old = new int[names.length];
        try (var saved = new GlSnapshot()) {
            // 上传缓冲若仍绑着，数据指针会被当成偏移量。
            int unpackBuffer = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            for (int i = 0; i < names.length; i++) {
                old[i] = glGetInteger(names[i]);
                glPixelStorei(names[i], names[i] == GL_UNPACK_ALIGNMENT ? 1 : 0);
            }
            int texture = glGenTextures();
            GlSnapshot.bind(0, texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 4);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB8, block.width(), block.height(), 0,
                    GL_RGB, GL_UNSIGNED_BYTE, block.pixels());
            glGenerateMipmap(GL_TEXTURE_2D);
            for (int i = 0; i < names.length; i++) glPixelStorei(names[i], old[i]);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            return texture;
        }
    }
}
