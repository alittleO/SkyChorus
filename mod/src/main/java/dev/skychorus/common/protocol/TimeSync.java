package dev.skychorus.common.protocol;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 估算世界时钟与本机单调时钟差多少，做法与 NTP 相同：一问一答，假定来回各占一半。
 * 网络拥塞只会让往返变长，所以只相信往返最短的那几次。小的漂移慢慢拉平，时间不会倒退。
 */
public final class TimeSync {
    private static final int KEEP = 16;
    /** 太旧的样本会带着两台机器之间的漂移。 */
    private static final double FRESH_MS = 70_000;
    /** 每秒最多拉回几毫秒。差得超过 STEP 且连续几次都这么说，才直接跳过去。 */
    private static final double SLEW = 4, STEP = 100;
    private static final int CONFIRM = 3, SETTLED = 3;

    private record Sample(double offset, double rtt, double at) {}

    /** 从 at 那一刻的 offset 出发，按 SLEW 慢慢走到 goal。 */
    private record Course(double offset, double goal, double at) {
        double offset(double now) { return offset + Math.clamp(goal - offset, -SLEW * Math.max(0, now - at) / 1000, SLEW * Math.max(0, now - at) / 1000); }
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private volatile Course course;
    private int seen, far;

    /**
     * @param sent     发出询问时的本机单调时钟，纳秒
     * @param received 收到回答时的本机单调时钟，纳秒
     * @param station  回答里的世界时钟，毫秒
     */
    public synchronized void add(long sent, long received, double station) {
        double now = received / 1e6, rtt = (received - sent) / 1e6;
        if (rtt < 0 || !Double.isFinite(station)) return;
        samples.addLast(new Sample(station - (sent / 1e6 + received / 1e6) / 2, rtt, now));
        while (samples.size() > KEEP || now - samples.getFirst().at > FRESH_MS) samples.removeFirst();
        seen++;
        double goal = estimate(), error = course == null ? 0 : goal - course.offset(now);
        far = Math.abs(error) > STEP ? far + 1 : 0;
        if (course == null || seen <= SETTLED || far >= CONFIRM) {
            course = new Course(goal, goal, now);
            far = 0;
        } else if (far == 0) {
            course = new Course(course.offset(now), goal, now);
        }
    }

    /** 往返接近最短的几次取平均。 */
    private double estimate() {
        double best = samples.stream().mapToDouble(Sample::rtt).min().orElse(0), limit = best * 1.3 + 0.5;
        return samples.stream().filter(s -> s.rtt <= limit).mapToDouble(Sample::offset).average().orElse(0);
    }

    /** 已经准到可以用来起播。 */
    public boolean ready() { return seen >= SETTLED; }

    /** 本机单调时钟为 nanos 时，世界时钟是多少毫秒。还没有样本时为 NaN。 */
    public double at(long nanos) {
        Course c = course;
        return c == null ? Double.NaN : nanos / 1e6 + c.offset(nanos / 1e6);
    }

    /** 最近最短的一次往返，毫秒。误差不会超过它的一半。 */
    public synchronized double rtt() { return samples.stream().mapToDouble(Sample::rtt).min().orElse(Double.NaN); }
}
