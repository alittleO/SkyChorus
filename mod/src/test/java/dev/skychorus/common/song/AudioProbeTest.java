package dev.skychorus.common.song;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import dev.skychorus.Fixtures;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 服务端不解码，只看文件头就要认出格式和时长。 */
public class AudioProbeTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private AudioProbe read(byte[] data) throws IOException { return AudioProbe.read(Fixtures.put(folder.getRoot().toPath(), "录音.bin", data)); }

    private static void is(AudioProbe p, String type, long ms, int rate, int channels) {
        assertEquals(type, p.type());
        assertEquals(ms, p.durationMs());
        assertEquals(rate, p.sampleRate());
        assertEquals(channels, p.channels());
    }

    private static byte[] flac(long samples, int rate, int channels) {
        return ByteBuffer.allocate(60).putInt(0x664C6143).put((byte)0x80).put(new byte[] {0, 0, 34}).put(new byte[10])
                .putLong((long)rate << 44 | (long)(channels - 1) << 41 | 15L << 36 | samples).array();
    }

    private static byte[] ogg(String magic, long samples) {
        ByteBuffer b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN);
        for (int page = 0; page < 2; page++) {
            b.putInt(0x5367674F).putShort((short)0).putLong(page == 0 ? 0 : samples).putInt(77).putInt(page).putInt(0).put((byte)1).put((byte)30);
            if (page == 0) b.put((byte)1).put(magic.getBytes()).putInt(0).put((byte)2).putInt(48_000).put(new byte[14]);
            else b.put(new byte[30]);
        }
        return b.array();
    }

    /** MPEG-1 第三层，44.1 kHz，128 kbps，一帧 417 字节。 */
    private static byte[] mp3(int frames, int junk) {
        ByteBuffer b = ByteBuffer.allocate(junk + frames * 417);
        for (int i = 0; i < frames; i++) b.putInt(junk + i * 417, 0xFFFB9000);
        return b.array();
    }

    @Test
    public void everyFormatIsRecognisedByItsContent() throws IOException {
        is(read(Fixtures.wav(7, 1)), "wav", 7_000, 8_000, 1);
        is(read(flac(96_000 * 200L, 96_000, 2)), "flac", 200_000, 96_000, 2);
        is(read(flac(44_100, 44_100, 6)), "flac", 1000, 44_100, 6);
        is(read(ogg("vorbis", 48_000 * 61L)), "ogg", 61_000, 48_000, 2);
        is(read(mp3(100, 0)), "mp3", 100 * 1152 * 1000L / 44_100, 44_100, 2);
        is(read(mp3(100, 33)), "mp3", 100 * 1152 * 1000L / 44_100, 44_100, 2);
    }

    @Test
    public void theRestIsRefused() {
        for (byte[] bad : new byte[][] {new byte[0], new byte[500], "只是文字，不是录音".getBytes(), flac(0, 44_100, 2),
                flac(44_100, 0, 2), ogg("Opus!!", 48_000), mp3(2, 0)}) {
            assertThrows(IOException.class, () -> read(bad));
        }
        assertThrows(IOException.class, () -> AudioProbe.read(Path.of(folder.getRoot().getPath(), "没有.ogg")));
    }
}
