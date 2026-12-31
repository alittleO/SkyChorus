package dev.skychorus.client.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Mp4;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Opus、AAC 与 ALAC。和 ffmpeg 逐样本比对的结果写在 README 里，这里守住开头对不对得齐、跳播准不准。 */
public class LossyTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private Path put(String name, byte[] data) throws IOException { return Fixtures.put(folder.getRoot().toPath(), name, data); }

    /** 和 Inbox.open 一样，只是内存不向 LWJGL 要，单测里没有它的本地库。 */
    private static PcmSource open(Path file) throws IOException {
        try (var in = FileChannel.open(file)) {
            String type = AudioProbe.type(in);
            if (!List.of("opus", "aac", "m4a").contains(type)) throw new IOException("变成了别的格式 " + type);
            return Inbox.packets(type, type.equals("m4a") ? Mp4.read(in) : null, ByteBuffer.wrap(Files.readAllBytes(file)), () -> {});
        }
    }

    private static float[] all(PcmSource s) {
        float[] out = new float[(int)s.frames() * s.channels()], part = new float[1000 * s.channels()];
        int have = 0;
        for (int n; (n = s.read(part, 1000)) > 0; have += n * s.channels()) System.arraycopy(part, 0, out, have, n * s.channels());
        assertEquals("读出来的和说好的一样长", out.length, have);
        return out;
    }

    /** 和算出来的波形比。错开哪怕一个样本，误差也会明显变大。 */
    private static void follows(PcmSource s, double allowed) {
        float[] out = all(s);
        double sum = 0, late = 0;
        int from = s.sampleRate() / 50, to = (int)s.frames() - from, c = s.channels();
        for (int i = from; i < to; i++) for (int side = 0; side < c; side++) {
            sum += Math.pow(out[i * c + side] - Tones.at(side, i, s.sampleRate()), 2);
            late += Math.pow(out[i * c + side] - Tones.at(side, i + 1, s.sampleRate()), 2);
        }
        double error = Math.sqrt(sum / (to - from) / c);
        assertTrue(s.codec() + " 误差 " + error, error < allowed);
        assertTrue("对得齐样本", late > 4 * sum);
    }

    private static void seeks(PcmSource s, double allowed) {
        s.seek(0);
        float[] whole = all(s), part = new float[700 * s.channels()];
        for (long at : new long[] {s.frames() / 2, 1, s.frames() - 5, 0, s.frames() / 3 + 17, s.frames()}) {
            s.seek(at);
            int want = (int)Math.min(700, s.frames() - at), have = 0;
            while (have < want) {
                float[] piece = new float[(want - have) * s.channels()];
                int n = s.read(piece, want - have);
                assertTrue("还没有到结尾", n > 0);
                System.arraycopy(piece, 0, part, have * s.channels(), n * s.channels());
                have += n;
            }
            assertArrayEquals("跳到 " + at, Arrays.copyOfRange(whole, (int)at * s.channels(), ((int)at + want) * s.channels()),
                    Arrays.copyOf(part, want * s.channels()), (float)allowed);
        }
        s.seek(s.frames());
        assertEquals(0, s.read(part, 10));
    }

    @Test
    public void opusStartsAndSeeksOnTheSample() throws IOException {
        try (PcmSource s = open(put("a.opus", Tones.OPUS))) {
            assertEquals(48_000, s.sampleRate());
            assertEquals(14_400, s.frames());
            follows(s, 0.01);
            seeks(s, 1e-4);
        }
    }

    @Test
    public void aacStartsAndSeeksOnTheSample() throws IOException {
        try (PcmSource s = open(put("a.m4a", Tones.AAC))) {
            assertEquals(44_100, s.sampleRate());
            assertEquals(13_230, s.frames());
            follows(s, 0.01);
            seeks(s, 0);
        }
    }

    @Test
    public void alacIsLossless() throws IOException {
        try (PcmSource s = open(put("a.m4a", Tones.ALAC))) {
            assertEquals(800, s.frames());
            assertEquals(1, s.channels());
            float[] out = all(s);
            for (int i = 0; i < out.length; i++) assertEquals(Math.round(Tones.at(0, i, 8_000) * 32_767) / 32_768f, out[i], 0);
            seeks(s, 0);
        }
    }

    /** 同样的包，换成裸流。没有地方写开头该剪多少，所以多出一帧的准备时间。 */
    private byte[] bare() throws IOException {
        Path file = put("b.m4a", Tones.AAC);
        var out = new ByteArrayOutputStream();
        try (var in = FileChannel.open(file)) {
            Mp4 m = Mp4.read(in);
            for (int i = 0; i < m.at().length; i++) {
                int n = m.size()[i] + 7;
                // 同步字，MPEG-4，无校验。LC，44.1 kHz，两个声道。
                out.writeBytes(new byte[] {-1, (byte)0xF1, 1 << 6 | 4 << 2, (byte)(2 << 6 | n >> 11), (byte)(n >> 3), (byte)(n << 5 | 31), (byte)0xFC});
                out.write(Tones.AAC, (int)m.at()[i], m.size()[i]);
            }
        }
        return out.toByteArray();
    }

    @Test
    public void bareAacPlaysToo() throws IOException {
        Path file = put("a.aac", bare());
        assertEquals("aac", AudioProbe.read(file).type());
        try (PcmSource s = open(file)) {
            assertEquals(44_100, s.sampleRate());
            assertEquals(2, s.channels());
            assertTrue(s.frames() >= 13_230 && s.frames() < 13_230 + 3 * 1024);
            seeks(s, 0);
        }
    }

    @Test
    public void damageIsReportedOrSkippedButNeverHangs() throws IOException {
        var random = new java.util.Random(11);
        for (byte[] good : new byte[][] {Tones.OPUS, Tones.AAC, Tones.ALAC, bare()}) {
            for (int round = 0; round < 60; round++) {
                byte[] bad = round % 3 == 0 ? Arrays.copyOf(good, random.nextInt(good.length)) : good.clone();
                for (int k = 0; k < 6 && bad.length > 0; k++) bad[random.nextInt(bad.length)] = (byte)random.nextInt();
                Path file = put("x" + round + ".bin", bad);
                try (PcmSource s = open(file)) {
                    float[] part = new float[4096 * s.channels()];
                    for (int i = 0; i < 100 && s.read(part, 4096) > 0; i++) for (float v : part) assertTrue("没有坏数", !Float.isNaN(v));
                } catch (IOException | IllegalArgumentException refused) {
                    assertTrue("说得出原因", refused.getMessage() != null);
                }
            }
        }
    }

    @Test
    public void probeAgreesWithTheDecoder() throws IOException {
        Object[][] all = {{Tones.OPUS, "opus", 300L, 48_000, 2}, {Tones.AAC, "m4a", 300L, 44_100, 2}, {Tones.ALAC, "m4a", 100L, 8_000, 1}};
        for (Object[] a : all) {
            AudioProbe p = AudioProbe.read(put("录音.bin", (byte[])a[0]));
            assertArrayEquals(new Object[] {a[1], a[2], a[3], a[4]}, new Object[] {p.type(), p.durationMs(), p.sampleRate(), p.channels()});
        }
        assertThrows(IOException.class, () -> AudioProbe.read(put("短.opus", Arrays.copyOf(Tones.OPUS, 40))));
    }

    @Test
    public void downmixFollowsTheStandard() {
        // 左右、中间、低音、环绕各放一个不同的常数。
        float[] in = {0.8f, 0.2f, 0.4f, 0.9f, 0.6f, -0.6f};
        PcmSource six = new PcmSource() {
            boolean done;
            @Override public String codec() { return "六"; }
            @Override public int channels() { return 6; }
            @Override public String layout() { return Downmix.usual(6); }
            @Override public int sampleRate() { return 48_000; }
            @Override public long frames() { return 1; }
            @Override public int read(float[] out, int frames) {
                if (done) return 0;
                done = true;
                System.arraycopy(in, 0, out, 0, 6);
                return 1;
            }
            @Override public void seek(long frame) { done = false; }
            @Override public void close() {}
        };
        float[] out = new float[2];
        PcmSource two = Downmix.of(six);
        assertEquals(2, two.channels());
        assertEquals(1, two.read(out, 1));
        double h = Math.sqrt(0.5), all = 1 + 2 * h;
        assertEquals((0.8 + h * 0.4 + h * 0.6) / all, out[0], 1e-6);
        assertEquals((0.2 + h * 0.4 - h * 0.6) / all, out[1], 1e-6);
        for (int n = 3; n <= 8; n++) for (String layout : new String[] {Downmix.xiph(n), Downmix.usual(n)}) {
            assertEquals(n, layout.length());
            double left = 0;
            for (float w : Downmix.weights(layout, "Ll")) left += w;
            assertTrue("全部同时到顶也不会超", left <= 1 + 1e-6);
        }
    }
}
