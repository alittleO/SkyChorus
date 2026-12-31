package dev.skychorus.client.audio;

import static dev.skychorus.client.audio.Mp3Tables.*;

import java.util.Arrays;

/**
 * MPEG Layer III 逐帧解码，输出浮点样本。算法移植自 minimp3 的标量路径
 * （https://github.com/lieff/minimp3，CC0 1.0），支持 MPEG-1、2、2.5。
 */
final class Mp3Decoder {
    private static final int RESERVOIR = 511, SHORT_BLOCK = 2, STOP_BLOCK = 3, MAX_SCFI = 44;

    /** 四字节帧头。 */
    record Header(int b1, int b2, int b3) {
        private static final int[][] HALF_RATES = {
            {0, 4, 8, 12, 16, 20, 24, 28, 32, 40, 48, 56, 64, 72, 80},
            {0, 16, 20, 24, 28, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160}
        };
        private static final int[] RATES = {44100, 48000, 32000};

        /** 不是可用的 Layer III 帧头时返回 null。不支持自由码率。 */
        static Header read(byte[] d, int at) {
            if (at < 0 || at + 4 > d.length || d[at] != -1) return null;
            int b1 = d[at + 1] & 255, b2 = d[at + 2] & 255, b3 = d[at + 3] & 255;
            boolean valid = ((b1 & 0xF0) == 0xF0 || (b1 & 0xFE) == 0xE2) && (b1 & 6) == 2
                    && b2 >> 4 != 15 && b2 >> 4 != 0 && (b2 >> 2 & 3) != 3;
            return valid ? new Header(b1, b2, b3) : null;
        }

        /** 版本和采样率一致，才算同一条流。 */
        boolean matches(Header o) { return o != null && ((b1 ^ o.b1) & 0xFE) == 0 && ((b2 ^ o.b2) & 0x0C) == 0; }
        boolean mpeg1() { return (b1 & 8) != 0; }
        boolean mono() { return (b3 & 0xC0) == 0xC0; }
        boolean midSide() { return (b3 & 0xE0) == 0x60; }
        boolean midSideFlag() { return (b3 & 0x20) != 0; }
        boolean intensity() { return (b3 & 0x10) != 0; }
        boolean crc() { return (b1 & 1) == 0; }
        int channels() { return mono() ? 1 : 2; }
        int samples() { return mpeg1() ? 1152 : 576; }
        int sampleRate() { return RATES[b2 >> 2 & 3] >> (mpeg1() ? 0 : 1) >> ((b1 & 16) != 0 ? 0 : 1); }
        int kbps() { return 2 * HALF_RATES[mpeg1() ? 1 : 0][b2 >> 4]; }
        int bytes() { return samples() * kbps() * 125 / sampleRate() + (b2 >> 1 & 1); }
        int sideInfo() { return mpeg1() ? mono() ? 17 : 32 : mono() ? 9 : 17; }
        private int band() { return (b2 >> 2 & 3) + ((b1 >> 3 & 1) + (b1 >> 4 & 1)) * 3; }
    }

    private static final class Granule {
        int[] bands;
        int length, bigValues, scalefactorCompress, globalGain, blockType, longBands, shortBands;
        int scalefactorScale, count1Table, shared;
        boolean mixed, emphasis;
        final int[] table = new int[3], region = new int[3], subblockGain = new int[3];
    }

    /** 按位读取。越过末尾时返回 0，与参考实现一致。 */
    private static final class Bits {
        byte[] data;
        int base, pos, limit;

        void set(byte[] data, int base, int bytes) {
            this.data = data;
            this.base = base;
            pos = 0;
            limit = bytes * 8;
        }

        int get(int n) {
            int s = pos & 7, shift = n + s, p = base + (pos >> 3), cache = 0;
            if ((pos += n) > limit || n == 0) return 0;
            int next = data[p++] & (255 >> s);
            while ((shift -= 8) > 0) {
                cache |= next << shift;
                next = data[p++] & 255;
            }
            return cache | next >>> -shift;
        }
    }

    private final float[][] overlap = new float[2][9 * 32];
    private final float[] filter = new float[15 * 64];
    private final byte[] reservoir = new byte[RESERVOIR];
    private int reserved;

    private final Bits frameBits = new Bits(), bits = new Bits();
    private final byte[] main = new byte[RESERVOIR + 2304];
    private final Granule[] granules = {new Granule(), new Granule(), new Granule(), new Granule()};
    /** 左声道占前 576 个，右声道占后 576 个。 */
    private final float[] spectrum = new float[2 * 576];
    private final float[] scale = new float[40], work = new float[(18 + 15) * 64];
    private final int[][] intensityPos = new int[2][40];
    private final int[] rawScale = new int[43], scaleSize = new int[4], topBand = new int[3];
    private final float[] co = new float[9], si = new float[9], dct = new float[32], shortBlock = new float[18];
    private final float[] a = new float[4], b = new float[4];

    void reset() {
        for (float[] o : overlap) Arrays.fill(o, 0);
        Arrays.fill(filter, 0);
        reserved = 0;
    }

    /**
     * 解一帧，写入交错样本。比特池里缺少前面的数据，或这一帧损坏时返回 false，输出为静音。
     * 缺数据时仍会记住这一帧，供后面的帧使用。
     */
    boolean decode(byte[] data, int at, Header h, float[] pcm) {
        int channels = h.channels(), size = h.bytes();
        boolean complete = false;
        try {
            frameBits.set(data, at + 4, size - 4);
            if (h.crc()) frameBits.get(16);
            int begin = sideInfo(h);
            if (begin < 0 || frameBits.pos > frameBits.limit) {
                reset();
            } else {
                complete = restoreReservoir(begin);
                if (complete) {
                    for (int[] p : intensityPos) Arrays.fill(p, 0);
                    int count = h.mpeg1() ? 2 : 1;
                    for (int g = 0; g < count; g++) {
                        Arrays.fill(spectrum, 0);
                        granule(h, g * channels, channels);
                        synthesize(pcm, g * 576 * channels, channels);
                    }
                }
                saveReservoir();
            }
        } catch (IndexOutOfBoundsException e) {
            // 损坏的码流会把下标带出界，按坏帧处理。
            reset();
            complete = false;
        }
        if (!complete) Arrays.fill(pcm, 0, h.samples() * channels, 0);
        return complete;
    }

    private int sideInfo(Header h) {
        Bits bs = frameBits;
        int shared = 0, begin, sum = 0, count = h.mono() ? 1 : 2, rate = h.band();
        if (rate != 0) rate--;
        if (h.mpeg1()) {
            count *= 2;
            begin = bs.get(9);
            shared = bs.get(7 + count);
        } else {
            begin = bs.get(8 + count) >> count;
        }
        for (int i = 0; i < count; i++) {
            Granule g = granules[i];
            if (h.mono()) shared <<= 4;
            g.length = bs.get(12);
            sum += g.length;
            g.bigValues = bs.get(9);
            if (g.bigValues > 288) return -1;
            g.globalGain = bs.get(8);
            g.scalefactorCompress = bs.get(h.mpeg1() ? 4 : 9);
            g.bands = LONG_BANDS[rate];
            g.longBands = 22;
            g.shortBands = 0;
            int tables;
            if (bs.get(1) != 0) {
                g.blockType = bs.get(2);
                if (g.blockType == 0) return -1;
                g.mixed = bs.get(1) != 0;
                g.region[0] = 7;
                g.region[1] = 255;
                if (g.blockType == SHORT_BLOCK) {
                    shared &= 0x0F0F;
                    if (!g.mixed) {
                        g.region[0] = 8;
                        g.bands = SHORT_BANDS[rate];
                        g.longBands = 0;
                        g.shortBands = 39;
                    } else {
                        g.bands = MIXED_BANDS[rate];
                        g.longBands = h.mpeg1() ? 8 : 6;
                        g.shortBands = 30;
                    }
                }
                tables = bs.get(10) << 5;
                for (int k = 0; k < 3; k++) g.subblockGain[k] = bs.get(3);
            } else {
                g.blockType = 0;
                g.mixed = false;
                tables = bs.get(15);
                g.region[0] = bs.get(4);
                g.region[1] = bs.get(3);
                g.region[2] = 255;
            }
            g.table[0] = tables >> 10;
            g.table[1] = tables >> 5 & 31;
            g.table[2] = tables & 31;
            g.emphasis = h.mpeg1() ? bs.get(1) != 0 : g.scalefactorCompress >= 500;
            g.scalefactorScale = bs.get(1);
            g.count1Table = bs.get(1);
            g.shared = shared >> 12 & 15;
            shared <<= 4;
        }
        return sum + bs.pos > bs.limit + begin * 8 ? -1 : begin;
    }

    private boolean restoreReservoir(int begin) {
        int bytes = (frameBits.limit - frameBits.pos) / 8, have = Math.min(reserved, begin);
        System.arraycopy(reservoir, Math.max(0, reserved - begin), main, 0, have);
        System.arraycopy(frameBits.data, frameBits.base + frameBits.pos / 8, main, have, bytes);
        bits.set(main, 0, have + bytes);
        return reserved >= begin;
    }

    private void saveReservoir() {
        int pos = (bits.pos + 7) / 8, remains = bits.limit / 8 - pos;
        if (remains > RESERVOIR) {
            pos += remains - RESERVOIR;
            remains = RESERVOIR;
        }
        if (remains > 0) System.arraycopy(main, pos, reservoir, 0, remains);
        reserved = Math.max(0, remains);
    }

    private void granule(Header h, int first, int channels) {
        for (int ch = 0; ch < channels; ch++) {
            Granule g = granules[first + ch];
            int limit = bits.pos + g.length;
            scalefactors(h, intensityPos[ch], g, ch);
            huffman(ch * 576, g, limit);
        }
        if (h.intensity() && channels == 2) intensityStereo(h, first);
        else if (h.midSide()) midSide(0, 576);
        for (int ch = 0; ch < channels; ch++) {
            Granule g = granules[first + ch];
            int at = ch * 576, aliasBands = 31, longBlocks = (g.mixed ? 2 : 0) << (h.band() == 2 ? 1 : 0);
            if (g.shortBands != 0) {
                aliasBands = longBlocks - 1;
                reorder(at + longBlocks * 18, g.bands, g.longBands);
            }
            antialias(at, aliasBands);
            float[] window = MDCT_WINDOW[g.blockType == STOP_BLOCK ? 1 : 0];
            if (longBlocks > 0) imdct36(at, overlap[ch], 0, MDCT_WINDOW[0], longBlocks);
            int rest = at + 18 * longBlocks;
            if (g.blockType == SHORT_BLOCK) imdctShort(rest, overlap[ch], 9 * longBlocks, 32 - longBlocks);
            else imdct36(rest, overlap[ch], 9 * longBlocks, window, 32 - longBlocks);
            for (int k = 18; k < 576; k += 36) {
                for (int i = 1; i < 18; i += 2) spectrum[at + k + i] = -spectrum[at + k + i];
            }
        }
    }

    private void scalefactors(Header h, int[] positions, Granule g, int ch) {
        int[] parts = PARTITIONS[(g.shortBands != 0 ? 1 : 0) + (g.longBands == 0 ? 1 : 0)];
        int partAt = 0, shift = g.scalefactorScale + 1, shared = g.shared;
        if (h.mpeg1()) {
            int part = SCALEFACTOR_BITS[g.scalefactorCompress];
            scaleSize[0] = scaleSize[1] = part >> 2;
            scaleSize[2] = scaleSize[3] = part & 3;
        } else {
            int intensity = h.intensity() && ch != 0 ? 1 : 0, code = g.scalefactorCompress >> intensity;
            int k = intensity * 12;
            for (int product; code >= 0; code -= product, k += 4) {
                product = 1;
                for (int i = 3; i >= 0; i--) {
                    scaleSize[i] = code / product % LSF_MODULI[k + i];
                    product *= LSF_MODULI[k + i];
                }
            }
            partAt = k;
            shared = -16;
        }
        int at = 0;
        for (int i = 0; i < 4 && parts[partAt + i] != 0; i++, shared *= 2) {
            int count = parts[partAt + i], width = scaleSize[i];
            if ((shared & 8) != 0) {
                System.arraycopy(positions, at, rawScale, at, count);
            } else {
                int illegal = shared < 0 ? (1 << width) - 1 : -1;
                for (int k = 0; k < count; k++) {
                    int s = bits.get(width);
                    // 强度立体声里全 1 表示没有位置。
                    positions[at + k] = width != 0 && s == illegal ? 255 : s;
                    rawScale[at + k] = s;
                }
            }
            at += count;
        }
        rawScale[at] = rawScale[at + 1] = rawScale[at + 2] = 0;

        if (g.shortBands != 0) {
            for (int i = 0; i < g.shortBands; i++) {
                rawScale[g.longBands + i] += g.subblockGain[i % 3] << 3 - shift;
            }
        } else if (g.emphasis) {
            for (int i = 0; i < PREEMPHASIS.length; i++) rawScale[11 + i] += PREEMPHASIS[i];
        }
        float gain = quarterPower(1 << MAX_SCFI / 4, MAX_SCFI - (g.globalGain - 214 - (h.midSide() ? 2 : 0)));
        for (int i = 0; i < g.longBands + g.shortBands; i++) scale[i] = quarterPower(gain, rawScale[i] << shift);
    }

    private static float quarterPower(float y, int exponent) {
        int e;
        do {
            e = Math.min(120, exponent);
            y *= QUARTER_POWERS[e & 3] * (1 << 30 >>> (e >> 2));
        } while ((exponent -= e) > 0);
        return y;
    }

    private static float power43(int x) {
        if (x < 129) return POW43[16 + x];
        int factor = 256;
        if (x < 1024) {
            factor = 16;
            x <<= 3;
        }
        int sign = 2 * x & 64;
        float fraction = (float)((x & 63) - sign) / ((x & ~63) + sign);
        return POW43[16 + (x + sign >> 6)] * (1f + fraction * (4f / 3 + fraction * (2f / 9))) * factor;
    }

    private void huffman(int dst, Granule g, int limit) {
        float[] out = spectrum;
        int[] bands = g.bands;
        byte[] d = main;
        int next = bits.pos >> 3, end = bits.limit >> 3, sh = (bits.pos & 7) - 8, cache = 0;
        for (int i = 0; i < 4; i++) cache = cache << 8 | (next + i < end ? d[next + i] & 255 : 0);
        cache <<= bits.pos & 7;
        next += 4;

        float one = 0;
        int band = 0, region = 0, big = g.bigValues, np = 0;
        while (big > 0 && next * 8 - 24 + sh <= limit) {
            int table = g.table[region], left = g.region[region++];
            int book = HUFFMAN_INDEX[table], linear = LINBITS[table];
            do {
                np = bands[band] / 2;
                int pairs = Math.min(big, np);
                one = scale[band++];
                do {
                    int w = 5, leaf = HUFFMAN[book + (cache >>> 27)];
                    if (next * 8 - 24 + sh > limit) break;
                    while (leaf < 0) {
                        cache <<= w;
                        sh += w;
                        w = leaf & 7;
                        leaf = HUFFMAN[book + (cache >>> 32 - w) - (leaf >> 3)];
                    }
                    cache <<= leaf >> 8;
                    sh += leaf >> 8;
                    for (int j = 0; j < 2; j++, dst++, leaf >>= 4) {
                        int value = leaf & 15;
                        if (value == 15 && linear != 0) {
                            value += cache >>> 32 - linear;
                            cache <<= linear;
                            sh += linear;
                            while (sh >= 0 && next < end) {
                                cache |= (d[next++] & 255) << sh;
                                sh -= 8;
                            }
                            out[dst] = one * power43(value) * (cache < 0 ? -1 : 1);
                        } else {
                            out[dst] = POW43[16 + value - 16 * (cache >>> 31)] * one;
                        }
                        if (value != 0) {
                            cache <<= 1;
                            sh++;
                        }
                    }
                    while (sh >= 0 && next < end) {
                        cache |= (d[next++] & 255) << sh;
                        sh -= 8;
                    }
                } while (--pairs != 0);
            } while ((big -= np) > 0 && --left >= 0);
        }

        // 剩下的都是 0 和正负 1，四个一组。
        int[] codes = g.count1Table != 0 ? COUNT1_B : COUNT1_A;
        np = 1 - big;
        for (;; dst += 4) {
            int leaf = codes[cache >>> 28];
            if ((leaf & 8) == 0) leaf = codes[(leaf >> 3) + (cache << 4 >>> 32 - (leaf & 3))];
            cache <<= leaf & 7;
            sh += leaf & 7;
            if (next * 8 - 24 + sh > limit) break;
            boolean ended = false;
            for (int k = 0; k < 4; k++) {
                if ((k & 1) == 0 && --np == 0) {
                    np = bands[band] / 2;
                    if (np == 0) {
                        ended = true;
                        break;
                    }
                    one = scale[band++];
                }
                if ((leaf & 128 >> k) != 0) {
                    out[dst + k] = cache < 0 ? -one : one;
                    cache <<= 1;
                    sh++;
                }
            }
            if (ended) break;
            while (sh >= 0 && next < end) {
                cache |= (d[next++] & 255) << sh;
                sh -= 8;
            }
        }
        bits.pos = limit;
    }

    private void midSide(int left, int n) {
        float[] s = spectrum;
        for (int i = left; i < left + n; i++) {
            float m = s[i], d = s[i + 576];
            s[i] = m + d;
            s[i + 576] = m - d;
        }
    }

    private void intensityStereo(Header h, int first) {
        Granule g = granules[first];
        int[] positions = intensityPos[1], bands = g.bands;
        int count = g.longBands + g.shortBands, blocks = g.shortBands != 0 ? 3 : 1;
        Arrays.fill(topBand, -1);
        for (int i = 0, right = 576; i < count; right += bands[i++]) {
            for (int k = 0; k < bands[i]; k++) {
                if (spectrum[right + k] != 0) {
                    topBand[i % 3] = i;
                    break;
                }
            }
        }
        if (g.longBands != 0) {
            topBand[0] = topBand[1] = topBand[2] = Math.max(Math.max(topBand[0], topBand[1]), topBand[2]);
        }
        for (int i = 0; i < blocks; i++) {
            int top = count - blocks + i, previous = top - blocks;
            positions[top] = topBand[i] >= previous ? h.mpeg1() ? 3 : 0 : positions[previous];
        }
        int max = h.mpeg1() ? 7 : 64, step = granules[first + 1].scalefactorCompress & 1;
        for (int i = 0, left = 0; bands[i] != 0; left += bands[i++]) {
            int position = positions[i];
            if (i > topBand[i % 3] && position < max) {
                float kl, kr, s = h.midSideFlag() ? 1.41421356f : 1;
                if (h.mpeg1()) {
                    kl = PAN[2 * position];
                    kr = PAN[2 * position + 1];
                } else {
                    kl = 1;
                    kr = quarterPower(1, (position + 1 >> 1) << step);
                    if ((position & 1) != 0) {
                        kl = kr;
                        kr = 1;
                    }
                }
                for (int k = left; k < left + bands[i]; k++) {
                    spectrum[k + 576] = spectrum[k] * kr * s;
                    spectrum[k] = spectrum[k] * kl * s;
                }
            } else if (h.midSideFlag()) {
                midSide(left, bands[i]);
            }
        }
    }

    private void reorder(int at, int[] bands, int band) {
        int src = at, n = 0;
        for (int len; (len = bands[band]) != 0; band += 3, src += 2 * len) {
            for (int i = 0; i < len; i++, src++) {
                work[n++] = spectrum[src];
                work[n++] = spectrum[src + len];
                work[n++] = spectrum[src + 2 * len];
            }
        }
        System.arraycopy(work, 0, spectrum, at, n);
    }

    private void antialias(int at, int bands) {
        float[] s = spectrum;
        for (; bands > 0; bands--, at += 18) {
            for (int i = 0; i < 8; i++) {
                float u = s[at + 18 + i], d = s[at + 17 - i];
                s[at + 18 + i] = u * ALIAS[0][i] - d * ALIAS[1][i];
                s[at + 17 - i] = u * ALIAS[1][i] + d * ALIAS[0][i];
            }
        }
    }

    private static void dct9(float[] y) {
        float s0 = y[0], s2 = y[2], s4 = y[4], s6 = y[6], s8 = y[8];
        float t0 = s0 + s6 * 0.5f;
        s0 -= s6;
        float t4 = (s4 + s2) * 0.93969262f, t2 = (s8 + s2) * 0.76604444f;
        s6 = (s4 - s8) * 0.17364818f;
        s4 += s8 - s2;
        s2 = s0 - s4 * 0.5f;
        y[4] = s4 + s0;
        s8 = t0 - t2 + s6;
        s0 = t0 - t4 + t2;
        s4 = t0 + t4 - s6;

        float s1 = y[1], s3 = y[3], s5 = y[5], s7 = y[7];
        s3 *= 0.86602540f;
        t0 = (s5 + s1) * 0.98480775f;
        t4 = (s5 - s7) * 0.34202014f;
        t2 = (s1 + s7) * 0.64278761f;
        s1 = (s1 - s5 - s7) * 0.86602540f;
        s5 = t0 - s3 - t2;
        s7 = t4 - s3 - t0;
        s3 = t4 + s3 - t2;

        y[0] = s4 - s7;
        y[1] = s2 + s1;
        y[2] = s0 - s3;
        y[3] = s8 + s5;
        y[5] = s8 - s5;
        y[6] = s0 + s3;
        y[7] = s2 - s1;
        y[8] = s4 + s7;
    }

    private void imdct36(int at, float[] over, int overAt, float[] window, int bands) {
        float[] s = spectrum;
        for (int j = 0; j < bands; j++, at += 18, overAt += 9) {
            co[0] = -s[at];
            si[0] = s[at + 17];
            for (int i = 0; i < 4; i++) {
                si[8 - 2 * i] = s[at + 4 * i + 1] - s[at + 4 * i + 2];
                co[1 + 2 * i] = s[at + 4 * i + 1] + s[at + 4 * i + 2];
                si[7 - 2 * i] = s[at + 4 * i + 4] - s[at + 4 * i + 3];
                co[2 + 2 * i] = -(s[at + 4 * i + 3] + s[at + 4 * i + 4]);
            }
            dct9(co);
            dct9(si);
            for (int i = 1; i < 9; i += 2) si[i] = -si[i];
            for (int i = 0; i < 9; i++) {
                float old = over[overAt + i];
                float sum = co[i] * TWIDDLE9[9 + i] + si[i] * TWIDDLE9[i];
                over[overAt + i] = co[i] * TWIDDLE9[i] - si[i] * TWIDDLE9[9 + i];
                s[at + i] = old * window[i] - sum * window[9 + i];
                s[at + 17 - i] = old * window[9 + i] + sum * window[i];
            }
        }
    }

    private static void idct3(float x0, float x1, float x2, float[] dst) {
        float m = x1 * 0.86602540f, n = x0 - x2 * 0.5f;
        dst[1] = x0 + x2;
        dst[0] = n + m;
        dst[2] = n - m;
    }

    /** 输入取自 shortBlock，从 from 开始每三个取一个。 */
    private void imdct12(int from, float[] dst, int dstAt, float[] over, int overAt) {
        float[] x = shortBlock;
        idct3(-x[from], x[from + 6] + x[from + 3], x[from + 12] + x[from + 9], co);
        idct3(x[from + 15], x[from + 12] - x[from + 9], x[from + 6] - x[from + 3], si);
        si[1] = -si[1];
        for (int i = 0; i < 3; i++) {
            float old = over[overAt + i];
            float sum = co[i] * TWIDDLE3[3 + i] + si[i] * TWIDDLE3[i];
            over[overAt + i] = co[i] * TWIDDLE3[i] - si[i] * TWIDDLE3[3 + i];
            dst[dstAt + i] = old * TWIDDLE3[2 - i] - sum * TWIDDLE3[5 - i];
            dst[dstAt + 5 - i] = old * TWIDDLE3[5 - i] + sum * TWIDDLE3[2 - i];
        }
    }

    private void imdctShort(int at, float[] over, int overAt, int bands) {
        for (; bands > 0; bands--, overAt += 9, at += 18) {
            System.arraycopy(spectrum, at, shortBlock, 0, 18);
            System.arraycopy(over, overAt, spectrum, at, 6);
            imdct12(0, spectrum, at + 6, over, overAt + 6);
            imdct12(1, spectrum, at + 12, over, overAt + 6);
            imdct12(2, over, overAt, over, overAt + 6);
        }
    }

    private void dct2(int at) {
        float[] s = spectrum, t = dct;
        for (int k = 0; k < 18; k++) {
            int y = at + k;
            for (int i = 0; i < 8; i++) {
                float x0 = s[y + i * 18], x1 = s[y + (15 - i) * 18], x2 = s[y + (16 + i) * 18], x3 = s[y + (31 - i) * 18];
                float t0 = x0 + x3, t1 = x1 + x2;
                float t2 = (x1 - x2) * SECANTS[3 * i], t3 = (x0 - x3) * SECANTS[3 * i + 1];
                t[i] = t0 + t1;
                t[i + 8] = (t0 - t1) * SECANTS[3 * i + 2];
                t[i + 16] = t3 + t2;
                t[i + 24] = (t3 - t2) * SECANTS[3 * i + 2];
            }
            for (int x = 0; x < 32; x += 8) {
                float x0 = t[x], x1 = t[x + 1], x2 = t[x + 2], x3 = t[x + 3];
                float x4 = t[x + 4], x5 = t[x + 5], x6 = t[x + 6], x7 = t[x + 7];
                float xt = x0 - x7;
                x0 += x7;
                x7 = x1 - x6;
                x1 += x6;
                x6 = x2 - x5;
                x2 += x5;
                x5 = x3 - x4;
                x3 += x4;
                x4 = x0 - x3;
                x0 += x3;
                x3 = x1 - x2;
                x1 += x2;
                t[x] = x0 + x1;
                t[x + 4] = (x0 - x1) * 0.70710677f;
                x5 = x5 + x6;
                x6 = (x6 + x7) * 0.70710677f;
                x7 = x7 + xt;
                x3 = (x3 + x4) * 0.70710677f;
                x5 -= x7 * 0.198912367f;
                x7 += x5 * 0.382683432f;
                x5 -= x7 * 0.198912367f;
                x0 = xt - x6;
                xt += x6;
                t[x + 1] = (xt + x7) * 0.50979561f;
                t[x + 2] = (x4 + x3) * 0.54119611f;
                t[x + 3] = (x0 - x5) * 0.60134488f;
                t[x + 5] = (x0 + x5) * 0.89997619f;
                t[x + 6] = (x4 - x3) * 1.30656302f;
                t[x + 7] = (xt - x7) * 2.56291556f;
            }
            for (int i = 0; i < 7; i++, y += 72) {
                s[y] = t[i];
                s[y + 18] = t[16 + i] + t[24 + i] + t[25 + i];
                s[y + 36] = t[8 + i] + t[9 + i];
                s[y + 54] = t[17 + i] + t[24 + i] + t[25 + i];
            }
            s[y] = t[7];
            s[y + 18] = t[23] + t[31];
            s[y + 36] = t[15];
            s[y + 54] = t[31];
        }
    }

    private void synthesize(float[] pcm, int out, int channels) {
        for (int ch = 0; ch < channels; ch++) dct2(ch * 576);
        System.arraycopy(filter, 0, work, 0, filter.length);
        Arrays.fill(work, filter.length, filter.length + 18 * 64, 0);
        for (int i = 0; i < 18; i += 2) synthesizePair(i, pcm, out + 32 * channels * i, channels, i * 64);
        System.arraycopy(work, 18 * 64, filter, 0, filter.length);
    }

    private void synthesizePair(int left, float[] pcm, int dstL, int channels, int line) {
        float[] s = spectrum, z = work;
        int right = left + 576 * (channels - 1), dstR = dstL + channels - 1, zl = line + 15 * 64, w = 0;
        z[zl + 60] = s[left + 288];
        z[zl + 61] = s[right + 288];
        z[zl + 62] = s[left];
        z[zl + 63] = s[right];
        z[zl + 124] = s[left + 289];
        z[zl + 125] = s[right + 289];
        z[zl + 126] = s[left + 1];
        z[zl + 127] = s[right + 1];
        edge(pcm, dstR, channels, line + 61);
        edge(pcm, dstR + 32 * channels, channels, line + 125);
        edge(pcm, dstL, channels, line + 60);
        edge(pcm, dstL + 32 * channels, channels, line + 124);

        for (int i = 14; i >= 0; i--) {
            int at = zl + 4 * i, far = 18 * (31 - i), near = 18 * (1 + i);
            z[at] = s[left + far];
            z[at + 1] = s[right + far];
            z[at + 2] = s[left + 1 + far];
            z[at + 3] = s[right + 1 + far];
            z[at + 64] = s[left + 1 + near];
            z[at + 65] = s[right + 1 + near];
            z[at - 62] = s[left + near];
            z[at - 61] = s[right + near];
            Arrays.fill(a, 0);
            Arrays.fill(b, 0);
            for (int k = 0; k < 8; k++) {
                float w0 = SYNTHESIS[w++], w1 = SYNTHESIS[w++], sign = (k & 1) == 0 ? 1 : -1;
                int vz = at - k * 64, vy = at - (15 - k) * 64;
                for (int j = 0; j < 4; j++) {
                    b[j] += z[vz + j] * w1 + z[vy + j] * w0;
                    a[j] += sign * (z[vz + j] * w0 - z[vy + j] * w1);
                }
            }
            pcm[dstR + (15 - i) * channels] = a[1] / 32768;
            pcm[dstR + (17 + i) * channels] = b[1] / 32768;
            pcm[dstL + (15 - i) * channels] = a[0] / 32768;
            pcm[dstL + (17 + i) * channels] = b[0] / 32768;
            pcm[dstR + (47 - i) * channels] = a[3] / 32768;
            pcm[dstR + (49 + i) * channels] = b[3] / 32768;
            pcm[dstL + (47 - i) * channels] = a[2] / 32768;
            pcm[dstL + (49 + i) * channels] = b[2] / 32768;
        }
    }

    /** 每 32 个样本里的第 0 和第 16 个。 */
    private void edge(float[] pcm, int dst, int channels, int at) {
        float[] z = work;
        float v = (z[at + 14 * 64] - z[at]) * 29;
        v += (z[at + 64] + z[at + 13 * 64]) * 213;
        v += (z[at + 12 * 64] - z[at + 2 * 64]) * 459;
        v += (z[at + 3 * 64] + z[at + 11 * 64]) * 2037;
        v += (z[at + 10 * 64] - z[at + 4 * 64]) * 5153;
        v += (z[at + 5 * 64] + z[at + 9 * 64]) * 6574;
        v += (z[at + 8 * 64] - z[at + 6 * 64]) * 37489;
        v += z[at + 7 * 64] * 75038;
        pcm[dst] = v / 32768;
        at += 2;
        v = z[at + 14 * 64] * 104;
        v += z[at + 12 * 64] * 1567;
        v += z[at + 10 * 64] * 9727;
        v += z[at + 8 * 64] * 64019;
        v += z[at + 6 * 64] * -9975;
        v += z[at + 4 * 64] * -45;
        v += z[at + 2 * 64] * 146;
        v += z[at] * -5;
        pcm[dst + 16 * channels] = v / 32768;
    }
}
