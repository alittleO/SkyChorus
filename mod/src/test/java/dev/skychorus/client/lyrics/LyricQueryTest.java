package dev.skychorus.client.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.song.Tags;
import java.util.List;
import org.junit.Test;

public class LyricQueryTest {
    private static LyricMatch match(String title, String artist, double seconds, boolean worded) {
        return new LyricMatch("t", 1, title, artist, "", seconds, worded, false, "");
    }

    @Test
    public void tagsFirstThenTheFileName() {
        assertEquals(new LyricQuery("晚风", "某人", "专辑", 200), LyricQuery.of(new Tags("晚风", "某人", "专辑", null, null), "别的 - 名字", 200_000));
        assertEquals(new LyricQuery("晚风", "某人", "", 200), LyricQuery.of(Tags.NONE, "晚风 - 某人_MP3", 200_000));
        assertEquals(new LyricQuery("晚风", "", "", 200), LyricQuery.of(Tags.NONE, "晚风", 200_000));
    }

    @Test
    public void versionNotesAreStripped() {
        assertEquals("secret base", LyricQuery.clean("secret base (10 years after Ver.)"));
        assertEquals("Hands", LyricQuery.clean("Hands (Explicit)"));
        assertEquals("告白の夜", LyricQuery.clean("告白の夜 (LIVE!! 某处) [2020]"));
        assertEquals("晚风", LyricQuery.clean("晚风（现场版）_MP3"));
        assertEquals("Olive", LyricQuery.clean("Olive"));
        assertEquals("(Untitled)", LyricQuery.clean("(Untitled)"));
        assertEquals("原样在前", List.of("Hands (Explicit)", "Hands"), new LyricQuery("Hands (Explicit)", "", "", 1).titles());
    }

    @Test
    public void messyTitlesAreReadInSeveralWays() {
        var plain = new LyricQuery("晚风 - Live", "甲", "海边", 200);
        assertEquals("写了专辑的不用猜", List.of(plain), plain.guesses());
        assertEquals(List.of("晚风|甲"), names(new LyricQuery("晚风", "甲", "", 0)));
        assertEquals(List.of("【官方MV】测试乐队 - 晚风|频道", "测试乐队|晚风", "晚风|测试乐队"), names(new LyricQuery("【官方MV】测试乐队 - 晚风", "频道", "", 0)));
        assertEquals(List.of("测试乐队《晚风》完整版|某人", "晚风|测试乐队", "晚风|某人"), names(new LyricQuery("测试乐队《晚风》完整版", "某人", "", 0)));
        assertEquals("自动生成的频道名去掉后缀", List.of("Evening Wind|The Testers - Topic", "Evening Wind|The Testers"), names(new LyricQuery("Evening Wind", "The Testers - Topic", "", 0)));
        assertTrue(new LyricQuery("晚风", "", "", 0).chinese());
        assertFalse(new LyricQuery("Evening Wind", "The Testers", "", 0).chinese());
    }

    private static List<String> names(LyricQuery q) { return q.guesses().stream().map(g -> g.title() + "|" + g.artist()).toList(); }

    @Test
    public void withoutALengthBothNamesMustAgree() {
        var q = new LyricQuery("晚风", "甲", "", 0);
        assertTrue(q.accepts(match("晚风", "甲/乙", 200, false)));
        assertFalse("只有歌名相同不够", q.accepts(match("晚风", "丙丁", 200, false)));
        assertFalse(q.accepts(match("晚风起时", "甲", 200, false)));
        assertTrue(q.same("晚风 (Live)", "甲"));
        assertTrue("有一边没写歌手", q.same("晚风", ""));
        assertFalse(q.same("晚风", "丙丁"));
    }

    /** 没有会员时播放器只放一分钟，也只报一分钟。 */
    @Test
    public void aOneMinuteSampleIsRecognised() {
        var q = new LyricQuery("晚风", "甲", "海边", 60);
        assertTrue(q.sampled());
        assertFalse(q.accepts(match("晚风", "甲", 228, false)));
        assertTrue("改看歌名和歌手", q.untimed().accepts(match("晚风", "甲", 228, false)));
        assertFalse(q.untimed().accepts(match("晚风", "丙丁", 228, false)));
        assertTrue("原版排在现场版前面", q.untimed().score(match("晚风", "甲", 228, false)) > q.untimed().score(match("晚风 (Live)", "甲", 240, false)));
        for (double s : new double[] {0, 30, 45, 63, 200}) assertFalse(new LyricQuery("晚风", "甲", "", s).sampled());
    }

    @Test
    public void onlyTheSameRecordingIsAccepted() {
        var q = new LyricQuery("晚风 (Live)", "甲/乙", "", 200);
        assertTrue(q.accepts(match("晚风", "乙", 201.9, false)));
        assertFalse("时长差两秒以上多半是别的版本", q.accepts(match("晚风", "乙", 203, false)));
        assertFalse(q.accepts(match("晨光", "乙", 200, false)));
        assertFalse("歌手对不上，时长又不够准", q.accepts(match("晚风", "丙丁", 201.5, false)));
        assertTrue("歌手名是另一种语言写的", q.accepts(match("晚风", "Somebody", 200.5, false)));
        assertTrue("同样对得上时逐字的优先", q.score(match("晚风", "甲", 200, true)) > q.score(match("晚风", "甲", 200, false)));
        assertTrue("时长近的优先", q.score(match("晚风", "甲", 200, false)) > q.score(match("晚风", "甲", 206, false)));
        assertEquals("不计大小写、全半角和标点", 1, LyricQuery.likeness("Don’t Stop!", "ｄｏｎ't stop"), 0);
    }
}
