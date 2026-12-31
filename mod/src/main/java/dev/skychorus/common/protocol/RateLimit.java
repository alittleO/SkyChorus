package dev.skychorus.common.protocol;

/** 令牌桶。攒下的额度最多够用四分之一秒，不会突然涌出一大片。 */
final class RateLimit {
    private final double perSecond, most;
    private double saved;
    private long last;

    RateLimit(double bytesPerSecond) {
        perSecond = bytesPerSecond;
        saved = most = bytesPerSecond / 4;
    }

    /** 现在还能不能发。允许透支一块，之后慢慢还。 */
    boolean ready(long nanos) {
        if (last != 0) saved = Math.min(most, saved + (nanos - last) / 1e9 * perSecond);
        last = nanos;
        return saved > 0;
    }

    void spend(int bytes) { saved -= bytes; }
}
