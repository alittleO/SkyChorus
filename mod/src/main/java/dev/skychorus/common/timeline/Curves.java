package dev.skychorus.common.timeline;

/** 演示和歌曲共用的几条缓动曲线。输入毫秒，输出 0 到 1。 */
final class Curves {
    private static final float ATTACK = 130, HUSH_IN = 400, HUSH_OUT = 250;

    private Curves() {}

    static float smooth(float x) {
        x = Math.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    /** 重音。快速亮起，随后缓慢回落，只响应一次。 */
    static float accent(float t, float duration) {
        if (t < 0 || t >= duration) return 0;
        float attack = Math.min(ATTACK, duration * 0.2f);
        return t < attack ? smooth(t / attack) : 1 - smooth((t - attack) / (duration - attack));
    }

    /** 收暗。先压下去并保持，结束后很快放开。 */
    static float hush(float t, float duration) {
        if (t < 0 || t >= duration + HUSH_OUT) return 0;
        return t < duration ? smooth(t / Math.min(HUSH_IN, duration * 0.5f)) : 1 - smooth((t - duration) / HUSH_OUT);
    }
}
