package dev.skychorus.client.audio;

import dev.skychorus.common.Told;
import dev.skychorus.common.song.Bits;
import dev.skychorus.common.song.Mp4;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Apple 无损，装在 M4A 里。每个包独立，解出来和原始录音逐样本相同。算法按 Apple 公开的参考说明写成。 */
final class AlacSource extends PacketSource {
    /** 参考解码器规定的声道顺序。 */
    private static final String[] LAYOUTS = {"", "C", "LR", "CLR", "CLRb", "CLRlr", "CLRlre", "CLRlrbe", "CLRLRlre"};

    private final Bits in = new Bits();
    private final long[] at;
    private final int[] size;
    private final int sampleRate, channels, bits, packet, history, start, limit;
    private final int[] rest, left, right, low;

    AlacSource(ByteBuffer file, Runnable release, Mp4 m) {
        super(file, release);
        byte[] c = m.config();
        at = m.at();
        size = m.size();
        sampleRate = m.sampleRate();
        channels = m.channels();
        packet = m.packet();
        bits = c[5];
        history = c[6] & 255;
        start = c[7] & 255;
        limit = c[8] & 255;
        if (channels < 1 || channels > 8 || bits != 16 && bits != 20 && bits != 24 && bits != 32) {
            throw Told.bad("audio.alac.other", channels, bits);
        }
        rest = new int[packet];
        left = new int[packet];
        right = new int[packet];
        low = new int[packet * 2];
        ready(even(at.length, packet), m.lead(), m.frames(), 0);
    }

    @Override public String codec() { return Told.say("audio.alac", bits); }
    @Override public int channels() { return channels; }
    @Override public String layout() { return LAYOUTS[channels]; }
    @Override public int sampleRate() { return sampleRate; }
    @Override void restart() {}

    @Override
    void decode(int i, float[] out) {
        in.set(bytes(at[i], size[i]), 0, size[i]);
        Arrays.fill(out, 0, packet * channels, 0);
        float scale = 1f / (1L << bits - 1);
        for (int c = 0, kind; c < channels && (kind = in.read(3)) != 7; ) {
            switch (kind) {
                case 0, 1, 3 -> {
                    boolean pair = kind == 1;
                    if (pair && c + 1 >= channels) throw new Damaged();
                    int n = element(pair);
                    for (int k = 0; k < n; k++) {
                        out[k * channels + c] = left[k] * scale;
                        if (pair) out[k * channels + c + 1] = right[k] * scale;
                    }
                    c += pair ? 2 : 1;
                }
                case 4 -> {
                    in.skip(4);
                    boolean whole = in.flag();
                    int n = in.read(8);
                    if (n == 255) n += in.read(8);
                    if (whole) in.align();
                    in.skip(8L * n);
                }
                case 6 -> {
                    int n = in.read(4);
                    if (n == 15) n += in.read(8) - 1;
                    in.skip(8L * n);
                }
                default -> throw new Damaged();
            }
        }
        if (in.over()) throw new Damaged();
    }

    /** 一个或一对声道。返回帧数。 */
    private int element(boolean pair) {
        in.skip(4);
        if (in.read(12) != 0) throw new Damaged();
        boolean partial = in.flag();
        int spare = in.read(2) * 8;
        boolean raw = in.flag();
        int n = partial ? in.read(32) : packet, both = pair ? 2 : 1;
        if (n < 0 || n > packet || spare == 24) throw new Damaged();
        if (raw) {
            for (int i = 0; i < n; i++) {
                left[i] = in.signed(bits);
                if (pair) right[i] = in.signed(bits);
            }
            return n;
        }
        int width = bits - spare + (pair ? 1 : 0), shift = in.read(8), weight = in.signed(8);
        int[] mode = new int[2], dense = new int[2], factor = new int[2];
        short[][] weights = new short[2][];
        for (int c = 0; c < both; c++) {
            mode[c] = in.read(4);
            dense[c] = in.read(4);
            factor[c] = in.read(3);
            weights[c] = new short[in.read(5)];
            for (int i = 0; i < weights[c].length; i++) weights[c][i] = (short)in.read(16);
        }
        if (spare > 0) for (int i = 0; i < n * both; i++) low[i] = in.read(spare);
        for (int c = 0; c < both; c++) {
            residual(n, width, history * factor[c] / 4);
            int[] out = c == 0 ? left : right;
            if (mode[c] != 0) predict(rest, n, new short[31], width, 0);
            System.arraycopy(rest, 0, out, 0, n);
            predict(out, n, weights[c], width, dense[c]);
        }
        if (pair && weight != 0) {
            for (int i = 0; i < n; i++) {
                int u = left[i], v = right[i], l = u + v - (weight * v >> shift);
                left[i] = l;
                right[i] = l - v;
            }
        }
        if (spare > 0) {
            for (int i = 0; i < n; i++) {
                left[i] = left[i] << spare | low[i * both];
                if (pair) right[i] = right[i] << spare | low[i * both + 1];
            }
        }
        return n;
    }

    /** 自适应的哥伦布编码。连着的零另外记一个个数。 */
    private void residual(int n, int width, int adapt) {
        int mean = start, zero = 0;
        for (int i = 0; i < n; ) {
            int k = Math.min(limit, 31 - Integer.numberOfLeadingZeros((mean >> 9) + 3));
            int v = code(k, (1 << k) - 1, width), folded = v + zero;
            rest[i++] = (folded & 1) == 0 ? folded >>> 1 : -(folded + 1 >>> 1);
            mean = Integer.compareUnsigned(v, 0xFFFF) > 0 ? 0xFFFF : adapt * folded + mean - (adapt * mean >> 9);
            zero = 0;
            if (mean << 2 < 512 && i < n) {
                k = Integer.numberOfLeadingZeros(mean) - 24 + (mean + 16 >> 6);
                int run = code(k, (1 << k) - 1 & (1 << limit) - 1, 16);
                if (run > n - i) throw new Damaged();
                Arrays.fill(rest, i, i + run, 0);
                i += run;
                zero = run >= 65535 ? 0 : 1;
                mean = 0;
            }
            if (in.over()) throw new Damaged();
        }
    }

    private int code(int k, int times, int width) {
        int ones = Integer.numberOfLeadingZeros(~in.peek());
        if (ones >= 9) {
            in.skip(9);
            return in.read(width);
        }
        in.skip(ones + 1);
        if (k <= 1) return ones * times;
        int v = in.peek() >>> 32 - k;
        in.skip(v < 2 ? k - 1 : k);
        return ones * times + (v < 2 ? 0 : v - 1);
    }

    /** 就地把残差还原成样本。预测系数边解边调。 */
    private static void predict(int[] s, int n, short[] w, int width, int dense) {
        int order = w.length, spare = 32 - width;
        if (order == 0) return;
        if (order == 31) {
            for (int i = 1; i < n; i++) s[i] = s[i] + s[i - 1] << spare >> spare;
            return;
        }
        for (int i = 1; i <= Math.min(order, n - 1); i++) s[i] = s[i] + s[i - 1] << spare >> spare;
        int round = dense == 0 ? 0 : 1 << dense - 1;
        for (int i = order + 1; i < n; i++) {
            int top = s[i - order - 1], sum = 0, left = s[i];
            for (int k = 0; k < order; k++) sum += w[k] * (s[i - 1 - k] - top);
            s[i] = left + top + (sum + round >> dense) << spare >> spare;
            int sign = Integer.signum(left);
            for (int k = order - 1; k >= 0 && left * sign > 0; k--) {
                int gap = top - s[i - 1 - k], way = Integer.signum(gap) * sign;
                w[k] -= (short)way;
                left -= (order - k) * (way * gap >> dense);
            }
        }
    }
}
