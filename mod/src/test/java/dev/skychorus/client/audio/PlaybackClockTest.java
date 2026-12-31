package dev.skychorus.client.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlaybackClockTest {
    private static final long MS = 1_000_000;

    @Test
    public void steppedHardwareReadingsBecomeSmooth() {
        var clock = new PlaybackClock();
        clock.set(0, 0, true);
        double last = 0, worst = 0;
        for (int t = 5; t <= 10_000; t += 5) {
            // 声卡每 10 毫秒才前进一格，另有 40 毫秒的输出延迟。
            clock.measure(Math.max(0, t / 10 * 10 - 40), t * MS);
            double now = clock.at((t + 2) * MS);
            assertTrue("画面时钟不能倒退", now >= last);
            if (t > 1000) worst = Math.max(worst, Math.abs(now - (t + 2 - 45)));
            last = now;
        }
        assertTrue("稳定后的误差 " + worst, worst < 6);
    }

    @Test
    public void largeJumpsAreFollowedAtOnce() {
        var clock = new PlaybackClock();
        clock.set(1_000, 0, true);
        clock.measure(9_000, 5 * MS);
        assertEquals(9_000, clock.at(5 * MS), 1e-6);
    }

    @Test
    public void pausedClockStandsStill() {
        var clock = new PlaybackClock();
        clock.set(1_234, 0, false);
        clock.measure(9_000, 50 * MS);
        assertEquals("暂停时不接受测量", 1_234, clock.at(500 * MS), 0);
    }

    @Test
    public void directMixDuplicatesMono() {
        float[] out = new float[4];
        MixStage.DIRECT.mix(new float[] {0.1f, 0.2f, 0.3f}, 1, out, 2, 0);
        assertArrayEquals(new float[] {0.1f, 0.1f, 0.2f, 0.2f}, out, 0);
        MixStage.DIRECT.mix(new float[] {0.5f, -0.5f, 9, 9}, 2, out, 1, 0);
        assertArrayEquals(new float[] {0.5f, -0.5f, 0.2f, 0.2f}, out, 0);
    }
}
