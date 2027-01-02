package dev.skychorus.client.audio;

/**
 * 音乐此刻的低音和响度，给不想打点的人让星空跟着呼吸。混音时按样本位置记下来，
 * 画面按真正听到的位置来取，所以缓冲有多长都不会错开。
 */
public final class Beat {
    /** 0 到 1。bass 在鼓点上跳起、随后缓慢回落，loudness 变化很慢。 */
    public record Level(float bass, float loudness) {
        public static final Level QUIET = new Level(0, 0);
    }

    private static final int BLOCK = 512;

    private record Entry(long block, Level level) {}

    private final Entry[] ring;
    private final int rate;
    private final float low;
    private int filled;
    private long block = -1;
    private float a, b;
    private double bassSum, sum;
    private float bassPeak = 0.02f, peak = 0.05f, bassMean, bass, loudness;

    /** 自己放歌时只提前混好不到一秒。 */
    Beat(int sampleRate) { this(sampleRate, 2); }

    /** @param ahead 声音最多提前多少秒送来 */
    Beat(int sampleRate, int ahead) {
        rate = sampleRate;
        ring = new Entry[Math.max(256, rate * ahead / BLOCK + 8)];
        low = 1 - (float)Math.exp(-2 * Math.PI * 130 / sampleRate);
    }

    /** 只在播放线程调用。frame 是这一段第一个样本在整首歌里的位置。 */
    synchronized void feed(float[] in, int channels, int frames, long frame) {
        for (int i = 0; i < frames; i++) {
            long now = (frame + i) / BLOCK;
            if (now != block) {
                if (filled > 0) close();
                block = now;
            }
            float x = (in[i * channels] + in[i * channels + channels - 1]) / 2;
            a += low * (x - a);
            b += low * (a - b);
            bassSum += b * b;
            sum += x * x;
            filled++;
        }
    }

    private void close() {
        float seconds = BLOCK / (float)rate;
        float bassNow = (float)Math.sqrt(bassSum / filled), now = (float)Math.sqrt(sum / filled);
        bassSum = sum = filled = 0;
        // 以最近十几秒里最强的一刻为满格，轻柔的歌也有起伏。
        bassPeak = Math.max(0.02f, Math.max(bassNow, bassPeak * (float)Math.exp(-seconds / 14)));
        peak = Math.max(0.05f, Math.max(now, peak * (float)Math.exp(-seconds / 14)));
        float part = bassNow / bassPeak;
        // 一直轰鸣的低音不算鼓点，只看比平时高出的部分。
        float hit = Math.clamp((part - 0.8f * bassMean) * 1.7f, 0f, 1f);
        bassMean += (part - bassMean) * (1 - (float)Math.exp(-seconds / 1.2));
        bass = hit > bass ? bass + (hit - bass) * (1 - (float)Math.exp(-seconds / 0.03)) : bass * (float)Math.exp(-seconds / 0.38);
        loudness += (now / peak - loudness) * (1 - (float)Math.exp(-seconds / 0.7));
        ring[(int)(block % ring.length)] = new Entry(block, new Level(Math.clamp(bass, 0f, 1f), Math.clamp(loudness, 0f, 1f)));
    }

    synchronized Level at(double ms) {
        long wanted = Math.max(0, Math.round(ms * rate / 1000) / BLOCK);
        // 刚跳播或刚开始时还没有分析到，往前找最近的一格。
        for (long k = wanted; k >= 0 && k > wanted - 4; k--) {
            Entry e = ring[(int)(k % ring.length)];
            if (e != null && e.block == k) return e.level;
        }
        return Level.QUIET;
    }
}
