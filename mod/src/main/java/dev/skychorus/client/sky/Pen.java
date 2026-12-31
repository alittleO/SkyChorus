package dev.skychorus.client.sky;

import dev.skychorus.client.config.Config;
import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;

/** 让界面也能用歌词的字体写字。在后台画，画好的图是灰度的，左右和上下都留了 pad 这么多空白。 */
public final class Pen {
    private Pen() {}

    /**
     * 一款字体。
     *
     * @param custom      字体文件的完整路径，只在 font 为 CUSTOM 时有用
     * @param latin       字母用哪款
     * @param latinCustom 字母的字体文件，只在 latin 为 CUSTOM 时有用
     */
    public record Look(Config.Font font, String custom, Config.Latin latin, String latinCustom) {
        public Look(Config.Font font, String custom) { this(font, custom, Config.Latin.AUTO, ""); }
    }

    /** 一行字。baseline 是基线离图顶多少像素。 */
    public record Line(BufferedImage image, float width, int pad, float baseline) {}

    /** @param size 字高多少像素 */
    public static CompletableFuture<Line> write(Look look, String text, int size) {
        return TextRaster.of(new TextRaster.Style(look.font, look.custom, look.latin, look.latinCustom)).thenApplyAsync(r -> r.line(text, size), TextRaster.READER);
    }
}
