package dev.skychorus.client.audio;

import dev.skychorus.client.config.Config;
import dev.skychorus.common.Told;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 播放的入口。命令和渲染只和它打交道，在客户端主线程调用，不会等待音频线程。 */
public final class SongPlayer implements Playing {
    private final Config config;
    private Track track;
    private Playback playback;
    /** 上一首正在淡出。它自己会结束，彻底停下时才需要管它。 */
    private Playback leaving;
    private SpatialMix mix;
    private SoundField field = SoundField.PLAIN;
    private boolean paused, gamePaused, broke;
    private float master = 1;
    private String device = "";

    public SongPlayer(Config config) { this.config = config; }

    public void play(Track next) {
        if (playback != null) playback.quit();
        track = next;
        paused = false;
        mix = new SpatialMix(next.source.sampleRate(), field);
        mix.loudness(loudness());
        playback = new Playback(next.source, mix, gain(), device);
        if (gamePaused) playback.gameHold(true);
        playback.start();
    }

    /** 每帧调用。跟随单人暂停、主音量和声音设置里的设备。返回播放中断的原因，正常时为 null。 */
    public String tick(boolean gamePaused, float master, String device) {
        if (gamePaused != this.gamePaused && playback != null) playback.gameHold(gamePaused);
        this.gamePaused = gamePaused;
        this.master = master;
        this.device = device;
        if (playback == null) return null;
        playback.gain(gain());
        playback.device(device);
        mix.loudness(loudness());
        if (!playback.finished()) return null;
        String failure = playback.failure();
        broke = failure != null;
        track = null;
        playback = null;
        return failure;
    }

    /** 上一首没放完就断了。 */
    public boolean broke() { return broke; }

    public void pause(boolean value) {
        paused = value;
        if (playback != null) playback.userHold(value);
    }

    public void seek(double ms) { if (playback != null) playback.seek(ms); }

    public void stop() {
        if (leaving != null) leaving.quit();
        if (playback != null) playback.quit();
        leaving = null;
        forget();
    }

    /** 慢慢静下来再停。对这里来说已经没有在放歌了，可以立刻放下一首。 */
    public void fade(double ms) {
        if (playback == null) return;
        if (leaving != null) leaving.quit();
        leaving = playback;
        leaving.retire(ms);
        forget();
    }

    private void forget() {
        playback = null;
        mix = null;
        track = null;
    }

    // ---- 跟随世界广播时用

    /** 从 ms 处悄悄放起，可以是负数。要等 open 才听得见。 */
    public void cue(double ms) { if (playback != null) playback.cue(ms); }
    /** 还没出声时，把接下来的内容往前挪 ms。 */
    public void shift(double ms) { if (playback != null) playback.shift(ms); }
    /** 从歌的 from 处开始出声，已经过了就用 rampMs 淡入。 */
    public void open(double from, double rampMs) { if (playback != null) playback.open(from, rampMs); }
    public void hush(double rampMs) { if (playback != null) playback.hush(rampMs); }
    /** 声音已经真正从新位置响起，heardMs 可信。 */
    public boolean live() { return playback != null && playback.live(); }
    /** 此刻传到耳朵里的位置，约定的开头之前是负数。 */
    public double heardMs() { return playback == null ? 0 : playback.positionMs() - config.bluetooth.get(); }

    /** 每帧按玩家的位置和朝向更新。 */
    public void field(SoundField next) {
        field = next;
        if (mix != null) mix.field(next);
    }

    public SoundField field() { return field; }

    /** 按录音里写的 ReplayGain 该乘上多少。没有写或没有开就是 1。 */
    private float loudness() { return track.tags().loudness().scale(config.replayGain.get()); }

    private float gain() { return config.volume.part() * master; }

    /** 正在播放或暂停的歌。没有时为 null。 */
    @Override public Track track() { return track; }
    @Override public boolean paused() { return paused; }
    /** 正在出声，没有被任何原因暂停。 */
    public boolean sounding() { return playback != null && !paused && !gamePaused; }

    /** 此刻真正听到的位置，已经扣掉蓝牙延迟。画面、歌词和打点都用它。 */
    @Override
    public double positionMs() {
        return playback == null ? 0 : Math.clamp(heardMs(), 0, track.durationMs());
    }

    /** 此刻听到的低音和响度。 */
    @Override public Beat.Level beat() { return playback == null ? Beat.Level.QUIET : playback.beat(positionMs()); }

    public List<String> describe() {
        List<String> out = new ArrayList<>();
        if (track == null) {
            out.add(Told.say("status.silent", config.volume.get()));
            return out;
        }
        out.add(Told.say("status.audio", track.name(), track.format(), time(positionMs()), time(track.durationMs()), paused ? Told.say("status.paused") : gamePaused ? Told.say("status.game") : "", config.volume.get()));
        Playback.Status s = playback.status();
        if (s == null) {
            out.add(Told.say("status.opening"));
            return out;
        }
        out.add(Told.say("status.source", s.state(), "%.1f".formatted(s.measuredMs()), "%.1f".formatted(positionMs()), s.sampleOffset(), s.framesOut()));
        out.add(Told.say("status.buffer", "%.0f".formatted(s.queuedMs()), "%.1f".formatted(s.latencyMs()), s.underruns(), "%.2f".formatted(s.gain()), s.device()));
        out.add(Told.say("status.output", s.format(), mix.direct() ? Told.say("status.direct") : Told.say("status.field"), "%+.2f".formatted(20 * Math.log10(loudness()))));
        out.add(Told.say("status.lyrics", track.origin(), track.lyrics().lines().size(), track.lyrics().worded() ? Told.say("words.worded") : "", track.lyrics().translated() ? Told.say("words.translated") : "", config.bluetooth.get()));
        return out;
    }

    public static String time(double ms) {
        long t = Math.max(0, Math.round(ms));
        return "%d:%02d.%03d".formatted(t / 60_000, t / 1000 % 60, t % 1000);
    }
}
