package dev.skychorus.client.online;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.WordLyrics;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 网易云音乐。用网页上不登录就能访问的接口，录音走官方的外链播放地址，会员和下架的歌那里本来就没有。 */
public final class NetEase implements OnlineSource {
    private static final int FOUND = 30, BATCH = 200;
    /** 一份歌单最多列出多少首。 */
    static final int MOST = 500;
    private static final Map<String, String> HEADERS = Map.of("Referer", "https://music.163.com/");
    private final Web web;
    private final String base;

    public NetEase(Web web) { this(web, "https://music.163.com"); }

    NetEase(Web web, String base) {
        this.web = web;
        this.base = base;
    }

    private JsonObject ask(String path) throws IOException, InterruptedException {
        JsonObject reply = web.json(base + path, HEADERS);
        long code = Json.number(reply, "code", 200);
        if (code == 200) return reply;
        throw new IOException(code == 404 ? Told.say("netease.none") : code == 401 || code == 20001 ? Told.say("netease.private") : Told.say("netease.reply", code));
    }

    @Override
    public List<OnlineSong> search(String words) throws IOException, InterruptedException { return search(words, FOUND); }

    public List<OnlineSong> search(String words, int most) throws IOException, InterruptedException {
        return songs(ask("/api/cloudsearch/pc?type=1&limit=" + most + "&s=" + Web.encode(words)), "result.songs");
    }

    @Override
    public Page open(OnlineLink link) throws IOException, InterruptedException {
        switch (link.kind()) {
            case ALBUM -> {
                JsonObject reply = ask("/api/v1/album/" + link.id());
                return new Page(Json.text(reply, "album.name"), songs(reply, "songs"));
            }
            case LIST -> {
                // 一次只带前几首的详情，其余的给编号，再分批去问。
                JsonObject reply = ask("/api/v6/playlist/detail?n=0&s=0&id=" + link.id());
                List<String> ids = Json.list(reply, "playlist.trackIds").stream().map(t -> Json.text(t, "id")).limit(MOST).toList();
                List<OnlineSong> out = new ArrayList<>();
                for (int i = 0; i < ids.size(); i += BATCH) out.addAll(details(ids.subList(i, Math.min(ids.size(), i + BATCH))));
                return new Page(Json.text(reply, "playlist.name"), out);
            }
            default -> {
                List<OnlineSong> found = details(List.of(link.id()));
                if (found.isEmpty()) throw Told.io("netease.song", link.id());
                return Page.of(found.getFirst());
            }
        }
    }

    private List<OnlineSong> details(List<String> ids) throws IOException, InterruptedException {
        String asked = "[" + String.join(",", ids.stream().map(id -> "{\"id\":" + id + "}").toList()) + "]";
        return songs(ask("/api/v3/song/detail?c=" + Web.encode(asked)), "songs");
    }

    private static List<OnlineSong> songs(JsonObject reply, String path) {
        // 能不能听有时写在每首歌里，有时另列一张表。
        Map<String, JsonElement> rights = new HashMap<>();
        for (JsonObject p : Json.list(reply, "privileges")) rights.put(Json.text(p, "id"), p);
        List<OnlineSong> out = new ArrayList<>();
        for (JsonObject s : Json.list(reply, path)) {
            String id = Json.text(s, "id"), cover = Json.text(s, "al.picUrl");
            if (id.isEmpty()) continue;
            JsonElement right = Json.at(s, "privilege");
            out.add(new OnlineSong(Site.NETEASE, id, Json.text(s, "name"), Json.names(s, "ar"), Json.text(s, "al.name"), Json.number(s, "dt", 0),
                    cover.isEmpty() ? "" : cover.replaceFirst("^http:", "https:") + "?param=600y600", OnlineLink.song(Site.NETEASE, id).link(), bar(right == null ? rights.get(id) : right)));
        }
        return out;
    }

    /** st 小于零是下架，pl 是不登录能听到的码率。 */
    private static Bar bar(JsonElement right) {
        if (right == null) return null;
        if (Json.number(right, "st", 0) < 0) return Bar.GONE;
        if (Json.number(right, "pl", 1) > 0) return null;
        long fee = Json.number(right, "fee", 0);
        return fee == 1 ? Bar.VIP : fee == 4 ? Bar.PAID : Bar.GONE;
    }

    @Override
    public Take take(OnlineSong song) throws IOException, InterruptedException {
        String to = web.next(base + "/song/media/outer/url?id=" + song.id() + ".mp3", HEADERS);
        // 没有公开音频的歌会跳到一张 404 网页。
        if (to == null || to.endsWith("/404")) throw new Barred(song.bar() == null ? Bar.GONE : song.bar());
        return new Take(List.of(to), Map.of(), lyrics(song.id()));
    }

    /** 有逐字的用逐字，译文并在一起。没有带时间的歌词时为 null。 */
    public String lyrics(String id) throws IOException, InterruptedException {
        JsonObject reply = ask("/api/song/lyric?lv=-1&kv=-1&tv=-1&yv=-1&id=" + id);
        return lyrics(Json.text(reply, "yrc.lyric"), Json.text(reply, "lrc.lyric"), Json.text(reply, "tlyric.lyric"));
    }

    static String lyrics(String yrc, String lrc, String translation) {
        String words = WordLyrics.yrc(yrc);
        // 没有人声的歌，歌词里只写着这么一句。
        if (lrc.contains("纯音乐，请欣赏")) return null;
        for (String main : List.of(words, lrc)) if (!main.isEmpty() && !Lyrics.parse(main).lines().isEmpty()) return WordLyrics.join(main, translation);
        return null;
    }
}
