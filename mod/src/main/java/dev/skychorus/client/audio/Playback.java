package dev.skychorus.client.audio;

import static org.lwjgl.openal.AL10.*;

import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 播放一首歌。解码器、混音阶段和声源串在同一条线程上，结束时全部释放。
 * 对外的方法可以在任何线程调用，只留下指令，不等待执行。
 */
final class Playback implements Runnable {
    private static final long DEVICE_CHECK = TimeUnit.SECONDS.toNanos(2);
    private static final int PERIOD_MS = 5;
    /** 正好从约定的地方开始时，只留一点点渐变，防止爆音。 */
    private static final double OPENING_MS = 4;
    /** 淡出要走完多久才收场，以及最多可以提前多久开始等。 */
    private static final double RETIRED_MS = 400, LONGEST_LEAD_MS = 30_000;

    /** 供调试命令显示的即时状态。 */
    record Status(String state, double measuredMs, long framesOut, int sampleOffset, double latencyMs,
            double queuedMs, int underruns, String device, String format, float gain) {}

    private final PcmSource source;
    private final MixStage mix;
    private final PlaybackClock clock = new PlaybackClock();
    private final Beat beat;
    private final LinkedBlockingQueue<Runnable> jobs = new LinkedBlockingQueue<>();
    private final int chunk;
    private final float[] stereo;
    private final double millisPerFrame;

    private volatile float gain;
    private volatile String preferred;
    private volatile boolean quit, finished, live;
    private volatile String failure;
    private volatile Status status;

    // 以下只在播放线程上读写。
    /** ahead 是提前解好的下一块，有 ready 帧。-1 表示还没解，0 表示后面没有了。 */
    private float[] input, ahead;
    private int ready = -1;
    private AlOutput output;
    private long base, submitted, lastCheck;
    /** 上次查看设备时设置里写的名字、据此选定的设备，以及实际打开的设备。 */
    private String followed, target, deviceName, format;
    private boolean userHold, gameHold, started, drained;
    /** 开播或跳播后，新位置的声音还在路上。等它真正响起，时钟才开始走。 */
    private boolean arriving;
    private float appliedGain = -1;
    private int underruns;
    /** 包络从 turning 这一帧起，每帧走 slope，直到 1 或 0。用来淡入、淡出，也让提前量悄悄放过去。 */
    private double level = 1, slope;
    private long turning;
    /** 淡出以后就结束。 */
    private boolean retiring;

    Playback(PcmSource source, MixStage mix, float gain, String device) {
        this.source = source;
        this.mix = mix;
        this.gain = gain;
        this.preferred = device;
        beat = new Beat(source.sampleRate());
        chunk = AlOutput.chunkFrames(source.sampleRate());
        input = new float[chunk * source.channels()];
        ahead = new float[input.length];
        stereo = new float[chunk * 2];
        millisPerFrame = 1000.0 / source.sampleRate();
    }

    void start() {
        var thread = new Thread(this, "SkyChorus Audio");
        thread.setDaemon(true);
        thread.setPriority(Thread.MAX_PRIORITY - 1);
        thread.start();
    }

    double positionMs() { return clock.at(System.nanoTime()); }
    boolean running() { return clock.running(); }
    Beat.Level beat(double ms) { return beat.at(ms); }
    /** 放完、出错或被停止，设备已经释放。 */
    boolean finished() { return finished; }
    String failure() { return failure; }
    Status status() { return status; }

    void gain(float value) { gain = value; }
    void device(String name) { preferred = name; }
    void userHold(boolean hold) { jobs.add(() -> hold(hold, gameHold)); }
    void gameHold(boolean hold) { jobs.add(() -> hold(userHold, hold)); }
    void seek(double ms) { jobs.add(() -> jump(ms)); }

    /** 悄悄从 ms 放起，可以是负数，那时先是一段静默。听不见，直到 open。 */
    void cue(double ms) {
        jobs.add(() -> {
            jump(ms);
            level = slope = 0;
        });
    }

    /**
     * 趁听不见，把接下来的内容往前挪 ms，可以是负数。声源不停，所以挪多少就是多少，精确到样本。
     * 队列里还没放完的一点是旧位置的，要等 open 才会出声，到那时早已放过去了。
     */
    void shift(double ms) {
        jobs.add(() -> {
            long by = Math.round(ms / millisPerFrame), now = System.nanoTime();
            if (by == 0) return;
            base += by;
            clock.set(clock.at(now) + by * millisPerFrame, now, clock.running());
            source.seek(Math.clamp(base + submitted, 0, source.frames()));
            ready = -1;
            drained = false;
            mix.reset();
        });
    }

    /** 从歌的 from 处开始出声。已经放过那里时，从现在起用 rampMs 淡入。 */
    void open(double from, double rampMs) {
        jobs.add(() -> {
            long head = base + submitted, at = Math.round(from / millisPerFrame);
            turning = Math.max(head, at);
            slope = millisPerFrame / (at >= head ? OPENING_MS : rampMs);
        });
    }

    /** 慢慢静下来，仍然接着放。 */
    void hush(double rampMs) {
        jobs.add(() -> {
            turning = base + submitted;
            slope = -millisPerFrame / rampMs;
        });
    }

    /** 慢慢静下来，然后结束。暂停着的直接结束。 */
    void retire(double rampMs) {
        hush(rampMs);
        jobs.add(() -> {
            retiring = true;
            if (userHold || gameHold || output == null) quit = true;
        });
    }

    /** 新位置的声音已经真正响起，positionMs 可信。 */
    boolean live() { return live && !finished; }

    void quit() {
        quit = true;
        jobs.add(() -> {});
    }

    @Override
    public void run() {
        try {
            connect(chooseDevice());
            jump(0);
            while (!quit) {
                Runnable job = jobs.poll(PERIOD_MS, TimeUnit.MILLISECONDS);
                for (; job != null && !quit; job = jobs.poll()) job.run();
                if (quit) break;
                watchDevice();
                if (output == null) continue;
                if (gain != appliedGain) output.gain(appliedGain = gain);
                if (!feed()) break;
                double heard = output.heard(), ms = Math.clamp(base + heard, base, source.frames()) * millisPerFrame;
                if (arriving && heard > 0) {
                    arriving = false;
                    live = true;
                    clock.set(ms, System.nanoTime(), !userHold && !gameHold);
                } else {
                    clock.measure(ms, System.nanoTime());
                }
                publish(ms);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            failure = Objects.requireNonNullElse(e.getMessage(), e.toString());
            SkyChorus.LOG.error("[SkyChorus] 播放中断", e);
        } finally {
            long now = System.nanoTime();
            clock.set(clock.at(now), now, false);
            if (output != null) output.close();
            source.close();
            finished = true;
        }
    }

    /** 补满队列并保证声源在转。放完最后一帧时返回 false。 */
    private boolean feed() {
        if (started && output.state() == AL_STOPPED) {
            if (drained) return false;
            // 声源自己停下说明断过流。收回旧缓冲，从断点继续。
            underruns++;
            output.recover();
        }
        // 已经静下来，而且最后一点尾音也放完了。
        if (retiring && level == 0 && started && output.heard() - (turning - base) >= RETIRED_MS / millisPerFrame) return false;
        while (!drained && output.hungry() && (!mix.steering() || output.depth() < AlOutput.STEERING_BUFFERS)) {
            long head = base + submitted;
            int n;
            if (ready < 0) ready = source.read(ahead, chunk);
            if (head < 0) {
                n = (int)Math.min(chunk, -head);
                Arrays.fill(input, 0, n * source.channels(), 0);
            } else {
                float[] now = ahead;
                ahead = input;
                input = now;
                n = ready;
                if (n > 0) {
                    beat.feed(input, source.channels(), n, head);
                    ready = source.read(ahead, chunk);
                }
            }
            if (n == 0) {
                drained = true;
                break;
            }
            mix.mix(input, source.channels(), stereo, n, MixStage.peak(ahead, ready * source.channels()));
            shape(head, n);
            output.submit(stereo, n);
            submitted += n;
        }
        if (userHold || gameHold || output.state() == AL_PLAYING) return true;
        if (output.queuedFrames() == 0) return false;
        output.play();
        started = true;
        return true;
    }

    /** 按包络调整这一块。平时一直是 1，什么都不做。 */
    private void shape(long head, int n) {
        if (level == 1 && slope >= 0) return;
        for (int i = 0; i < n; i++) {
            if (head + i >= turning) level = Math.clamp(level + slope, 0, 1);
            stereo[2 * i] *= (float)level;
            stereo[2 * i + 1] *= (float)level;
        }
    }

    private void hold(boolean user, boolean game) {
        boolean before = userHold || gameHold, after = user || game;
        userHold = user;
        gameHold = game;
        if (before == after || output == null) return;
        long now = System.nanoTime();
        if (after) output.pause();
        else if (started) output.play();
        clock.set(clock.at(now), now, !after && !arriving);
    }

    private void jump(double ms) {
        long frame = Math.clamp(Math.round(ms / millisPerFrame), -Math.round(LONGEST_LEAD_MS / millisPerFrame), source.frames());
        clock.set(frame * millisPerFrame, System.nanoTime(), false);
        arriving = true;
        live = false;
        base = frame;
        submitted = 0;
        started = drained = false;
        source.seek(Math.max(0, frame));
        ready = -1;
        mix.reset();
        if (output != null) output.flush();
    }

    /** 设置里选的设备。没有选择或它不在时，就是系统默认设备。一个设备都没有时为 null。 */
    private String chooseDevice() {
        lastCheck = System.nanoTime();
        followed = preferred;
        List<String> devices = AlOutput.devices();
        return devices.contains(followed) ? followed : devices.getLast();
    }

    private void connect(String name) {
        output = AlOutput.open(name, source.sampleRate());
        appliedGain = -1;
        arrived(name);
    }

    private void arrived(String name) {
        target = name;
        deviceName = output.deviceName();
        format = output.describe();
        SkyChorus.LOG.info("[SkyChorus] 音频输出到 {}，{}", deviceName, format);
    }

    /** 跟随设置里的设备和系统默认设备。设备消失时保留进度，等它或别的设备回来。 */
    private void watchDevice() {
        long now = System.nanoTime();
        // 设备断开时声源会被强行停下。必须抢在继续填充之前处理，否则剩下的歌会被一口气吞掉。
        boolean lost = output != null && !output.connected();
        if (!lost && preferred.equals(followed) && now - lastCheck < DEVICE_CHECK) return;
        String name = chooseDevice();
        if (output != null && !lost) {
            if (Objects.equals(name, target)) return;
            if (output.move(name)) {
                arrived(name);
                return;
            }
        }
        double resume = clock.at(now);
        if (output != null) output.close();
        output = null;
        clock.set(resume, now, false);
        try {
            connect(name);
            jump(resume);
        } catch (IllegalStateException e) {
            status = new Status(Told.say("device.waiting"), resume, 0, 0, 0, 0, underruns, Told.say("device.none"), "", appliedGain);
        }
    }

    private void publish(double heard) {
        String state = switch (output.state()) {
            case AL_PLAYING -> "PLAYING";
            case AL_PAUSED -> "PAUSED";
            case AL_STOPPED -> "STOPPED";
            default -> "INITIAL";
        };
        status = new Status(state, heard, base + submitted, output.rawOffset(), output.latencyMs(),
                output.queuedFrames() * millisPerFrame, underruns, deviceName, format, appliedGain);
    }
}
