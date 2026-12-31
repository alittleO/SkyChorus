package dev.skychorus.common.timeline;

import dev.skychorus.common.timeline.Lyrics.Line;
import dev.skychorus.common.timeline.Lyrics.Word;
import java.util.ArrayList;
import java.util.List;

/**
 * 拿掉圆括号里的伴唱。夹在句子里的只去掉那一段，整句都是伴唱的不再出现，前一句留到它本来的结束。
 * 括号跨了几句的也认得出。词曲说明行里的括号不动。
 */
final class Backing {
    /** 一对括号最多跨到后面第几句。再远就当作漏写了右括号，只算到这一句末尾。 */
    private static final int ACROSS = 3;
    /** 拿掉一段以后，这些标点直接贴着前一个字，不留在句首。 */
    private static final String CLOSING = ",.!?;:，。！？、；：…~～";

    private Backing() {}

    static List<Line> without(List<Line> lines) {
        List<Line> kept = new ArrayList<>(lines.size());
        boolean open = false;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.credit()) {
                kept.add(l);
                open = false;
                continue;
            }
            boolean[] cut = new boolean[l.text().length()];
            int depth = mark(l.text(), open ? 1 : 0, cut);
            open = depth > 0 && closes(lines, i + 1);
            kept.add(trim(l, cut));
        }
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) if (kept.get(i) != null) out.add(stay(kept.get(i), lines, kept, i));
        return List.copyOf(out);
    }

    private static boolean opens(char c) { return c == '(' || c == '（'; }
    private static boolean shuts(char c) { return c == ')' || c == '）'; }

    /** 标出括号和里面的字。返回到末尾还有几层没关上。没有左括号的右括号不管。 */
    private static int mark(String s, int depth, boolean[] cut) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (opens(c)) depth++;
            cut[i] = depth > 0;
            if (shuts(c) && depth > 0) depth--;
        }
        return depth;
    }

    /** 从第 i 句起，先遇到的是不是右括号。 */
    private static boolean closes(List<Line> lines, int i) {
        for (int k = i; k < Math.min(lines.size(), i + ACROSS) && !lines.get(k).credit(); k++) {
            for (char c : lines.get(k).text().toCharArray()) if (opens(c) || shuts(c)) return shuts(c);
        }
        return false;
    }

    /** 去掉标出的字，逐字时间跟着挪。什么都不剩时为 null。 */
    private static Line trim(Line l, boolean[] cut) {
        boolean any = false;
        for (boolean c : cut) any |= c;
        if (!any) return new Line(l.startMs(), l.endMs(), l.sungMs(), l.text(), l.words(), duet(l) ? null : l.translation(), false);
        int[] moved = new int[cut.length + 1];
        String text = join(l.text(), cut, moved);
        if (text.codePoints().noneMatch(Character::isLetterOrDigit)) return null;
        List<Word> words = new ArrayList<>();
        for (Word w : l.words()) if (!text.substring(moved[w.from()], moved[w.to()]).isBlank()) words.add(new Word(w.startMs(), w.endMs(), moved[w.from()], moved[w.to()]));
        long sung = words.isEmpty() ? l.sungMs() : Math.min(l.sungMs(), words.getLast().endMs());
        return new Line(l.startMs(), l.endMs(), sung, text, List.copyOf(words), plain(l.translation()), false);
    }

    /** 同一时刻的第二句排在译文的位置。它整句在括号里，又和主句是同一种文字，就是伴唱。 */
    private static boolean duet(Line l) { return l.translation() != null && plain(l.translation()) == null && script(l.translation()) == script(l.text()); }

    /** 译文里对应的那一段也去掉。什么都不剩时为 null。 */
    private static String plain(String s) {
        if (s == null) return null;
        boolean[] cut = new boolean[s.length()];
        mark(s, 0, cut);
        String text = join(s, cut, new int[cut.length + 1]);
        return text.codePoints().noneMatch(Character::isLetterOrDigit) ? null : text;
    }

    /** @param moved 写入原来的每个位置现在在哪里，最后一项是全长 */
    private static String join(String s, boolean[] cut, int[] moved) {
        var out = new StringBuilder();
        boolean gap = false, space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            moved[i] = out.length();
            if (cut[i]) {
                gap = true;
            } else if (c == ' ') {
                space = true;
            } else {
                boolean closing = gap && CLOSING.indexOf(c) >= 0;
                if (closing && out.isEmpty()) continue;
                // 两个西文词中间夹着的一段没有了，也不能连成一个词。
                if (!out.isEmpty() && !closing && (space || gap && latin(out.charAt(out.length() - 1)) && latin(c))) out.append(' ');
                moved[i] = out.length();
                out.append(c);
                gap = space = false;
            }
        }
        moved[s.length()] = out.length();
        return out.toString();
    }

    private static boolean latin(char c) { return c < 0x250 && Character.isLetterOrDigit(c); }

    /** 大致是哪种文字：西文、汉字、韩文、日文。 */
    private static int script(String s) {
        int found = 0;
        for (char c : s.toCharArray()) {
            if (c >= 0x3041 && c <= 0x30FE) return 3;
            if (c >= 0xAC00 && c <= 0xD7A3) return 2;
            if (c >= 0x3400 && c <= 0x9FFF) found = 1;
        }
        return found;
    }

    /** 后面紧跟着的伴唱句没有了，这一句留到它们唱完，不让天空空着。太长时照平常的规矩先退去。 */
    private static Line stay(Line l, List<Line> lines, List<Line> kept, int i) {
        long end = l.endMs();
        for (int k = i + 1; k < kept.size() && kept.get(k) == null && lines.get(k).startMs() <= end; k++) end = lines.get(k).endMs();
        if (end == l.endMs()) return l;
        boolean known = !l.words().isEmpty() || l.sungMs() < l.endMs();
        if (end - l.startMs() > Lyrics.LONG_GAP) end = Math.max(l.endMs(), Math.min(end, known ? l.sungMs() + 2_000 : l.startMs() + Lyrics.REST_AFTER));
        return new Line(l.startMs(), end, known ? l.sungMs() : end, l.text(), l.words(), l.translation(), l.credit());
    }
}
