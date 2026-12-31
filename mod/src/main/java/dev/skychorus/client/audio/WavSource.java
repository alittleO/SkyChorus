package dev.skychorus.client.audio;

import dev.skychorus.common.Told;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** WAV。支持 8 到 32 位整数和 32、64 位浮点的 PCM。 */
final class WavSource implements PcmSource {
    private ByteBuffer file;
    private final Runnable release;
    private final int channels, sampleRate, bits, start, frameBytes, places;
    private final boolean floating;
    private final long frames;
    private long position;

    /** @param release 关闭或打开失败时调用一次，用来归还 file */
    WavSource(ByteBuffer file, Runnable release) {
        this.file = file.order(ByteOrder.LITTLE_ENDIAN);
        this.release = release;
        int format = 0, ch = 0, rate = 0, width = 0, data = -1, mask = 0;
        long length = 0;
        for (long at = 12; at + 8 <= file.capacity(); ) {
            int p = (int)at, id = file.getInt(p);
            long size = Integer.toUnsignedLong(file.getInt(p + 4));
            if (id == 0x20746D66 && size >= 16 && p + 24 <= file.capacity()) {
                format = file.getShort(p + 8) & 0xFFFF;
                ch = file.getShort(p + 10);
                rate = file.getInt(p + 12);
                width = file.getShort(p + 22);
                // 扩展格式把真正的类型放在后面的标识开头。
                if (format == 0xFFFE && size >= 40 && p + 34 <= file.capacity()) {
                    format = file.getShort(p + 32) & 0xFFFF;
                    mask = file.getInt(p + 28);
                }
            } else if (id == 0x61746164) {
                data = p + 8;
                // 录音软件异常退出时长度可能不对，以文件实际大小为准。
                length = size == 0 ? file.capacity() - data : Math.min(size, file.capacity() - data);
                break;
            }
            at += 8 + size + (size & 1);
        }
        floating = format == 3;
        boolean known = floating ? width == 32 || width == 64
                : format == 1 && (width == 8 || width == 16 || width == 24 || width == 32);
        if (data < 0 || ch < 1 || ch > 8 || rate <= 0 || !known) {
            close();
            throw Told.bad("audio.wav.channels");
        }
        channels = ch;
        places = mask;
        sampleRate = rate;
        bits = width;
        start = data;
        frameBytes = ch * width / 8;
        frames = length / frameBytes;
    }

    @Override public String codec() { return Told.say("audio.wav", bits, (floating ? Told.say("audio.wav.float") : "")); }
    @Override public int channels() { return channels; }
    /** 扩展格式用一个位图写明有哪些声道，按位从低到高排。 */
    @Override
    public String layout() {
        String all = "LRCelrLRblr", out = "";
        for (int i = 0; i < all.length(); i++) if ((places >> i & 1) != 0) out += all.charAt(i);
        return out.length() == channels ? out : Downmix.usual(channels);
    }

    @Override public int sampleRate() { return sampleRate; }
    @Override public long frames() { return frames; }
    @Override public void seek(long frame) { position = Math.clamp(frame, 0, frames); }

    @Override
    public int read(float[] out, int wanted) {
        int n = (int)Math.min(wanted, frames - position), at = (int)(start + position * frameBytes), step = bits / 8;
        for (int i = 0; i < n * channels; i++, at += step) {
            out[i] = switch (bits) {
                case 8 -> ((file.get(at) & 255) - 128) / 128f;
                case 16 -> file.getShort(at) / 32768f;
                case 24 -> (file.getShort(at) & 0xFFFF | file.get(at + 2) << 16) / 8388608f;
                case 64 -> (float)file.getDouble(at);
                default -> floating ? file.getFloat(at) : file.getInt(at) / 2147483648f;
            };
        }
        position += n;
        return n;
    }

    @Override
    public void close() {
        if (file != null) release.run();
        file = null;
    }
}
