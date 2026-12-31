package dev.skychorus.client.audio;

import static org.lwjgl.openal.AL11.*;
import static org.lwjgl.openal.ALC11.*;

import dev.skychorus.common.Told;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Objects;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.ALUtil;
import org.lwjgl.openal.EXTDisconnect;
import org.lwjgl.openal.EXTFloat32;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.openal.SOFTDirectChannels;
import org.lwjgl.openal.SOFTHRTF;
import org.lwjgl.openal.SOFTOutputLimiter;
import org.lwjgl.openal.SOFTReopenDevice;
import org.lwjgl.openal.SOFTSourceLatency;
import org.lwjgl.openal.SOFTSourceResampler;

/**
 * 独立的 OpenAL 设备、上下文和唯一一个流式声源。上下文只在播放线程上生效，
 * 原版音效引擎重载、换设备或关闭时都碰不到这里。除 devices 外，所有方法都在播放线程调用。
 */
final class AlOutput implements AutoCloseable {
    /** 一共约 185 毫秒的缓冲，足够挡住一次较长的垃圾回收。声场跟着转头时只排约 115 毫秒。 */
    static final int BUFFERS = 8, STEERING_BUFFERS = 5;

    /** 每块约 23 毫秒。按时长而不是按样本数定，高采样率的歌缓冲不会变薄。 */
    static int chunkFrames(int sampleRate) { return Math.max(256, sampleRate * 512 / 22050); }

    private record Chunk(int buffer, int frames) {}

    private final long device, context;
    private final ALCCapabilities deviceCaps;
    private final int[] attributes;
    private final int source, sampleRate;
    private final boolean floats, latencyKnown;
    private final int[] buffers = new int[BUFFERS];
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    private final ArrayDeque<Chunk> queued = new ArrayDeque<>();
    private final ByteBuffer upload;
    private final long[] offsetAndLatency = new long[2];

    /** 已经播完并取下来的帧数。 */
    private long retired;
    private double latencyMs;

    /** @param name 设备名，null 表示系统默认 */
    static AlOutput open(String name, int sampleRate) {
        long device = alcOpenDevice(name);
        if (device == 0 && name != null) device = alcOpenDevice((ByteBuffer)null);
        if (device == 0) throw new IllegalStateException(Told.say("device.open"));
        return new AlOutput(device, sampleRate, null);
    }

    /** 接管 device。format 供离线渲染指定格式，平时为 null。 */
    AlOutput(long device, int sampleRate, int[] format) {
        this.device = device;
        this.sampleRate = sampleRate;
        upload = BufferUtils.createByteBuffer(chunkFrames(sampleRate) * 2 * Float.BYTES);
        deviceCaps = ALC.createCapabilities(device);
        if (!deviceCaps.ALC_EXT_thread_local_context) {
            alcCloseDevice(device);
            throw new IllegalStateException(Told.say("device.contexts"));
        }
        attributes = format != null ? format : plain(deviceCaps, sampleRate);
        context = alcCreateContext(device, attributes);
        if (context == 0) {
            alcCloseDevice(device);
            throw new IllegalStateException(Told.say("device.context"));
        }
        EXTThreadLocalContext.alcSetThreadContext(context);
        ALCapabilities caps = AL.createCapabilities(deviceCaps);
        floats = caps.AL_EXT_FLOAT32;
        latencyKnown = caps.AL_SOFT_source_latency;
        source = alGenSources();
        alGenBuffers(buffers);
        for (int b : buffers) free.add(b);
        alSourcei(source, AL_SOURCE_RELATIVE, AL_TRUE);
        // 立体声原样送到左右声道，不经过耳机虚拟化。
        if (caps.AL_SOFT_direct_channels) alSourcei(source, SOFTDirectChannels.AL_DIRECT_CHANNELS_SOFT, AL_TRUE);
        if (caps.AL_SOFT_source_resampler) alSourcei(source, SOFTSourceResampler.AL_SOURCE_RESAMPLER_SOFT, finestResampler());
        int error = alGetError();
        if (error != AL_NO_ERROR) {
            close();
            throw new IllegalStateException(Told.say("device.init", Integer.toHexString(error)));
        }
    }

    /**
     * 不要耳机虚拟化，也不要驱动自己的限幅，声音到这里已经限好了。采样率尽量跟着歌走。
     * Windows 的共享模式下声卡仍用系统里设的采样率，那时 OpenAL 用同一种窗函数插值转换，实测和不提要求时一样好。
     */
    private static int[] plain(ALCCapabilities caps, int sampleRate) {
        int[] out = new int[7];
        int n = 0;
        out[n++] = ALC_FREQUENCY;
        out[n++] = sampleRate;
        if (caps.ALC_SOFT_HRTF) {
            out[n++] = SOFTHRTF.ALC_HRTF_SOFT;
            out[n++] = ALC_FALSE;
        }
        if (caps.ALC_SOFT_output_limiter) {
            out[n++] = SOFTOutputLimiter.ALC_OUTPUT_LIMITER_SOFT;
            out[n++] = ALC_FALSE;
        }
        return Arrays.copyOf(out, n + 1);
    }

    /** 设备此刻的采样率，以及有没有东西还在改动声音。供调试命令显示。 */
    String describe() {
        boolean hrtf = deviceCaps.ALC_SOFT_HRTF && alcGetInteger(device, SOFTHRTF.ALC_HRTF_SOFT) != ALC_FALSE;
        boolean limiter = deviceCaps.ALC_SOFT_output_limiter && alcGetInteger(device, SOFTOutputLimiter.ALC_OUTPUT_LIMITER_SOFT) != ALC_FALSE;
        return Told.say("device.about", alcGetInteger(device, ALC_FREQUENCY), floats ? Told.say("device.float") : Told.say("device.short"), hrtf ? Told.say("switch.on") : Told.say("switch.off"), limiter ? Told.say("switch.on") : Told.say("switch.off"));
    }

    /**
     * 歌和设备的采样率常常不同。默认的三次插值会削弱 44.1 kHz 歌曲的高音，
     * 还会把 96 kHz 歌曲里听不见的超声折回可闻范围，所以选阶数最高的窗函数插值。
     */
    private static int finestResampler() {
        int finest = alGetInteger(SOFTSourceResampler.AL_DEFAULT_RESAMPLER_SOFT);
        for (int i = 0; i < alGetInteger(SOFTSourceResampler.AL_NUM_RESAMPLERS_SOFT); i++) {
            String name = SOFTSourceResampler.alGetStringiSOFT(SOFTSourceResampler.AL_RESAMPLER_NAME_SOFT, i);
            if (name != null && name.endsWith("order Sinc")) finest = i;
        }
        return finest;
    }

    boolean hungry() {
        reclaim();
        return !free.isEmpty();
    }

    /** 已经排了多少块。 */
    int depth() { return queued.size(); }

    void submit(float[] stereo, int frames) {
        upload.clear();
        for (int i = 0; i < frames * 2; i++) {
            if (floats) upload.putFloat(stereo[i]);
            else upload.putShort((short)Math.round(Math.clamp(stereo[i], -1f, 1f) * 32767));
        }
        int buffer = free.remove();
        alBufferData(buffer, floats ? EXTFloat32.AL_FORMAT_STEREO_FLOAT32 : AL_FORMAT_STEREO16, upload.flip(), sampleRate);
        alSourceQueueBuffers(source, buffer);
        queued.add(new Chunk(buffer, frames));
    }

    private void reclaim() {
        for (int n = alGetSourcei(source, AL_BUFFERS_PROCESSED); n > 0; n--) {
            alSourceUnqueueBuffers(source);
            Chunk chunk = queued.remove();
            retired += chunk.frames;
            free.add(chunk.buffer);
        }
    }

    void play() { alSourcePlay(source); }
    void pause() { alSourcePause(source); }

    /** 停下并清空，位置归零。 */
    void flush() {
        alSourceStop(source);
        // 还没响过的声源不会因此变成停止，排着的也不算放完。所以不能只收放完的，要整队取下。
        alSourcei(source, AL_BUFFER, 0);
        for (Chunk chunk : queued) free.add(chunk.buffer);
        queued.clear();
        alSourceRewind(source);
        retired = 0;
    }

    /**
     * 声源停下之后，把放完的缓冲收回来并退回初始状态，位置保留。
     * 停止状态下新排入的缓冲会立刻被当成已经放完，所以重新填充前必须先做这一步。
     */
    void recover() {
        reclaim();
        alSourceRewind(source);
    }

    void gain(float gain) { alSourcef(source, AL_GAIN, gain); }

    int state() { return alGetSourcei(source, AL_SOURCE_STATE); }

    int rawOffset() { return alGetSourcei(source, AL_SAMPLE_OFFSET); }

    int queuedFrames() {
        int sum = 0;
        for (Chunk chunk : queued) sum += chunk.frames;
        return sum;
    }

    double latencyMs() { return latencyMs; }

    /**
     * 从 flush 之后算起，此刻真正从扬声器出来的帧数。等于已取下的缓冲加上声源当前偏移，
     * 再减去设备还没播出的部分。刚开始播放时可能略小于零。
     */
    double heard() {
        // 声源停下时偏移归零，而队列里的都已经放完。
        if (state() == AL_STOPPED) {
            latencyMs = 0;
            return retired + queuedFrames();
        }
        if (!latencyKnown) return retired + rawOffset();
        SOFTSourceLatency.alGetSourcei64vSOFT(source, SOFTSourceLatency.AL_SAMPLE_OFFSET_LATENCY_SOFT, offsetAndLatency);
        latencyMs = offsetAndLatency[1] / 1e6;
        // 高 32 位是整数样本，低 32 位是小数。
        return retired + offsetAndLatency[0] / 4294967296.0 - latencyMs * sampleRate / 1000;
    }

    boolean connected() {
        return !deviceCaps.ALC_EXT_disconnect || alcGetInteger(device, EXTDisconnect.ALC_CONNECTED) != 0;
    }

    String deviceName() { return Objects.requireNonNullElse(alcGetString(device, ALC_ALL_DEVICES_SPECIFIER), Told.say("device.unknown")); }

    /** 换到另一个设备，声源状态和队列都保留。不支持或失败时返回 false。 */
    boolean move(String name) {
        return deviceCaps.ALC_SOFT_reopen_device
                && SOFTReopenDevice.alcReopenDeviceSOFT(device, name, attributes);
    }

    /** 当前可用的设备，最后一项是系统默认设备的名字。枚举较慢，不要在渲染线程调用。 */
    static java.util.List<String> devices() {
        var list = new java.util.ArrayList<>(Objects.requireNonNullElse(
                ALUtil.getStringList(0, ALC_ALL_DEVICES_SPECIFIER), java.util.List.<String>of()));
        list.add(alcGetString(0, ALC_DEFAULT_ALL_DEVICES_SPECIFIER));
        return list;
    }

    @Override
    public void close() {
        alSourceStop(source);
        alSourcei(source, AL_BUFFER, 0);
        alDeleteSources(source);
        alDeleteBuffers(buffers);
        AL.setCurrentThread(null);
        EXTThreadLocalContext.alcSetThreadContext(0);
        alcDestroyContext(context);
        alcCloseDevice(device);
    }
}
