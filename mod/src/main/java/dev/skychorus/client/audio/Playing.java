package dev.skychorus.client.audio;

/** 天空正跟着的东西：自己放的歌，或者电脑播放器在放的歌。 */
public interface Playing {
    /** 正在放或暂停着的歌。没有时为 null。 */
    Track track();
    /** 此刻真正听到的位置。画面和歌词都用它。 */
    double positionMs();
    boolean paused();
    /** 此刻听到的低音和响度。声音不从这里出、听不到时为 null。 */
    Beat.Level beat();
}
