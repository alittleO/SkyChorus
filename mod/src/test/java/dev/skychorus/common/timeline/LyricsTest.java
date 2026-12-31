package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.timeline.Lyrics.Line;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;

public class LyricsTest {
    private static List<Line> lines(String lrc) { return Lyrics.parse(lrc).lines(); }

    private static String words(Line line) {
        var out = new StringBuilder();
        for (var w : line.words()) out.append(w.startMs()).append(line.text(), w.from(), w.to()).append('|');
        return out.toString();
    }

    @Test
    public void everyCommonTimeFormat() {
        var l = lines("[00:01]a\n[00:02.5]b\n[00:03.05]c\n[00:04.005]d\n[00:05:50]e\n[100:00.00]f\n[1:00:07.25]g");
        long[] expected = {1000, 2500, 3050, 4005, 5500, 3_607_250, 6_000_000};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], l.get(i).startMs());
        assertEquals("时间倒序书写也要排好", "f", l.get(6).text());
    }

    @Test
    public void severalStampsRepeatTheLine() {
        var l = lines("[00:10.00][00:30.00] [00:50.00]副歌\n[00:20.00]主歌");
        assertEquals(List.of("副歌", "主歌", "副歌", "副歌"), l.stream().map(Line::text).toList());
        assertEquals(50_000, l.get(3).startMs());
    }

    @Test
    public void emptyStampClearsTheSky() {
        var l = lines("[00:08.00]晚风把操场吹成了海\n[00:14.00]\n[00:20.00]下一句");
        assertEquals(2, l.size());
        assertEquals("第 14 秒让出天空", 14_000, l.get(0).endMs());
        assertEquals("只有空格也算清屏", 9_000, lines("[00:08.00]啊\n[00:09.00]   ").get(0).endMs());
    }

    @Test
    public void longGapLetsTheLineRest() {
        var l = lines("[00:10.00]唱完了\n[01:00.00]再开口");
        assertEquals(10_000 + Lyrics.REST_AFTER, l.get(0).endMs());
        assertEquals("最后一句也会退场", 60_000 + Lyrics.REST_AFTER, l.get(1).endMs());
        assertEquals("普通间隔保持到下一句", 21_000, lines("[00:10.00]a\n[00:21.00]b").get(0).endMs());
    }

    @Test
    public void positiveOffsetMeansEarlier() {
        assertEquals(9_500, lines("[offset:+500]\n[00:10.00]a").get(0).startMs());
        assertEquals("写在后面同样生效", 10_250, lines("[00:10.00]a\n[offset: -250 ]").get(0).startMs());
        assertEquals("写错就当没有", 10_000, lines("[offset:abc]\n[00:10.00]a").get(0).startMs());
        var early = lines("[offset:5000]\n[00:01.00]a\n[00:02.00]b\n[00:09.00]c");
        assertEquals("压到零点的几句只留最后一句", "b", early.get(0).text());
        assertEquals(0, early.get(0).startMs());
        assertEquals(4_000, early.get(1).startMs());
        assertEquals("逐字时间一起移动", "9500晚|9800风|", words(lines("[offset:500]\n[00:10.00]<00:10.00>晚<00:10.30>风").get(0)));
    }

    @Test
    public void wordTimesInAngleAndSquareBrackets() {
        String expected = "8000晚|8120风|8400把操场|";
        assertEquals(expected, words(lines("[00:08.00]<00:08.00>晚<00:08.12>风<00:08.40>把操场<00:09.50>").get(0)));
        assertEquals("第一段可以不写标记", expected, words(lines("[00:08.00]晚<00:08.12>风<00:08.40>把操场<00:09.50>").get(0)));
        assertEquals(expected, words(lines("[00:08.00]晚[00:08.12]风[00:08.40]把操场[00:09.50]").get(0)));
        assertEquals("末尾标记是唱完的时刻", 9_500, lines("[00:08.00]晚<00:08.12>风<00:09.50>").get(0).sungMs());
        assertEquals("没写就估一个", 8_120 + Lyrics.LAST_WORD, lines("[00:08.00]晚<00:08.12>风").get(0).sungMs());
    }

    @Test
    public void latinWordsKeepSingleSpaces() {
        var line = lines("[00:01.00] <00:01.00> When <00:01.50>  the <00:02.00> bell ").get(0);
        assertEquals("When the bell", line.text());
        assertEquals("1000When |1500the |2000bell|", words(line));
    }

    @Test
    public void repeatedLinesShiftTheirWords() {
        var l = lines("[00:10.00][01:10.00]<00:10.00>回<00:10.50>头<00:11.00>");
        assertEquals("70000回|70500头|", words(l.get(1)));
        assertEquals(71_000, l.get(1).sungMs());
    }

    @Test
    public void oddWordMarksDoNotBreakTheLine() {
        assertTrue("整句一个标记不算逐字", lines("[00:01.00]<00:01.00>整句").get(0).words().isEmpty());
        assertEquals("时间倒退按前一个字算", "2000a|2000b|2500c|", words(lines("[00:02.00]<00:02.00>a<00:01.00>b<00:02.50>c").get(0)));
        assertEquals("认不出的括号照原样显示", "[合唱]啊<3", lines("[00:01.00][合唱]啊<3").get(0).text());
    }

    @Test
    public void sameStampSecondLineIsTheTranslation() {
        var l = lines("[00:01.00]晚风\n[00:01.00]Evening wind\n[00:03.00]b");
        assertEquals(2, l.size());
        assertEquals("晚风", l.get(0).text());
        assertEquals("Evening wind", l.get(0).translation());
        assertNull(l.get(1).translation());
    }

    @Test
    public void tagsAndPlainTextAreIgnored() {
        assertTrue(lines("[ti:放学以后]\n[ar:谁]\n[length:03:20]\n随便写的\n\n[00:xx.00]坏的").isEmpty());
        assertTrue(lines("").isEmpty());
        assertFalse(Lyrics.parse("[00:01.00]a").worded());
    }

    @Test
    public void textEncodingsFoundInTheWild() {
        String text = "[00:01.00]晚风";
        assertEquals(text, Lyrics.decode(text.getBytes(StandardCharsets.UTF_8)));
        assertEquals(text, Lyrics.decode(("\uFEFF" + text).getBytes(StandardCharsets.UTF_8)));
        assertEquals(text, Lyrics.decode(("\uFEFF" + text).getBytes(StandardCharsets.UTF_16LE)));
        assertEquals(text, Lyrics.decode(("\uFEFF" + text).getBytes(StandardCharsets.UTF_16BE)));
        assertEquals(text, Lyrics.decode(text.getBytes(Charset.forName("GB18030"))));
    }

    @Test
    public void chineseAndJapaneseCodesAreToldApart() {
        Charset gb = Charset.forName("GB18030"), sjis = Charset.forName("windows-31j");
        String chinese = "[ti:放学以后]\n[00:08.00]晚风把操场吹成了海\n[00:14.00]我们坐在天台等星星亮起来";
        String traditional = "[00:08.00]晚風把操場吹成了海\n[00:14.00]我們坐在天臺等星星亮起來";
        String japanese = "[ti:放課後]\n[00:08.00]夕焼けの風が校庭を海にした\n[00:14.00]屋上でぼくらは星を待っていた";
        String kanji = "[00:08.00]放課後 屋上 星空\n[00:14.00]さよなら";
        for (String text : new String[] {chinese, traditional, japanese, kanji}) {
            assertEquals("国标", text, Lyrics.decode(text.getBytes(gb)));
        }
        for (String text : new String[] {japanese, kanji}) {
            assertEquals("日文", text, Lyrics.decode(text.getBytes(sjis)));
        }
        byte[] damaged = chinese.getBytes(gb);
        damaged[damaged.length - 1] = (byte)0xFF;
        assertTrue("个别坏字不影响其余部分", Lyrics.decode(damaged).startsWith("[ti:放学以后]\n[00:08.00]晚风把操场吹成了海"));
    }

    @Test
    public void instrumentalNoticeIsNotALyric() {
        assertTrue(lines("[00:00:00]此歌曲为没有填词的纯音乐，请您欣赏").isEmpty());
        assertTrue(lines("[00:00.00]作曲 : 谁\n[99:00.00]纯音乐，请欣赏").isEmpty());
    }

    @Test
    public void creditLinesAreMarked() {
        var l = lines("""
                [00:00.00]明天，你好 - 牛奶咖啡 (Milk Coffee)
                [00:01.00]词 Lyrics：谁/谁
                [00:02.00]曲：谁
                [00:03.00]编曲 Arranger：谁
                [00:04.00]Produced by：Someone
                [00:05.00]OP：某公司
                [00:06.00]曲终人散，你说：再见
                [00:07.00]他说：回头吧
                [00:08.00]mix it up - tonight""");
        assertEquals(List.of(true, true, true, true, true, true, false, false, false), l.stream().map(Line::credit).toList());
    }

    /** 名单里总有没见过的写法。挨在一起的都算，后面的对白和对唱不能算进去。 */
    @Test
    public void wholeCreditBlockIsMarked() {
        var l = lines("""
                [00:00.00]乐队经理：谁
                [00:01.00]词：谁
                [00:02.00]合声 Backing vocals：谁 谁
                [00:03.00]Rap：谁
                [00:04.00]和声 & 和声编写：谁
                [00:05.00]音乐营销：某公司
                [00:06.00]鸣谢：某某/某某
                [00:07.00]（本作品声明：著作权权利保留，未经许可，不得使用）
                [00:08.00]All Rights Reserved
                [00:09.00]她说：晚风来过
                [00:12.00]男：操场吹成大海
                [00:15.00]Verse 1: hello
                [00:18.00]树影爬上台阶""");
        assertEquals(java.util.Collections.nCopies(9, true), l.stream().limit(9).map(Line::credit).toList());
        assertEquals(java.util.Collections.nCopies(4, false), l.stream().skip(9).map(Line::credit).toList());
    }

    @Test
    public void separateTranslationIsMatchedByTime() {
        var l = Lyrics.parse("[00:00.00]词：谁\n[00:01.00]夕焼け\n[00:05.00]Hello\n[00:09.00]風").withTranslation(
                Lyrics.parse("[00:00.00]词：谁\n[00:01.20]晚霞\n[00:05.00]Hello\n[00:10.00]风"));
        assertTrue(l.translated());
        assertNull("说明行不配译文", l.lines().get(0).translation());
        assertEquals("晚霞", l.lines().get(1).translation());
        assertNull("和原文一样就不重复显示", l.lines().get(2).translation());
        assertNull(l.lines().get(3).translation());
    }

    @Test
    public void eachWordEndsWhereTheNextBegins() {
        assertEquals("8000-8120晚|8120-9500风|", TtmlTest.words(lines("[00:08.00]晚<00:08.12>风<00:09.50>").get(0)));
    }

    private static List<Line> lead(String lrc) { return Lyrics.parse(lrc).leadOnly(); }
    private static List<String> texts(List<Line> lines) { return lines.stream().map(Line::text).toList(); }

    @Test
    public void vocalsInBracketsAreTakenOut() {
        assertEquals(List.of("晚风吹过操场", "we follow the river", "stay with me, tonight", "hold on", "回头，星星亮了"),
                texts(lead("""
                        [00:01.00]晚风（晚风）吹过操场
                        [00:02.00]we follow the river (oh-oh-oh)
                        [00:03.00]stay (stay) with me (me), tonight
                        [00:04.00](Hey) hold on (hold (on)) !?
                        [00:05.00]（嘿），回头，星星亮了""")).stream().map(s -> s.replace(" !?", "").replace("!?", "")).toList());
        assertEquals("没有括号时原样留着", lines("[00:01.00]晚风\n[00:02.00]来过 :)"), lead("[00:01.00]晚风\n[00:02.00]来过 :)"));
    }

    @Test
    public void wordTimesFollowTheTextThatIsLeft() {
        var l = lead("[00:10.00]<00:10.00>we <00:10.40>go <00:10.80>(oh <00:11.20>oh) <00:11.60>home<00:12.00> (home)<00:13.00>\n[00:20.00]").get(0);
        assertEquals("we go home", l.text());
        assertEquals("10000we |10400go|11600home|", words(l));
        assertEquals("伴唱不再算进唱完的时刻", 12_000, l.sungMs());
    }

    @Test
    public void wholeLinesInBracketsLeaveTheLineBefore() {
        var l = lead("[00:10.00]晚风把操场吹成了海\n[00:14.00](la la la)\n[00:17.00]（啦啦啦）\n[00:19.00]树影爬上台阶\n[00:23.00]");
        assertEquals(List.of("晚风把操场吹成了海", "树影爬上台阶"), texts(l));
        assertEquals("留到伴唱结束", 19_000, l.get(0).endMs());
        assertTrue("开头的伴唱句没有前一句可留", texts(lead("[00:01.00](ooh)\n[00:04.00]晚风")).equals(List.of("晚风")));
    }

    @Test
    public void bracketsMaySpanLinesButNotSwallowTheSong() {
        assertEquals(List.of("晚风", "树影"), texts(lead("[00:01.00]晚风 (oh my\n[00:02.00]my my\n[00:03.00]love)\n[00:04.00]树影")));
        assertEquals("漏写右括号时只少这一句的后半", List.of("晚风", "树影", "台阶", "操场"), texts(lead("[00:01.00]晚风 (oh my\n[00:02.00]树影\n[00:03.00]台阶\n[00:04.00]操场")));
        assertEquals("说明行不动", List.of("词：某某（某社）", "晚风"), texts(lead("[00:00.00]词：某某（某社）\n[00:01.00]晚风（晚风）")));
    }

    @Test
    public void translationsLoseTheSameVocals() {
        var l = lead("[00:01.00]we go home (go home)\n[00:01.00]我们回家（回家）\n[00:05.00]stay\n[00:05.00](stay)\n[00:09.00]stay\n[00:09.00]（留下）\n[00:12.00]");
        assertEquals(List.of("we go home", "stay", "stay"), texts(l));
        assertEquals("我们回家", l.get(0).translation());
        assertNull("同一种文字、整句在括号里的第二行是和声", l.get(1).translation());
    }
}
