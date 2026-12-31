package dev.skychorus.client.play;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.config.Config.Words;
import dev.skychorus.client.lyrics.LrcLib;
import dev.skychorus.client.lyrics.LyricMatch;
import dev.skychorus.client.lyrics.LyricProvider;
import dev.skychorus.client.lyrics.LyricQuery;
import dev.skychorus.client.lyrics.NetEaseLyrics;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** 两家歌词源怎么轮流问、怎么挑。 */
public class LyricistTest {
    private static final LyricQuery CHINESE = new LyricQuery("晚风", "甲", "海边", 200), ENGLISH = new LyricQuery("Evening Wind", "A", "Sea", 200);

    private static final class Fake implements LyricProvider {
        final String name;
        final List<LyricMatch> has = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        boolean broken;

        Fake(String name) { this.name = name; }

        /** text 为 null 时表示登记了却没有原文。 */
        Fake with(long id, String title, String artist, double seconds, boolean worded, String text) {
            has.add(new LyricMatch(name, id, title, artist, "", seconds, worded, false, text == null ? null : "@" + text));
            return this;
        }

        @Override public String name() { return name; }

        @Override
        public List<LyricMatch> find(LyricQuery q) throws IOException {
            asked.add(q.title());
            if (broken) throw new IOException("连不上");
            return has.stream().map(m -> new LyricMatch(name, m.id(), m.title(), m.artist(), "", m.seconds(), m.worded(), false, null)).toList();
        }

        @Override
        public LyricMatch complete(LyricMatch m) {
            asked.add("#" + m.id());
            return has.stream().filter(x -> x.id() == m.id()).map(x -> x.text() == null ? m : new LyricMatch(name, x.id(), x.title(), x.artist(), "", x.seconds(), x.worded(), false, x.text().substring(1))).findFirst().orElse(m);
        }
    }

    private final Fake netease = new Fake(NetEaseLyrics.NAME), lrclib = new Fake(LrcLib.NAME);
    private final List<LyricProvider> both = List.of(netease, lrclib);

    private static String best(Lyricist.Result r) { return r.best() == null ? null : r.best().source() + " " + r.best().text(); }

    @Test
    public void chineseSongsAskNetEaseFirst() throws Exception {
        netease.with(1, "晚风", "甲", 200, false, "网易的词");
        lrclib.with(2, "晚风", "甲", 200, true, "库里的词").with(3, "Evening Wind", "A", 200, false, "english");
        assertEquals("网易云音乐 网易的词", best(Lyricist.look(both, Words.AUTO, CHINESE, false)));
        assertTrue("第一家有了就不再问第二家", lrclib.asked.isEmpty());
        netease.asked.clear();
        assertEquals("LRCLIB english", best(Lyricist.look(both, Words.AUTO, ENGLISH, false)));
        assertTrue(netease.asked.isEmpty());
        assertEquals("只问指定的那一家", "LRCLIB 库里的词", best(Lyricist.look(both, Words.LRCLIB, CHINESE, false)));
        assertTrue(netease.asked.isEmpty());
        assertEquals("亲自要找时两家都问，挑更好的", "LRCLIB 库里的词", best(Lyricist.look(both, Words.AUTO, CHINESE, true)));
    }

    @Test
    public void oneBrokenSourceIsNotTheEnd() throws Exception {
        netease.broken = true;
        lrclib.with(2, "晚风", "甲", 200, false, "库里的词");
        assertEquals("LRCLIB 库里的词", best(Lyricist.look(both, Words.AUTO, CHINESE, false)));
        lrclib.broken = true;
        assertEquals("连不上", assertThrows(IOException.class, () -> Lyricist.look(both, Words.AUTO, CHINESE, false)).getMessage());
    }

    @Test
    public void emptyEntriesAreSkipped() throws Exception {
        netease.with(1, "晚风", "甲", 200, false, null).with(2, "晚风", "甲", 200.5, false, "第二份有词").with(3, "晚风 (Live)", "甲", 260, false, "现场版");
        var result = Lyricist.look(both, Words.NETEASE, CHINESE, false);
        assertEquals("网易云音乐 第二份有词", best(result));
        assertEquals("时长对不上的只列为候选", 3, result.all().size());
        assertTrue("也不去取它的原文", !netease.asked.contains("#3"));
        assertNull(best(Lyricist.look(both, Words.NETEASE, new LyricQuery("别的歌", "甲", "x", 100), false)));
    }

    @Test
    public void videoTitlesAreTakenApart() throws Exception {
        netease.with(1, "晚风", "测试乐队", 200, false, "词");
        var video = new LyricQuery("【官方MV】测试乐队 - 晚风", "某个频道", "", 200);
        assertEquals("网易云音乐 词", best(Lyricist.look(both, Words.AUTO, video, false)));
    }
}
