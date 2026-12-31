package dev.skychorus.common.timeline;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 把唱过的句子拆成适合飘在天上的短词。有画面感的实词优先，代词和连词其次，单个的虚字不要。 */
final class Phrases {
    /** 单独挂在天上没多少意思，位置不够时先让出来。 */
    private static final Set<String> PLAIN = Set.of("我们", "你们", "他们", "她们", "自己", "什么", "怎么", "这个", "那个", "这样", "那样",
            "这些", "那些", "一个", "一些", "没有", "不是", "不会", "不要", "不能", "可以", "因为", "所以", "但是", "可是", "如果", "虽然",
            "已经", "还是", "只是", "就是", "总是", "于是", "然后", "时候", "知道", "觉得", "为了", "也许", "或许", "应该", "哪里", "这里",
            "那里", "为什么", "怎样", "一样", "之后", "以后", "以前", "多少", "现在", "这是", "那是", "都是", "也是", "还有", "只有",
            "the", "and", "you", "your", "for", "with", "that", "this", "but", "are", "was", "were", "all", "not", "can", "just",
            "have", "has", "had", "will", "would", "could", "should", "from", "they", "them", "she", "him", "her", "his", "our",
            "what", "when", "where", "who", "how", "why", "there", "here", "into", "out", "its", "it's", "i'm", "i've", "i'll",
            "don't", "can't", "won't", "you're", "yeah", "ooh", "ohh", "hey", "gonna", "wanna", "got", "get", "let", "been");
    private static final String PARTICLES = "的地得了着过吗呢吧啊呀啦嘛哦们把被在从向对和与跟让给将不没很太更最再又也都就还只并却是有这那我你他她它"
            + "哦啊喔呜嗯はがをにのでともへやよねさ";

    private Phrases() {}

    /** 一个词。score 越高越值得留下。 */
    private record Phrase(int from, String text, float score) {}

    /** 按出现的先后最多给出 count 个词。 */
    static List<String> pick(String line, int count) {
        BitSet cuts = cuts(line);
        List<Phrase> found = new ArrayList<>();
        for (int from = 0, to; from < line.length(); from = to) {
            to = cuts.nextSetBit(from + 1);
            // 词典里没有的双字词会被拆成单字，例如“晚风”“树影”。相邻的单个实字再接起来。
            if (to - from == 1 && solid(line, from)) {
                while (to < line.length() && to - from < 3 && solid(line, to) && cuts.get(to + 1)) to++;
            }
            String text = trim(line.substring(from, to));
            float score = score(text);
            boolean repeated = found.stream().anyMatch(p -> p.text.equalsIgnoreCase(text));
            if (score > 0 && !repeated) found.add(new Phrase(from, text, score));
        }
        return found.stream().sorted((a, b) -> Float.compare(b.score, a.score)).limit(count)
                .sorted((a, b) -> Integer.compare(a.from, b.from)).map(Phrase::text).toList();
    }

    /** 句子里能断开的位置，总是包括末尾。客户端自带 ICU，专用服务端没有，那里退回 JDK 的规则。 */
    private static BitSet cuts(String line) {
        BitSet cuts = new BitSet();
        cuts.set(line.length());
        try {
            Dictionary.cut(line, cuts);
        } catch (NoClassDefFoundError e) {
            var breaks = java.text.BreakIterator.getLineInstance(Locale.CHINA);
            breaks.setText(line);
            for (int at = breaks.first(); at != java.text.BreakIterator.DONE; at = breaks.next()) cuts.set(at);
        }
        return cuts;
    }

    /** 单独一个类，没有 ICU 时外面照样能载入。 */
    private static final class Dictionary {
        static void cut(String line, BitSet cuts) {
            // 可选的 ICU 类型仅在方法体内出现，服务端解析字段和方法签名时不需要它。
            var locale = new com.ibm.icu.util.ULocale("ja@lw=phrase");
            var breaks = com.ibm.icu.text.BreakIterator.getLineInstance(locale);
            breaks.setText(line);
            for (int at = breaks.first(); at != com.ibm.icu.text.BreakIterator.DONE; at = breaks.next()) cuts.set(at);
        }
    }

    /** 去掉两端的标点，再去掉黏在汉字词尾的虚字。 */
    private static String trim(String s) {
        int from = 0, to = s.length();
        while (from < to && !Character.isLetterOrDigit(s.charAt(from))) from++;
        while (to > from && !Character.isLetterOrDigit(s.charAt(to - 1))) to--;
        while (to - from > 2 && wide(s.charAt(from)) && PARTICLES.indexOf(s.charAt(to - 1)) >= 0) to--;
        while (to - from > 2 && wide(s.charAt(from)) && PARTICLES.indexOf(s.charAt(from)) >= 0) from++;
        return s.substring(from, to);
    }

    /** 第 at 个字是汉字，而且不是虚字。 */
    private static boolean solid(String line, int at) {
        char c = line.charAt(at);
        return c >= 0x4E00 && c <= 0x9FFF && PARTICLES.indexOf(c) < 0;
    }

    private static float score(String s) {
        int n = s.length();
        if (n < 2 || n > 14) return 0;
        if (s.codePoints().anyMatch(c -> !Character.isLetter(c) && c != '\'' && c != '-' && c != '\u2019')) return 0;
        if (n > 6 && wide(s.charAt(0))) return 0;
        if (PLAIN.contains(s.toLowerCase(Locale.ROOT))) return 0.3f;
        if (!wide(s.charAt(0))) return Math.min(n, 8) / 4f;
        long hollow = s.chars().filter(c -> PARTICLES.indexOf(c) >= 0).count();
        return n - hollow < 2 ? 0 : Math.min(n, 4) - 0.8f * hollow;
    }

    /** 汉字、假名和谚文一类方块字。 */
    static boolean wide(int c) { return c >= 0x2E80 && c <= 0x9FFF || c >= 0xAC00 && c <= 0xD7FF || c >= 0xF900 && c < 0xFF61; }

    /** 大约占几个汉字宽。 */
    static float width(String s) {
        float sum = 0;
        for (int i = 0; i < s.length(); i++) sum += wide(s.charAt(i)) ? 1 : 0.52f;
        return sum;
    }
}
