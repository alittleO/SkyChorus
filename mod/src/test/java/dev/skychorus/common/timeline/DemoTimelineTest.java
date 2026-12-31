package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.timeline.DemoTimeline.Demo;
import org.junit.Test;

public class DemoTimelineTest {
    private static final int PERIOD = DemoTimeline.PERIOD, HOLD = PERIOD - DemoTimeline.TRANSITION;

    @Test
    public void staticLineNeverMoves() {
        for (long t : new long[] {-50, 0, HOLD + 100, PERIOD, 3_600_000}) {
            var frame = DemoTimeline.at(Demo.STATIC, t);
            assertEquals(0, frame.line());
            assertEquals(0, frame.shift(), 0);
            assertEquals(0, frame.pulse(), 0);
        }
    }

    @Test
    public void lineChangesInsideTheLastTwoHundredMillis() {
        assertEquals(0, DemoTimeline.at(Demo.CYCLE, HOLD).shift(), 0);
        assertEquals(0.5, DemoTimeline.at(Demo.CYCLE, HOLD + 100).shift(), 1e-4);
        assertTrue(DemoTimeline.at(Demo.CYCLE, PERIOD - 1).shift() > 0.999f);
        var next = DemoTimeline.at(Demo.CYCLE, PERIOD);
        assertEquals(1, next.line());
        assertEquals(0, next.shift(), 0);
    }

    @Test
    public void cycleReturnsToTheFirstLine() {
        long round = (long)PERIOD * DemoTimeline.count();
        assertEquals(DemoTimeline.count() - 1, DemoTimeline.at(Demo.CYCLE, round - 1).line());
        assertEquals(0, DemoTimeline.at(Demo.CYCLE, round).line());
        assertEquals(DemoTimeline.line(0), DemoTimeline.line(DemoTimeline.count()));
    }

    @Test
    public void accentRisesOnceAndEndsAfterTwoSeconds() {
        assertEquals(0, DemoTimeline.at(Demo.BLOOM, 0).pulse(), 0);
        assertEquals(1, DemoTimeline.at(Demo.BLOOM, 130).pulse(), 1e-6);
        float last = 1;
        for (int t = 130; t <= 2000; t += 10) {
            float now = DemoTimeline.at(Demo.BLOOM, t).pulse();
            assertTrue("回落中途不应再次变亮", now <= last);
            last = now;
        }
        assertEquals(0, last, 1e-6);
        assertEquals(0, DemoTimeline.at(Demo.BLOOM, 60_000).pulse(), 0);
    }
}
