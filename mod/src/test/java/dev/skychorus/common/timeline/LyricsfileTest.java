package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LyricsfileTest {
    private static final String FILE = """
            version: '1.0'
            metadata:
              title: "晚风"
              duration_ms: 60000
              offset_ms: 0
            lines:
              - text: "The evening: bell"
                start_ms: 1000
                end_ms: 3000
                words:
                  - text: "The "
                    start_ms: 1000
                    end_ms: 1200
                  - text: 'evening: '
                    start_ms: 1300
                  - text: bell
                    start_ms: 2000
              - text: It's \\ plain
                start_ms: 5000
              - text: "\\u6d77\\"边\\""
                start_ms: 9000
                end_ms: 10000
            plain: |
              lines:
              - text: 不该读到这里
                start_ms: 1
            """;

    @Test
    public void wordsLinesAndEscapes() {
        Lyrics l = Lyrics.read(FILE);
        assertEquals(3, l.lines().size());
        assertEquals("The evening: bell", l.lines().get(0).text());
        assertEquals("没写结束的字唱到下一个字，末字唱到句尾", "1000-1200The |1300-2000evening: |2000-3000bell|",
                TtmlTest.words(l.lines().get(0)));
        assertEquals("It's \\ plain", l.lines().get(1).text());
        assertEquals("海\"边\"", l.lines().get(2).text());
        assertTrue(l.worded());
    }

    @Test
    public void offsetAndListsWithoutIndent() {
        Lyrics l = Lyrics.read("version: \"1.0\"\nmetadata:\n  offset_ms: 500\nlines:\n- text: 晚风\n  start_ms: 1000\n- text: 海\n  start_ms: 4000\n");
        assertEquals(2, l.lines().size());
        assertEquals(500, l.lines().get(0).startMs());
    }

    @Test
    public void ordinaryLrcIsNotMistaken() {
        assertEquals("version: 1.0 lines:", Lyrics.read("[00:01.00]version: 1.0 lines:").lines().get(0).text());
    }
}
