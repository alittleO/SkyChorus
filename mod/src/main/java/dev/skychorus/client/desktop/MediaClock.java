package dev.skychorus.client.desktop;

/**
 * 跟着电脑播放器走的一只钟。播放器隔很久才报一次进度，有的只精确到秒，有的停住以后还报着旧的，
 * 所以平时自己走，只在它报了新的进度时才校一次。完全不报进度的，从切歌那一刻自己数起。
 * 时刻都由调用的人给出：wall 是系统时间，now 是单调的毫秒。
 */
final class MediaClock {
    /** 差得比这多就是拖动过，直接跳过去。更小的慢慢追，歌词不会一顿一顿。 */
    private static final double JUMP = 1_500;
    private String key;
    private MediaState last;
    /** nano 那一刻自己走到哪里。 */
    private double at, nano;
    private boolean running, guessed, midway;
    private double rate = 1, duration;
    /** 还差多少没追上。 */
    private double owed;
    /** 最近几次报告算出的起点。只报整秒的播放器总是往小了报，所以信其中最晚的一个。 */
    private final double[] starts = new double[8];
    private int count;
    /** 换歌时上一首留下的进度。播放器先换歌名、过一会儿才换进度，这份旧的不能信。 */
    private MediaState old;

    /** 收下一次读数。 */
    void feed(MediaState s, long wall, double now) {
        if (!s.key().equals(key)) {
            boolean seen = key != null;
            // 切歌发生在上次读数和这次之间，按中间算。中途才跟上的不知道放到了哪里，只能从零数。
            at = seen && s.playing() ? Math.clamp(now - nano, 0, 1_000) / 2 : 0;
            old = last != null && last.timed() && last.app().equals(s.app()) ? last : null;
            key = s.key();
            last = null;
            duration = owed = count = 0;
            nano = now;
            guessed = true;
            midway = !seen;
        } else {
            advance(now);
        }
        double next = s.rate() > 0 && s.rate() <= 8 ? s.rate() : 1;
        if (next != rate || !s.playing()) count = 0;
        rate = next;
        running = s.playing();
        boolean stale = s.sameTime(old);
        if (!stale) old = null;
        if (s.durationMs() > 0 && !stale) duration = s.durationMs();
        if (!stale && s.timed() && !s.sameTime(last)) correct(s, wall, now);
        else if (guessed && duration > 0 && at > duration + 1_000) at -= duration;
        last = s;
    }

    private void correct(MediaState s, long wall, double now) {
        double since = wall - s.updatedAt();
        // 有的播放器从不更新这个时刻，只有进度在变。那就当作是刚刚报的。
        boolean undated = s.updatedAt() <= 0 || since < -2_000 || last != null && last.timed() && last.updatedAt() == s.updatedAt();
        double target = s.positionMs() + (s.playing() && !undated ? Math.max(0, since) * rate : 0);
        if (duration > 0) target = Math.min(target, duration);
        if (guessed || !s.playing() || Math.abs(target - at) > JUMP) {
            at = target;
            owed = count = 0;
        }
        guessed = false;
        if (!s.playing()) return;
        starts[count++ % starts.length] = target - now * rate;
        double latest = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < Math.min(count, starts.length); i++) latest = Math.max(latest, starts[i]);
        owed = latest + now * rate - at;
    }

    /** 过了 passed 毫秒，该追上多少。最多快一倍或慢一半，绝不往回走。 */
    private double catchUp(double passed) { return Math.clamp(owed, -0.5 * passed, passed); }

    private void advance(double now) {
        double passed = Math.max(0, now - nano);
        nano = now;
        if (!running) return;
        double step = catchUp(passed);
        owed -= step;
        at += passed * rate + step;
    }

    /** 此刻放到哪里。 */
    double at(double now) {
        double passed = running ? Math.max(0, now - nano) : 0, ms = at + passed * rate + catchUp(passed);
        return duration > 0 ? Math.min(ms, duration) : ms;
    }

    double duration() { return duration; }

    /** 播放器不报进度，这里是自己数的。 */
    boolean guessed() { return guessed; }

    /** 自己数的，而且跟上时已经放了一半，不知道从哪里数起。要玩家帮忙对一下。 */
    boolean lost() { return guessed && midway; }

    /** 玩家说此刻正放到这里。只对自己数的管用。 */
    void set(double ms, double now) {
        if (!guessed) return;
        advance(now);
        at = Math.max(0, ms);
        owed = 0;
        midway = false;
    }

    /** 播放器没说有多长，从别处知道了。 */
    void length(double ms) { if (duration <= 0) duration = ms; }

    void forget() {
        key = null;
        last = old = null;
        guessed = midway = running = false;
        at = duration = owed = count = 0;
    }
}
