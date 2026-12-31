package dev.skychorus.client.audio;

import dev.skychorus.common.song.AudioProbe;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * FLAC，按 RFC 9639 解码。逐帧核对校验和，坏帧以静音补齐，不影响后面的时间轴。
 * 定位时在文件里二分查找帧头，再解到准确的样本。
 */
final class FlacSource implements PcmSource {
    private static final int[] BLOCK_SIZES = {0, 192, 576, 1152, 2304, 4608, 0, 0, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768};
    private static final int[] CRC8 = new int[256], CRC16 = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int a = i, b = i << 8;
            for (int k = 0; k < 8; k++) {
                a = a << 1 ^ (a & 0x80) / 0x80 * 0x07;
                b = b << 1 ^ (b & 0x8000) / 0x8000 * 0x8005;
            }
            CRC8[i] = a & 0xFF;
            CRC16[i] = b & 0xFFFF;
        }
    }

    /** 一个帧头。sample 是这一帧第一个样本在整首歌里的位置。 */
    private record Head(int at, int bytes, long sample, int block, int assignment, int bits) {}

    private static final class Damaged extends RuntimeException {
        Damaged() { super(null, null, false, false); }
    }

    private ByteBuffer file;
    private final Runnable release;
    private final int audio, end, channels, sampleRate, bits, fixedBlock;
    private final long total;
    /** 跳转表里可用的点，样本与文件位置成对存放。可能为空。 */
    private final long[] points;

    private final int[][] samples = new int[8][];
    private int next;
    /** 当前块覆盖 [blockStart, blockEnd)。blockEnd 为负表示刚定位，还不知道读到了哪里。 */
    private long position, blockStart, blockEnd;
    /** 当前块是坏帧，或文件里缺了一段。 */
    private boolean silent;

    private int bitAt, held;
    private long cache;

    /** @param release 关闭或打开失败时调用一次，用来归还 file */
    FlacSource(ByteBuffer file, Runnable release) {
        // 本机内存缓冲默认是小端，FLAC 全部是大端。
        this.file = file.order(ByteOrder.BIG_ENDIAN);
        this.release = release;
        end = file.capacity();
        try {
            int at = 0, block = 0, rate = 0, ch = 0, width = 0;
            long length = 0;
            long[] seek = {};
            // 少数软件会在前面加 ID3 标签。
            if (end > 10 && file.get(0) == 'I' && file.get(1) == 'D' && file.get(2) == '3') {
                at = 10 + ((file.get(6) & 127) << 21 | (file.get(7) & 127) << 14 | (file.get(8) & 127) << 7 | file.get(9) & 127);
            }
            if (file.getInt(at) != 0x664C6143) throw new IllegalArgumentException("不是 FLAC");
            at += 4;
            for (boolean last = false; !last; ) {
                int head = file.getInt(at), size = head & 0xFFFFFF, type = head >>> 24 & 127;
                last = head < 0;
                at += 4;
                if (type == 0) {
                    block = file.getShort(at + 2) & 0xFFFF;
                    long info = file.getLong(at + 10);
                    rate = (int)(info >>> 44);
                    ch = (int)(info >>> 41 & 7) + 1;
                    width = (int)(info >>> 36 & 31) + 1;
                    length = info & 0xFFFFFFFFFL;
                } else if (type == 3) {
                    seek = new long[size / 18 * 2];
                    int n = 0;
                    for (int p = at; p + 18 <= at + size; p += 18) {
                        if (file.getLong(p) < 0) continue;
                        seek[n++] = file.getLong(p);
                        seek[n++] = file.getLong(p + 8);
                    }
                    seek = Arrays.copyOf(seek, n);
                }
                at += size;
            }
            if (rate <= 0 || block <= 0) throw new IllegalArgumentException("FLAC 缺少基本信息");
            if (width > 24) throw new IllegalArgumentException(AudioProbe.tooDeep(width));
            audio = at;
            fixedBlock = block;
            sampleRate = rate;
            channels = ch;
            bits = width;
            points = seek;
            for (int i = 0; i < ch; i++) samples[i] = new int[65536];
            if (confirmed(audio, end) == null) throw new IllegalArgumentException("FLAC 里没有完好的音频");
            total = length > 0 ? length : measure();
            seek(0);
        } catch (IndexOutOfBoundsException e) {
            close();
            throw new IllegalArgumentException("FLAC 文件不完整");
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** 边录边存的文件没有写总长度，从末尾往前找最后一帧。 */
    private long measure() {
        for (int from = end - 1; from > audio; ) {
            from = Math.max(audio, from - 65536);
            Head last = null;
            for (Head h = confirmed(from, end); h != null; h = confirmed(h.at + 1, end)) last = h;
            if (last != null) return last.sample + last.block;
        }
        throw new IllegalArgumentException("FLAC 里没有完好的音频");
    }

    @Override public String codec() { return "FLAC " + bits + " 位"; }
    @Override public int channels() { return channels; }
    @Override public String layout() { return Downmix.usual(channels); }
    @Override public int sampleRate() { return sampleRate; }
    @Override public long frames() { return total; }

    @Override
    public int read(float[] out, int wanted) {
        int done = 0;
        float scale = 1f / (1 << bits - 1);
        wanted = (int)Math.min(wanted, total - position);
        while (done < wanted) {
            if (position >= blockEnd) advance();
            int from = (int)(position - blockStart), n = (int)Math.min(wanted - done, blockEnd - position);
            for (int c = 0; c < channels; c++) {
                int[] s = samples[c];
                for (int i = 0; i < n; i++) out[(done + i) * channels + c] = silent ? 0 : s[from + i] * scale;
            }
            done += n;
            position += n;
        }
        return done;
    }

    @Override
    public void seek(long frame) {
        position = Math.clamp(frame, 0, total);
        int low = audio, high = end;
        for (int i = 0; i < points.length; i += 2) {
            long at = audio + points[i + 1];
            Head h = at < end ? head((int)at) : null;
            // 改过标签或剪过的文件，跳转表可能是错的。
            if (h == null || h.sample != points[i]) continue;
            if (h.sample <= position) low = Math.max(low, h.at);
            else high = Math.min(high, h.at);
        }
        while (high - low > 65536) {
            int middle = low + (high - low) / 2;
            Head h = confirmed(middle, high);
            if (h == null || h.sample > position) high = middle;
            else low = h.at;
        }
        next = low;
        blockEnd = -1;
        // 落点之前的帧解出来丢掉，直到包含目标的那一帧。
        while (blockEnd <= position && position < total) advance();
    }

    /** 解出下一块。遇到坏数据就跳到下一个可靠的帧，中间留静音。 */
    private void advance() {
        Head h = head(next);
        // 顺着读总能接上。接不上就是缺了一段或有坏数据，往后找一帧校验无误的。
        if (h == null || blockEnd >= 0 && h.sample != blockEnd) h = confirmed(next, end);
        // 刚定位时从找到的帧接起，除非它已经越过了目标。
        long expected = blockEnd >= 0 ? blockEnd : h == null ? position : Math.min(h.sample, position);
        if (h == null) {
            hush(expected, total);
            next = end;
            return;
        }
        if (h.sample == expected) {
            try {
                decode(h);
                blockStart = h.sample;
                blockEnd = h.sample + h.block;
                silent = false;
            } catch (Damaged | IndexOutOfBoundsException e) {
                hush(h.sample, h.sample + h.block);
                next = h.at + 1;
            }
        } else if (h.sample > expected) {
            hush(expected, Math.min(h.sample, total));
            next = h.at;
        } else {
            next = h.at + 1;
        }
    }

    private void hush(long from, long to) {
        blockStart = from;
        blockEnd = Math.max(to, from + 1);
        silent = true;
    }

    /** 压缩数据里偶尔会凑出帧头的样子，所以把整帧解一遍，校验和对上才算找到。 */
    private Head confirmed(int from, int limit) {
        for (Head h = find(from, limit); h != null; h = find(h.at + 1, limit)) {
            try {
                decode(h);
                return h;
            } catch (Damaged | IndexOutOfBoundsException e) {
                // 不是真正的帧头，继续找。
            }
        }
        return null;
    }

    private Head find(int from, int limit) {
        for (int at = from; at < limit - 5; at++) {
            if (file.get(at) != -1) continue;
            Head h = head(at);
            if (h != null) return h;
        }
        return null;
    }

    /** 当前位置是完整有效、且与整首歌参数一致的帧头时返回它。 */
    private Head head(int at) {
        if (at + 6 > end || (file.getShort(at) & 0xFFFE) != 0xFFF8) return null;
        int b2 = file.get(at + 2) & 255, b3 = file.get(at + 3) & 255, p = at + 4;
        int blockCode = b2 >> 4, rateCode = b2 & 15, assignment = b3 >> 4, sizeCode = b3 >> 1 & 7;
        if (blockCode == 0 || rateCode == 15 || assignment > 10 || (b3 & 1) != 0 || sizeCode == 3 || sizeCode == 7) return null;
        if ((assignment < 8 ? assignment + 1 : 2) != channels) return null;
        // 帧号或样本号，用扩展到七字节的 UTF-8 写法。
        int lead = file.get(p++) & 255, more = lead < 0x80 ? 0 : Integer.numberOfLeadingZeros(~(lead << 24)) - 1;
        if (more < 0 || lead >= 0x80 && more == 0 || more > 6 || p + more + 5 > end) return null;
        long number = more == 0 ? lead : lead & 0x3F >> more;
        for (int i = 0; i < more; i++) {
            int b = file.get(p++) & 255;
            if ((b & 0xC0) != 0x80) return null;
            number = number << 6 | b & 0x3F;
        }
        int block = BLOCK_SIZES[blockCode];
        if (blockCode == 6) block = (file.get(p++) & 255) + 1;
        if (blockCode == 7) {
            block = (file.getShort(p) & 0xFFFF) + 1;
            p += 2;
        }
        p += rateCode == 12 ? 1 : rateCode >= 13 ? 2 : 0;
        int crc = 0;
        for (int i = at; i < p; i++) crc = CRC8[crc ^ file.get(i) & 255];
        if (p >= end || crc != (file.get(p) & 255)) return null;
        int width = switch (sizeCode) {
            case 0 -> bits;
            case 1 -> 8;
            case 2 -> 12;
            case 4 -> 16;
            case 5 -> 20;
            default -> 24;
        };
        boolean variable = (file.get(at + 1) & 1) != 0;
        return width != bits ? null : new Head(at, p + 1 - at, variable ? number : number * fixedBlock, block, assignment, width);
    }

    private void decode(Head h) {
        bitAt = h.at + h.bytes;
        held = 0;
        cache = 0;
        for (int c = 0; c < channels; c++) {
            // 差值声道多一位。
            boolean side = h.assignment == 8 && c == 1 || h.assignment == 9 && c == 0 || h.assignment == 10 && c == 1;
            subframe(samples[c], h.block, h.bits + (side ? 1 : 0));
        }
        int tail = bitAt - held / 8, crc = 0;
        for (int i = h.at; i < tail; i++) crc = (crc << 8 ^ CRC16[crc >> 8 ^ file.get(i) & 255]) & 0xFFFF;
        if (crc != (file.getShort(tail) & 0xFFFF)) throw new Damaged();
        next = tail + 2;

        int[] a = samples[0], b = samples[1];
        switch (h.assignment) {
            case 8 -> { for (int i = 0; i < h.block; i++) b[i] = a[i] - b[i]; }
            case 9 -> { for (int i = 0; i < h.block; i++) a[i] += b[i]; }
            case 10 -> {
                for (int i = 0; i < h.block; i++) {
                    int side = b[i], middle = a[i] << 1 | side & 1;
                    a[i] = middle + side >> 1;
                    b[i] = middle - side >> 1;
                }
            }
            default -> { }
        }
    }

    private void subframe(int[] out, int block, int width) {
        if (read(1) != 0) throw new Damaged();
        int type = read(6), wasted = read(1) == 0 ? 0 : unary() + 1;
        width -= wasted;
        if (width <= 0) throw new Damaged();
        if (type == 0) {
            Arrays.fill(out, 0, block, signed(width));
        } else if (type == 1) {
            for (int i = 0; i < block; i++) out[i] = signed(width);
        } else if (type >= 8 && type <= 12) {
            fixed(out, block, type - 8, width);
        } else if (type >= 32) {
            linear(out, block, type - 31, width);
        } else {
            throw new Damaged();
        }
        if (wasted > 0) for (int i = 0; i < block; i++) out[i] <<= wasted;
    }

    private void fixed(int[] s, int block, int order, int width) {
        if (order > block) throw new Damaged();
        for (int i = 0; i < order; i++) s[i] = signed(width);
        residual(s, block, order);
        for (int i = order; i < block; i++) {
            s[i] += switch (order) {
                case 1 -> s[i - 1];
                case 2 -> 2 * s[i - 1] - s[i - 2];
                case 3 -> 3 * (s[i - 1] - s[i - 2]) + s[i - 3];
                case 4 -> 4 * (s[i - 1] + s[i - 3]) - 6 * s[i - 2] - s[i - 4];
                default -> 0;
            };
        }
    }

    private void linear(int[] s, int block, int order, int width) {
        if (order > block) throw new Damaged();
        for (int i = 0; i < order; i++) s[i] = signed(width);
        int precision = read(4) + 1, shift = signed(5);
        if (precision == 16 || shift < 0) throw new Damaged();
        int[] weights = new int[order];
        for (int i = 0; i < order; i++) weights[i] = signed(precision);
        residual(s, block, order);
        for (int i = order; i < block; i++) {
            long sum = 0;
            for (int k = 0; k < order; k++) sum += (long)weights[k] * s[i - 1 - k];
            s[i] += (int)(sum >> shift);
        }
    }

    /** 残差按分区做莱斯编码，直接写进 s，随后再加上预测值。 */
    private void residual(int[] s, int block, int order) {
        int method = read(2), partitions = 1 << read(4), wide = method == 0 ? 4 : 5;
        if (method > 1 || block % partitions != 0 || block / partitions < order) throw new Damaged();
        int at = order;
        for (int p = 0; p < partitions; p++) {
            int stop = (p + 1) * (block / partitions), parameter = read(wide);
            if (parameter == (1 << wide) - 1) {
                int raw = read(5);
                for (; at < stop; at++) s[at] = raw == 0 ? 0 : signed(raw);
            } else {
                for (; at < stop; at++) {
                    int v = unary() << parameter | read(parameter);
                    s[at] = v >>> 1 ^ -(v & 1);
                }
            }
        }
    }

    private void fill() {
        // 允许越过末尾一点，读到零。再多就是坏数据。
        if (bitAt > end + 8) throw new Damaged();
        while (held <= 56) {
            cache |= (bitAt < end ? file.get(bitAt) & 255L : 0) << 56 - held;
            bitAt++;
            held += 8;
        }
    }

    private int read(int n) {
        if (n == 0) return 0;
        if (held < n) fill();
        int v = (int)(cache >>> 64 - n);
        cache <<= n;
        held -= n;
        return v;
    }

    private int signed(int n) {
        int v = read(n);
        return v << 32 - n >> 32 - n;
    }

    private int unary() {
        int count = 0;
        while (cache == 0) {
            count += held;
            held = 0;
            fill();
        }
        int zeros = Long.numberOfLeadingZeros(cache);
        cache <<= zeros;
        cache <<= 1;
        held -= zeros + 1;
        return count + zeros;
    }

    @Override
    public void close() {
        if (file != null) release.run();
        file = null;
    }
}
