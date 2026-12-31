package dev.skychorus.client.audio;

import static org.lwjgl.stb.STBVorbis.*;

import dev.skychorus.common.song.AudioProbe;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** Ogg Vorbis，由 LWJGL 自带的 stb_vorbis 解码。文件整个读进本机内存，不占用原文件。 */
final class OggSource implements PcmSource {
    private ByteBuffer file;
    private long handle;
    private FloatBuffer buffer;
    private final int channels, sampleRate;
    private final long frames;

    /** 接管 file，关闭时释放。它必须来自 MemoryUtil.memAlloc。 */
    OggSource(ByteBuffer file) {
        this.file = file;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var error = stack.mallocInt(1);
            handle = stb_vorbis_open_memory(file, error, null);
            if (handle == 0) {
                throw new IllegalArgumentException("不是可用的 Ogg Vorbis（错误 " + error.get(0) + "）");
            }
            var info = stb_vorbis_get_info(handle, STBVorbisInfo.malloc(stack));
            channels = info.channels();
            if (channels > AudioProbe.MOST_VORBIS) throw new IllegalArgumentException(AudioProbe.tooMany(channels));
            sampleRate = info.sample_rate();
            frames = Integer.toUnsignedLong(stb_vorbis_stream_length_in_samples(handle));
            buffer = MemoryUtil.memAllocFloat(4096 * channels);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override public String codec() { return "Ogg Vorbis"; }
    @Override public int channels() { return channels; }
    @Override public String layout() { return Downmix.xiph(channels); }
    @Override public int sampleRate() { return sampleRate; }
    @Override public long frames() { return frames; }

    @Override
    public int read(float[] out, int wanted) {
        int done = 0;
        while (done < wanted) {
            buffer.clear().limit(Math.min(buffer.capacity(), (wanted - done) * channels));
            int n = stb_vorbis_get_samples_float_interleaved(handle, channels, buffer);
            if (n <= 0) break;
            buffer.get(0, out, done * channels, n * channels);
            done += n;
        }
        return done;
    }

    @Override
    public void seek(long frame) {
        stb_vorbis_get_error(handle);
        if (!stb_vorbis_seek(handle, (int)Math.clamp(frame, 0, frames))) stb_vorbis_seek_start(handle);
    }

    @Override
    public void close() {
        if (handle != 0) stb_vorbis_close(handle);
        handle = 0;
        MemoryUtil.memFree(buffer);
        buffer = null;
        MemoryUtil.memFree(file);
        file = null;
    }
}
