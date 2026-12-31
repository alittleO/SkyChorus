package dev.skychorus.client.audio;

import dev.skychorus.common.Told;
import dev.skychorus.common.song.Adts;
import dev.skychorus.common.song.Mp4;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/** AAC-LC。装在 M4A 里的按剪辑表剪掉首尾填充，裸的 ADTS 流没有写填充，从第一帧放起。 */
final class AacSource extends PacketSource {
    private final AacDecoder decoder;
    private final long[] at;
    private final int[] size;
    private final int sampleRate;
    private final String layout;
    private final boolean halved;

    /** M4A。 */
    static AacSource of(ByteBuffer file, Runnable release, Mp4 m) throws IOException {
        return new AacSource(file, release, Mp4.Aac.of(m.config()), m.at(), m.size(), m.lead(), m.frames());
    }

    /** 裸流。每帧前面有七或九字节的开头。 */
    static AacSource adts(ByteBuffer file, Runnable release) throws IOException {
        int end = file.capacity(), p = tag(file), n = 0;
        long[] at = new long[4096];
        int[] size = new int[4096];
        Mp4.Aac setup = null;
        int first = 0;
        while (p + 7 <= end) {
            int length = Adts.length(file, p);
            // 坏了一段就往后找，直到前后两帧能对上。
            if (length == 0 || setup != null && (file.getInt(p) & 0xFFFFFDC0) != (first & 0xFFFFFDC0)
                    || p + length + 7 <= end && Adts.length(file, p + length) == 0) {
                p++;
                continue;
            }
            if (p + length > end) break;
            if (setup == null) {
                first = file.getInt(p);
                setup = Mp4.Aac.adts((first >>> 14 & 3) + 1, first >>> 10 & 15, first >>> 6 & 7);
            }
            if (n == at.length) {
                at = Arrays.copyOf(at, n * 2);
                size = Arrays.copyOf(size, n * 2);
            }
            int head = (file.get(p + 1) & 1) == 0 ? 9 : 7;
            at[n] = p + head;
            size[n++] = length - head;
            p += length;
        }
        if (setup == null) throw Told.io("audio.aac.empty");
        if (setup.channels() < 1) throw Told.io("audio.aac.channels");
        return new AacSource(file, release, setup, Arrays.copyOf(at, n), Arrays.copyOf(size, n), 0, Long.MAX_VALUE);
    }

    /** ID3 标签之后的位置。 */
    private static int tag(ByteBuffer b) {
        if (b.capacity() < 10 || b.getInt(0) >>> 8 != 0x494433) return 0;
        int n = b.getInt(6);
        return 10 + ((n >>> 24 & 127) << 21 | (n >>> 16 & 127) << 14 | (n >>> 8 & 127) << 7 | n & 127);
    }

    private AacSource(ByteBuffer file, Runnable release, Mp4.Aac setup, long[] at, int[] size, long lead, long total) {
        super(file, release);
        this.at = at;
        this.size = size;
        sampleRate = setup.sampleRate();
        layout = setup.layout();
        decoder = new AacDecoder(sampleRate, setup.channels(), setup.elements());
        // 每个包和前一个包的后半段相加，所以从前一个包解起就和连续播放一模一样。
        ready(even(at.length, AacDecoder.FRAMES), lead, total, AacDecoder.FRAMES);
        halved = setup.fullRate() > sampleRate || decoder.extended();
    }

    @Override public String codec() { return halved ? Told.say("audio.aac.base") : "AAC"; }
    @Override public int channels() { return layout.length(); }
    @Override public String layout() { return layout; }
    @Override public int sampleRate() { return sampleRate; }

    @Override
    public List<String> notes() {
        return halved ? List.of(Told.say("audio.aac.he")) : List.of();
    }

    @Override
    void decode(int i, float[] out) {
        decoder.decode(bytes(at[i], size[i]), 0, size[i], i, out);
    }

    @Override void restart() { decoder.reset(); }
}
