package dev.skychorus.client.station;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.station.Follower.Kind;
import dev.skychorus.client.station.Follower.Order;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** 用一台有延迟的假播放器。放到哪里由它自己走，Follower 只能下命令。 */
public class FollowerTest {
    private static final double FRAME = 1000 / 60.0;
    private final Follower follower = new Follower();
    private final Random random = new Random(3);
    private final List<Kind> orders = new ArrayList<>();
    /** 从接到命令到真正响起要多久，每次略有出入。 */
    private double latency = 85, jitter = 2;
    /** 声卡比单调时钟快多少，百万分之几。 */
    private double ppm;
    private double now, cueAt = Double.NaN, cueMs, base;
    private boolean open;

    private boolean live() { return !Double.isNaN(cueAt) && now >= cueAt; }
    private double heard() { return cueMs + (now - cueAt) * (1 + ppm / 1e6) + base; }

    /** 走到 end 为止。target 是世界广播在时刻 0 的位置。 */
    private void run(double target, double end) {
        for (; now < end; now += FRAME) {
            Order o = follower.step(target + now, live(), live() ? heard() : cueMs, now);
            if (o.kind() == Kind.NONE) continue;
            orders.add(o.kind());
            switch (o.kind()) {
                case CUE -> {
                    open = false;
                    base = 0;
                    cueMs = o.ms();
                    cueAt = now + latency + (random.nextDouble() - 0.5) * 2 * jitter;
                }
                case OPEN -> {
                    open = true;
                    base += o.shift();
                }
                default -> { }
            }
        }
    }

    @Test
    public void theStartIsExact() {
        run(-1_500, 1_400);
        assertTrue("约定的开头之前就准备好了", open);
        assertEquals(now - 1_500, heard(), 1);
        assertEquals("不用反复试", List.of(Kind.CUE, Kind.OPEN), orders);
        assertEquals("量出来的提前量", latency, follower.lead(), 6);
    }

    @Test
    public void aLatecomerCutsInMidSong() {
        latency = 240;
        jitter = 20;
        run(73_000, 1_500);
        assertTrue(open);
        assertEquals("每次响起的快慢不一样，出声前补得一样准", 73_000 + now, heard(), 1);
        orders.clear();
        follower.restart();
        run(20_000, 2_600);
        assertEquals(List.of(Kind.CUE, Kind.OPEN), orders);
        assertEquals(20_000 + now, heard(), 1);
    }

    @Test
    public void smallErrorsAreLeftAlone() {
        run(0, 2_000);
        orders.clear();
        double steady = base;
        base = steady - 25;
        run(0, 30_000);
        assertTrue("二十几毫秒听不出来，不去打扰", orders.isEmpty());
        assertEquals(25, follower.error(), 8);
        base = steady - 120;
        run(0, 32_000);
        base = steady;
        run(0, 40_000);
        assertTrue("偶尔偏一下又回来，也不动", orders.isEmpty());
    }

    @Test
    public void aLastingErrorIsCorrectedQuietly() {
        run(0, 2_000);
        orders.clear();
        base -= 60;
        run(0, 9_000);
        assertEquals("先静下来，再对准，再出声", List.of(Kind.HUSH, Kind.OPEN), orders);
        assertEquals(now, heard(), 1);
        orders.clear();
        base -= 70;
        run(0, 13_000);
        assertTrue("刚动过，先等一等", orders.isEmpty());
        run(0, 25_000);
        assertFalse(orders.isEmpty());
        assertEquals(now, heard(), 1);
    }

    @Test
    public void aFastSoundCardStaysWithinReach() {
        ppm = 150;
        double worst = 0;
        run(0, 1_000);
        for (int i = 0; i < 600; i++) {
            run(0, now + 1_000);
            if (open) worst = Math.max(worst, Math.abs(heard() - now));
        }
        assertTrue("十分钟里最多偏 " + worst, worst < Follower.CALM + 15);
        assertTrue("总共重新对准 " + orders.stream().filter(k -> k == Kind.HUSH).count() + " 次", orders.stream().filter(k -> k == Kind.HUSH).count() <= 3);
    }

    @Test
    public void aLostDeviceIsMeasuredAgain() {
        run(0, 2_000);
        orders.clear();
        // 拔掉耳机，换到延迟更长的设备，播放器自己从断点接上。
        double at = heard();
        cueMs = at;
        cueAt = now + 700;
        run(0, 6_000);
        assertEquals("量过才动，先静下来", List.of(Kind.HUSH, Kind.OPEN), orders);
        assertEquals(now, heard(), 1);
    }
}
