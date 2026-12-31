package dev.skychorus.client.desktop;

/**
 * 某个电脑播放器此刻报告的情况。
 *
 * @param app        系统给播放器的名字，例如 cloudmusic.exe
 * @param current    系统认为用户正在用的是它
 * @param positionMs 报告进度的那一刻放到哪里
 * @param durationMs 全长，不知道时为 0
 * @param updatedAt  进度是什么时候报告的，1970 年起的毫秒，不知道时为 0
 * @param rate       几倍速
 */
public record MediaState(String app, boolean current, boolean playing, String title, String artist, String album, double positionMs, double durationMs, long updatedAt, double rate) {
    /** 真的报了进度。有的播放器只给歌名，有的给了全长，进度却一直是零。 */
    boolean timed() { return positionMs > 0 || durationMs > 0 && updatedAt > 0; }

    /** 和上次读到的是同一份进度，播放器还没有报新的。 */
    boolean sameTime(MediaState other) { return other != null && positionMs == other.positionMs && updatedAt == other.updatedAt; }

    /** 认得出是不是同一首。 */
    String key() { return app + "\n" + title + "\n" + artist + "\n" + album; }

    boolean named() { return !title.isBlank(); }
}
