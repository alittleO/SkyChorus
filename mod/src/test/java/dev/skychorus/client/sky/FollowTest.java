package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FollowTest {
    private static final float HOME = 170, UP = 12;

    private long now = 1;

    /** 按帧率走一段时间，途中检查没有突跳，也不会冲过头。 */
    private void run(Follow f, float eyeYaw, float eyeUp, float pace, double seconds, int fps) {
        float before = f.yaw(), side = Math.signum(Follow.turn(eyeYaw - before));
        for (int i = 0; i < seconds * fps; i++) {
            now += 1_000_000_000L / fps;
            f.step(HOME, UP, eyeYaw, eyeUp, pace, 1, now);
            assertTrue("一帧里不跳 " + Follow.turn(f.yaw() - before), Math.abs(Follow.turn(f.yaw() - before)) < 600f / fps);
            if (pace > 0) assertTrue("不冲过头", side * Follow.turn(eyeYaw - f.yaw()) > -0.5f);
            before = f.yaw();
        }
    }

    private Follow start() {
        var f = new Follow();
        f.step(HOME, UP, HOME, 0, 0.5f, 1, now);
        assertEquals("一开始就在锁定的方位", HOME, f.yaw(), 0);
        assertEquals(UP, f.elevation(), 0);
        return f;
    }

    @Test
    public void smallGlancesLeaveTheWordsInPlace() {
        var f = start();
        run(f, HOME + 12, 5, 1, 5, 60);
        assertEquals(HOME, f.yaw(), 0);
        run(f, HOME - 14, -30, 1, 5, 60);
        assertEquals(HOME, f.yaw(), 0);
        assertEquals("低头看地时不跟着往下掉", UP, f.elevation(), 0);
    }

    @Test
    public void wordsGlideOverWhenTurnedAway() {
        for (int fps : new int[] {20, 60, 240}) {
            var f = start();
            // 从 170 度转到 -110 度，走近的那一边。
            run(f, -110, 0, 0.5f, 0.1, fps);
            float early = Follow.turn(f.yaw() - HOME);
            assertTrue("起步平缓 " + early, early > 0 && early < 4);
            run(f, -110, 0, 0.5f, 6, fps);
            assertTrue("滑到了面前 " + f.yaw(), Math.abs(Follow.turn(f.yaw() + 110)) < 2.5f);
            assertEquals("高度不变", UP, f.elevation(), 0.01);
        }
    }

    @Test
    public void paceDecidesHowFast() {
        float[] done = new float[3];
        for (int i = 0; i < 3; i++) {
            var f = start();
            run(f, HOME + 90, 0, new float[] {0.05f, 0.5f, 1}[i], 0.8, 60);
            done[i] = Follow.turn(f.yaw() - HOME);
        }
        assertTrue(done[0] + " " + done[1] + " " + done[2], done[0] > 2 && done[1] > 1.8f * done[0] && done[2] > 1.3f * done[1] && done[2] < 91);
    }

    @Test
    public void lookingUpLiftsTheWordsAndOffBringsThemHome() {
        var f = start();
        run(f, HOME, 70, 0.6f, 6, 60);
        assertEquals("仰头时升到面前", 70, f.elevation(), 2.5);
        run(f, HOME, 0, 0.6f, 6, 60);
        assertEquals("平视时落回原来的高度", UP, f.elevation(), 2.5);
        run(f, HOME + 120, 0, 0.6f, 6, 60);
        run(f, HOME + 120, 0, 0, 6, 60);
        assertEquals("关掉以后滑回锁定的方位", 0, Follow.turn(f.yaw() - HOME), 1.6);
        f.step(20, 30, HOME, 0, 0.6f, 1, now += 16_000_000);
        assertEquals("重新锁定时立刻到位", 20, f.yaw(), 0);
        assertEquals(30, f.elevation(), 0);
    }

    @Test
    public void changingTheHeightOnlyMovesTheWordsUpAndDown() {
        var f = start();
        f.step(HOME, 40, HOME, 0, 0, 1, now += 16_000_000);
        assertEquals("不跟随时立刻到位", 40, f.elevation(), 0);
        f.step(HOME, UP, HOME, 0, 0, 1, now += 16_000_000);
        run(f, HOME + 120, 0, 0.6f, 6, 60);
        float yaw = f.yaw();
        f.step(HOME, UP + 20, HOME + 120, 0, 0.6f, 1, now += 16_000_000);
        assertEquals("已经滑到面前的，调高度时不会跳回原来的方位", yaw, f.yaw(), 0.5);
        assertEquals(UP + 20, f.elevation(), 0.5);
        f.step(HOME, 80, HOME + 120, 0, 0.6f, 1, now += 16_000_000);
        assertTrue(f.elevation() <= SkyLayout.MAX_ELEVATION);
    }

    /** 四面都有歌词时，转身只需最近的那一份挪过来一点。 */
    @Test
    public void nearestCopyComesOver() {
        var f = start();
        for (int i = 0; i < 600; i++) f.step(HOME, UP, HOME + 95, 0, 1, 4, now += 16_000_000);
        assertEquals("背后本来就有一份，不用动", HOME, f.yaw(), 0);
        for (int i = 0; i < 600; i++) f.step(HOME, UP, HOME + 125, 0, 1, 4, now += 16_000_000);
        assertEquals(35, Follow.turn(f.yaw() - HOME), Follow.ARRIVE);
        for (int i = 0; i < 600; i++) f.step(HOME, UP, HOME + 125, 0, 1, 2, now += 16_000_000);
        assertEquals("改成前后两份，仍然滑到面前", 0, nearest(HOME + 125 - f.yaw(), 180), Follow.ARRIVE);
    }

    private static double nearest(double degrees, double apart) { return degrees - apart * Math.round(degrees / apart); }
}
