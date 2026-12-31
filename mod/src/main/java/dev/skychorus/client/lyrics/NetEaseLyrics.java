package dev.skychorus.client.lyrics;

import dev.skychorus.client.online.NetEase;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.common.timeline.Lyrics;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 网易云音乐的公开歌词。中文歌收得多，常带译文，有的是逐字的。候选只有编号，选中以后再取原文。 */
public final class NetEaseLyrics implements LyricProvider {
    public static final String NAME = "网易云音乐";
    private static final int FOUND = 10;
    private final NetEase site;

    public NetEaseLyrics(NetEase site) { this.site = site; }

    @Override public String name() { return NAME; }

    @Override
    public List<LyricMatch> find(LyricQuery q) throws IOException, InterruptedException {
        Map<Long, LyricMatch> found = new LinkedHashMap<>();
        for (String title : q.titles()) {
            for (OnlineSong s : site.search((title + " " + q.artist()).strip(), FOUND)) {
                long id = Long.parseLong(s.id());
                found.putIfAbsent(id, new LyricMatch(NAME, id, s.title(), s.artist(), s.album(), s.durationMs() / 1000.0, false, false, null));
            }
            if (found.values().stream().anyMatch(q::accepts)) break;
        }
        return List.copyOf(found.values());
    }

    @Override
    public LyricMatch complete(LyricMatch match) throws IOException, InterruptedException {
        if (match.text() != null) return match;
        String text = site.lyrics(String.valueOf(match.id()));
        return text == null ? match : new LyricMatch(NAME, match.id(), match.title(), match.artist(), match.album(), match.seconds(), Lyrics.read(text).worded(), false, text);
    }
}
