package dev.skychorus.common.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/** 模拟两台机器和中间的网络。真正的差值自己定，看估算差多少。 */
public class TimeSyncTest {
    private static final double MS = 1e6;
    private final TimeSync sync = new TimeSync();
    private final Random random = new Random(7);

    /** 世界时钟与本机时钟差 offset 毫秒，另有百万分之 ppm 的快慢之差。 */
    private record World(double offset, double ppm) {
        double at(double local) { return offset + local * (1 + ppm / 1e6); }
    }

    /** 问一次。去程和回程各要多久由调用方定。 @return 收到回答的本机时刻 */
    private double ask(World world, double sent, double go, double back) {
        double received = sent + go + back;
        sync.add((long)(sent * MS), (long)(received * MS), world.at(sent + go));
        return received;
    }

    private double error(World world, double local) { return sync.at((long)(local * MS)) - world.at(local); }

    @Test
    public void slowAnswersAreNotTrusted() {
        var world = new World(-123_456, 0);
        double t = 1_000;
        assertFalse(sync.ready());
        for (int i = 0; i < 8; i++) {
            // 平时来回各 20 毫秒，每隔一次遇上拥塞，回程多出一大截。
            t = ask(world, t, 20 + random.nextDouble(), 20 + random.nextDouble() + (i % 2 == 0 ? 80 + random.nextInt(300) : 0)) + 60;
        }
        assertTrue(sync.ready());
        assertEquals("拥塞的样本不影响结果", 0, error(world, t), 1.5);
        assertEquals(41, sync.rtt(), 2);
    }

    @Test
    public void driftIsFollowedWithoutGoingBack() {
        // 石英钟之间常有几十 ppm 的快慢，一小时能差出两百多毫秒。
        var world = new World(5_000, 60);
        double t = 0;
        for (int i = 0; i < 8; i++) t = ask(world, t, 15, 15) + 70;
        double worst = 0, last = sync.at((long)(t * MS));
        for (double end = t + 3_600_000; t < end; ) {
            double heard = ask(world, t, 15 + random.nextDouble() * 4, 15 + random.nextDouble() * 4);
            for (double at = heard; at < t + 5_000; at += 50) {
                double now = sync.at((long)(at * MS));
                assertTrue("时间一直往前", now > last);
                last = now;
                worst = Math.max(worst, Math.abs(error(world, at)));
            }
            t += 5_000;
        }
        assertTrue("一小时里最多差 " + worst, worst < 6);
    }

    @Test
    public void aRealStepIsConfirmedFirst() {
        var world = new World(0, 0);
        double t = 0;
        for (int i = 0; i < 16; i++) t = ask(world, t, 10, 10) + 100;
        ask(new World(900, 0), t, 10, 10);
        assertEquals("一次离谱的回答不算数", 0, error(world, t + 30), 2);

        // 笔记本睡醒，单调时钟停过，差值真的变了。旧样本过期后跟过去。
        var woken = new World(40_000, 0);
        t += 80_000;
        for (int i = 0; i < 12; i++) t = ask(woken, t, 10, 10) + 5_000;
        assertEquals(0, error(woken, t), 2);
    }

    @Test
    public void nonsenseIsIgnored() {
        assertTrue(Double.isNaN(sync.at(0)));
        sync.add(1_000, 500, 5);
        sync.add(0, 1_000, Double.NaN);
        assertFalse(sync.ready());
        assertTrue(Double.isNaN(sync.at(0)));
    }

    @Test
    public void theWorldClockStopsWithAPausedWorld() {
        long second = 1_000_000_000L;
        var clock = new StationClock(5 * second);
        assertEquals(2_000, clock.at(7 * second), 0);
        clock.pause(true, 7 * second);
        clock.pause(true, 9 * second);
        assertEquals("单人暂停时停住", 2_000, clock.at(60 * second), 0);
        clock.pause(false, 60 * second);
        assertEquals("继续以后从原处往前走", 3_000, clock.at(61 * second), 0);
    }
}
