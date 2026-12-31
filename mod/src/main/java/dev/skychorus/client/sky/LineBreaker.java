package dev.skychorus.client.sky;

import com.ibm.icu.util.ULocale;
import java.text.BreakIterator;
import java.util.Locale;

/** 把一句词排成最多两行。按标点、停顿、词的边界和字宽选断点，不拆开拉丁单词。不碰游戏对象，可以单测。 */
final class LineBreaker {
    private static final String PAUSES = "，。、！？；：…—,.!?;:)）」』”~～";
    /** 依附前一个词的字，放到行首会读断。 */
    private static final String TRAILING = "的地得了着过吗呢吧啊呀啦嘛哦们里上下中前后时";
    /** 引出后一个词的字，留在行尾会读断。 */
    private static final String LEADING = "把被在从向对和与跟让给将不没很太更最再又也都就还只并却竟仍终曾会能要想该是有这那每一";
    /** 游戏自带的 ICU 用词典认中文词、日文文节，其他文字按空格。 */
    private static final ULocale PHRASES = new ULocale("ja@lw=phrase");

    private LineBreaker() {}

    /**
     * @param x   每个字符左缘的位置，末尾多一项为总宽
     * @param max 单行最大宽度
     * @return 第一行结束与第二行开始的下标。放得下，或没有合适断点时返回 null
     */
    static int[] split(String text, float[] x, float max) {
        int n = text.length();
        if (x[n] <= max) return null;
        var phrases = com.ibm.icu.text.BreakIterator.getLineInstance(PHRASES);
        phrases.setText(text);
        BreakIterator breaks = BreakIterator.getLineInstance(Locale.ROOT);
        breaks.setText(text);
        int[] best = null;
        float lowest = Float.MAX_VALUE;
        for (int at = breaks.next(); at != BreakIterator.DONE && at < n; at = breaks.next()) {
            int end = at, start = at;
            while (end > 0 && text.charAt(end - 1) == ' ') end--;
            while (start < n && text.charAt(start) == ' ') start++;
            if (end == 0 || start == n) continue;
            float left = x[end], right = x[n] - x[start], cost = Math.max(left, right);
            // 没有停顿时，宁可两行长短差一些，也不拆开一个词。
            cost *= pause(text, end, start) ? 0.72f : phrases.isBoundary(at) ? joint(text, at, phrases) : 1.4f;
            // 稍微超宽可以缩小字号，换来断在停顿处是值得的。
            cost += 0.5f * Math.max(0, Math.max(left, right) - max);
            if (cost < lowest) {
                lowest = cost;
                best = new int[] {end, start};
            }
        }
        return best;
    }

    /** 标点、“歌名 - 歌手”里的短横，以及汉字之间的空格，都是作者留的停顿。 */
    private static boolean pause(String text, int end, int start) {
        char last = text.charAt(end - 1);
        return PAUSES.indexOf(last) >= 0 || last == '-' && end > 1 && text.charAt(end - 2) == ' '
                || start > end && wide(last) && wide(text.charAt(start));
    }

    /** 两个词之间断开有多别扭，1 为自然。 */
    private static float joint(String text, int at, com.ibm.icu.text.BreakIterator phrases) {
        int before = phrases.preceding(at), after = phrases.following(at);
        if (after - at == 1 && TRAILING.indexOf(text.charAt(at)) >= 0) return 1.4f;
        return at - before == 1 && LEADING.indexOf(text.charAt(before)) >= 0 ? 1.25f : 1;
    }

    private static boolean wide(char c) { return c >= 0x2E80 && c <= 0x9FFF || c >= 0xAC00 && c <= 0xD7FF || c >= 0xF900; }
}
