package dev.skychorus.client.play;

import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Track;

/**
 * 天空此刻跟着谁。自己放的歌和世界广播在先，然后是电脑播放器，都没有时才轮到附近的唱片机。
 * 电脑播放器停着、唱片机响着时，先看唱片机。
 */
public final class Program implements Playing {
    private final SongPlayer songs;
    private final Playing desktop, discs;
    private boolean air;

    public Program(SongPlayer songs, Playing desktop, Playing discs) {
        this.songs = songs;
        this.desktop = desktop;
        this.discs = discs;
    }

    /** 正听着世界广播。歌还没取好时也不让别的插进来。 */
    void air(boolean on) { air = on; }

    /** 天上现在是别处在放的歌，声音不从这里出。 */
    public boolean outside() { return now() != songs && now().track() != null; }
    /** 天上现在是电脑播放器的歌。 */
    public boolean onDesktop() { return outside() && now() == desktop; }
    /** 天上现在是附近唱片机的歌。 */
    public boolean onDisc() { return now() == discs; }

    /** 唱片机的歌现在上得了天。 */
    public boolean vacant() { return !air && songs.track() == null && (desktop.track() == null || desktop.paused()); }

    private Playing now() {
        if (air || songs.track() != null) return songs;
        return vacant() && discs.track() != null ? discs : desktop;
    }

    @Override public Track track() { return now().track(); }
    @Override public double positionMs() { return now().positionMs(); }
    @Override public boolean paused() { return now().paused(); }
    @Override public Beat.Level beat() { return now().beat(); }
}
