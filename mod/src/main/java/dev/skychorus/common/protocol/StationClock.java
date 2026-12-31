package dev.skychorus.common.protocol;

/** 世界时钟，单位为毫秒。跟着单调时钟走，不看系统日期，也不管服务端每刻要多久。单人暂停时停住。任何线程都能读。 */
public final class StationClock {
    private record Mark(double ms, long nanos, boolean running) {
        double at(long now) { return running ? ms + (now - nanos) / 1e6 : ms; }
    }

    private volatile Mark mark;

    public StationClock(long nanos) { mark = new Mark(0, nanos, true); }

    public double at(long nanos) { return mark.at(nanos); }

    public synchronized void pause(boolean paused, long nanos) {
        if (mark.running == paused) mark = new Mark(mark.at(nanos), nanos, !paused);
    }
}
