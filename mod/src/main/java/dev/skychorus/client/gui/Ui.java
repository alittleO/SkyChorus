package dev.skychorus.client.gui;

import dev.skychorus.client.gui.Shapes.Icon;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * 几个界面共用的颜色、尺寸和画法。底是一小块黄昏，见 Dusk。字是月白色，层次只靠明暗，不描边。
 * 全场只有一种强调色，像晚霞褪到最后的那点粉，留给最要紧的按钮、正在放的那一首和进度。
 */
final class Ui {
    /** 主要的字、说明、最次要的字。 */
    static final int TEXT = 0xFFEFECF4, SOFT = 0xFFB9B4C9, FAINT = 0xFF8C879E;
    /** 强调色，和压在它上面的字。提醒和正常这两种只用在小圆点与状态行。 */
    static final int MAIN = 0xFFE8ABB0, ON_MAIN = 0xFF2A1A26, WARN = 0xFFE3BF88, GOOD = 0xFF96C6B0;
    /** 单独一小块底、弹出来的单子。列表和设置沉在黄昏里，按钮和选中的浮起一点淡紫的光。 */
    static final int PANEL = 0xEE15182A, POPUP = 0xFC262339, CARD = 0x3A070916, FIELD = 0x18E2D8FF, HOVER = 0x14E2D8FF, PICKED = 0x28E2D8FF;
    private static final int PRESS = 0x1CE2D8FF, PRESS_HOVER = 0x32E2D8FF, PRESS_OFF = 0x0CE2D8FF, LINE = 0x2CE2D8FF;
    private static final int[] GLOWING = {0xFFF0C1B4, 0xFFD99AAC}, BRIGHT = {0xFFF7D2C6, 0xFFE6ABBB};

    /** 底板的边距、模块之间、紧挨着的控件之间。单行控件的高度。圆角由外到内逐层收小。 */
    static final int PAD = 12, GAP = 8, TIGHT = 4, FIELD_H = 16, MAIN_H = 20;
    static final float R_PANEL = 10, R_CARD = 7, R_FIELD = 6, R_THUMB = 5;

    private Ui() {}

    static Font font() { return UiFont.get(); }

    static void card(GuiGraphics g, float x, float y, float w, float h) { Shapes.round(g, x, y, w, h, R_CARD, CARD); }

    static void text(GuiGraphics g, Font font, Component text, int x, int y, int color) { g.drawString(font, text, x, y, color, false); }

    /** 放不下时末尾用省略号。返回实际画了多宽。 */
    static int clipped(GuiGraphics g, Font font, String text, int x, int y, int width, int color) {
        String shown = fit(font, text, width);
        g.drawString(font, shown, x, y, color, false);
        return font.width(shown);
    }

    static void centered(GuiGraphics g, Font font, Component text, int x, int y, int w, int color) {
        String s = fit(font, text.getString(), w - 2 * TIGHT);
        g.drawString(font, s, x + (w - font.width(s)) / 2, y, color, false);
    }

    private static String fit(Font font, String s, int width) {
        return font.width(s) <= width ? s : font.plainSubstrByWidth(s, Math.max(0, width - font.width("…"))).stripTrailing() + "…";
    }

    /** 不能放在一行开头的标点。 */
    private static final String TAIL = "，。、；：！？”’）》」』】…,.;:!?)%";

    /**
     * 按宽度折行。原版只在空格处断开，“QQ 音乐”会断成两截、前面空出一大块，中文的标点还会跑到行首。
     * 这里汉字之间都能断，英文单词和标点不拆开。
     */
    static List<String> wrap(Font font, String text, int width) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int most = from + Math.max(1, font.plainSubstrByWidth(text.substring(from), width).length()), end = most;
            if (most < text.length()) {
                while (end > from + 1 && !breaks(text, end)) end--;
                if (end == from + 1) end = most;
            }
            out.add(text.substring(from, end).strip());
            from = end;
            while (from < text.length() && text.charAt(from) == ' ') from++;
        }
        return out;
    }

    /** 能不能在第 at 个字前面断开。 */
    private static boolean breaks(String s, int at) {
        char left = s.charAt(at - 1), right = s.charAt(at);
        if (TAIL.indexOf(right) >= 0 || "“‘（《「『【(<".indexOf(left) >= 0) return false;
        // 汉字和字母之间的空格只是排版用的，断在这里两边都不难看。
        return left == ' ' || right == ' ' || left > 0x2E7F || right > 0x2E7F;
    }

    /** 普通按钮的底。 */
    static void pressable(GuiGraphics g, int x, int y, int w, int h, boolean on, boolean hovered) {
        Shapes.round(g, x, y, w, h, R_FIELD, on ? hovered ? PRESS_HOVER : PRESS : PRESS_OFF);
    }

    /** 一个界面里最要紧的那个按钮。整块晚霞的颜色，一屏只有一个。还不能按时退回灰色，字里说明还差哪一步。 */
    static void main(GuiGraphics g, Font font, Component text, int x, int y, int w, int h, boolean on, boolean hovered) {
        if (on) Shapes.shade(g, x, y, w, h, R_FIELD, hovered ? BRIGHT : GLOWING, new float[] {0, 1});
        else Shapes.round(g, x, y, w, h, R_FIELD, PRESS_OFF);
        centered(g, font, text, x, y + (h - 8) / 2, w, on ? ON_MAIN : SOFT);
    }

    /** 并排几个选项的底，和选中的那一格。 */
    static void track(GuiGraphics g, int x, int y, int w, int h) { Shapes.round(g, x, y, w, h, R_FIELD + 1, CARD); }

    static void thumb(GuiGraphics g, int x, int y, int w, int h, boolean on, boolean hovered) {
        if (on || hovered) Shapes.round(g, x + 2, y + 2, w - 4, h - 4, R_THUMB, on ? PICKED : HOVER);
    }

    /** 换页的字。选中的那个底下亮着一小段光，不画框。 */
    static void tab(GuiGraphics g, int x, int y, int w, int h, boolean on, boolean hovered) {
        if (on) Shapes.glow(g, x + w / 2f, y + h - 2, 26, 9, 0x4CE8ABB0);
        if (on || hovered) Shapes.round(g, x + w / 2f - (on ? 9 : 4), y + h - 2, on ? 18 : 8, 1, 1, on ? MAIN : LINE);
    }

    /** 一条细线，前面 part 这么多填上颜色。 */
    static void line(GuiGraphics g, float x, float y, float w, float part, int color) {
        Shapes.round(g, x, y - 0.5f, w, 1, 1, LINE);
        Shapes.round(g, x, y - 0.5f, w * Math.clamp(part, 0, 1), 1, 1, color);
    }

    /** 分开两段内容的线。 */
    static void rule(GuiGraphics g, float x, float y, float w) { Shapes.round(g, x, y, w, 1 / Shapes.scale(), 0, LINE); }

    static void dot(GuiGraphics g, float cx, float cy, float across, int color) { Shapes.round(g, cx - across / 2, cy - across / 2, across, across, across, color); }

    static void scrollbar(GuiGraphics g, int right, int y, int h, double from, double shown) {
        float size = (float)Math.max(12, h * shown);
        Shapes.round(g, right - 4, y + (float)(Math.min(1, from / Math.max(1e-6, 1 - shown)) * (h - size)), 2, size, 1, 0x48E2D8FF);
    }

    static void icon(GuiGraphics g, Icon icon, float cx, float cy, float size, int color) { Shapes.icon(g, icon, cx, cy, size, color); }

    // ---- 停在一行上时的说明

    private static Component hint, last;
    private static long since;

    /** 这一帧指着的东西有说明。每帧都要说一次。 */
    static void hint(Component text) { hint = text; }

    /** 停留片刻才浮现，跟在指针旁边，不出画面。 */
    static void hints(GuiGraphics g, int mouseX, int mouseY, int width, int height) {
        Component now = hint;
        hint = null;
        if (now != last) {
            last = now;
            since = Util.getMillis();
        }
        if (now == null || Util.getMillis() - since < 350) return;
        Font font = font();
        var lines = wrap(font, now.getString(), 190);
        int w = lines.stream().mapToInt(font::width).max().orElse(0) + 2 * GAP, h = lines.size() * 11 + 9;
        int x = Math.clamp(mouseX + 8, 4, Math.max(4, width - w - 4)), y = mouseY + 14 + h > height ? mouseY - h - 6 : mouseY + 14;
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        // 会叠在同样颜色的单子上，四周暗一圈才分得开。
        Shapes.round(g, x - 1, y - 1, w + 2, h + 2, R_FIELD + 1, 0x99000008);
        Shapes.round(g, x, y, w, h, R_FIELD, POPUP);
        for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), x + GAP, y + 6 + 11 * i, TEXT, false);
        g.pose().popPose();
    }

    static String size(long bytes) { return bytes <= 0 ? "—" : bytes < 1 << 20 ? Math.max(1, bytes >> 10) + " KiB" : "%.1f MiB".formatted(bytes / 1048576.0); }

    static String time(double ms) {
        long s = Math.max(0, (long)(ms / 1000));
        return "%d:%02d".formatted(s / 60, s % 60);
    }
}
