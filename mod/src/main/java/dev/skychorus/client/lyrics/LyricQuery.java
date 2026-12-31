package dev.skychorus.client.lyrics;

import dev.skychorus.common.song.Tags;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 找歌词要用的信息。没有的项目为空串，不知道时长时为 0。会离开本机的只有这四样。 */
public record LyricQuery(String title, String artist, String album, double seconds) {
    /** 录音时长差得比这更多，多半是现场版、伴奏或剪辑版。 */
    static final double TOLERANCE = 2;
    private static final Pattern QUOTED = Pattern.compile("《([^》]+)》|「([^」]+)」|『([^』]+)』");

    /** 优先用标签。缺歌名或歌手时按“歌名 - 歌手”拆文件名。 */
    public static LyricQuery of(Tags tags, String stem, long durationMs) {
        int dash = stem.lastIndexOf(" - ");
        String name = dash < 0 ? stem : stem.substring(0, dash), singer = dash < 0 ? "" : stem.substring(dash + 3);
        boolean titled = tags.title() != null && !tags.title().isBlank() && tags.title().indexOf('\uFFFD') < 0;
        boolean sung = tags.artist() != null && !tags.artist().isBlank() && tags.artist().indexOf('\uFFFD') < 0;
        return new LyricQuery(titled ? tags.title().strip() : name.strip(),
                sung ? tags.artist().strip() : singer.replaceAll("(?i)_mp3$", "").strip(),
                tags.album() == null ? "" : tags.album().strip(), durationMs / 1000.0);
    }

    /**
     * 依次试的几种读法，原样在前，最多三种。网页和视频的标题常把歌手、“官方 MV”一起写进去，这时拆开再试。
     * 写了专辑的是正经的歌曲信息，不用猜。
     */
    public List<LyricQuery> guesses() {
        Set<LyricQuery> out = new LinkedHashSet<>(List.of(this));
        if (album.isEmpty()) {
            String singer = artist.replaceAll("(?i)(\\s*-\\s*topic|vevo|\\s*(官方|official).{0,8})$", "").strip();
            String bare = title.replaceAll("【[^】]*】|\\[[^\\]]*\\]", " ").replaceAll("(?i)\\b(official|music|lyrics?|audio|video|mv|hd|4k|hi-?res)\\b|官方|完整版|无损|歌词版|动态歌词", " ")
                    .replaceAll("[(（]\\s*[)）]", " ").replaceAll("\\s+", " ").strip();
            Matcher quoted = QUOTED.matcher(title);
            String[] halves = bare.split("\\s+[-–—|]\\s+|——", 2);
            if (quoted.find()) {
                String name = quoted.group().substring(1, quoted.group().length() - 1);
                String rest = QUOTED.matcher(bare).replaceFirst(" ").replaceAll("[-–—|:：]+", " ").strip();
                if (!rest.isEmpty()) out.add(new LyricQuery(name, rest, "", seconds));
                out.add(new LyricQuery(name, singer, "", seconds));
            } else if (halves.length == 2 && !halves[0].isBlank() && !halves[1].isBlank()) {
                out.add(new LyricQuery(halves[0].strip(), halves[1].strip(), "", seconds));
                out.add(new LyricQuery(halves[1].strip(), halves[0].strip(), "", seconds));
            } else if (!bare.isEmpty()) {
                out.add(new LyricQuery(bare, singer, "", seconds));
            }
        }
        return out.stream().limit(3).toList();
    }

    /**
     * 正好一分钟，多半是没有会员时的试听。播放器把它当作整首歌来报，歌词库里却是完整的那首，时长对不上。
     * 一分钟的试听是从头放起的，完整歌词可以直接用。更短的试听截自副歌，不知道从哪里起，不算在内。
     */
    public boolean sampled() { return Math.abs(seconds - 60) <= 1.5; }

    /** 不看时长，只看歌名、歌手和专辑。 */
    public LyricQuery untimed() { return new LyricQuery(title, artist, album, 0); }

    /** 有没有汉字。决定先问哪一家。 */
    public boolean chinese() { return (title + artist).codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN); }

    /** 另一处的歌名和歌手说的是不是同一首。写着歌手时要两样都对上。 */
    public boolean same(String name, String singer) {
        double likely = Math.max(likeness(title, name), likeness(clean(title), clean(name)));
        return likely >= 0.9 && (artist.isEmpty() || singer.isEmpty() || singers(singer) >= 0.6);
    }

    /** 依次尝试的歌名。原样在前，去掉版本说明和括号的在后。 */
    List<String> titles() {
        Set<String> out = new LinkedHashSet<>(List.of(title, clean(title)));
        out.remove("");
        return List.copyOf(out);
    }

    /** 去掉 (LIVE…)、(Explicit)、“10 years after Ver”、_MP3 一类后缀。 */
    static String clean(String s) {
        String out = s.replaceAll("(?i)_mp3$", "").replaceAll("[(（\\[【][^)）\\]】]*[)）\\]】]", " ")
                .replaceAll("(?i)\\s*[~〜-]?\\s*\\b\\d+\\s*years\\s*after\\s*ver\\.?.*$", " ")
                .replaceAll("(?i)[\\s\\-~]+(live|remaster(ed)?|explicit|ver\\.?|version|edit|feat\\.?.*|ft\\.?.*)\\s*$", " ")
                .replaceAll("\\s+", " ").strip();
        return out.isEmpty() ? s.strip() : out;
    }

    /** 这份歌词有多对得上。自动选用要求时长相符，而且歌名和歌手说得通。 */
    public double score(LyricMatch m) {
        double name = Math.max(likeness(title, m.title()), likeness(clean(title), clean(m.title())));
        double singer = singers(m.artist()), apart = timed(m) ? Math.abs(m.seconds() - seconds) : 0;
        // 不能靠时长分辨时，歌名写得一字不差、专辑也相同的更可信。
        double close = timed(m) ? 0 : 0.5 * likeness(title, m.title()) + 0.5 * likeness(album, m.album());
        return 3 * name + 2 * singer + close - Math.min(apart, 30) * 0.4 + (m.worded() ? 0.8 : 0) - (m.instrumental() ? 1.5 : 0);
    }

    public boolean accepts(LyricMatch m) {
        double name = Math.max(likeness(title, m.title()), likeness(clean(title), clean(m.title())));
        // 有一边不知道时长，就要歌名和歌手都很像。
        if (!timed(m)) return name >= 0.9 && singers(m.artist()) >= 0.6;
        double apart = Math.abs(m.seconds() - seconds);
        // 歌手名常有中英两种写法。歌名完全相同、时长又很准时不再要求歌手。
        return apart <= TOLERANCE && (name >= 0.7 && singers(m.artist()) >= 0.6 || name > 0.99 && apart <= 1);
    }

    private boolean timed(LyricMatch m) { return seconds > 0 && m.seconds() > 0; }

    /** 合唱的写法各不相同，对上其中一位就算。 */
    private double singers(String other) {
        double best = likeness(artist, other);
        for (String a : artist.split("[/、,，&;；]")) for (String b : other.split("[/、,，&;；]")) best = Math.max(best, likeness(a, b));
        return best;
    }

    /** 相邻两字的重合程度，0 到 1。不计大小写、全半角和标点。 */
    static double likeness(String a, String b) {
        a = plain(a);
        b = plain(b);
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1;
        Set<String> x = pairs(a), y = pairs(b), both = new HashSet<>(x);
        both.retainAll(y);
        double dice = 2.0 * both.size() / Math.max(1, x.size() + y.size());
        return Math.max(dice, a.contains(b) || b.contains(a) ? 0.75 : 0);
    }

    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", "");
    }

    private static Set<String> pairs(String s) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i + 1 < s.length(); i++) out.add(s.substring(i, i + 2));
        if (out.isEmpty()) out.add(s);
        return out;
    }
}
