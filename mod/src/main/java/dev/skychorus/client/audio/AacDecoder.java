package dev.skychorus.client.audio;

import dev.skychorus.common.song.Bits;
import dev.skychorus.common.song.Mp4;
import java.util.Arrays;

/**
 * AAC-LC 解码器，按 ISO/IEC 14496-3 写成。一次解一个包，得到 1024 帧。
 * 高频重建（HE-AAC）的数据跳过不用，只出基础层。预测、增益控制和耦合声道这些主流文件里没有的工具不支持。
 */
final class AacDecoder {
    static final int FRAMES = 1024;
    private static final int START = 1, SHORT = 2, STOP = 3;
    private static final int NOISE = 13, INTENSITY_OUT = 14, INTENSITY = 15;
    private static final float[] POWER = new float[8192];
    private static final double[][] SINE = {sine(FRAMES), sine(128)}, KAISER = {kaiser(FRAMES, 4), kaiser(128, 6)};

    static {
        for (int i = 0; i < POWER.length; i++) POWER[i] = (float)Math.pow(i, 4 / 3.0);
    }

    private static double[] sine(int n) {
        double[] w = new double[n];
        for (int i = 0; i < n; i++) w[i] = Math.sin(Math.PI / (2 * n) * (i + 0.5));
        return w;
    }

    private static double[] kaiser(int n, double alpha) {
        double[] w = new double[n];
        double sum = 0, all = 0;
        for (int i = 0; i <= n; i++) all += bessel(Math.PI * alpha * Math.sqrt(1 - Math.pow(2.0 * i / n - 1, 2)));
        for (int i = 0; i < n; i++) {
            sum += bessel(Math.PI * alpha * Math.sqrt(1 - Math.pow(2.0 * i / n - 1, 2)));
            w[i] = Math.sqrt(sum / all);
        }
        return w;
    }

    private static double bessel(double x) {
        double sum = 1, term = 1;
        for (int k = 1; k < 60; k++) {
            term *= x / 2 / k;
            sum += term * term;
        }
        return sum;
    }

    /** 一个声道在一个包里的全部参数，外加留给下一个包的尾巴。 */
    private static final class Channel {
        int window, shape, bands, groups, total;
        final int[] grouped = new int[8];
        final int[][] book = new int[8][64], scale = new int[8][64];
        final float[] lines = new float[FRAMES];
        final int[] filters = new int[8];
        final int[][] spans = new int[8][4], orders = new int[8][4];
        final boolean[][] down = new boolean[8][4];
        final double[][][] weights = new double[8][4][32];
        boolean shaped;

        int before;
        final double[] tail = new double[FRAMES];

        void window(Channel from) {
            window = from.window;
            shape = from.shape;
            bands = from.bands;
            groups = from.groups;
            total = from.total;
            System.arraycopy(from.grouped, 0, grouped, 0, 8);
        }
    }

    private final Bits in = new Bits();
    private final Mdct slow = new Mdct(FRAMES), quick = new Mdct(128);
    private final int rate, count;
    private final Mp4.Elements elements;
    private final Channel[] channels;
    private final Channel spare = new Channel();
    private final boolean[] heard;
    private final boolean[][] middle = new boolean[8][64];
    private final double[] wave = new double[2 * FRAMES], brief = new double[256];
    private int noise;
    private boolean extended;

    AacDecoder(int sampleRate, int count, Mp4.Elements elements) {
        rate = index(sampleRate);
        this.count = count;
        this.elements = elements;
        channels = new Channel[count];
        for (int i = 0; i < count; i++) channels[i] = new Channel();
        heard = new boolean[count];
    }

    /** 频带怎样划分由采样率决定。不在表里的取相近的一档。 */
    private static int index(int rate) {
        int[] least = {92017, 75132, 55426, 46009, 37566, 27713, 23004, 18783, 13856, 11502, 9391};
        for (int i = 0; i < least.length; i++) if (rate >= least[i]) return i;
        return least.length;
    }

    void reset() {
        for (Channel c : channels) {
            Arrays.fill(c.tail, 0);
            c.before = 0;
        }
    }

    /** 码流里有高频重建的数据。 */
    boolean extended() { return extended; }

    /**
     * 解一个包。写入 FRAMES 帧交错样本。
     *
     * @param number 第几个包。噪声由它决定，跳播以后和连续播放得到的完全一样
     */
    void decode(byte[] data, int from, int to, int number, float[] out) {
        in.set(data, from, to);
        noise = number * 0x9E3779B9 + 0x7F4A7C15;
        Arrays.fill(heard, false);
        for (int next = 0, kind; (kind = in.read(3)) != 7; ) {
            if (in.over()) throw new PacketSource.Damaged();
            switch (kind) {
                case 0, 3 -> {
                    int at = slot(kind, in.read(4), next++);
                    Channel c = at < 0 ? spare : channels[at];
                    stream(c, false);
                    noise(c, null);
                    finish(c, at, out);
                }
                case 1 -> {
                    int at = slot(1, in.read(4), next);
                    next += 2;
                    // 声明是单声道，码流里却是一对时，留下左边。
                    boolean both = at >= 0 && at + 1 < count;
                    Channel l = at < 0 ? new Channel() : channels[at], r = both ? channels[at + 1] : spare;
                    pair(l, r);
                    finish(l, at, out);
                    finish(r, both ? at + 1 : -1, out);
                }
                case 4 -> {
                    in.skip(4);
                    boolean whole = in.flag();
                    int n = in.read(8);
                    if (n == 255) n += in.read(8);
                    if (whole) in.align();
                    in.skip(8L * n);
                }
                case 5 -> Mp4.Elements.read(in);
                case 6 -> {
                    int n = in.read(4);
                    if (n == 15) n += in.read(8) - 1;
                    int type = in.peek() >>> 28;
                    if (n > 0 && (type == 13 || type == 14)) extended = true;
                    in.skip(8L * n);
                }
                default -> throw new PacketSource.Damaged();
            }
        }
        if (in.over()) throw new PacketSource.Damaged();
        silence(out);
    }

    /** 这个包里没有出现的声道。单声道的包放在立体声文件里时，两边都放。 */
    private void silence(float[] out) {
        for (int c = 0; c < count; c++) {
            if (heard[c]) continue;
            boolean copy = count == 2 && c == 1 && heard[0];
            for (int i = 0; i < FRAMES; i++) out[i * count + c] = copy ? out[i * count] : 0;
            if (copy) System.arraycopy(channels[0].tail, 0, channels[1].tail, 0, FRAMES);
            else Arrays.fill(channels[c].tail, 0);
            channels[c].before = copy ? channels[0].before : 0;
        }
    }

    private int slot(int kind, int tag, int next) {
        int at = elements == null ? next : elements.slots()[kind * 16 + tag];
        return at < count ? at : -1;
    }

    private void pair(Channel l, Channel r) {
        boolean common = in.flag();
        int mask = 0;
        if (common) {
            info(l);
            r.window(l);
            mask = in.read(2);
            if (mask == 3) throw new PacketSource.Damaged();
            for (int g = 0; g < l.groups; g++) for (int b = 0; b < l.bands; b++) middle[g][b] = mask == 2 || mask == 1 && in.flag();
        }
        stream(l, common);
        stream(r, common);
        if (!common) {
            noise(l, null);
            noise(r, null);
            return;
        }
        noise(l, null);
        noise(r, mask == 0 ? null : l);
        int[] edge = edges(l);
        for (int g = 0, w = 0; g < l.groups; w += l.grouped[g++]) {
            for (int b = 0; b < l.bands; b++) {
                int kind = r.book[g][b];
                if (kind == INTENSITY || kind == INTENSITY_OUT) {
                    float k = (float)Math.pow(0.5, r.scale[g][b] / 4.0) * (kind == INTENSITY ? 1 : -1);
                    if (mask == 1 && middle[g][b]) k = -k;
                    for (int x = w; x < w + l.grouped[g]; x++) {
                        for (int i = x * 128 + edge[b]; i < x * 128 + edge[b + 1]; i++) r.lines[i] = l.lines[i] * k;
                    }
                } else if (mask != 0 && middle[g][b] && kind != NOISE && l.book[g][b] != NOISE) {
                    for (int x = w; x < w + l.grouped[g]; x++) {
                        for (int i = x * 128 + edge[b]; i < x * 128 + edge[b + 1]; i++) {
                            float m = l.lines[i], s = r.lines[i];
                            l.lines[i] = m + s;
                            r.lines[i] = m - s;
                        }
                    }
                }
            }
        }
    }

    private int[] edges(Channel c) { return (c.window == SHORT ? AacTables.SHORT : AacTables.LONG)[rate]; }

    private void info(Channel c) {
        in.skip(1);
        c.window = in.read(2);
        c.shape = in.read(1);
        c.groups = 1;
        c.grouped[0] = 1;
        if (c.window == SHORT) {
            c.bands = in.read(4);
            for (int i = 0; i < 7; i++) {
                if (in.flag()) c.grouped[c.groups - 1]++;
                else c.grouped[c.groups++] = 1;
            }
        } else {
            c.bands = in.read(6);
            // 有预测数据的是 Main 或 LTP 才有的工具。
            if (in.flag()) throw new PacketSource.Damaged();
        }
        c.total = edges(c).length - 1;
        if (c.bands > c.total) throw new PacketSource.Damaged();
    }

    private void stream(Channel c, boolean common) {
        int gain = in.read(8);
        if (!common) info(c);
        sections(c);
        scales(c, gain);
        int pulses = 0, start = 0;
        long pulse = 0;
        if (in.flag()) {
            if (c.window == SHORT) throw new PacketSource.Damaged();
            pulses = in.read(2) + 1;
            start = in.read(6);
            pulse = in.at();
            in.skip(9L * pulses);
        }
        c.shaped = in.flag();
        if (c.shaped) shaping(c);
        if (in.flag()) throw new PacketSource.Damaged();
        spectrum(c, pulses, start, pulse);
        if (in.over()) throw new PacketSource.Damaged();
    }

    private void sections(Channel c) {
        int bits = c.window == SHORT ? 3 : 5, most = (1 << bits) - 1;
        for (int g = 0; g < c.groups; g++) {
            for (int b = 0; b < c.bands; ) {
                int book = in.read(4), length = 0, n;
                if (book == 12) throw new PacketSource.Damaged();
                while ((n = in.read(bits)) == most) length += most;
                length += n;
                if (b + length > c.bands || in.over()) throw new PacketSource.Damaged();
                Arrays.fill(c.book[g], b, b + length, book);
                b += length;
            }
        }
    }

    private void scales(Channel c, int gain) {
        int scale = gain, place = 0, level = gain - 90;
        boolean first = true;
        for (int g = 0; g < c.groups; g++) {
            for (int b = 0; b < c.bands; b++) {
                c.scale[g][b] = switch (c.book[g][b]) {
                    case 0 -> 0;
                    case INTENSITY, INTENSITY_OUT -> place += AacTables.SCALES.read(in) - 60;
                    case NOISE -> {
                        level += first ? in.read(9) - 256 : AacTables.SCALES.read(in) - 60;
                        first = false;
                        yield level;
                    }
                    default -> scale += AacTables.SCALES.read(in) - 60;
                };
            }
        }
        if (scale < -200 || scale > 455) throw new PacketSource.Damaged();
    }

    private void shaping(Channel c) {
        boolean small = c.window == SHORT;
        for (int w = 0; w < (small ? 8 : 1); w++) {
            c.filters[w] = in.read(small ? 1 : 2);
            int fine = c.filters[w] > 0 ? in.read(1) : 0;
            for (int f = 0; f < c.filters[w]; f++) {
                c.spans[w][f] = in.read(small ? 4 : 6);
                int order = c.orders[w][f] = in.read(small ? 3 : 5);
                if (order == 0) continue;
                if (order > 20) throw new PacketSource.Damaged();
                c.down[w][f] = in.flag();
                int bits = 3 + fine - in.read(1);
                double plus = ((1 << 2 + fine) - 0.5) / (Math.PI / 2), minus = ((1 << 2 + fine) + 0.5) / (Math.PI / 2);
                // 反射系数换成预测系数。
                double[] a = c.weights[w][f], b = new double[order + 1];
                for (int m = 1; m <= order; m++) {
                    int v = in.signed(bits);
                    double k = Math.sin(v / (v >= 0 ? plus : minus));
                    for (int i = 1; i < m; i++) b[i] = a[i] + k * a[m - i];
                    System.arraycopy(b, 1, a, 1, m - 1);
                    a[m] = k;
                }
            }
        }
    }

    private void spectrum(Channel c, int pulses, int start, long pulse) {
        int[] edge = edges(c);
        float[] out = c.lines;
        Arrays.fill(out, 0);
        for (int g = 0, w = 0; g < c.groups; w += c.grouped[g++]) {
            for (int b = 0; b < c.bands; b++) {
                int book = c.book[g][b];
                if (book == 0 || book >= NOISE) continue;
                AacTables.Book table = AacTables.SPECTRUM[book];
                for (int x = w; x < w + c.grouped[g]; x++) {
                    int to = x * 128 + edge[b + 1];
                    for (int i = x * 128 + edge[b]; i < to; ) i = values(table, book, out, i);
                }
            }
        }
        if (pulses > 0) {
            long back = in.at();
            in.at(pulse);
            if (start >= c.total) throw new PacketSource.Damaged();
            for (int i = 0, at = edge[start]; i < pulses; i++) {
                at += in.read(5);
                int more = in.read(4);
                if (at >= FRAMES) throw new PacketSource.Damaged();
                out[at] += out[at] > 0 ? more : -more;
            }
            in.at(back);
        }
        for (int g = 0, w = 0; g < c.groups; w += c.grouped[g++]) {
            for (int b = 0; b < c.bands; b++) {
                int book = c.book[g][b];
                if (book == 0 || book >= NOISE) continue;
                float gain = (float)Math.pow(2, (c.scale[g][b] - 100) / 4.0);
                for (int x = w; x < w + c.grouped[g]; x++) {
                    for (int i = x * 128 + edge[b]; i < x * 128 + edge[b + 1]; i++) {
                        float v = out[i];
                        if (v != 0) out[i] = (v > 0 ? POWER[Math.min(8191, (int)v)] : -POWER[Math.min(8191, (int)-v)]) * gain;
                    }
                }
            }
        }
    }

    /** 读一个码字，得到两条或四条谱线的整数值。 */
    private int values(AacTables.Book table, int book, float[] out, int at) {
        int s = table.read(in);
        if (book <= 4) {
            for (int k = 27; k > 0; k /= 3) {
                int v = s / k % 3;
                if (book <= 2) v--;
                else if (v != 0 && in.flag()) v = -v;
                out[at++] = v;
            }
            return at;
        }
        int base = book <= 6 ? 9 : book <= 8 ? 8 : book <= 10 ? 13 : 17, a = s / base, b = s % base;
        if (book <= 6) {
            a -= 4;
            b -= 4;
        } else {
            boolean minus = a != 0 && in.flag(), other = b != 0 && in.flag();
            if (a == 16) a = escape();
            if (b == 16) b = escape();
            if (minus) a = -a;
            if (other) b = -b;
        }
        out[at] = a;
        out[at + 1] = b;
        return at + 2;
    }

    private int escape() {
        int n = 4;
        while (in.flag()) if (++n > 12) throw new PacketSource.Damaged();
        return 1 << n | in.read(n);
    }

    /** 只记了响度的频带用随机噪声填上。left 不为 null 时，标了相同的频带两边用同一段噪声。 */
    private void noise(Channel c, Channel left) {
        int[] edge = edges(c);
        for (int g = 0, w = 0; g < c.groups; w += c.grouped[g++]) {
            for (int b = 0; b < c.bands; b++) {
                if (c.book[g][b] != NOISE) continue;
                boolean same = left != null && middle[g][b] && left.book[g][b] == NOISE;
                float gain = (float)Math.pow(2, (c.scale[g][b] - (same ? left.scale[g][b] : 0)) / 4.0);
                for (int x = w; x < w + c.grouped[g]; x++) {
                    int from = x * 128 + edge[b], to = x * 128 + edge[b + 1];
                    if (same) {
                        for (int i = from; i < to; i++) c.lines[i] = left.lines[i] * gain;
                        continue;
                    }
                    double energy = 0;
                    for (int i = from; i < to; i++) {
                        noise = noise * 1664525 + 1013904223;
                        c.lines[i] = noise >> 8;
                        energy += (double)c.lines[i] * c.lines[i];
                    }
                    float k = (float)(gain / Math.sqrt(Math.max(1, energy)));
                    for (int i = from; i < to; i++) c.lines[i] *= k;
                }
            }
        }
    }

    /** 噪声整形、反变换、加窗、和上一个包的尾巴相加。 */
    private void finish(Channel c, int at, float[] out) {
        if (c.shaped) shape(c);
        if (at < 0) return;
        double[][] now = c.shape == 0 ? SINE : KAISER, old = c.before == 0 ? SINE : KAISER;
        double[] x = wave, tail = c.tail;
        if (c.window == SHORT) {
            Arrays.fill(x, 0);
            for (int w = 0; w < 8; w++) {
                quick.inverse(c.lines, w * 128, brief);
                double[] rise = w == 0 ? old[1] : now[1];
                int from = 448 + w * 128;
                for (int i = 0; i < 128; i++) {
                    x[from + i] += brief[i] * rise[i];
                    x[from + 128 + i] += brief[128 + i] * now[1][127 - i];
                }
            }
        } else {
            slow.inverse(c.lines, 0, x);
            if (c.window == STOP) {
                Arrays.fill(x, 0, 448, 0);
                for (int i = 0; i < 128; i++) x[448 + i] *= old[1][i];
            } else {
                for (int i = 0; i < FRAMES; i++) x[i] *= old[0][i];
            }
            if (c.window == START) {
                for (int i = 0; i < 128; i++) x[FRAMES + 448 + i] *= now[1][127 - i];
                Arrays.fill(x, FRAMES + 576, 2 * FRAMES, 0);
            } else {
                for (int i = 0; i < FRAMES; i++) x[FRAMES + i] *= now[0][FRAMES - 1 - i];
            }
        }
        for (int i = 0; i < FRAMES; i++) out[i * count + at] = (float)((x[i] + tail[i]) / 32768);
        System.arraycopy(x, FRAMES, tail, 0, FRAMES);
        c.before = c.shape;
        heard[at] = true;
    }

    private void shape(Channel c) {
        boolean small = c.window == SHORT;
        int[] edge = edges(c);
        int most = Math.min((small ? AacTables.SHAPED_SHORT : AacTables.SHAPED_LONG)[rate], c.bands);
        float[] x = c.lines;
        for (int w = 0; w < (small ? 8 : 1); w++) {
            int top = c.total;
            for (int f = 0; f < c.filters[w]; f++) {
                int bottom = Math.max(0, top - c.spans[w][f]), order = c.orders[w][f];
                int from = edge[Math.min(bottom, most)], n = edge[Math.min(top, most)] - from;
                top = bottom;
                if (order == 0 || n <= 0) continue;
                int step = c.down[w][f] ? -1 : 1, at = w * 128 + (step < 0 ? from + n - 1 : from);
                double[] a = c.weights[w][f];
                for (int m = 0; m < n; m++, at += step) {
                    double v = x[at];
                    for (int i = 1; i <= Math.min(m, order); i++) v -= x[at - i * step] * a[i];
                    x[at] = (float)v;
                }
            }
        }
    }

    /** 反向的改进离散余弦变换。先换成四分之一长度的复数傅里叶变换。 */
    static final class Mdct {
        private final int n, half;
        private final double[] cos, sin, rootCos, rootSin, re, im, u;
        private final int[] swap;

        /** @param n 谱线数，2 的幂 */
        Mdct(int n) {
            this.n = n;
            half = n / 2;
            cos = new double[half];
            sin = new double[half];
            rootCos = new double[half];
            rootSin = new double[half];
            re = new double[half];
            im = new double[half];
            u = new double[n];
            swap = new int[half];
            for (int k = 0; k < half; k++) {
                cos[k] = Math.cos(Math.PI * (8 * k + 1) / (8 * n));
                sin[k] = -Math.sin(Math.PI * (8 * k + 1) / (8 * n));
                rootCos[k] = Math.cos(2 * Math.PI * k / half);
                rootSin[k] = -Math.sin(2 * Math.PI * k / half);
                swap[k] = Integer.reverse(k) >>> Integer.numberOfLeadingZeros(half) + 1;
            }
        }

        /** 从 n 条谱线得到 2n 个样本。 */
        void inverse(float[] x, int from, double[] out) {
            for (int k = 0; k < half; k++) {
                double a = x[from + 2 * k], b = x[from + n - 1 - 2 * k];
                int at = swap[k];
                re[at] = a * cos[k] - b * sin[k];
                im[at] = a * sin[k] + b * cos[k];
            }
            for (int size = 2; size <= half; size *= 2) {
                int reach = size / 2, jump = half / size;
                for (int i = 0; i < half; i += size) {
                    for (int k = 0; k < reach; k++) {
                        double c = rootCos[k * jump], s = rootSin[k * jump];
                        int p = i + k, q = p + reach;
                        double r = re[q] * c - im[q] * s, m = re[q] * s + im[q] * c;
                        re[q] = re[p] - r;
                        im[q] = im[p] - m;
                        re[p] += r;
                        im[p] += m;
                    }
                }
            }
            double scale = 1.0 / n;
            for (int k = 0; k < half; k++) {
                u[2 * k] = (re[k] * cos[k] - im[k] * sin[k]) * scale;
                u[n - 1 - 2 * k] = -(re[k] * sin[k] + im[k] * cos[k]) * scale;
            }
            for (int t = 0; t < half; t++) {
                out[t] = u[t + half];
                out[n + half + t] = -u[t];
            }
            for (int t = half; t < n + half; t++) out[t] = -u[n + half - 1 - t];
        }
    }
}
