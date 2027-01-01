package dev.skychorus.common.timeline;

import dev.skychorus.common.timeline.Lyrics.Line;
import dev.skychorus.common.timeline.Lyrics.Word;
import dev.skychorus.common.timeline.Scene.Cue;
import dev.skychorus.common.timeline.Scene.Glow;
import dev.skychorus.common.timeline.Scene.Mote;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** 把歌词和演出标记换算成任意时刻的画面。没有内部状态，跳播和中途加入都直接得到正确结果。 */
public final class SongTimeline {
    /** 换句用时。跨在标记点两边，正中落在开口那一刻。全放在标记点之前，眼睛会觉得字比歌声快。 */
    static final int TRANSITION = 200;
    /** 隔了一段空白再开口时，预告提前这么久出现。 */
    static final int LEAD_IN = 2_500;
    private static final int FADE = 300, SHORT_GAP = 3_000;

    /** 有译文时，下一句的预告只在换句前这么久才回来。短句按比例提前收走译文。 */
    static final int SWAP = 700;
    private static final int SLOT_FADE = 220;
    /** 一个汉字、一个字母的上方最多同时亮起几根微芒。强度为 1 时约有三分之二会亮。 */
    private static final int WIDE_SPOTS = 6, NARROW_SPOTS = 3;
    private static final float SPARKLE = 0.66f;
    /** 唱到之前多少个字就开始冒，最多迟多少毫秒。长音里前一根熄灭后，最多隔多少毫秒再冒一根。 */
    private static final float AHEAD = 0.25f, LATE = 420, AGAIN = 500;
    /** 每隔这么久看一次要不要升起一粒星尘。强度为 1 时，平时和刚开口的一瞬各有多大可能升起。 */
    private static final int DUST_STEP = 20;
    private static final float DUST_CALM = 0.22f, DUST_BURST = 0.62f;
    /** 每个字刚开口时多冒几粒星尘，这么久以后回到平常。 */
    private static final float BURST = 110;
    /** 没有逐字时间时，估计每个汉字宽的内容唱这么久。 */
    private static final int GUESS = 360;
    /** 两个字之间停顿不超过这么久，微光就不熄。 */
    private static final int BREATH = 400;

    /**
     * 主句下方的小字。NEXT 总是下一句，TRANSLATION 只有译文，SMART 有译文就显示译文、没有就显示下一句，OFF 什么都没有。
     * 小字不是下一句时，下一句在换句的那一刻才从下方升上来。
     */
    public enum Below { NEXT, TRANSLATION, SMART, OFF }

    /**
     * 回响词怎样排在两翼。APART 尽量互不相碰，LAYERED 自然叠影，相邻的词允许边缘轻轻交错，TIGHT 收得更拢，成簇地交错。
     * FAINT 只当底纹：约四分之一的词，离主句更远，又淡又柔。
     */
    public enum Spread { APART, LAYERED, TIGHT, FAINT }

    /** 字顶光效的样子。DUST 是一粒粒散开的星尘，GLIMMER 是微芒，从字顶升起的一根根细短的光，尾巴碎成闪点。 */
    public enum Sparkle { DUST, GLIMMER }

    /**
     * @param credits 显示词曲、编曲等说明行
     * @param backing 显示圆括号里的伴唱
     * @param below   主句下方的小字
     * @param still   减少动态效果。不舒展、不漂移、没有字顶光效
     * @param wings   主句两边各最多同时有几个回响词，0 为关闭
     * @param size    主句大小，1 为原始字号。回响词要按它让开位置
     * @param dust    字顶光效的强度，1 为平常，最多 2，0 为没有
     * @param sparkle 字顶光效的样子
     * @param spread  回响词的排布
     * @param widest  一行最多排多少个字宽。更长的折成两行，回响词按它让开位置
     * @param sides   绕着人一共挂几份歌词。每一面的回响词各排各的
     * @param uneven  回响词时多时少，wings 是最多的时候
     * @param faces   每个回响词各用一款字体
     */
    public record Options(boolean credits, boolean backing, Below below, boolean still, int wings, float size, float dust, Sparkle sparkle, Spread spread, int widest, int sides, boolean uneven, boolean faces) {
        public static final Options DEFAULT = new Options(true, Below.NEXT, false, 6, 0.55f);
        public Options(boolean credits, Below below, boolean still, int wings, float size, float dust, Sparkle sparkle, Spread spread, int widest) {
            this(credits, true, below, still, wings, size, dust, sparkle, spread, widest, 1, false, false);
        }
        public Options(boolean credits, Below below, boolean still, int wings, float size) { this(credits, below, still, wings, size, 1, Sparkle.DUST, Spread.LAYERED, 24); }
    }

    private final List<Line> lines;
    private final Show show;
    private final Options options;
    /** 每一面天空一份。 */
    private final List<Echoes> echoes;

    public SongTimeline(Lyrics lyrics, Show show) { this(lyrics, show, Options.DEFAULT); }

    public SongTimeline(Lyrics lyrics, Show show, Options options) {
        List<Line> all = options.backing ? lyrics.lines() : lyrics.leadOnly();
        lines = options.credits ? all : all.stream().filter(l -> !l.credit()).toList();
        this.show = show;
        this.options = options;
        // 一面要排几十毫秒，几面同时排。
        echoes = IntStream.range(0, options.sides).parallel()
                .mapToObj(side -> new Echoes(lines, options.wings, options.size, options.spread, options.widest, side, options.uneven, options.faces)).toList();
    }

    public Options options() { return options; }

    public Scene at(long ms) {
        List<Cue> cues = new ArrayList<>(4);
        int now = current(ms);
        // 刚开口时还没退完的上一句、当前句、下一句，以及换句途中才开始出现的再下一句。
        for (int i = Math.max(0, now - 1); i <= now + 2 && i < lines.size(); i++) {
            Line line = lines.get(i);
            float rise = rise(i, ms), alpha = Curves.smooth((ms - appear(i)) / (float)(waits(i) ? SLOT_FADE : transition(i)));
            // 预告位上的前一句正在升上去，等它快要走开再露出来。
            if (previews() && follows(i) && !waits(i)) alpha = Curves.smooth((rise(i - 1, ms) - 0.65f) / 0.35f);
            float leave = i + 1 < lines.size() && lines.get(i + 1).startMs() - line.endMs() < FADE ? rise(i + 1, ms) : 0;
            float stay = 1 - Curves.smooth((ms - line.endMs()) / (float)FADE);
            alpha *= stay;
            if (alpha <= 0 || leave >= 1) continue;
            float phase = phase(line, ms);
            cues.add(new Cue(line.text(), rise, leave, alpha, phase, reach(line, ms), tone(i), line.words().isEmpty(), options.still ? 0 : voice(line, ms)));
            if (translated(line) && rise > 0) {
                float shown = Curves.smooth((ms - line.startMs()) / (float)SLOT_FADE) * stay;
                if (follows(i + 1)) shown *= 1 - Curves.smooth((ms - appear(i + 1) + SLOT_FADE) / (float)SLOT_FADE);
                if (shown > 0) cues.add(new Cue(line.translation(), 0, 0, shown, 0, -1));
            }
        }
        boolean dusty = !options.still && options.dust > 0;
        return new Scene(cues, echoes.stream().flatMap(e -> e.at(ms, options.still).stream()).toList(), !dusty ? List.of() : options.sparkle == Sparkle.GLIMMER ? glimmers(ms) : dust(ms), dusty ? glow(ms) : null,
                show.level(Show.Kind.DIM, ms), show.level(Show.Kind.BLOOM, ms));
    }

    /** 接下来会用到的字，供字形提前准备。正在唱的排在最前。 */
    public List<Scene.Need> upcoming(long ms, int count) {
        int from = Math.max(0, current(ms));
        List<Scene.Need> out = new ArrayList<>();
        for (Line line : lines.subList(from, Math.min(lines.size(), from + count))) {
            out.add(new Scene.Need(line.text(), -1));
            if (translated(line)) out.add(new Scene.Need(line.translation(), -1));
        }
        echoes.forEach(e -> out.addAll(e.upcoming(ms, 6_000)));
        return out;
    }

    /** 这一刻正唱着的一句。间奏里为 null。 */
    public String singing(long ms) {
        int i = current(ms);
        return i < 0 || ms > lines.get(i).endMs() + FADE ? null : lines.get(i).text();
    }

    public boolean hasLyrics() { return !lines.isEmpty(); }

    /** 已经开始的最后一句。还没开口时为 -1。 */
    private int current(long ms) {
        int low = 0, high = lines.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (lines.get(middle).startMs() <= ms) low = middle + 1;
            else high = middle;
        }
        return low - 1;
    }

    /** 第 i 句提前多久开始换上来。 */
    private int before(int i) { return i == 0 ? TRANSITION / 2 : half(i - 1); }

    /** 开口以后还要多久才就位。 */
    private int after(int i) { return i + 1 == lines.size() ? TRANSITION / 2 : half(i); }

    /** 第 i 句和下一句挨得很近时缩短换句，不让前后两次动作叠在一起。 */
    private int half(int i) { return (int)Math.clamp((lines.get(i + 1).startMs() - lines.get(i).startMs()) / 4, 1, TRANSITION / 2); }

    private int transition(int i) { return before(i) + after(i); }

    private float rise(int i, long ms) { return Curves.smooth((ms - lines.get(i).startMs() + before(i)) / (float)transition(i)); }

    /** 新句快要就位时，字顶的光才跟着亮起来，不悬在还没升到的地方。 */
    private float settled(int i, long ms) { return Curves.smooth((rise(i, ms) - 0.5f) / 0.5f); }

    /** 开始露出预告的时刻。前一句还在时跟着它一起出现，隔了长空白则只提前一小会儿。 */
    private long appear(int i) {
        Line line = lines.get(i);
        if (!previews()) return line.startMs() - before(i);
        if (!follows(i)) return line.startMs() - LEAD_IN;
        long before = lines.get(i - 1).startMs();
        if (!waits(i)) return before - before(i - 1);
        return line.startMs() - before(i) - Math.min(SWAP, (line.startMs() - before) * 2 / 5);
    }

    /** 第 i 句紧跟着前一句，中间没有长空白。 */
    private boolean follows(int i) {
        return i > 0 && i < lines.size() && lines.get(i).startMs() - lines.get(i - 1).endMs() <= SHORT_GAP;
    }

    private boolean translated(Line line) { return (options.below == Below.TRANSLATION || options.below == Below.SMART) && line.translation() != null; }

    /** 下方会不会提前露出下一句。 */
    private boolean previews() { return options.below == Below.NEXT || options.below == Below.SMART; }

    /** 预告位正被前一句的译文占着，要等它让开。 */
    private boolean waits(int i) { return previews() && follows(i) && translated(lines.get(i - 1)); }

    private float phase(Line line, long ms) {
        if (options.still) return 0;
        float span = Math.max(1, line.endMs() - line.startMs());
        return Math.clamp((ms - line.startMs()) / span, 0f, 1f);
    }

    /** 唱到哪里，微光就停在哪里的字顶。字与字之间的停顿里慢慢暗下去，再开口时又亮起来。 */
    private Glow glow(long ms) {
        int i = current(ms);
        if (i < 0) return null;
        Line line = lines.get(i);
        float leave = i + 1 < lines.size() ? rise(i + 1, ms) : 0;
        float alpha = voice(line, ms) * (1 - Scene.gone(leave)) * settled(i, ms);
        return alpha <= 0 ? null : new Glow(line.text(), Math.min(reach(line, ms), line.text().length()), phase(line, ms), alpha * Math.min(1.5f, options.dust), tone(i));
    }

    /** 这一刻嗓音有多足。开口时很快起来，字与字之间稍长的停顿里慢慢落下去。 */
    private static float voice(Line line, long ms) {
        long from = line.startMs(), to = from + span(line);
        if (!line.words().isEmpty()) {
            // 前后相接的字算作一口气唱完的一段。
            from = to = Long.MIN_VALUE / 2;
            for (Word w : line.words()) {
                if (w.startMs() > ms) break;
                if (w.startMs() - to > BREATH) from = w.startMs();
                to = Math.max(to, w.endMs());
            }
        }
        return Curves.smooth((ms - from) / 150f) * (1 - Curves.smooth((ms - to) / 450f));
    }

    /**
     * 唱到哪里，哪里的字顶就亮起几点微芒。冒的地方、早晚、长短和久暂都没有规律：有的字上挤着几根，有的字上一根也没有。
     * 每一根横着不动，只往上升。拖着长音时接着冒，每次都换地方。一根的全部样子都由编号算出，不记录任何状态。
     * 只有整句时间时按估计的速度走过去。
     */
    private List<Mote> glimmers(long ms) {
        List<Mote> out = new ArrayList<>();
        for (int i = current(ms), n = 0; i >= 0 && n < 2; i--, n++) {
            Line line = lines.get(i);
            float leave = i + 1 < lines.size() ? rise(i + 1, ms) : 0;
            float stay = (1 - Scene.gone(leave)) * (1 - Curves.smooth((ms - line.endMs()) / (float)FADE)) * settled(i, ms);
            if (stay <= 0) continue;
            String text = line.text();
            float phase = phase(line, ms);
            for (int c = 0; c < text.length(); c++) {
                char letter = text.charAt(c);
                if (Character.isWhitespace(letter) || Character.isLowSurrogate(letter)) continue;
                int spots = letter < 0x2E80 ? NARROW_SPOTS : WIDE_SPOTS;
                // 每个字疏密不同，冒出来的几根往各自的一处凑拢。
                long own = i * 257L + c;
                float thick = 0.4f + 1.2f * Echoes.noise(own * 17 + 9), heart = Echoes.noise(own * 23 + 2), pull = 0.4f * Echoes.noise(own * 29 + 4);
                for (int k = 0; k < spots; k++) {
                    long id = (own << 3) + k, free = Long.MIN_VALUE;
                    for (int again = 0; ; again++) {
                        long roll = id + again * 7919L;
                        // 各占一小格，挤在一起时也不叠着。
                        float spot = (k + 0.15f + 0.7f * Echoes.noise(roll * 5 + 1)) / spots, at = c + spot + (heart - spot) * pull, wait = Echoes.noise(roll * 13 + 7), seed = Echoes.noise(roll * 7 + 3);
                        long sung = Math.max(free, reached(line, at));
                        if (sung > ms) break;
                        // 多数紧跟着歌声，少数慢半拍。
                        long born = sung + (long)(LATE * wait * wait);
                        if (born > ms || again > 0 && !stays(line, born, at, spots == WIDE_SPOTS ? 1 : 2)) break;
                        float age = (ms - born) / Mote.life(seed, true), hold = held(line, born);
                        // 长音里动静少，多冒几处。
                        if (age < 1 && Echoes.noise(roll * 11 + 5) < options.dust * SPARKLE * thick * (1 + 0.5f * hold)) out.add(new Mote(text, at, phase, age, hold, seed, stay, true, tone(i)));
                        free = born + (long)(Mote.life(seed, true) + AGAIN * Echoes.noise(roll * 19 + 8));
                    }
                }
            }
        }
        return out;
    }

    /**
     * 在正在唱的字上方一粒粒升起，每个字刚开口时多冒几粒，跟着唱的节奏一下一下地闪。
     * 数目不多，粒与粒之间留得出空隙。一粒的全部样子都由它升起的时刻推出，不记录任何状态。
     */
    private List<Mote> dust(long ms) {
        List<Mote> out = new ArrayList<>();
        for (long k = Math.floorDiv(ms - Mote.DUST, DUST_STEP) + 1; k * DUST_STEP <= ms; k++) {
            long born = k * DUST_STEP;
            float luck = Echoes.noise(k * 11 + 5), seed = Echoes.noise(k * 7 + 3), age = (ms - born) / Mote.life(seed, false);
            if (luck >= options.dust * (DUST_CALM + DUST_BURST)) continue;
            int i = born < 0 || age >= 1 ? -1 : current(born);
            if (i < 0) continue;
            Line line = lines.get(i);
            float at, chance = DUST_CALM + 0.25f * DUST_BURST;
            if (line.words().isEmpty()) {
                float part = (born - line.startMs()) / (float)span(line);
                if (part >= 1) continue;
                at = part * line.text().length();
            } else {
                Word word = singing(line, born);
                if (word == null) continue;
                at = sung(line, born);
                chance = DUST_CALM + DUST_BURST * (float)Math.exp((word.startMs() - born) / BURST);
            }
            if (luck >= options.dust * chance) continue;
            float leave = i + 1 < lines.size() ? rise(i + 1, ms) : 0;
            float stay = (1 - Scene.gone(leave)) * (1 - Curves.smooth((ms - line.endMs()) / (float)FADE)) * settled(i, ms);
            if (stay > 0) out.add(new Mote(line.text(), at, phase(line, ms), age, held(line, born), seed, stay, false, tone(i)));
        }
        return out;
    }

    /** 没有逐字时间的一句，估计多久唱完。最迟在它让位给下一句之前。 */
    private static long span(Line line) {
        long whole = line.endMs() - line.startMs();
        return Math.max(1, Math.min(Math.max(whole / 2, whole - TRANSITION / 2), (long)(GUESS * (2 + Phrases.width(line.text())))));
    }

    /** 唱到第几个字。 */
    private static float reach(Line line, long ms) { return line.words().isEmpty() ? guessed(line, ms) : sung(line, ms); }

    /** 没有逐字时间时，估计唱到第几个字。 */
    private static float guessed(Line line, long ms) { return Math.clamp((ms - line.startMs()) / (float)span(line), 0f, 1f) * line.text().length(); }

    /** 每一句的颜色从哪里起。相邻的几句总是错开。 */
    private static float tone(int i) { return i * 0.38f % 1; }

    /** 什么时候唱到这里，稍稍提前一点，但不早于这个字开口。永远唱不到时为最大值。 */
    private static long reached(Line line, float at) {
        if (line.words().isEmpty()) return line.startMs() + (long)(span(line) * Math.max(0, at - AHEAD) / line.text().length());
        for (Word w : line.words()) {
            if (at < w.from() || at >= w.to()) continue;
            return w.startMs() + (long)(Math.max(0, at - AHEAD - w.from()) / (w.to() - w.from()) * (w.endMs() - w.startMs()));
        }
        return Long.MAX_VALUE;
    }

    /** 这一刻的字已经拖了多长的音，0 到 1。 */
    private static float held(Line line, long ms) {
        Word word = singing(line, ms);
        return word == null ? 0 : Curves.smooth((ms - word.startMs() - 450) / 1_100f);
    }

    /** 到了 ms 还在唱 at 附近。长音里附近的范围渐渐放宽。 */
    private static boolean stays(Line line, long ms, float at, float letter) {
        if (line.words().isEmpty()) {
            float part = (ms - line.startMs()) / (float)span(line);
            return part < 1 && part * line.text().length() - at < 0.4f * letter;
        }
        return singing(line, ms) != null && sung(line, ms) - at < (0.4f + 0.7f * held(line, ms)) * letter;
    }

    /** 这一刻正唱着的字。字与字之间的停顿里为 null。 */
    private static Word singing(Line line, long ms) {
        for (Word w : line.words()) if (ms >= w.startMs() && ms < w.endMs()) return w;
        return null;
    }

    private static float sung(Line line, long ms) {
        List<Word> words = line.words();
        if (words.isEmpty()) return -1;
        for (int i = words.size() - 1; i >= 0; i--) {
            Word w = words.get(i);
            if (ms < w.startMs()) continue;
            float part = w.endMs() <= w.startMs() ? 1 : Math.clamp((ms - w.startMs()) / (float)(w.endMs() - w.startMs()), 0f, 1f);
            return w.from() + part * (w.to() - w.from());
        }
        return 0;
    }
}
