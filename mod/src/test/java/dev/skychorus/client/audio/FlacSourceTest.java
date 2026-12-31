package dev.skychorus.client.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

/** 用一个很小的编码器拼出各种子帧，核对解码、定位和坏数据的处理。 */
public class FlacSourceTest {
    static { Fixtures.speak("zh_cn"); }

    private static final int BLOCK = 1024;
    private int released;

    /** 高位在前的比特流。 */
    private static final class Bits {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int held, count;

        Bits put(long value, int bits) {
            for (int i = bits - 1; i >= 0; i--) {
                held = held << 1 | (int)(value >>> i & 1);
                if (++count == 8) {
                    out.write(held);
                    held = count = 0;
                }
            }
            return this;
        }

        Bits align() {
            while (count != 0) put(0, 1);
            return this;
        }
    }

    private static int crc(byte[] data, int polynomial, int width) {
        int crc = 0, top = 1 << width - 1;
        for (byte b : data) {
            crc ^= (b & 255) << width - 8;
            for (int i = 0; i < 8; i++) crc = (crc & top) != 0 ? crc << 1 ^ polynomial : crc << 1;
        }
        return crc & (1 << width) - 1;
    }

    private static final int CONSTANT = 0, VERBATIM = 1, FIXED = 2, LINEAR = 3;

    private static final class Encoder {
        final int channels, bits;
        final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        /** 每帧相对第一帧的位置。 */
        final java.util.List<Integer> starts = new java.util.ArrayList<>();
        int frames;

        Encoder(int channels, int bits) {
            this.channels = channels;
            this.bits = bits;
        }

        /** @param assignment 0 独立，8 左加差，9 差加右，10 中加差 */
        Encoder frame(int[][] pcm, int assignment, int type, int order, int wasted) {
            int n = pcm[0].length;
            var b = new Bits();
            // 块长用十六位写出，采样率和位深沿用文件头。帧号用 UTF-8 写法。
            b.put(0xFFF8, 16).put(7, 4).put(0, 4).put(assignment == 0 ? channels - 1 : assignment, 4).put(0, 4);
            if (frames < 128) b.put(frames, 8);
            else b.put(0xC0 | frames >> 6, 8).put(0x80 | frames & 63, 8);
            b.put(n - 1, 16);
            b.put(crc(b.out.toByteArray(), 0x07, 8), 8);
            int[][] coded = pcm;
            if (assignment != 0) {
                int[] first = new int[n], second = new int[n];
                for (int i = 0; i < n; i++) {
                    int l = pcm[0][i], r = pcm[1][i];
                    first[i] = assignment == 8 ? l : assignment == 9 ? l - r : l + r >> 1;
                    second[i] = assignment == 9 ? r : l - r;
                }
                coded = new int[][] {first, second};
            }
            for (int c = 0; c < channels; c++) {
                boolean side = assignment == 9 ? c == 0 : assignment != 0 && c == 1;
                subframe(b, coded[c], bits + (side ? 1 : 0), type, order, wasted);
            }
            b.align();
            byte[] body = b.out.toByteArray();
            b.put(crc(body, 0x8005, 16), 16);
            starts.add(audio.size());
            audio.writeBytes(b.out.toByteArray());
            frames++;
            return this;
        }

        private static void subframe(Bits b, int[] s, int width, int type, int order, int wasted) {
            b.put(0, 1).put(type == CONSTANT ? 0 : type == VERBATIM ? 1 : type == FIXED ? 8 + order : 31 + order, 6);
            if (wasted == 0) b.put(0, 1);
            else {
                b.put(1, 1).put(1, wasted);
                s = Arrays.stream(s).map(v -> v >> wasted).toArray();
                width -= wasted;
            }
            if (type == CONSTANT) {
                b.put(s[0], width);
                return;
            }
            if (type == VERBATIM) {
                for (int v : s) b.put(v, width);
                return;
            }
            for (int i = 0; i < order; i++) b.put(s[i], width);
            int[][] fixed = {{}, {1}, {2, -1}, {3, -3, 1}, {4, -6, 4, -1}};
            int[] weights = fixed[order];
            if (type == LINEAR) {
                // 用整数权重走通用预测的写法，精度 5 位，移位 1。
                b.put(5 - 1, 4).put(1, 5);
                for (int w : weights) b.put(w * 2L, 5);
            }
            // 两个分区。前一个用莱斯编码，后一个直接写原值。
            b.put(1, 2).put(1, 4);
            for (int p = 0; p < 2; p++) {
                int from = p == 0 ? order : s.length / 2, to = p == 0 ? s.length / 2 : s.length, parameter = 9;
                if (p == 0) b.put(parameter, 5);
                else b.put(31, 5).put(28, 5);
                for (int i = from; i < to; i++) {
                    int guess = 0;
                    for (int k = 0; k < order; k++) guess += weights[k] * s[i - 1 - k];
                    int e = s[i] - guess;
                    if (p == 1) {
                        b.put(e, 28);
                        continue;
                    }
                    int folded = e << 1 ^ e >> 31;
                    for (int q = folded >>> parameter; q > 0; q--) b.put(0, 1);
                    b.put(1, 1).put(folded, parameter);
                }
            }
        }

        /** @param total 写进文件头的总长度，0 表示未知 */
        byte[] file(long total, long... seekPoints) {
            var b = new Bits();
            b.put(0x664C6143, 32).put(seekPoints.length == 0 ? 0x80 : 0, 8).put(34, 24);
            b.put(BLOCK, 16).put(BLOCK, 16).put(0, 24).put(0, 24);
            b.put(44100, 20).put(channels - 1, 3).put(bits - 1, 5).put(total, 36).put(0, 64).put(0, 64);
            if (seekPoints.length > 0) {
                b.put(0x83, 8).put(seekPoints.length / 2 * 18, 24);
                for (int i = 0; i < seekPoints.length; i += 2) b.put(seekPoints[i], 64).put(seekPoints[i + 1], 64).put(BLOCK, 16);
            }
            b.out.writeBytes(audio.toByteArray());
            return b.out.toByteArray();
        }
    }

    private FlacSource open(byte[] file) { return new FlacSource(ByteBuffer.wrap(file), () -> released++); }

    private static float[] read(FlacSource s, int frames) {
        float[] all = new float[frames * s.channels()], part = new float[777 * s.channels()];
        int done = 0;
        for (int n; done < frames && (n = s.read(part, Math.min(777, frames - done))) > 0; done += n) {
            System.arraycopy(part, 0, all, done * s.channels(), n * s.channels());
        }
        return Arrays.copyOf(all, done * s.channels());
    }

    /** 有高有低、两声道相关又不相同的内容。low 个最低位保持为零。 */
    private static int[][] sound(int channels, int bits, int frame, int length, int low) {
        double peak = (1 << bits - 1) * 0.7;
        int[][] out = new int[channels][length];
        for (int i = 0; i < length; i++) {
            double t = frame * (double)BLOCK + i;
            for (int c = 0; c < channels; c++) {
                out[c][i] = (int)(peak * Math.sin(t * 0.031 + c * 0.2) * (0.6 + 0.4 * Math.sin(t * 0.0007))) >> low << low;
            }
        }
        return out;
    }

    private static float[] expected(int[][][] frames, int bits) {
        int channels = frames[0].length, total = Arrays.stream(frames).mapToInt(f -> f[0].length).sum(), at = 0;
        float[] out = new float[total * channels];
        for (int[][] f : frames) {
            for (int i = 0; i < f[0].length; i++) for (int[] c : f) out[at++] = c[i] / (float)(1 << bits - 1);
        }
        return out;
    }

    @Test
    public void everyKindOfSubframe() {
        for (int bits : new int[] {8, 16, 24}) {
            for (int channels = 1; channels <= 2; channels++) {
                var encoder = new Encoder(channels, bits);
                var frames = new java.util.ArrayList<int[][]>();
                for (int assignment : channels == 1 ? new int[] {0} : new int[] {0, 8, 9, 10}) {
                    for (int type = VERBATIM; type <= LINEAR; type++) {
                        for (int order = type == LINEAR ? 1 : 0; order <= (type == VERBATIM ? 0 : 4); order++) {
                            int[][] pcm = sound(channels, bits, frames.size(), BLOCK, 0);
                            encoder.frame(pcm, assignment, type, order, 0);
                            frames.add(pcm);
                        }
                    }
                }
                int[][] flat = new int[channels][BLOCK];
                for (int[] c : flat) Arrays.fill(c, -77);
                encoder.frame(flat, 0, CONSTANT, 0, 0);
                frames.add(flat);
                int[][] coarse = sound(channels, bits, frames.size(), 300, 1);
                encoder.frame(coarse, 0, FIXED, 2, 1);
                frames.add(coarse);

                float[] all = expected(frames.toArray(int[][][]::new), bits);
                int total = all.length / channels;
                FlacSource s = open(encoder.file(total));
                assertEquals("FLAC " + bits + " 位", s.codec());
                assertEquals(channels, s.channels());
                assertEquals(44100, s.sampleRate());
                assertEquals(total, s.frames());
                assertArrayEquals(bits + " 位 " + channels + " 声道", all, read(s, total + 100), 0);
                s.close();
            }
        }
    }

    private final int[][][] song = new int[200][][];

    /** 200 帧立体声，帧号跨过单字节写法，文件大到需要二分查找。 */
    private Encoder song() {
        var encoder = new Encoder(2, 16);
        for (int i = 0; i < song.length; i++) {
            song[i] = sound(2, 16, i, i == song.length - 1 ? 500 : BLOCK, 0);
            encoder.frame(song[i], i % 2 == 0 ? 10 : 0, FIXED, 2, 0);
        }
        return encoder;
    }

    private void seeksEverywhere(FlacSource s, float[] all, String what) {
        int total = all.length / 2;
        assertEquals(what, total, s.frames());
        var random = new Random(5);
        for (int i = 0; i < 60; i++) {
            int at = i == 0 ? 0 : i == 1 ? total - 1 : i == 2 ? BLOCK : i == 3 ? BLOCK - 1 : random.nextInt(total);
            s.seek(at);
            int n = Math.min(1500, total - at);
            assertArrayEquals(what + "，从 " + at, Arrays.copyOfRange(all, at * 2, (at + n) * 2), read(s, n), 0);
        }
        s.seek(total);
        assertEquals(0, s.read(new float[20], 10));
        s.seek(-9);
        assertArrayEquals(what, Arrays.copyOf(all, 2000), read(s, 1000), 0);
        s.close();
    }

    @Test
    public void seekingIsExactToTheSample() {
        var encoder = song();
        float[] all = expected(song, 16);
        int total = all.length / 2;
        assertTrue("文件要足够大才会用到二分查找", encoder.audio.size() > 4 * 65536);
        seeksEverywhere(open(encoder.file(total)), all, "没有跳转表");
        seeksEverywhere(open(encoder.file(0)), all, "文件头没写总长度");
        long[] right = {0, 0, 50 * BLOCK, encoder.starts.get(50), 150 * BLOCK, encoder.starts.get(150), -1, 0};
        seeksEverywhere(open(encoder.file(total, right)), all, "有跳转表");
        long[] wrong = {0, encoder.starts.get(90), 50 * BLOCK, encoder.starts.get(3), 60 * BLOCK, 12345, 70 * BLOCK, 1L << 40};
        seeksEverywhere(open(encoder.file(total, wrong)), all, "跳转表是错的");
    }

    @Test
    public void damageIsSilentAndKeepsTheTimeline() {
        var encoder = song();
        float[] all = expected(song, 16);
        int total = all.length / 2;
        byte[] file = encoder.file(total);
        int start = file.length - encoder.audio.size();
        // 第 20 帧内容错一位，第 40 帧连头一起毁掉，第 60、61 帧整段丢失。
        file[start + encoder.starts.get(20) + 200] ^= 4;
        for (int i = 0; i < 30; i++) file[start + encoder.starts.get(40) + i] = (byte)(i * 37);
        var out = new ByteArrayOutputStream();
        out.write(file, 0, start + encoder.starts.get(60));
        out.write(file, start + encoder.starts.get(62), file.length - start - encoder.starts.get(62));
        for (int bad : new int[] {20, 40, 60, 61}) Arrays.fill(all, bad * BLOCK * 2, (bad + 1) * BLOCK * 2, 0);

        FlacSource s = open(out.toByteArray());
        assertArrayEquals("坏掉的地方静音，后面一个样本也不错位", all, read(s, total + 5), 0);
        for (int at : new int[] {20 * BLOCK + 9, 40 * BLOCK - 3, 60 * BLOCK + 100, 61 * BLOCK + 1, 62 * BLOCK}) {
            s.seek(at);
            assertArrayEquals("跳到 " + at, Arrays.copyOfRange(all, at * 2, (at + 3000) * 2), read(s, 3000), 0);
        }
        s.close();
    }

    @Test
    public void truncatedFileEndsInSilence() {
        var encoder = song();
        float[] all = expected(song, 16);
        int total = all.length / 2;
        byte[] whole = encoder.file(total);
        FlacSource s = open(Arrays.copyOf(whole, whole.length - encoder.audio.size() + encoder.starts.get(100) + 50));
        Arrays.fill(all, 100 * BLOCK * 2, all.length, 0);
        assertArrayEquals(all, read(s, total), 0);
        s.seek(150 * BLOCK);
        assertEquals("缺掉的部分也能跳进去", 100 * 2, read(s, 100).length);
        s.close();
    }

    @Test
    public void noiseDoesNotHang() {
        var encoder = song();
        byte[] head = encoder.file(500_000), noise = new byte[400_000];
        new Random(11).nextBytes(noise);
        System.arraycopy(head, 0, noise, 0, 42);
        assertThrows("一帧完好的都没有", IllegalArgumentException.class, () -> open(noise));
        System.arraycopy(head, 0, noise, 0, 42 + encoder.starts.get(1));
        FlacSource s = open(noise);
        float[] out = read(s, 500_000);
        assertEquals(500_000 * 2, out.length);
        assertArrayEquals(expected(new int[][][] {song[0]}, 16), Arrays.copyOf(out, BLOCK * 2), 0);
        for (int i = BLOCK * 2; i < out.length; i++) assertEquals(0, out[i], 0);
        s.close();
    }

    @Test
    public void unusableFilesAreRejectedAndReleased() {
        byte[] good = new Encoder(2, 16).frame(sound(2, 16, 0, BLOCK, 0), 0, VERBATIM, 0, 0).file(BLOCK);
        byte[] surround = good.clone(), deep = good.clone();
        surround[20] = (byte)(surround[20] & 0xF1 | 5 << 1);
        deep[20] |= 1;
        deep[21] |= (byte)0xF0;
        byte[][] bad = {surround, deep, Arrays.copyOf(good, 60), Arrays.copyOf(good, 30), Arrays.copyOf(good, 5), new byte[100]};
        for (byte[] file : bad) assertThrows(IllegalArgumentException.class, () -> open(file));
        assertEquals("打开失败也要归还内存", bad.length, released);
        FlacSource s = open(good);
        s.close();
        s.close();
        assertEquals("只归还一次", bad.length + 1, released);
    }
}
