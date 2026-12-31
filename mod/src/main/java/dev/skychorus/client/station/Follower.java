package dev.skychorus.client.station;

/**
 * 让本机真正听到的位置跟上世界广播。先悄悄放，量出差了多少，趁没人听见把差的那一点补掉，再出声。
 * 之后小的偏差不去管，持续偏着才淡出、补齐、再淡入。只做决定，不碰声音，时刻由调用方给出。
 */
public final class Follower {
    /**
     * 该对播放器做什么。
     *
     * @param ms    要放的位置，或渐变的时长
     * @param shift 出声以前先往前挪多少毫秒，可以是负数
     */
    public record Order(Kind kind, double ms, double shift) {
        static final Order NONE = new Order(Kind.NONE, 0, 0);
    }

    /** 不用动、悄悄从某处放起、开始出声、静下来准备补齐。 */
    public enum Kind { NONE, CUE, OPEN, HUSH }

    private enum State { START, ARRIVING, MEASURING, LOCKED, HUSHED }

    /** 响起后量这么久再下结论。 */
    static final double MEASURE = 120;
    /** 比 CALM 小的偏差不理会。大一点的先看 PATIENT 毫秒，非常大的看 URGENT 毫秒。 */
    static final double CALM = 35, WILD = 250, PATIENT = 3_000, URGENT = 500, COOLDOWN = 10_000;
    static final double HUSH = 90, FADE_IN = 350;
    private static final double LONGEST = 2_000;

    /** 从交给播放器到真正听见大约要多久。每次都会有一二十毫秒的出入，只用来让第一次放得接近一些。 */
    private double lead = 60;
    private State state = State.START;
    /** 已经放出声了。 */
    private boolean audible;
    private double since, sum, error, offSince = Double.NaN, moved = Double.NEGATIVE_INFINITY;
    private int count;

    /** 换了场次、暂停后继续或拖动过，从头对准。 */
    public void restart() {
        state = State.START;
        audible = false;
    }

    /** 已经对准，正在出声。 */
    public boolean locked() { return state == State.LOCKED; }
    /** 最近一次量到的偏差，毫秒。正数表示这边慢了。 */
    public double error() { return error; }
    /** 量出的提前量。 */
    public double lead() { return lead; }

    /**
     * 每帧走一次。
     *
     * @param target 世界广播此刻放到哪里，约定的开头之前是负数
     * @param live   播放器已经从新位置真正响起
     * @param heard  此刻听到的位置
     * @param now    本机的时刻，毫秒
     */
    public Order step(double target, boolean live, double heard, double now) {
        switch (state) {
            case START -> {
                state = State.ARRIVING;
                return new Order(Kind.CUE, target + lead, 0);
            }
            case ARRIVING -> {
                if (live) measure(State.MEASURING, now);
            }
            case MEASURING -> {
                if (!measured(target, live, heard, now, MEASURE)) return Order.NONE;
                if (!audible) {
                    lead = Math.clamp(lead + error, 0, LONGEST);
                    return open();
                }
                // 声音设备断过又接上，正在出声。差得多才去动它。
                if (Math.abs(error) > CALM) return hush(now);
                state = State.LOCKED;
                offSince = Double.NaN;
            }
            case LOCKED -> {
                if (!live) {
                    state = State.ARRIVING;
                    return Order.NONE;
                }
                error += (target - heard - error) * 0.1;
                double off = Math.abs(error);
                if (off < CALM) offSince = Double.NaN;
                else if (Double.isNaN(offSince)) offSince = now;
                else if (now - offSince > (off > WILD ? URGENT : PATIENT) && now - moved > COOLDOWN) return hush(now);
            }
            // 队列里还有一点没放完的，多等一会儿，顺便再量一次。
            case HUSHED -> { if (measured(target, live, heard, now, 2.5 * HUSH)) return open(); }
        }
        return Order.NONE;
    }

    private void measure(State next, double now) {
        state = next;
        since = now;
        sum = count = 0;
    }

    /** 攒够了没有。中途声音断了就等它重新响起再量。 */
    private boolean measured(double target, boolean live, double heard, double now, double enough) {
        if (!live) {
            state = State.ARRIVING;
            return false;
        }
        sum += target - heard;
        count++;
        if (now - since < enough) return false;
        error = sum / count;
        return true;
    }

    private Order hush(double now) {
        measure(State.HUSHED, now);
        moved = now;
        audible = false;
        return new Order(Kind.HUSH, HUSH, 0);
    }

    private Order open() {
        state = State.LOCKED;
        audible = true;
        offSince = Double.NaN;
        double shift = error;
        error = 0;
        return new Order(Kind.OPEN, FADE_IN, shift);
    }
}
