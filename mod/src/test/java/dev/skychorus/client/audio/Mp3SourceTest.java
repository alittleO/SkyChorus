package dev.skychorus.client.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import java.io.ByteArrayOutputStream;
import org.junit.Test;

/** 用程序拼出来的静音帧检查建表、标签、剪边和定位。声音内容的比对在离线测试里做。 */
public class Mp3SourceTest {
    static { Fixtures.speak("zh_cn"); }

    private static final int SAMPLES = 1152;
    private final ByteArrayOutputStream file = new ByteArrayOutputStream();

    /** MPEG-1、44.1 kHz、联合立体声。旁路信息全零就是合法的静音帧。 */
    private static byte[] frame(int bitrateIndex) {
        int[] kbps = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
        byte[] f = new byte[SAMPLES * kbps[bitrateIndex] * 125 / 44100];
        f[0] = -1;
        f[1] = (byte)0xFB;
        f[2] = (byte)(bitrateIndex << 4);
        f[3] = 0x40;
        return f;
    }

    private Mp3SourceTest frames(int count, int bitrateIndex) {
        for (int i = 0; i < count; i++) file.writeBytes(frame(bitrateIndex));
        return this;
    }

    private Mp3SourceTest bytes(int... values) {
        for (int v : values) file.write(v);
        return this;
    }

    private Mp3Source open() { return new Mp3Source(file.toByteArray()); }

    private static int drain(Mp3Source s) {
        float[] out = new float[700 * 2];
        int total = 0;
        for (int n; (n = s.read(out, 700)) > 0; ) total += n;
        return total;
    }

    @Test
    public void constantRate() {
        var s = frames(20, 9).open();
        assertEquals("MP3 128 kbit/s", s.codec());
        assertEquals(44100, s.sampleRate());
        assertEquals(2, s.channels());
        assertEquals(20 * SAMPLES, s.frames());
        assertEquals("读出的正好是报告的长度", 20 * SAMPLES, drain(s));
    }

    @Test
    public void variableRateSeeksBySampleNotBySize() {
        var s = frames(10, 1).frames(10, 14).frames(10, 5).open();
        assertEquals("MP3 可变码率", s.codec());
        assertEquals(30 * SAMPLES, s.frames());
        for (long at : new long[] {0, 1, SAMPLES - 1, SAMPLES, 15 * SAMPLES + 77, 30 * SAMPLES - 1, 30 * SAMPLES}) {
            s.seek(at);
            assertEquals("从 " + at + " 起剩下的长度", 30 * SAMPLES - at, drain(s));
        }
        s.seek(-5);
        assertEquals(30 * SAMPLES, drain(s));
        s.seek(Long.MAX_VALUE);
        assertEquals(0, drain(s));
    }

    @Test
    public void leadingAndTrailingTagsAreSkipped() {
        // ID3v2 正文 200 字节，长度写成七位一组。里面故意放一段像帧头的数据。
        bytes('I', 'D', '3', 4, 0, 0, 0, 0, 1, 72);
        byte[] cover = new byte[200];
        cover[50] = -1;
        cover[51] = (byte)0xFB;
        cover[52] = (byte)0x90;
        file.writeBytes(cover);
        frames(6, 9).bytes('T', 'A', 'G').frames(0, 9);
        file.writeBytes(new byte[125]);
        assertEquals(6 * SAMPLES, open().frames());
    }

    @Test
    public void encoderPaddingIsTrimmed() {
        byte[] info = frame(9);
        int tag = 4 + 32;
        for (int i = 0; i < 4; i++) info[tag + i] = (byte)"Info".charAt(i);
        info[tag + 7] = 0;
        info[tag + 8] = 'L';
        // 起始延迟 576，末尾填充 1000，各占十二位。
        info[tag + 8 + 21] = (byte)(576 >> 4);
        info[tag + 8 + 22] = (byte)((576 & 15) << 4 | 1000 >> 8);
        info[tag + 8 + 23] = (byte)(1000 & 255);
        file.writeBytes(info);
        var s = frames(10, 9).open();
        assertEquals("说明帧没有声音，首尾填充剪掉", 10 * SAMPLES - (576 + 529) - (1000 - 529), s.frames());
        assertEquals(s.frames(), drain(s));
    }

    @Test
    public void damageInTheMiddleIsStepped() {
        frames(5, 9).bytes(1, 2, 3, 255, 251, 0, 9, 9).frames(5, 9);
        assertEquals(10 * SAMPLES, open().frames());
    }

    @Test
    public void truncatedLastFrameIsDropped() {
        frames(8, 9);
        byte[] whole = file.toByteArray();
        assertEquals(7 * SAMPLES, new Mp3Source(java.util.Arrays.copyOf(whole, whole.length - 10)).frames());
    }

    @Test
    public void otherFilesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Mp3Source(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> new Mp3Source(new byte[50_000]));
        byte[] noise = new byte[50_000];
        new java.util.Random(3).nextBytes(noise);
        assertThrows(IllegalArgumentException.class, () -> new Mp3Source(noise));
    }

    @Test
    public void corruptPayloadBecomesSilenceNotACrash() {
        frames(12, 14);
        byte[] data = file.toByteArray();
        var random = new java.util.Random(7);
        // 保留帧头，内容全部换成随机数。
        for (int i = 0; i < data.length; i++) if (i % 1044 >= 4) data[i] = (byte)random.nextInt();
        var s = new Mp3Source(data);
        assertEquals(12 * SAMPLES, drain(s));
        assertTrue(s.frames() > 0);
    }
}
