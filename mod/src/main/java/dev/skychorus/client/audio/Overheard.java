package dev.skychorus.client.audio;

import static org.lwjgl.openal.AL10.AL_BUFFERS_QUEUED;
import static org.lwjgl.openal.AL10.alGetSourcei;
import static org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET;

import com.mojang.blaze3d.audio.Channel;
import dev.skychorus.SkyChorus;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.SOFTSourceLatency;

/**
 * 旁听原版声音引擎里正在放的一条流：真正放到哪里，是不是停着，低音有多重。声音原样经过，一点不改。
 * 位置问的是声卡，不是从开播数起，所以暂停、卡顿以后照样对得上。
 * 构造和 measure 在原版的声音线程上调用，其余的哪里都可以。
 */
public final class Overheard {
    /** 原版每块缓冲一秒，最多排四块。 */
    private static final int AHEAD_S = 5;
    private static Field sources, streams;
    private static boolean broken;

    private final PlaybackClock clock = new PlaybackClock();
    private final boolean chime;
    private volatile Beat beat;

    // 以下只在声音线程上读写。
    private final ArrayDeque<Integer> queued = new ArrayDeque<>();
    private final long[] offsetAndLatency = new long[2];
    private int source = -1, rate;
    private long gone, entered;
    private boolean arrived;

    /** 在它刚刚开始响的那一刻调用。 */
    public Overheard(Channel channel) {
        clock.set(0, System.nanoTime(), true);
        boolean vorbis = false;
        try {
            if (!broken) {
                if (streams == null) {
                    sources = Channel.class.getDeclaredField("source");
                    sources.setAccessible(true);
                    Field found = Channel.class.getDeclaredField("stream");
                    found.setAccessible(true);
                    streams = found;
                }
                var stream = (AudioStream)streams.get(channel);
                vorbis = stream instanceof JOrbisAudioStream;
                AudioFormat format = stream.getFormat();
                rate = Math.round(format.getSampleRate());
                source = sources.getInt(channel);
                // 开响以前就排进去的几块都是满的，它们的低音已经错过了。
                for (int i = alGetSourcei(source, AL_BUFFERS_QUEUED); i > 0; i--) enter(rate);
                if (format.getSampleSizeInBits() == 16) beat = new Beat(rate, AHEAD_S);
                streams.set(channel, new Tap(stream, format));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            source = -1;
            SkyChorus.LOG.warn("[SkyChorus] 读不到原版声源的位置，改为从开播时数起", e);
        }
        chime = vorbis;
    }

    private void enter(int frames) {
        queued.add(frames);
        entered += frames;
    }

    /** 放的是一段原版的 Ogg。NetMusic 取不到歌时会换成这样一声提示。 */
    public boolean chime() { return chime; }

    /** 看一眼放到了哪里。每个客户端刻一次就够。 */
    public void measure(Channel channel) {
        long now = System.nanoTime();
        boolean on = channel.playing();
        if (source < 0 || channel.stopped()) {
            if (on != clock.running()) clock.set(clock.at(now), now, on);
            return;
        }
        for (int left = alGetSourcei(source, AL_BUFFERS_QUEUED); queued.size() > left; ) gone += queued.removeFirst();
        double frames, late = 0;
        if (AL.getCapabilities().AL_SOFT_source_latency) {
            SOFTSourceLatency.alGetSourcei64vSOFT(source, SOFTSourceLatency.AL_SAMPLE_OFFSET_LATENCY_SOFT, offsetAndLatency);
            // 高 32 位是整数样本，低 32 位是小数。
            frames = offsetAndLatency[0] / 4294967296.0;
            late = offsetAndLatency[1] / 1e6;
        } else {
            frames = alGetSourcei(source, AL_SAMPLE_OFFSET);
        }
        double ms = (gone + frames) * 1000 / rate - late;
        if (on && arrived && clock.running()) clock.measure(ms, now);
        else clock.set(ms, now, on);
        arrived = true;
    }

    /** 此刻真正听到的位置。刚开始响时可能略小于零。 */
    public double positionMs() { return clock.at(System.nanoTime()); }

    public boolean playing() { return clock.running(); }

    /** 此刻的低音和响度。读不到声音时为 null。 */
    public Beat.Level beat() {
        Beat b = beat;
        return b == null ? null : b.at(Math.max(0, positionMs()));
    }

    /** 声音从这里经过，顺便听一耳朵。 */
    private final class Tap implements AudioStream {
        private final AudioStream stream;
        private final int channels;
        private float[] samples = {};

        Tap(AudioStream stream, AudioFormat format) {
            this.stream = stream;
            channels = format.getChannels();
        }

        @Override public AudioFormat getFormat() { return stream.getFormat(); }

        @Override
        public ByteBuffer read(int size) throws IOException {
            ByteBuffer out = stream.read(size);
            if (out != null) hear(out.duplicate().order(ByteOrder.nativeOrder()));
            return out;
        }

        private void hear(ByteBuffer in) {
            Beat b = beat;
            int frames = in.remaining() / Math.max(1, stream.getFormat().getFrameSize());
            if (b != null) {
                int count = frames * channels;
                if (samples.length < count) samples = new float[count];
                for (int i = 0; i < count; i++) samples[i] = in.getShort() / 32768f;
                b.feed(samples, channels, frames, entered);
            }
            enter(frames);
        }

        @Override public void close() throws IOException { stream.close(); }
    }
}
