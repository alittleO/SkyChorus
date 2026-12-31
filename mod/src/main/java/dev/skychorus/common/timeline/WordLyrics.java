package dev.skychorus.common.timeline;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网易云的逐字歌词 YRC，写成别的播放器也认得的逐字 LRC。译文是单独一份时并进同一份里。
 * 一行 YRC 是 [行起点,行时长](字起点,字时长,0)字(字起点,字时长,0)字，时间都是从录音起点算的毫秒。
 */
public final class WordLyrics {
    private static final Pattern LINE = Pattern.compile("\\[(\\d{1,9}),(\\d{1,9})](.*)");
    private static final Pattern WORD = Pattern.compile("\\((\\d{1,9}),(\\d{1,9}),-?\\d{1,9}\\)");

    private WordLyrics() {}

    /** 没有一行读得懂时为空串。 */
    public static String yrc(String text) {
        var out = new StringBuilder();
        for (String source : text.split("\\R")) {
            Matcher line = LINE.matcher(source.strip());
            if (!line.matches()) continue;
            long from = Long.parseLong(line.group(1)), end = from + Long.parseLong(line.group(2));
            String body = line.group(3);
            Matcher word = WORD.matcher(body);
            var words = new StringBuilder();
            int at = -1;
            long last = -1;
            while (word.find()) {
                if (at >= 0) words.append(body, at, word.start());
                words.append('<').append(stamp(Long.parseLong(word.group(1)))).append('>');
                last = Long.parseLong(word.group(1)) + Long.parseLong(word.group(2));
                at = word.end();
            }
            if (at < 0) words.append(body);
            else words.append(body, at, body.length()).append('<').append(stamp(last > 0 ? last : end)).append('>');
            out.append('[').append(stamp(from)).append(']').append(words).append('\n');
        }
        return out.toString();
    }

    /** 把译文按时间配到原文上，写成同一时刻的第二行。译文为空时原样返回。 */
    public static String join(String lrc, String translation) {
        if (translation == null || translation.isBlank()) return lrc;
        Lyrics main = Lyrics.parse(lrc);
        // 有的平台给没有译文的句子写两条斜线。
        Lyrics other = Lyrics.parse(translation.replaceAll("(?m)^((?:\\[[^]]*])+)\\s*//\\s*$", "$1"));
        List<Lyrics.Line> lines = main.withTranslation(other).lines();
        if (lines.stream().noneMatch(l -> l.translation() != null)) return lrc;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Lyrics.Line l = lines.get(i);
            var row = new StringBuilder("[" + stamp(l.startMs()) + "]");
            for (Lyrics.Word w : l.words()) row.append('<').append(stamp(w.startMs())).append('>').append(l.text(), w.from(), w.to());
            if (l.words().isEmpty()) row.append(l.text());
            else row.append('<').append(stamp(l.words().getLast().endMs())).append('>');
            out.add(row.toString());
            if (l.translation() != null) out.add("[" + stamp(l.startMs()) + "]" + l.translation());
            // 间奏里天空要空出来，这一刻也得写下。
            if (i + 1 == lines.size() || l.endMs() < lines.get(i + 1).startMs()) out.add("[" + stamp(l.endMs()) + "]");
        }
        return String.join("\n", out) + "\n";
    }

    private static String stamp(long ms) { return "%02d:%02d.%03d".formatted(ms / 60_000, ms / 1000 % 60, ms % 1000); }
}
