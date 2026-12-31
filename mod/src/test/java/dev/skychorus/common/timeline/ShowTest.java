package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.timeline.Show.Kind;
import org.junit.Test;

public class ShowTest {
    /** 文件布局文档里的示例。 */
    private static final String SAMPLE = """
            { "version": 1, "events": [
              { "atMs": 31000, "type": "starDim", "durationMs": 1000, "strength": 0.15 },
              { "atMs": 32000, "type": "starBloom", "durationMs": 2000, "strength": 0.55 }
            ] }""";

    private static Show events(String body) { return Show.parse("{\"version\":1,\"events\":[" + body + "]}"); }

    @Test
    public void documentedSampleDimsThenBlooms() {
        Show show = Show.parse(SAMPLE);
        assertEquals(0, show.level(Kind.DIM, 30_999), 0);
        assertEquals("收到指定程度并保持", 0.15f, show.level(Kind.DIM, 31_900), 1e-6);
        assertEquals("重音到来时放开", 0, show.level(Kind.DIM, 32_250), 1e-6);
        assertEquals(0, show.level(Kind.BLOOM, 32_000), 0);
        assertEquals(0.55f, show.level(Kind.BLOOM, 32_130), 1e-6);
        float half = show.level(Kind.BLOOM, 33_000);
        assertTrue("中途加入只看到回落的后半段", half > 0 && half < 0.55f);
        assertEquals(0, show.level(Kind.BLOOM, 34_000), 0);
    }

    @Test
    public void shortAccentsStillPeak() {
        Show show = events("{\"atMs\":100,\"type\":\"starBloom\",\"durationMs\":100,\"strength\":1}");
        float peak = 0;
        for (int t = 100; t < 200; t++) peak = Math.max(peak, show.level(Kind.BLOOM, t));
        assertEquals(1, peak, 1e-6);
    }

    @Test
    public void overlappingMarksTakeTheStronger() {
        Show show = events("{\"atMs\":0,\"type\":\"starBloom\",\"strength\":0.3},{\"atMs\":0,\"type\":\"starBloom\",\"strength\":0.8}");
        assertEquals(0.8f, show.level(Kind.BLOOM, 130), 1e-6);
    }

    @Test
    public void badMarksAreSkippedWithANote() {
        Show show = events("""
                {"atMs":1,"type":"fireworks"}, {"type":"starDim"}, {"atMs":-5,"type":"starDim"}, 7,
                {"atMs":"x","type":"starDim"}, {"atMs":5,"type":"starDim","strength":"strong"},
                {"atMs":9000,"type":"starBloom"}, {"atMs":10,"type":"starBloom","durationMs":999999,"strength":7}""");
        assertEquals("留下可用的，并按时间排序", 2, show.events().size());
        assertEquals(10, show.events().get(0).atMs());
        assertEquals("超出范围的收进边界", 60_000, show.events().get(0).durationMs());
        assertEquals(1, show.events().get(0).strength(), 0);
        assertEquals("没写就用默认值", 2_000, show.events().get(1).durationMs());
        assertEquals(7, show.notes().size());
    }

    @Test
    public void wholeFileProblemsAreReported() {
        for (String bad : new String[] {"", "[]", "{", "hello", "{\"version\":2,\"events\":[]}",
            "{\"version\":\"1\"}", "{\"events\":{}}"}) {
            assertThrows(bad, IllegalArgumentException.class, () -> Show.parse(bad));
        }
        assertSame(Show.NONE, Show.parse("{\"version\":1}"));
        assertTrue(Show.parse("{\"events\":[]}").events().isEmpty());
    }

    @Test
    public void draftCanBeReadBack() {
        Show show = Show.parse(SAMPLE);
        assertEquals(show.events(), Show.parse(show.toJson()).events());
        assertTrue(Show.parse(Show.NONE.toJson()).events().isEmpty());
    }
}
