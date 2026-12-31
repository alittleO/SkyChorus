package dev.skychorus.client.audio;

import dev.skychorus.client.audio.Mp3Decoder.Header;
import dev.skychorus.common.Told;
import java.util.Arrays;

/**
 * 整份 MP3。打开时扫一遍帧头建立位置表，不依赖文件里的估算目录，
 * 可变码率也能落到准确的样本。编码器写明的首尾填充会剪掉。
 */
final class Mp3Source implements PcmSource {
    /** 解码器自身的延迟，和编码器记录的延迟相加才是第一个真实样本。 */
    private static final int DECODER_DELAY = 529;
    private static final int RESERVOIR = 511;

    private final byte[] data;
    private final Header first;
    private final int[] offsets;
    private final int count, channels, samples;
    private final long lead, total;
    private final String codec;

    private final Mp3Decoder decoder = new Mp3Decoder();
    private final float[] block = new float[1152 * 2];
    private int next, blockAt, blockEnd;
    private long position;

    Mp3Source(byte[] data) {
        this.data = data;
        int at = skipTags(0);
        while (at < data.length - 4 && !startsStream(at)) at++;
        first = Header.read(data, at);
        if (first == null || !startsStream(at)) throw Told.bad("audio.mp3.empty");
        channels = first.channels();
        samples = first.samples();

        int[] table = new int[Math.max(16, (data.length - at) / 96 + 1)];
        int n = 0, delay = 0, padding = 0, size = first.bytes();
        long[] gapless = infoFrame(at);
        if (gapless != null) {
            delay = (int)gapless[0];
            padding = (int)gapless[1];
            at += size;
        }
        boolean mixed = false;
        while (at < data.length - 4) {
            Header h = Header.read(data, at);
            if (!first.matches(h)) {
                // 中间夹了标签或坏数据。跳到下一处能连续对上的帧。
                at = skipTags(at + 1);
                while (at < data.length - 4 && !resumes(at)) at++;
                continue;
            }
            // 最后一帧不完整就舍去。
            if (at + h.bytes() > data.length) break;
            if (n > 0) mixed |= h.kbps() != Header.read(data, table[0]).kbps();
            if (n == table.length) table = Arrays.copyOf(table, n * 2);
            table[n++] = at;
            at += h.bytes();
        }
        if (n == 0) throw Told.bad("audio.mp3.cut");
        offsets = Arrays.copyOf(table, n);
        count = n;
        codec = "MP3 " + (mixed ? Told.say("audio.mp3.vbr") : Header.read(data, table[0]).kbps() + " kbit/s");
        lead = Math.min(delay, (long)n * samples);
        total = Math.max(0, (long)n * samples - lead - padding);
        seek(0);
    }

    private int skipTags(int at) {
        // ID3v2 的长度每字节只用七位。可能连着放好几个。
        while (at + 10 <= data.length && data[at] == 'I' && data[at + 1] == 'D' && data[at + 2] == '3') {
            long size = (data[at + 6] & 127) << 21 | (data[at + 7] & 127) << 14 | (data[at + 8] & 127) << 7 | data[at + 9] & 127;
            long end = at + 10 + size + ((data[at + 5] & 16) != 0 ? 10 : 0);
            if (end >= data.length) break;
            at = (int)end;
        }
        return at;
    }

    /** 随机数据也可能像帧头，连续几帧都接得上才算数。 */
    private boolean startsStream(int at) {
        Header h = Header.read(data, at);
        if (h == null) return false;
        int p = at;
        for (int i = 0; i < 4; i++) {
            Header here = Header.read(data, p);
            if (!h.matches(here)) return false;
            p += here.bytes();
            if (p + 4 > data.length || i > 0 && isTail(p)) return i > 0 || p <= data.length;
        }
        return true;
    }

    private boolean isTail(int at) {
        return data.length - at == 128 && data[at] == 'T' && data[at + 1] == 'A' && data[at + 2] == 'G';
    }

    private boolean resumes(int at) {
        Header h = Header.read(data, at);
        return first.matches(h) && (at + h.bytes() + 4 > data.length || first.matches(Header.read(data, at + h.bytes())));
    }

    /** 首帧若是 Xing 或 Info 说明帧，返回要剪掉的首尾样本数。它本身没有声音。 */
    private long[] infoFrame(int at) {
        int tag = at + 4 + first.sideInfo();
        if (!isInfo(tag)) {
            tag += 2;
            if (!first.crc() || !isInfo(tag)) return null;
        }
        int flags = data[tag + 7], p = tag + 8;
        if ((flags & 1) != 0) p += 4;
        if ((flags & 2) != 0) p += 4;
        if ((flags & 4) != 0) p += 100;
        if ((flags & 8) != 0) p += 4;
        int end = at + first.bytes();
        // 之后是编码器名称，再往后是首尾填充。
        if (p + 24 > end || data[p] == 0) return new long[] {0, 0};
        int delay = (data[p + 21] & 255) << 4 | (data[p + 22] & 255) >> 4;
        int padding = (data[p + 22] & 15) << 8 | data[p + 23] & 255;
        return new long[] {delay + DECODER_DELAY, Math.max(0, padding - DECODER_DELAY)};
    }

    private boolean isInfo(int at) {
        if (at + 8 > data.length) return false;
        String name = new String(data, at, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        return name.equals("Xing") || name.equals("Info");
    }

    @Override public String codec() { return codec; }
    @Override public int channels() { return channels; }
    @Override public int sampleRate() { return first.sampleRate(); }
    @Override public long frames() { return total; }

    @Override
    public int read(float[] out, int frames) {
        frames = (int)Math.min(frames, total - position);
        int done = 0;
        while (done < frames) {
            if (blockAt == blockEnd && !decodeNext()) break;
            int n = Math.min(frames - done, blockEnd - blockAt);
            System.arraycopy(block, blockAt * channels, out, done * channels, n * channels);
            blockAt += n;
            done += n;
        }
        position += done;
        return done;
    }

    @Override
    public void seek(long frame) {
        position = Math.clamp(frame, 0, total);
        long sample = position + lead;
        int target = (int)Math.min(sample / samples, count);
        // 要让目标前一帧完整解出，需要先喂够比特池，否则接缝处会有杂音，也和连续播放对不上。
        int from = Math.max(0, target - 1);
        for (int filled = 0; from > 0 && filled < RESERVOIR; ) {
            Header h = Header.read(data, offsets[--from]);
            filled += h.bytes() - 4 - h.sideInfo() - (h.crc() ? 2 : 0);
        }
        decoder.reset();
        next = from;
        while (next < target && decodeNext()) { }
        blockAt = blockEnd = 0;
        int skip = (int)(sample - (long)target * samples);
        if (skip > 0 && decodeNext()) blockAt = skip;
    }

    private boolean decodeNext() {
        if (next >= count) return false;
        int at = offsets[next++];
        Header h = Header.read(data, at);
        decoder.decode(data, at, h, block);
        // 极少数文件中途切换单双声道，统一成首帧的样子。
        if (h.channels() < channels) {
            for (int i = samples - 1; i >= 0; i--) block[2 * i] = block[2 * i + 1] = block[i];
        } else if (h.channels() > channels) {
            for (int i = 0; i < samples; i++) block[i] = (block[2 * i] + block[2 * i + 1]) / 2;
        }
        blockAt = 0;
        blockEnd = samples;
        return true;
    }

    @Override public void close() {}
}
