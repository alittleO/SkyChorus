package dev.skychorus.client.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.junit.Test;

public class WavSourceTest {
    private static final double[] SOUND = {0, 0.5, -0.5, 0.25, -1, 0.75, -0.125, 0.0625};

    /** @param declared 写进文件的数据长度，负数表示如实填写 */
    private static ByteBuffer file(int format, int channels, int bits, long declared) {
        int size = SOUND.length * bits / 8;
        var b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(0).putInt(0x45564157);
        // 奇数长度的附加块后面有一个补齐字节。
        b.putInt(0x5453494C).putInt(3).put(new byte[] {1, 2, 3, 0});
        boolean extensible = format < 0;
        b.putInt(0x20746D66).putInt(extensible ? 40 : 16).putShort((short)(extensible ? 0xFFFE : format));
        b.putShort((short)channels).putInt(48000).putInt(0).putShort((short)(channels * bits / 8)).putShort((short)bits);
        if (extensible) b.putShort((short)22).putShort((short)bits).putInt(3).putShort((short)-format).put(new byte[14]);
        b.putInt(0x61746164).putInt((int)(declared < 0 ? size : declared));
        for (double v : SOUND) {
            switch (bits) {
                case 8 -> b.put((byte)(v * 128 + 128));
                case 16 -> b.putShort((short)(v * 32768));
                case 24 -> {
                    int i = (int)(v * 8388608);
                    b.putShort((short)i).put((byte)(i >> 16));
                }
                case 64 -> b.putDouble(v);
                default -> {
                    if (Math.abs(format) == 3) b.putFloat((float)v);
                    else b.putInt((int)(v * 2147483648.0));
                }
            }
        }
        return ByteBuffer.wrap(Arrays.copyOf(b.array(), b.position()));
    }

    @Test
    public void everySampleFormat() {
        int[][] kinds = {{1, 8}, {1, 16}, {1, 24}, {1, 32}, {3, 32}, {3, 64}, {-1, 24}, {-3, 32}};
        float[] expected = new float[SOUND.length];
        for (int i = 0; i < expected.length; i++) expected[i] = (float)SOUND[i];
        for (int[] kind : kinds) {
            for (int channels = 1; channels <= 2; channels++) {
                var s = new WavSource(file(kind[0], channels, kind[1], -1), () -> {});
                String what = s.codec() + " " + channels + " 声道";
                assertEquals(what, SOUND.length / channels, s.frames());
                assertEquals(48000, s.sampleRate());
                float[] out = new float[SOUND.length];
                assertEquals(what, s.frames(), s.read(out, 100));
                assertArrayEquals(what, expected, out, 0);
                assertEquals(what, 0, s.read(out, 100));
                s.seek(1);
                s.read(out, 1);
                assertEquals(what, expected[channels], out[0], 0);
            }
        }
    }

    @Test
    public void wrongLengthInTheHeader() {
        for (long declared : new long[] {0, 0xFFFFFFFFL, 1000}) {
            assertEquals(4, new WavSource(file(1, 2, 16, declared), () -> {}).frames());
        }
    }

    @Test
    public void otherKindsAreRejectedAndReleased() {
        int[] released = {0};
        ByteBuffer[] bad = {file(1, 9, 16, -1), file(2, 2, 16, -1), file(1, 2, 12, -1), ByteBuffer.wrap(new byte[12]), ByteBuffer.wrap(new byte[60])};
        for (ByteBuffer b : bad) assertThrows(IllegalArgumentException.class, () -> new WavSource(b, () -> released[0]++));
        assertEquals(bad.length, released[0]);
    }
}
