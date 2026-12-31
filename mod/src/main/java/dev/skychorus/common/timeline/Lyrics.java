package dev.skychorus.common.timeline;

import dev.skychorus.common.Told;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 带时间的歌词。LRC 在这里解析，TTML 与 Lyricsfile 各有一个解析类，最后都整理成同样的句子。
 * LRC 支持一行多个时间戳、空时间行清屏、offset，以及尖括号或方括号写法的逐字时间。
 * 所有时间从录音起点算起，已经计入 offset。
 */
public final class Lyrics {
    public static final Lyrics NONE = new Lyrics(List.of(), 0);
    /** 离下一句太久就先让字退去，把天空留给间奏。 */
    static final long LONG_GAP = 12_000, REST_AFTER = 8_000;
    /** 最后一个字没有写结束时间时，最多按这么久算。 */
    static final long LAST_WORD = 1_200;
    /** 单独一份译文和原文的时间最多差这么多，仍算同一句。 */
    private static final long SAME_LINE = 400;
    /** 写明了结束时间的句子，唱完后最多再留这么久。 */
    private static final long LINGER = 1_500;
    private static final int MAX_LINES = 5_000;

    private static final String ROLES = "作词|作曲|填词|谱曲|编曲|词曲|词|曲|制作|监制|混音|母带|录音|和声|和音|配唱|演唱|原唱|翻唱|歌手"
            + "|吉他|贝斯|鼓|键盘|钢琴|弦乐|出品|发行|企划|统筹|策划|封面|版权|音乐总监|人声|后期|作詞|編曲|製作|OP|SP"
            + "|合声|合音|鸣谢|特别鸣谢|感谢|特别感谢|音乐发行|音乐营销|音乐制作|营销|推广|宣传|宣发|经纪|厂牌|专辑|歌名|声明|本作品|权利|美术|设计|视觉|导演|鳴謝|發行|監製|錄音"
            + "|lyric|compos|arrang|produc|writ|mix|master|record|vocal|guitar|bass|drum|piano|keyboard|string|publish|engineer|music|back(?:ing|ground)|choir|thank|special thanks|copyright|label|mv";
    /** “词：谁”“编曲 Arranger：谁”“Lyrics by：谁”一类说明行。 */
    private static final Pattern CREDIT = Pattern.compile("^(?:" + ROLES + ")[^:：，。！？,.!?]{0,30}[:：].*",
            Pattern.CASE_INSENSITIVE);
    /** 没有冒号也认得出的版权声明。 */
    private static final Pattern RIGHTS = Pattern.compile("[©℗]|著作[权權]|版[权權]所有|[权權]利保留|翻录必究|未[经經].{0,16}(?:许可|許可|授权|授權|同意)"
            + "|all rights reserved|unauthorized (?:copying|reproduction)", Pattern.CASE_INSENSITIVE);
    /** “某某：某某”。挨着说明行时，没见过的称呼也算说明行。 */
    private static final Pattern LABELLED = Pattern.compile("([^:：，。！？,.!?]{1,30})[:：].+");
    /** 对白、对唱和段落的标记。后面跟着的是真正的歌词。 */
    private static final Pattern VOICED = Pattern.compile(".*(?:说|說|笑道|问|問|喊|讲|講|答|唱着|想|叫|告诉).*|[男女合众眾童旁独獨齐齊]|[男女童]声|[男女]聲|合唱|对唱|旁白|独白|主歌|副歌|[A-Z]"
            + "|.*\\b(?:say|says|said|ask|asks|asked|told|tell|cry|cried|sing|sang|verse|chorus|bridge|hook|intro|outro|both|all|male|female)\\b.*", Pattern.CASE_INSENSITIVE);

    /** 从 startMs 唱到 endMs 的 text 的 [from, to)。 */
    public record Word(long startMs, long endMs, int from, int to) {}

    /**
     * @param endMs       让出画面的时刻。空时间行、下一句或过长的间奏决定它
     * @param sungMs      最后一个字唱完的时刻。没有逐字时间时等于 endMs
     * @param words       没有逐字时间时为空
     * @param translation 译文，没有时为 null
     * @param credit      开头的“歌名 - 歌手”，或词曲、编曲等说明行
     */
    public record Line(long startMs, long endMs, long sungMs, String text, List<Word> words, String translation,
            boolean credit) {}

    /**
     * 刚读出来、还没有排序和修整的一句。
     *
     * @param end     唱完的时刻，不知道时为 -1
     * @param closed  end 是文件里写明的整句结束时间，而不只是最后一个字的
     */
    record Raw(long start, long end, boolean closed, String text, List<Word> words, String translation) {}

    private final List<Line> lines;
    private final long offset;

    private Lyrics(List<Line> lines, long offset) {
        this.lines = lines;
        this.offset = offset;
    }

    /** 按内容判断是 TTML、Lyricsfile 还是 LRC。读不懂时抛出 IllegalArgumentException。 */
    public static Lyrics read(String text) {
        if (Ttml.matches(text)) return Ttml.parse(text);
        return Lyricsfile.matches(text) ? Lyricsfile.parse(text) : parse(text);
    }

    /** @param offset 约定正数让歌词提前 */
    static Lyrics of(List<Raw> raw, long offset) {
        if (raw.size() > MAX_LINES) throw Told.bad("words.long", MAX_LINES);
        return new Lyrics(assemble(raw, -offset), offset);
    }

    /** 并入单独一份译文，按时间就近配对。原文自带的译文优先保留。 */
    public Lyrics withTranslation(Lyrics other) {
        List<Line> merged = new ArrayList<>();
        for (Line line : lines) {
            Line best = null;
            for (Line o : other.lines) {
                long apart = Math.abs(o.startMs - line.startMs);
                if (apart <= SAME_LINE && (best == null || apart < Math.abs(best.startMs - line.startMs))) best = o;
            }
            boolean same = best == null || line.translation != null || line.credit || best.text.equals(line.text);
            merged.add(same ? line : new Line(line.startMs, line.endMs, line.sungMs, line.text, line.words, best.text, false));
        }
        return new Lyrics(List.copyOf(merged), offset);
    }

    public boolean translated() { return lines.stream().anyMatch(l -> l.translation != null); }

    /** 有认不出的字，多半是编码不对。 */
    public boolean garbled() { return lines.stream().anyMatch(l -> l.text.indexOf('\uFFFD') >= 0); }

    /** 开头的标题行，或带冒号的制作说明。 */
    private static boolean credit(String text, boolean first) {
        return first && text.contains(" - ") || CREDIT.matcher(text).matches() || RIGHTS.matcher(text).find();
    }

    private static boolean labelled(String text) {
        var m = LABELLED.matcher(text);
        return m.matches() && !VOICED.matcher(m.group(1).strip()).matches();
    }

    /** 制作名单总是连成一块。从认出来的说明行往前往后，把挨着的“某某：某某”也收进来。 */
    private static List<Line> block(List<Line> lines) {
        for (int step = 1; step >= -1; step -= 2) {
            for (int i = step > 0 ? 1 : lines.size() - 2; i >= 0 && i < lines.size(); i += step) {
                Line l = lines.get(i);
                if (!l.credit && lines.get(i - step).credit && labelled(l.text)) {
                    lines.set(i, new Line(l.startMs, l.endMs, l.sungMs, l.text, l.words, l.translation, true));
                }
            }
        }
        return List.copyOf(lines);
    }

    public List<Line> lines() { return lines; }
    /** 去掉圆括号里伴唱以后的句子。 */
    List<Line> leadOnly() { return Backing.without(lines); }
    public long offset() { return offset; }
    public boolean worded() { return lines.stream().anyMatch(l -> !l.words().isEmpty()); }

    /** 依次按字节顺序标记、严格 UTF-8 判断。都不是时在国标和日文编码里挑更像歌词的一种。 */
    public static String decode(byte[] bytes) {
        if (bytes.length >= 2 && (bytes[0] & 255) == 0xFF && (bytes[1] & 255) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] & 255) == 0xFE && (bytes[1] & 255) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        String text = strict(bytes, StandardCharsets.UTF_8);
        if (text != null) return text.startsWith("\uFEFF") ? text.substring(1) : text;
        String best = new String(bytes, StandardCharsets.UTF_8);
        double highest = Double.NEGATIVE_INFINITY;
        for (String name : List.of("GB18030", "windows-31j")) {
            if (!Charset.isSupported(name)) continue;
            Charset charset = Charset.forName(name);
            text = strict(bytes, charset);
            double score = likeness(text == null ? new String(bytes, charset) : text) - (text == null ? 0.5 : 0);
            if (score > highest) {
                highest = score;
                best = text == null ? new String(bytes, charset) : text;
            }
        }
        return best;
    }

    private static String strict(byte[] bytes, Charset charset) {
        try {
            return charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /**
     * 每个非西文字符平均有多像正常歌词。编码认错时，日文会变成一串生僻汉字，
     * 中文会变成半角片假名，两种都扣分。
     */
    private static double likeness(String text) {
        if (!Charset.isSupported("GB18030")) return 0;
        var common = Charset.forName("GB18030").newEncoder();
        double score = 0;
        int counted = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80) continue;
            counted++;
            if (c >= 0x3041 && c <= 0x30FE) score += 1.5;
            else if (c >= 0xFF61 && c <= 0xFF9F || c == 0xFFFD) score -= 2;
            else if (c >= 0x4E00 && c <= 0x9FFF) {
                try {
                    // 国标一级汉字按常用程度收录，首字节在 B0 到 D7 之间。
                    ByteBuffer code = common.encode(java.nio.CharBuffer.wrap(new char[] {c}));
                    int lead = code.get(0) & 255, trail = code.get(1) & 255;
                    score += lead >= 0xB0 && lead <= 0xD7 && trail >= 0xA1 ? 1 : -0.5;
                } catch (CharacterCodingException e) {
                    score -= 1;
                }
            }
        }
        return counted == 0 ? 0 : score / counted;
    }

    public static Lyrics parse(String lrc) {
        List<Raw> raw = new ArrayList<>();
        long offset = 0;
        for (String source : lrc.split("\\R")) {
            String s = source.strip();
            var scan = new Scan(s);
            List<Long> stamps = new ArrayList<>();
            while (scan.stamp('[', ']')) {
                stamps.add(scan.time);
                scan.skipSpace();
            }
            if (stamps.isEmpty()) {
                // 只认 offset。曲名、歌手等标签不影响时间轴。
                if (s.toLowerCase(Locale.ROOT).startsWith("[offset:") && s.endsWith("]")) {
                    try {
                        offset = Long.parseLong(s.substring(8, s.length() - 1).strip());
                    } catch (NumberFormatException ignored) {
                        // 写错的偏移按没有处理。
                    }
                }
                continue;
            }
            Raw body = body(scan, stamps);
            for (long stamp : stamps) {
                // 重复段落沿用同样的字间距，整体平移到各自的时间戳。
                long move = stamp - body.start;
                List<Word> words = body.words.stream()
                        .map(w -> new Word(w.startMs + move, w.endMs + move, w.from, w.to)).toList();
                raw.add(new Raw(stamp, body.end < 0 ? -1 : body.end + move, false, body.text, words, null));
            }
        }
        return of(raw, offset);
    }

    /** 读出正文和其中的逐字时间。返回的 start 是逐字时间所依据的那个行时间戳。 */
    private static Raw body(Scan scan, List<Long> stamps) {
        var text = new Text();
        List<long[]> marks = new ArrayList<>();
        while (!scan.done()) {
            if (scan.stamp('<', '>') || scan.stamp('[', ']')) {
                marks.add(new long[] {scan.time, text.length()});
                continue;
            }
            text.add(scan.next());
        }
        int length = text.trim();
        long reference = stamps.get(0);
        if (!marks.isEmpty()) {
            for (long s : stamps) {
                if (Math.abs(s - marks.get(0)[0]) < Math.abs(reference - marks.get(0)[0])) reference = s;
            }
        }
        List<Word> words = new ArrayList<>();
        long end = -1, last = reference;
        if (!marks.isEmpty() && marks.get(0)[1] > 0) {
            words.add(new Word(reference, Math.max(reference, marks.get(0)[0]), 0, (int)marks.get(0)[1]));
        }
        for (int i = 0; i < marks.size(); i++) {
            // 时间倒退的标记按前一个字的时间算。
            last = Math.max(last, marks.get(i)[0]);
            int from = (int)Math.min(marks.get(i)[1], length);
            int to = i + 1 < marks.size() ? (int)Math.min(marks.get(i + 1)[1], length) : length;
            // 唱到下一个标记为止。最后一段没有时先记成负数，整理时再估。
            long until = i + 1 < marks.size() ? Math.max(last, marks.get(i + 1)[0]) : -1;
            if (to > from) words.add(new Word(last, until, from, to));
            else if (from == length) end = last;
        }
        // 整句只有一个标记，等于没有逐字信息。
        if (words.size() < 2) words.clear();
        return new Raw(reference, words.isEmpty() ? -1 : end, false, text.toString(), words, null);
    }

    /** 正文。逐字写法常在每个标记两侧留空格，连续的空白合并成一个，行首不留。 */
    static final class Text {
        private final StringBuilder out = new StringBuilder();

        void add(char c) {
            boolean space = Character.isWhitespace(c) || c == '\u00A0' || c == '\u3000';
            if (!space) out.append(c);
            else if (!out.isEmpty() && out.charAt(out.length() - 1) != ' ') out.append(' ');
        }

        void add(String s) { s.chars().forEach(c -> add((char)c)); }

        int length() { return out.length(); }

        /** 去掉行尾空白，返回剩下的长度。 */
        int trim() {
            while (!out.isEmpty() && out.charAt(out.length() - 1) == ' ') out.setLength(out.length() - 1);
            return out.length();
        }

        @Override public String toString() { return out.toString(); }
    }

    private static List<Line> assemble(List<Raw> source, long shift) {
        List<Raw> raw = new ArrayList<>(source);
        raw.sort(Comparator.comparingLong(Raw::start));
        List<Line> lines = new ArrayList<>();
        for (int i = 0, next; i < raw.size(); i = next) {
            next = i;
            Raw main = null;
            String translation = null;
            // 同一时刻的第二行是译文，对唱时则是另一位歌手，都放在下方小字的位置。
            while (next < raw.size() && raw.get(next).start == raw.get(i).start) {
                Raw r = raw.get(next++);
                if (r.text.isEmpty()) continue;
                if (main == null) {
                    main = r;
                    if (r.translation != null) translation = r.translation;
                } else if (translation == null) {
                    translation = r.text;
                }
            }
            if (main == null) continue;
            long start = Math.max(0, main.start + shift);
            long following = next < raw.size() ? Math.max(0, raw.get(next).start + shift) : Long.MAX_VALUE;
            // 负时间被压到零的那些行，后一行来了就算结束。
            if (following <= start && next < raw.size()) continue;
            // 曲库给纯音乐配的说明句，例如“此歌曲为没有填词的纯音乐，请您欣赏”，不是歌词。
            if (main.text.contains("纯音乐") && main.text.contains("欣赏")) return List.of();

            long end = following - start > LONG_GAP ? start + REST_AFTER : following, sung = end;
            List<Word> words = main.words;
            if (!words.isEmpty()) {
                long last = words.get(words.size() - 1).startMs + shift;
                sung = Math.min(following, main.end >= 0 ? Math.max(last, main.end + shift) : last + LAST_WORD);
                if (following - start > LONG_GAP) end = Math.min(following, sung + 2_000);
                words = fit(words, shift, start, sung);
            }
            if (main.closed) {
                sung = Math.min(following, Math.max(start, main.end + shift));
                end = following - sung <= 2 * LINGER ? following : sung + LINGER;
            }
            lines.add(new Line(start, end, Math.min(sung, end), main.text, words, translation,
                    credit(main.text, lines.isEmpty())));
        }
        return block(lines);
    }

    /** 收进这一句的起止范围。重叠的字按先后排开，没写结束的字唱到句尾。 */
    private static List<Word> fit(List<Word> words, long shift, long start, long sung) {
        List<Word> out = new ArrayList<>();
        long at = start;
        for (int i = 0; i < words.size(); i++) {
            Word w = words.get(i);
            at = Math.clamp(w.startMs + shift, at, Math.max(at, sung));
            long limit = i + 1 < words.size() ? Math.clamp(words.get(i + 1).startMs + shift, at, Math.max(at, sung)) : sung;
            long end = w.endMs < 0 ? limit : Math.clamp(w.endMs + shift, at, Math.max(at, limit));
            out.add(new Word(at, end, w.from, w.to));
        }
        return List.copyOf(out);
    }

    /** 时间写法有 mm:ss、mm:ss.x 到 mm:ss.xxx、mm:ss:xx 和 h:mm:ss.xx。 */
    static final class Scan {
        private final String s;
        private int at;
        long time;

        Scan(String s) { this.s = s; }

        boolean done() { return at >= s.length(); }
        char next() { return s.charAt(at++); }
        void skipSpace() { while (!done() && Character.isWhitespace(s.charAt(at))) at++; }

        /** 当前位置是时间戳就读入并前进，否则原地不动。 */
        boolean stamp(char open, char close) {
            if (done() || s.charAt(at) != open) return false;
            int end = s.indexOf(close, at);
            if (end < 0 || end - at > 16) return false;
            long value = time(s.substring(at + 1, end).strip());
            if (value < 0) return false;
            time = value;
            at = end + 1;
            return true;
        }

        /** 读不懂时为 -1。 */
        static long time(String t) {
            int dot = t.indexOf('.');
            String[] parts = (dot < 0 ? t : t.substring(0, dot)).split(":", -1);
            String fraction = dot < 0 ? "" : t.substring(dot + 1);
            if (parts.length == 3 && dot < 0) {
                fraction = parts[2];
                parts = new String[] {parts[0], parts[1]};
            }
            if (parts.length < 2 || parts.length > 3 || !digits(fraction) && !fraction.isEmpty()) return -1;
            long seconds = 0;
            for (String p : parts) {
                if (!digits(p) || p.length() > 4) return -1;
                seconds = seconds * 60 + Integer.parseInt(p);
            }
            int millis = fraction.isEmpty() ? 0 : Integer.parseInt((fraction + "00").substring(0, 3));
            return seconds * 1000 + millis;
        }

        private static boolean digits(String v) {
            return !v.isEmpty() && v.chars().allMatch(c -> c >= '0' && c <= '9');
        }
    }
}
