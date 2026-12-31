package dev.skychorus.common.timeline;

import dev.skychorus.common.timeline.Lyrics.Raw;
import dev.skychorus.common.timeline.Lyrics.Text;
import dev.skychorus.common.timeline.Lyrics.Word;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * LRCLIB 的 Lyricsfile 1.0。它是 YAML，游戏里没有现成的解析库，而歌词只用到很小的一部分写法，
 * 这里按缩进读键值、列表和三种标量，其余写法跳过。
 */
final class Lyricsfile {
    private static final Pattern HEAD = Pattern.compile("(?m)^version:\\s*['\"]?1(\\.\\d+)?['\"]?\\s*$");

    private Lyricsfile() {}

    static boolean matches(String text) {
        String head = text.length() > 400 ? text.substring(0, 400) : text;
        return HEAD.matcher(head).find() && text.contains("lines:");
    }

    static Lyrics parse(String text) {
        List<Raw> raw = new ArrayList<>();
        long offset = 0;
        String section = "";
        List<Map<String, String>> words = new ArrayList<>();
        Map<String, String> line = null, target = null;
        int lineIndent = -1;
        for (String source : text.split("\\R")) {
            String s = source.strip();
            if (s.isEmpty() || s.startsWith("#") || s.equals("---")) continue;
            int indent = source.indexOf(s.charAt(0));
            boolean item = s.startsWith("- ") || s.equals("-");
            if (indent == 0 && !item) {
                int colon = s.indexOf(':');
                section = colon < 0 ? "" : s.substring(0, colon);
                continue;
            }
            if (section.equals("metadata")) {
                if (s.startsWith("offset_ms:")) offset = number(s.substring(10), 0);
                continue;
            }
            if (!section.equals("lines")) continue;
            if (item) {
                if (lineIndent < 0) lineIndent = indent;
                target = new HashMap<>();
                if (indent <= lineIndent) {
                    add(raw, line, words);
                    line = target;
                    words = new ArrayList<>();
                } else {
                    words.add(target);
                }
                s = s.substring(1).strip();
            }
            int colon = s.indexOf(':');
            if (target != null && colon > 0) target.put(s.substring(0, colon).strip(), s.substring(colon + 1));
        }
        add(raw, line, words);
        return Lyrics.of(raw, offset);
    }

    private static void add(List<Raw> raw, Map<String, String> line, List<Map<String, String>> parts) {
        if (line == null) return;
        long start = number(line.get("start_ms"), -1), end = number(line.get("end_ms"), -1);
        var text = new Text();
        List<Word> words = new ArrayList<>();
        for (Map<String, String> part : parts) {
            int from = text.length();
            text.add(scalar(part.get("text")));
            long at = number(part.get("start_ms"), -1);
            if (at < 0 || text.length() == from) continue;
            words.add(new Word(at, number(part.get("end_ms"), -1), from, text.length()));
        }
        String whole = scalar(line.get("text"));
        int length = text.trim();
        // 逐字拼出来的和整句对不上时，以整句为准。
        if (words.size() < 2 || !whole.isBlank() && !compact(whole).equals(compact(text.toString()))) {
            words.clear();
            text = new Text();
            text.add(whole);
            text.trim();
        } else {
            Word last = words.removeLast();
            words.add(new Word(last.startMs(), last.endMs(), last.from(), Math.min(last.to(), length)));
        }
        if (start < 0 && !words.isEmpty()) start = words.getFirst().startMs();
        if (start >= 0) raw.add(new Raw(start, end, end > start, text.toString(), words, null));
    }

    private static String compact(String s) { return s.replaceAll("\\s+", ""); }

    private static long number(String s, long fallback) {
        try {
            return s == null ? fallback : Long.parseLong(scalar(s).strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 普通、单引号和双引号三种写法。引号里的首尾空格是词与词的间隔，要保留。 */
    static String scalar(String s) {
        if (s == null) return "";
        s = s.strip();
        if (s.length() >= 2 && s.startsWith("'") && s.endsWith("'")) return s.substring(1, s.length() - 1).replace("''", "'");
        if (s.length() < 2 || !s.startsWith("\"") || !s.endsWith("\"")) {
            int comment = s.indexOf(" #");
            s = comment < 0 ? s : s.substring(0, comment).strip();
            return s.equals("null") || s.equals("~") ? "" : s;
        }
        var out = new StringBuilder();
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c != '\\') {
                out.append(c);
                continue;
            }
            c = s.charAt(++i);
            int digits = c == 'x' ? 2 : c == 'u' ? 4 : c == 'U' ? 8 : 0;
            if (digits > 0 && i + digits < s.length()) {
                try {
                    out.appendCodePoint(Integer.parseInt(s.substring(i + 1, i + 1 + digits), 16));
                } catch (IllegalArgumentException e) {
                    out.append('\uFFFD');
                }
                i += digits;
            } else {
                out.append(switch (c) {
                    case 'n', 't', 'r', '_', '0' -> ' ';
                    default -> c;
                });
            }
        }
        return out.toString();
    }
}
