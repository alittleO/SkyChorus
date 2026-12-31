package dev.skychorus.client.audio;

/**
 * 把声卡报告的位置变成平滑的毫秒值。硬件每十来毫秒才更新一次，直接拿来画会一顿一顿。
 * 播放线程写入，渲染线程随时读取。
 */
final class PlaybackClock {
    /** 差得比这更多就是跳播或断流，直接跟过去。 */
    static final double JUMP = 60;
    private static final double PULL = 0.08;

    private record Point(double ms, long nanos, boolean running) {
        double at(long now) { return running ? ms + (now - nanos) / 1e6 : ms; }
    }

    private volatile Point point = new Point(0, 0, false);

    void set(double ms, long now, boolean running) { point = new Point(ms, now, running); }

    /** 用一次测量缓慢校正。校正量始终小于经过的时间，播放中不会倒退。 */
    void measure(double ms, long now) {
        Point p = point;
        if (!p.running) return;
        double expected = p.at(now), error = ms - expected, passed = (now - p.nanos) / 1e6;
        double step = Math.abs(error) > JUMP ? error : Math.clamp(error * PULL, -passed / 2, passed / 2);
        point = new Point(expected + step, now, true);
    }

    double at(long now) { return point.at(now); }
    boolean running() { return point.running; }
}
