package dev.skychorus.client.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 假的时间，假的播放器。now 从零数起，系统时间比它大 WALL。 */
public class MediaClockTest {
    private static final long WALL = 1_700_000_000_000L;
    private final MediaClock clock = new MediaClock();

    private static MediaState state(String title, boolean playing, double position, double duration, long updated) {
        return new MediaState("x.exe", true, playing, title, "甲", "", position, duration, updated, 1);
    }

    private void feed(MediaState s, double now) { clock.feed(s, WALL + (long)now, now); }

    @Test
    public void runsOnItsOwnBetweenReports() {
        // 十秒前报告放到第 5 秒，此后再没说过话。
        var s = state("晚风", true, 5_000, 200_000, WALL - 10_000);
        feed(s, 0);
        assertEquals("报告是十秒前的，要补上", 15_000, clock.at(0), 1);
        for (int t = 250; t <= 60_000; t += 250) feed(s, t);
        assertEquals(75_000, clock.at(60_000), 1);
        assertFalse(clock.guessed());
        assertEquals("放到头就停住", 200_000, clock.at(900_000), 1);
    }

    @Test
    public void wholeSecondsDoNotJitter() {
        // 只报整秒，每半秒多报一次，总是往小了报。
        double before = 0, worst = 0;
        for (int t = 0; t <= 60_000; t += 250) {
            int told = t / 1_000 * 1_000;
            feed(state("晚风", true, 10_000 + told, 200_000, WALL + t), t);
            double at = clock.at(t);
            assertTrue("从不倒退", at >= before);
            assertTrue("一步也不突然跳出去", t == 0 || at - before < 600);
            if (t > 10_000) worst = Math.max(worst, Math.abs(at - 10_000 - t));
            before = at;
        }
        assertTrue("误差 " + worst, worst < 60);
    }

    @Test
    public void seeksAndPausesFollowAtOnce() {
        feed(state("晚风", true, 5_000, 200_000, WALL), 0);
        feed(state("晚风", true, 90_000, 200_000, WALL + 1_000), 1_000);
        assertEquals("拖动过就直接跳", 90_000, clock.at(1_000), 1);
        feed(state("晚风", false, 95_000, 200_000, WALL + 6_000), 6_000);
        assertEquals(95_000, clock.at(20_000), 1);
        // 有的播放器继续时不更新进度，从停住的地方接着走。
        feed(state("晚风", true, 95_000, 200_000, WALL + 6_000), 20_000);
        assertEquals(96_000, clock.at(21_000), 1);
        // 过了一会儿才报，也不能被暂停以前的旧账带偏。
        feed(state("晚风", true, 100_000, 200_000, WALL + 25_000), 25_000);
        assertEquals(100_000, clock.at(25_000), 5);
        feed(state("晚风", true, 110_000, 200_000, WALL + 35_000), 35_000);
        assertEquals(110_000, clock.at(35_000), 5);
    }

    @Test
    public void playersWithoutAClockAreCountedFromTheChange() {
        feed(state("旧歌", true, 0, 0, 0), 0);
        assertTrue("中途才跟上，不知道放到哪里", clock.lost());
        feed(state("晚风", true, 0, 0, 0), 250);
        assertTrue(clock.guessed());
        assertFalse("亲眼看到它开始", clock.lost());
        assertEquals("切歌发生在两次读数之间", 125, clock.at(250), 1);
        feed(state("晚风", true, 0, 0, 0), 10_250);
        feed(state("晚风", false, 0, 0, 0), 10_250);
        feed(state("晚风", false, 0, 0, 0), 60_000);
        assertEquals("暂停时停住", 10_125, clock.at(60_000), 1);
        feed(state("晚风", true, 0, 0, 0), 60_000);
        clock.set(30_000, 61_000);
        assertEquals("玩家说现在放到第 30 秒", 31_000, clock.at(62_000), 1);
        clock.length(40_000);
        feed(state("晚风", true, 0, 0, 0), 73_000);
        assertEquals("循环播放时从头再来", 2_000, clock.at(73_000), 1);
    }

    @Test
    public void aStaleTimelineIsNotTrusted() {
        feed(state("旧歌", true, 180_000, 200_000, WALL), 0);
        // 歌名先换了，进度还是上一首的。
        feed(state("晚风", true, 180_000, 200_000, WALL), 250);
        assertTrue("不会跳到新歌的第三分钟，实际 " + clock.at(500), clock.at(500) < 1_000);
        feed(state("晚风", true, 100, 240_000, WALL + 600), 700);
        assertEquals(200, clock.at(700), 1);
        assertFalse(clock.guessed());
        assertEquals(240_000, clock.duration(), 0);
    }

    @Test
    public void strangeClocksAreForgiven() {
        // 报告时刻从不更新，只有进度在变。
        for (int t = 0; t <= 20_000; t += 500) feed(state("晚风", true, 1_000 + t, 200_000, WALL - 3_600_000), t);
        assertEquals(21_000, clock.at(20_000), 60);
        // 报了全长，却从来不报进度。
        var other = new MediaClock();
        other.feed(state("晚风", true, 0, 200_000, 0), WALL, 0);
        assertTrue(other.lost());
        // 倍速。
        other.feed(new MediaState("x.exe", true, true, "快", "", "", 10_000, 200_000, WALL + 1_000, 2), WALL + 1_000, 1_000);
        assertEquals(20_000, other.at(6_000), 1);
    }
}
