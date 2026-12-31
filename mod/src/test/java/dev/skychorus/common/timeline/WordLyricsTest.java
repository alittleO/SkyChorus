package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WordLyricsTest {
    private static final String YRC = "{\"t\":0,\"c\":[{\"tx\":\"作词: \"}]}\n[1000,1500](1000,500,0)风(1500,1000,0)停了\n[4000,900](4000,300,0)One (4300,600,0)night\n";

    @Test
    public void wordsKeepTheirTimes() {
        Lyrics lyrics = Lyrics.parse(WordLyrics.yrc(YRC));
        assertTrue(lyrics.worded());
        assertEquals(2, lyrics.lines().size());
        var first = lyrics.lines().getFirst();
        assertEquals("风停了", first.text());
        assertEquals(1000, first.startMs());
        assertEquals(1500, first.words().get(1).startMs());
        assertEquals(2500, first.words().getLast().endMs());
        assertEquals("One night", lyrics.lines().get(1).text());
        assertEquals("", WordLyrics.yrc("[00:01.00]普通歌词"));
        assertEquals("", WordLyrics.yrc(""));
    }

    @Test
    public void translationsJoinByTime() {
        String joined = WordLyrics.join(WordLyrics.yrc(YRC), "[00:01.00]//\n[00:04.00]某个夜晚\n");
        Lyrics lyrics = Lyrics.parse(joined);
        assertEquals(2, lyrics.lines().size());
        assertNull("两条斜线是没有译文", lyrics.lines().getFirst().translation());
        assertEquals("某个夜晚", lyrics.lines().get(1).translation());
        assertTrue("并进译文以后仍是逐字", lyrics.worded());
        assertEquals(4300, lyrics.lines().get(1).words().get(1).startMs());
        String plain = "[00:01.00]一\n[00:02.00]\n[00:09.00]二\n";
        assertEquals("没有译文时一个字都不动", plain, WordLyrics.join(plain, ""));
        Lyrics both = Lyrics.parse(WordLyrics.join(plain, "[00:09.00]two\n"));
        assertFalse(both.worded());
        assertEquals("间奏还空着", 2000, both.lines().getFirst().endMs());
    }
}
