package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.timeline.Lyrics.Line;
import org.junit.Test;

public class TtmlTest {
    private static final String HEAD = "<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\""
            + " xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\" itunes:timing=\"Word\" xml:lang=\"en\">";

    private static Lyrics read(String head, String body) {
        return Lyrics.read("\n" + HEAD + "<head>" + head + "</head><body><div>" + body + "</div></body></tt>");
    }

    static String words(Line line) {
        var out = new StringBuilder();
        for (var w : line.words()) out.append(w.startMs()).append('-').append(w.endMs()).append(line.text(), w.from(), w.to()).append('|');
        return out.toString();
    }

    @Test
    public void wordsKeepTheirOwnEnds() {
        Line l = read("", "<p begin=\"1.000\" end=\"4.500\"><span begin=\"1.000\" end=\"1.400\">Evening</span> "
                + "<span begin=\"2.000\" end=\"2.500\">bell</span></p>").lines().get(0);
        assertEquals("Evening bell", l.text());
        assertEquals("字与字之间的停顿保留", "1000-1400Evening|2000-2500bell|", words(l));
        assertEquals(4_500, l.sungMs());
        var t = new SongTimeline(read("", "<p begin=\"1.000\" end=\"4.500\"><span begin=\"1.000\" end=\"1.400\">晚</span>"
                + "<span begin=\"2.000\" end=\"2.500\">风</span></p>"), Show.NONE);
        assertEquals("停顿里高光停在前一个字末尾", 1, t.at(1_800).cues().get(0).sung(), 1e-5);
        assertTrue("停顿里不再升起星尘", t.at(1_990).motes().stream().allMatch(m -> m.at() <= 1));
    }

    @Test
    public void inlineTranslationIsNotSung() {
        Line l = read("", "<p begin=\"00:01.00\" end=\"00:03.00\"><span begin=\"1s\" end=\"1500ms\">夕</span><span begin=\"0:01.5\" end=\"2.0\">焼け</span>"
                + "<span ttm:role=\"x-translation\" xml:lang=\"en\">Sunset</span><span ttm:role=\"x-translation\" xml:lang=\"zh-CN\">晚霞</span>"
                + "<span ttm:role=\"x-roman\">yuuyake</span></p>").lines().get(0);
        assertEquals("夕焼け", l.text());
        assertEquals("1000-1500夕|1500-2000焼け|", words(l));
        assertEquals("优先中文", "晚霞", l.translation());
    }

    @Test
    public void headTranslationIsMatchedByKey() {
        String meta = "<metadata><iTunesMetadata xmlns=\"http://music.apple.com/lyric-ttml-internal\"><translations>"
                + "<translation type=\"subtitle\" xml:lang=\"zh-Hans\"><text for=\"L2\">别回头</text></translation></translations></iTunesMetadata></metadata>";
        var lines = read(meta, "<p begin=\"1\" end=\"2\" itunes:key=\"L1\">Go</p><p begin=\"3\" end=\"4\" itunes:key=\"L2\">Don't look back</p>").lines();
        assertEquals("文件头不当成正文", 2, lines.size());
        assertNull(lines.get(0).translation());
        assertEquals("别回头", lines.get(1).translation());
        assertTrue("整句时间也能用", lines.get(1).words().isEmpty());
    }

    @Test
    public void backgroundVoicesStayOutOfTheLine() {
        Line l = read("", "<p begin=\"1\" end=\"3\"><span begin=\"1\" end=\"1.5\">Look</span> <span begin=\"1.5\" end=\"2\">back</span>"
                + "<span ttm:role=\"x-bg\" begin=\"2\" end=\"6\"><span begin=\"2\" end=\"4\">(ooh</span> <span begin=\"4\" end=\"6\">ooh)</span></span></p>"
                + "<p begin=\"3\" end=\"5\">Next</p>").lines().get(0);
        assertEquals("Look back", l.text());
        assertEquals("背景人声不拖到下一句", 3_000, l.sungMs());
    }

    @Test
    public void missingAndOverlappingTimesAreContained() {
        Line l = read("", "<p begin=\"1\" end=\"3\"><span begin=\"1\" end=\"2.4\">一</span><span begin=\"2\" end=\"9\">二</span><span begin=\"2.5\">三</span></p>"
                + "<p begin=\"20\" end=\"21\">后</p>").lines().get(0);
        assertEquals("重叠的字按先后排开，末字唱到句尾", "1000-2000一|2000-2500二|2500-3000三|", words(l));
        assertTrue("唱完后让出天空", l.endMs() > 3_000 && l.endMs() < 6_000);
    }

    @Test
    public void prettyPrintedFilesReadTheSame() {
        Line l = read("", "<p begin=\"1\" end=\"3\">\n    <span begin=\"1\" end=\"2\">晚</span>\n    <span begin=\"2\" end=\"3\">风</span>\n  </p>").lines().get(0);
        assertEquals("排版的换行不是歌词", "晚风", l.text());
        l = read("", "<p begin=\"1\" end=\"3\">\n  <span begin=\"1\" end=\"2\">the</span>\n  <span begin=\"2\" end=\"3\">life</span>\n</p>").lines().get(0);
        assertEquals("the life", l.text());
    }

    @Test
    public void brokenOrDangerousFilesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> Lyrics.read(HEAD + "<body>"));
        assertThrows("不读取外部实体", IllegalArgumentException.class, () -> Lyrics.read(
                "<?xml version=\"1.0\"?><!DOCTYPE tt [<!ENTITY x SYSTEM \"file:///c:/windows/win.ini\">]>" + HEAD
                        + "<body><p begin=\"1\" end=\"2\">&x;</p></body></tt>"));
    }
}
