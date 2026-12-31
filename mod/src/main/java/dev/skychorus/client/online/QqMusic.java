package dev.skychorus.client.online;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Site;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** QQ 音乐。不登录时大多数歌只有曲目信息和歌词，音频只有标着免费的才给。 */
final class QqMusic implements OnlineSource {
    private static final int FOUND = 30;
    private static final Map<String, String> HEADERS = Map.of("Referer", "https://y.qq.com/");
    private final Web web;
    private final String api, words;

    QqMusic(Web web) { this(web, "https://u.y.qq.com", "https://c.y.qq.com"); }

    QqMusic(Web web, String api, String words) {
        this.web = web;
        this.api = api;
        this.words = words;
    }

    private JsonObject ask(String module, String method, JsonObject param) throws IOException, InterruptedException {
        var call = new JsonObject();
        call.addProperty("module", module);
        call.addProperty("method", method);
        call.add("param", param);
        var body = new JsonObject();
        // 这里不写客户端类型。写成网页端的话，搜索会一直答复零首。
        body.add("comm", new JsonObject());
        body.add("r", call);
        JsonObject reply = web.post(api + "/cgi-bin/musicu.fcg", body, HEADERS);
        long code = Json.number(reply, "r.code", -1);
        if (code != 0) throw Told.io("qq.reply", code);
        return Json.at(reply, "r.data") instanceof JsonObject data ? data : new JsonObject();
    }

    @Override
    public List<OnlineSong> search(String text) throws IOException, InterruptedException {
        var param = new JsonObject();
        param.addProperty("query", text);
        param.addProperty("num_per_page", FOUND);
        param.addProperty("page_num", 1);
        param.addProperty("search_type", 0);
        List<OnlineSong> out = new ArrayList<>();
        for (JsonObject s : Json.list(ask("music.search.SearchCgiService", "DoSearchForQQMusicDesktop", param), "body.song.list")) if (!Json.text(s, "mid").isEmpty()) out.add(song(s));
        return out;
    }

    @Override
    public Page open(OnlineLink link) throws IOException, InterruptedException {
        var param = new JsonObject();
        param.addProperty("song_type", 0);
        if (link.id().length() == 14) param.addProperty("song_mid", link.id());
        else param.addProperty("song_id", Long.parseLong(link.id()));
        if (!(Json.at(ask("music.pf_song_detail_svr", "get_song_detail_yqq", param), "track_info") instanceof JsonObject s) || Json.text(s, "mid").isEmpty()) {
            throw Told.io("qq.none");
        }
        return Page.of(song(s));
    }

    private static OnlineSong song(JsonObject s) {
        String mid = Json.text(s, "mid"), album = Json.text(s, "album.mid");
        return new OnlineSong(Site.QQ, mid, Json.text(s, "name"), Json.names(s, "singer"), Json.text(s, "album.name"), Json.number(s, "interval", 0) * 1000,
                album.isEmpty() ? "" : "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + album + ".jpg", OnlineLink.song(Site.QQ, mid).link(),
                Json.number(s, "pay.pay_play", 0) != 0 ? Bar.VIP : null);
    }

    @Override
    public Take take(OnlineSong song) throws IOException, InterruptedException {
        var param = new JsonObject();
        param.addProperty("guid", "10000");
        param.addProperty("uin", "0");
        param.addProperty("loginflag", 1);
        param.addProperty("platform", "20");
        param.add("songmid", one(new JsonPrimitive(song.id())));
        param.add("songtype", one(new JsonPrimitive(0)));
        JsonObject reply = ask("vkey.GetVkeyServer", "CgiGetVkey", param);
        String file = Json.text(reply, "midurlinfo.0.purl");
        if (file.isEmpty()) throw new Barred(song.bar() == null ? Bar.VIP : song.bar());
        List<String> audio = new ArrayList<>();
        if (Json.at(reply, "sip") instanceof JsonArray servers) servers.forEach(at -> audio.add(at.getAsString() + file));
        if (audio.isEmpty()) audio.add("https://isure.stream.qqmusic.qq.com/" + file);
        return new Take(audio, HEADERS, lyrics(song.id()));
    }

    private static JsonArray one(JsonPrimitive value) {
        var out = new JsonArray();
        out.add(value);
        return out;
    }

    private String lyrics(String mid) throws IOException, InterruptedException {
        JsonObject reply = web.json(words + "/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&nobase64=1&songmid=" + mid, HEADERS);
        return NetEase.lyrics("", plain(Json.text(reply, "lyric")), plain(Json.text(reply, "trans")));
    }

    /** 歌词里偶尔夹着网页的转义。 */
    static String plain(String s) {
        return s.replace("&#10;", "\n").replace("&#13;", "").replace("&#32;", " ").replace("&#39;", "'").replace("&#38;", "&").replace("&apos;", "'")
                .replace("&quot;", "\"").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }
}
