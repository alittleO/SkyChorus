package dev.skychorus.common.song;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 只看文件内容，认出录音的真实格式和时长，不相信扩展名，也不解码。
 * 专用服务端没有客户端的解码库，投稿和入库都靠它核对。
 *
 * @param type 存进曲库时用的扩展名，flac、ogg、opus、mp3、m4a、aac 或 wav
 */
public record AudioProbe(String type, String codec, long durationMs, int sampleRate, int channels) {
    /** 能放的格式，给提示用。 */
    public static final String KNOWN = "FLAC、ALAC、WAV、Ogg Vorbis、Opus、MP3 和 AAC";
    private static final long MAX_MP3 = 256L << 20;
    private static final int[] RATES = {44100, 48000, 32000};
    private static final int[] BITS_V1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] BITS_V2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};

    /** stb_vorbis 把低音声道分开编码的文件解成噪声，5.1 起都是这种，只能不放。 */
    public static final int MOST_VORBIS = 5;
    public static String tooMany(int channels) { return channels + " 声道的 Ogg Vorbis 还放不了，转成 FLAC 或 Opus 就能放"; }

    /** 整数位深超过 24 位的 FLAC 放不了时怎样说。 */
    public static String tooDeep(int bits) { return bits + " 位的 FLAC 还放不了，目前最高 24 位。转成 24 位 FLAC 或 32 位 WAV 就能放"; }

    /**
     * 认出格式。认不出的当作 mp3，由读它的人去判断。
     *
     * @return flac、ogg、opus、mp3、m4a、aac 或 wav
     * @throws IOException 认得出，但是放不了。消息可以直接给玩家看
     */
    public static String type(FileChannel in) throws IOException {
        ByteBuffer head = part(in, 0, 12);
        if (head.limit() < 12) return "mp3";
        int kind = head.getInt(0);
        if (kind == 0x4F676753) {
            ByteBuffer b = part(in, 0, 128);
            int body = 27 + (b.get(26) & 255);
            byte[] magic = new byte[Math.min(8, b.limit() - body)];
            b.get(body, magic);
            String name = new String(magic, StandardCharsets.ISO_8859_1);
            if (name.startsWith("\001vorbis")) return "ogg";
            if (name.equals("OpusHead")) return "opus";
            throw new IOException("Ogg 里不是 Vorbis 也不是 Opus，放不了");
        }
        if (kind == 0x52494646 && head.getInt(8) == 0x57415645) return "wav";
        if (head.getInt(4) == 0x66747970) return "m4a";
        // 有的 FLAC 和 AAC 前面也贴着 ID3。
        long at = kind >>> 8 == 0x494433 ? 10 + sync(head.getInt(6)) : 0;
        ByteBuffer b = part(in, at, 16);
        if (b.limit() >= 4 && b.getInt(0) == 0x664C6143) return "flac";
        int length = Adts.length(b, 0);
        return length > 0 && Adts.length(part(in, at + length, 16), 0) > 0 ? "aac" : "mp3";
    }

    /** @throws IOException 不是能放的录音，或者读不了。消息可以直接给玩家看 */
    public static AudioProbe read(Path file) throws IOException {
        try (FileChannel in = FileChannel.open(file)) {
            return (switch (type(in)) {
                case "flac" -> flac(in, id3(in));
                case "ogg" -> ogg(in);
                case "opus" -> opus(in);
                case "wav" -> wav(in);
                case "m4a" -> m4a(in);
                case "aac" -> aac(in, id3(in));
                default -> mp3(file);
            }).checked();
        } catch (IndexOutOfBoundsException | java.nio.BufferUnderflowException e) {
            throw new IOException("录音文件不完整");
        }
    }

    private AudioProbe checked() throws IOException {
        if (channels < 1 || channels > 8) throw new IOException("最多支持八个声道，这是 " + channels + " 声道");
        if (sampleRate < 7_000 || sampleRate > 384_000) throw new IOException("采样率不对，" + sampleRate + " Hz");
        if (durationMs <= 0) throw new IOException("录音里没有写明时长");
        return this;
    }

    /** ID3 标签有多长。没有时为 0。 */
    private static long id3(FileChannel in) throws IOException {
        ByteBuffer head = part(in, 0, 10);
        return head.getInt(0) >>> 8 == 0x494433 ? 10 + sync(head.getInt(6)) : 0;
    }

    private static ByteBuffer part(FileChannel in, long at, int size) throws IOException {
        ByteBuffer b = ByteBuffer.allocate((int)Math.clamp(in.size() - at, 0, size));
        while (b.hasRemaining() && in.read(b, at + b.position()) >= 0) { }
        return b.flip();
    }

    private static int sync(int n) { return (n >>> 24 & 127) << 21 | (n >>> 16 & 127) << 14 | (n >>> 8 & 127) << 7 | n & 127; }

    private static AudioProbe flac(FileChannel in, long at) throws IOException {
        ByteBuffer b = part(in, at, 42);
        if ((b.get(4) & 127) != 0) throw new IOException("FLAC 开头缺少流信息");
        long packed = b.getLong(18);
        int rate = (int)(packed >>> 44), channels = (int)(packed >>> 41 & 7) + 1;
        long samples = packed & 0xFFFFFFFFFL;
        int bits = (int)(packed >>> 36 & 31) + 1;
        if (bits > 24) throw new IOException(tooDeep(bits));
        return new AudioProbe("flac", "FLAC", rate == 0 ? 0 : samples * 1000 / rate, rate, channels);
    }

    private static AudioProbe wav(FileChannel in) throws IOException {
        if (part(in, 8, 4).getInt(0) != 0x57415645) throw new IOException("不是 WAV 录音");
        int rate = 0, channels = 0, align = 0;
        for (long at = 12; at + 8 <= in.size(); ) {
            ByteBuffer head = part(in, at, 8);
            long size = Integer.toUnsignedLong(head.order(ByteOrder.LITTLE_ENDIAN).getInt(4));
            int id = head.order(ByteOrder.BIG_ENDIAN).getInt(0);
            if (id == 0x666D7420) {
                ByteBuffer f = part(in, at + 8, 26).order(ByteOrder.LITTLE_ENDIAN);
                int tag = Short.toUnsignedInt(f.getShort(0));
                if (tag == 0xFFFE && f.limit() >= 26) tag = Short.toUnsignedInt(f.getShort(24));
                if (tag != 1 && tag != 3) throw new IOException("这种压缩的 WAV 放不了");
                channels = f.getShort(2);
                rate = f.getInt(4);
                align = Short.toUnsignedInt(f.getShort(12));
            } else if (id == 0x64617461) {
                if (align == 0 || rate <= 0) throw new IOException("WAV 缺少格式说明");
                // 有的文件头没写对长度，以实际大小为准。
                return new AudioProbe("wav", "WAV", Math.min(size, in.size() - at - 8) / align * 1000 / rate, rate, channels);
            }
            at += 8 + size + (size & 1);
        }
        throw new IOException("WAV 里没有声音");
    }

    private static AudioProbe ogg(FileChannel in) throws IOException {
        ByteBuffer b = part(in, 0, 128).order(ByteOrder.LITTLE_ENDIAN);
        int body = 27 + (b.get(26) & 255), serial = b.getInt(14);
        int channels = b.get(body + 11), rate = b.getInt(body + 12);
        if (channels > MOST_VORBIS) throw new IOException(tooMany(channels));
        return new AudioProbe("ogg", "Vorbis", rate <= 0 ? 0 : last(in, serial) * 1000 / rate, rate, channels);
    }

    /** 最后一页写着的样本位置。 */
    private static long last(FileChannel in, int serial) throws IOException {
        // 一页最大约 64 KiB，末尾两页的范围里总有完整的最后一页。
        int tail = (int)Math.min(in.size(), 1 << 17);
        ByteBuffer end = part(in, in.size() - tail, tail).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = end.limit() - 27; i >= 0; i--) {
            if (end.getInt(i) != 0x5367674F || end.getInt(i + 14) != serial || end.getLong(i + 6) < 0) continue;
            return end.getLong(i + 6);
        }
        throw new IOException("Ogg 文件不完整");
    }

    private static AudioProbe opus(FileChannel in) throws IOException {
        ByteBuffer b = part(in, 0, 128).order(ByteOrder.LITTLE_ENDIAN);
        int body = 27 + (b.get(26) & 255), serial = b.getInt(14), channels = b.get(body + 9) & 255;
        int skip = b.getShort(body + 10) & 0xFFFF;
        long samples = last(in, serial) - opusStart(in, serial) - skip;
        return new AudioProbe("opus", "Opus", samples / 48, 48_000, channels);
    }

    /** 从直播中间录下的文件，时间不是从零开始。第一页声音写的位置减去它自己的长度，就是起点。 */
    private static long opusStart(FileChannel in, int serial) throws IOException {
        int packets = 0, bytes = 0, frames = 0, first = 0;
        long at = 0;
        for (int page = 0; page < 20_000 && at + 27 <= in.size(); page++) {
            ByteBuffer h = part(in, at, 27 + 255).order(ByteOrder.LITTLE_ENDIAN);
            if (h.getInt(0) != 0x5367674F) return 0;
            int count = h.get(26) & 255;
            long body = at + 27 + count;
            for (int i = 0; i < count; i++) {
                int n = h.get(27 + i) & 255;
                if (h.getInt(14) == serial) {
                    if (bytes == 0 && n > 0 && packets >= 2) {
                        ByteBuffer toc = part(in, body, 2);
                        first = opusFrames(toc.get(0), n > 1 ? toc.get(1) : 0);
                    }
                    bytes += n;
                    if (n < 255) {
                        if (packets++ >= 2 && bytes > 0) frames += first;
                        bytes = 0;
                    }
                }
                body += n;
            }
            if (frames > 0) return (h.get(5) & 4) != 0 ? 0 : Math.max(0, h.getLong(6) - frames);
            at = body;
        }
        return 0;
    }

    /** 一个 Opus 包有多少帧，按 48 kHz 算。开头两个字节就写明了。 */
    public static int opusFrames(int toc, int second) {
        int size = toc >> 3 & 3, each = (toc & 0x80) != 0 ? 120 << size : (toc & 0x60) == 0x60 ? (toc & 8) != 0 ? 960 : 480
                : size == 3 ? 2880 : 480 << size;
        int all = each * switch (toc & 3) { case 0 -> 1; case 3 -> second & 63; default -> 2; };
        return all > 5760 ? 0 : all;
    }

    private static AudioProbe m4a(FileChannel in) throws IOException {
        Mp4 m = Mp4.read(in);
        return new AudioProbe("m4a", m.codec().toUpperCase(java.util.Locale.ROOT), m.frames() * 1000 / m.sampleRate(), m.sampleRate(), m.channels());
    }

    /** 数一遍全部帧。 */
    private static AudioProbe aac(FileChannel in, long from) throws IOException {
        ByteBuffer d = part(in, from, (int)Math.min(MAX_MP3, in.size() - from));
        int first = d.getInt(0), frames = 0;
        for (int at = 0, n; at + 7 <= d.limit(); ) {
            n = Adts.length(d, at);
            if (n == 0) at++;
            else {
                if (at + n <= d.limit()) frames++;
                at += n;
            }
        }
        Mp4.Aac a = Mp4.Aac.adts((first >>> 14 & 3) + 1, first >>> 10 & 15, first >>> 6 & 7);
        return new AudioProbe("aac", "AAC", frames * 1024L * 1000 / a.sampleRate(), a.sampleRate(), a.channels());
    }

    /** 数一遍全部帧。可变码率也准，文件头写什么都不影响。 */
    private static AudioProbe mp3(Path file) throws IOException {
        if (Files.size(file) > MAX_MP3) throw new IOException("MP3 太大了");
        byte[] d = Files.readAllBytes(file);
        int at = d.length > 10 && d[0] == 'I' && d[1] == 'D' && d[2] == '3' ? 10 + sync(ByteBuffer.wrap(d).getInt(6)) : 0;
        int rate = 0, channels = 0, run = 0;
        long samples = 0;
        while (at + 4 <= d.length) {
            int h = (d[at] & 255) << 24 | (d[at + 1] & 255) << 16 | (d[at + 2] & 255) << 8 | d[at + 3] & 255;
            int size = frame(h);
            if (size == 0 || rate != 0 && rateOf(h) != rate) {
                // 前三帧必须连着，免得把任意数据认成 MP3。
                if (run < 3) {
                    rate = 0;
                    samples = run = 0;
                }
                at++;
                continue;
            }
            rate = rateOf(h);
            channels = (h >>> 6 & 3) == 3 ? 1 : 2;
            if (!(run == 0 && info(d, at, Math.min(d.length, at + size)))) samples += (h >>> 19 & 3) == 3 ? 1152 : 576;
            run++;
            at += size;
        }
        if (run < 3) throw new IOException("不是能放的录音，目前支持 " + KNOWN);
        return new AudioProbe("mp3", "MP3", samples * 1000 / rate, rate, channels);
    }

    /** 帧长，不是第三层的帧头时为 0。 */
    private static int frame(int h) {
        int version = h >>> 19 & 3, bits = h >>> 12 & 15, rate = h >>> 10 & 3;
        if (h >>> 21 != 0x7FF || version == 1 || (h >>> 17 & 3) != 1 || bits == 0 || bits == 15 || rate == 3) return 0;
        int kbps = version == 3 ? BITS_V1[bits] : BITS_V2[bits];
        return (version == 3 ? 144_000 : 72_000) * kbps / rateOf(h) + (h >>> 9 & 1);
    }

    private static int rateOf(int h) { return RATES[Math.min(2, h >>> 10 & 3)] >> switch (h >>> 19 & 3) { case 3 -> 0; case 2 -> 1; default -> 2; }; }

    /** 第一帧可能只存编码器信息，不出声。 */
    private static boolean info(byte[] d, int from, int to) {
        for (int i = from + 4; i + 4 <= to && i < from + 64; i++) {
            int tag = ByteBuffer.wrap(d).getInt(i);
            if (tag == 0x58696E67 || tag == 0x496E666F || tag == 0x56425249) return true;
        }
        return false;
    }
}
