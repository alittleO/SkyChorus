package dev.skychorus.client.lyrics;

/**
 * 歌词库里的一份候选。
 *
 * @param text 带时间轴的原文，可能是 LRC 或 Lyricsfile。为 null 表示要按编号再取一次
 */
public record LyricMatch(String source, long id, String title, String artist, String album, double seconds,
        boolean worded, boolean instrumental, String text) {
    LyricMatch with(LyricMatch full) {
        return new LyricMatch(source, id, title, artist, album, seconds, full.worded, full.instrumental, full.text);
    }

    public String describe() {
        long s = Math.round(seconds);
        return "%s - %s（%s%s%s）".formatted(title, artist, s > 0 ? "%d:%02d，".formatted(s / 60, s % 60) : "", source, instrumental ? "，纯音乐" : worded ? "，逐字" : "");
    }
}
