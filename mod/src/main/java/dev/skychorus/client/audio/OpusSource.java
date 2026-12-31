package dev.skychorus.client.audio;

import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.lib.concentus.OpusException;
import dev.skychorus.lib.concentus.OpusMSDecoder;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Ogg 封装的 Opus，按 RFC 7845 剪掉首尾、套用文件头里的增益。总以 48 kHz 解出。 */
final class OpusSource extends PacketSource {
    private static final int RATE = 48_000;
    /** 解码器要听一小段才能恢复到连续播放时的样子。规范要求至少 80 毫秒，这里留得更多，差别才听不出也量不出。 */
    private static final int WARM = RATE / 2;

    /** 每个包从哪一页的第几段开始。 */
    private int[] page = new int[1024], segment = new int[1024];
    private final int serial, channels;
    private final float scale;
    private final OpusMSDecoder decoder;
    private byte[] packet = new byte[4096];
    private float[] full;

    OpusSource(ByteBuffer file, Runnable release) {
        super(file, release);
        serial = file.getInt(14);
        int length = load(0, 0);
        if (length < 19 || !new String(packet, 0, 8, java.nio.charset.StandardCharsets.ISO_8859_1).equals("OpusHead")) {
            throw new IllegalArgumentException("Ogg 里不是 Opus");
        }
        ByteBuffer head = ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        channels = head.get(9) & 255;
        int skip = head.getShort(10) & 0xFFFF, family = head.get(18) & 255;
        scale = (float)(Math.pow(10, head.getShort(16) / (20.0 * 256)) / 32768);
        if (packet[8] >>> 4 != 0 || channels < 1 || channels > 8 || family > 1 && channels > 2) {
            throw new IllegalArgumentException("这种 Opus 还放不了，" + channels + " 声道，映射方式 " + family);
        }
        int streams = 1, coupled = channels - 1;
        short[] map = {0, 1};
        if (family != 0) {
            streams = head.get(19) & 255;
            coupled = head.get(20) & 255;
            map = new short[channels];
            for (int i = 0; i < channels; i++) map[i] = (short)(head.get(21 + i) & 255);
        } else if (channels > 2) {
            throw new IllegalArgumentException("Opus 的文件头不对");
        }
        try {
            decoder = OpusMSDecoder.create(RATE, channels, streams, coupled, Arrays.copyOf(map, channels));
        } catch (OpusException e) {
            throw new IllegalArgumentException("Opus 的文件头不对");
        }
        index(skip);
    }

    /** 扫一遍所有页，记下每个包的位置和长度。最后一页写明了总长。 */
    private void index(int skip) {
        ByteBuffer f = file();
        int end = f.capacity(), count = 0, packets = 0, most = 0;
        long[] starts = new long[1025];
        long last = -1, first = 0;
        // 正在拼的包从哪里开始。为负表示没有，或者它缺了开头。
        int fromPage = -1, fromSegment = 0, head = 0, bytes = 0;
        for (int p = 0; (p = next(p)) >= 0; p = after(p)) {
            int segments = f.get(p + 26) & 255, body = p + 27 + segments, flags = f.get(p + 5);
            if (f.getInt(p + 14) != serial) {
                // 接在后面的另一首歌不管。
                if (last >= 0 && (flags & 2) != 0) break;
                continue;
            }
            boolean lost = (flags & 1) != 0 && fromPage < 0;
            if ((flags & 1) == 0) fromPage = -1;
            for (int s = 0; s < segments; s++) {
                int n = f.get(p + 27 + s) & 255;
                if (fromPage < 0 && !lost) {
                    fromPage = p;
                    fromSegment = s;
                    head = body;
                    bytes = 0;
                }
                body += n;
                bytes += n;
                if (n == 255) continue;
                // 头两个包是文件头和标签。
                if (!lost && packets++ >= 2 && bytes > 0) {
                    if (count == page.length) {
                        page = Arrays.copyOf(page, count * 2);
                        segment = Arrays.copyOf(segment, count * 2);
                        starts = Arrays.copyOf(starts, count * 2 + 1);
                    }
                    page[count] = fromPage;
                    segment[count] = fromSegment;
                    int frames = measure(head, bytes);
                    most = Math.max(most, frames);
                    starts[count + 1] = starts[count] + frames;
                    count++;
                }
                lost = false;
                fromPage = -1;
            }
            long granule = Long.reverseBytes(f.getLong(p + 6));
            if (granule < 0 || count == 0) continue;
            // 从直播中间录下的文件，第一页的时间不是从零开始。只有一页的除外，它可能剪过结尾。
            if (last < 0 && (flags & 4) == 0) first = Math.max(0, granule - starts[count]);
            last = granule;
        }
        if (count == 0) throw new IllegalArgumentException("Opus 文件不完整");
        full = new float[Math.max(most, 5760) * channels];
        long total = last < 0 ? Long.MAX_VALUE : last - first - skip;
        ready(Arrays.copyOf(starts, count + 1), skip, total, WARM);
    }

    /** 从 p 起找下一页。没有时为 -1。 */
    private int next(int p) {
        ByteBuffer f = file();
        for (; p + 27 <= f.capacity(); p++) {
            if (f.getInt(p) != 0x4F676753 || f.get(p + 4) != 0) continue;
            int end = after(p);
            if (end >= 0 && end <= f.capacity()) return p;
        }
        return -1;
    }

    private int after(int p) {
        ByteBuffer f = file();
        int segments = f.get(p + 26) & 255, end = p + 27 + segments;
        if (end > f.capacity()) return -1;
        for (int s = 0; s < segments; s++) end += f.get(p + 27 + s) & 255;
        return end;
    }

    /** 包的开头几字节就写明了它有多少帧。 */
    private int measure(int at, int bytes) {
        byte[] head = new byte[2];
        file().get(at, head, 0, Math.min(2, bytes));
        return AudioProbe.opusFrames(head[0], head[1]);
    }

    /** 把一个包拼到 packet 里。包可以跨页。返回长度。 */
    private int load(int p, int s) {
        ByteBuffer f = file();
        int length = 0;
        while (true) {
            int segments = f.get(p + 26) & 255, at = p + 27 + segments, bytes = 0, n = 255;
            for (int i = 0; i < s; i++) at += f.get(p + 27 + i) & 255;
            for (; s < segments && n == 255; s++) bytes += n = f.get(p + 27 + s) & 255;
            if (length + bytes > packet.length) packet = Arrays.copyOf(packet, (length + bytes) * 2);
            f.get(at, packet, length, bytes);
            length += bytes;
            if (n < 255) return length;
            do {
                p = next(after(p));
                if (p < 0) return length;
            } while (f.getInt(p + 14) != serial);
            if ((f.get(p + 5) & 1) == 0) return length;
            s = 0;
        }
    }

    @Override public String codec() { return "Opus"; }
    @Override public int channels() { return channels; }
    @Override public String layout() { return Downmix.xiph(channels); }
    @Override public int sampleRate() { return RATE; }

    @Override
    void decode(int i, float[] out) {
        int n = decoder.decodeMultistream(packet, 0, load(page[i], segment[i]), full, 0, full.length / channels, 0);
        if (n <= 0) throw new Damaged();
        for (int k = 0; k < out.length; k++) out[k] = k < n * channels ? full[k] * scale : 0;
    }

    @Override void restart() { decoder.ResetState(); }
}
