package dev.skychorus.client.lyrics;

import dev.skychorus.common.Told;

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

    /** 给玩家看的来源。source 会存进文件，不随语言变。 */
    public String from() { return source.equals(NetEaseLyrics.NAME) ? Told.say("site.netease") : source; }

    public String describe() {
        long s = Math.round(seconds);
        return Told.say("match", title, artist, s > 0 ? Told.say("match.time", s / 60, "%02d".formatted(s % 60)) : "", from(), instrumental ? Told.say("match.instrumental") : worded ? Told.say("words.worded") : "");
    }
}
