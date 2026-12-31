package dev.skychorus.client.play;

import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.desktop.Desktop;

/** 天空此刻跟着谁。自己放的歌和世界广播在先，都没有时才轮到电脑播放器。 */
public final class Program implements Playing {
    private final SongPlayer songs;
    private final Desktop desktop;
    private boolean air;

    public Program(SongPlayer songs, Desktop desktop) {
        this.songs = songs;
        this.desktop = desktop;
    }

    /** 正听着世界广播。歌还没取好时也不让电脑播放器插进来。 */
    void air(boolean on) { air = on; }

    /** 天上现在是电脑播放器的歌。 */
    public boolean outside() { return !air && songs.track() == null && desktop.track() != null; }

    private Playing now() { return outside() ? desktop : songs; }

    @Override public Track track() { return now().track(); }
    @Override public double positionMs() { return now().positionMs(); }
    @Override public boolean paused() { return now().paused(); }
    @Override public Beat.Level beat() { return now().beat(); }
}
