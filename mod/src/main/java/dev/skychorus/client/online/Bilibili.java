package dev.skychorus.client.online;

import com.google.gson.JsonObject;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Site;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** B 站视频里的声音。只取声音那一路，不碰画面。它的搜索会拦住没有登录的程序，所以只认链接。 */
final class Bilibili implements OnlineSource {
    private static final Map<String, String> HEADERS = Map.of("Referer", "https://www.bilibili.com/");
    private final Web web;
    private final String base;

    Bilibili(Web web) { this(web, "https://api.bilibili.com"); }

    Bilibili(Web web, String base) {
        this.web = web;
        this.base = base;
    }

    private JsonObject ask(String path) throws IOException, InterruptedException {
        JsonObject reply = web.json(base + path, HEADERS);
        long code = Json.number(reply, "code", -1);
        if (code != 0) throw new IOException(code == -404 || code == 62002 || code == 62004 ? Told.say("bilibili.none") : Told.say("bilibili.reply", code, Json.text(reply, "message")));
        return Json.at(reply, "data") instanceof JsonObject data ? data : new JsonObject();
    }

    @Override
    public List<OnlineSong> search(String words) { return List.of(); }

    /** 编号写成“BV 号/第几个的内部编号”，取声音时两个都要。 */
    @Override
    public Page open(OnlineLink link) throws IOException, InterruptedException {
        JsonObject v = ask("/x/web-interface/view?" + (link.id().startsWith("av") ? "aid=" + link.id().substring(2) : "bvid=" + link.id()));
        String bvid = Json.text(v, "bvid"), title = Json.text(v, "title"), by = Json.text(v, "owner.name"), cover = Json.text(v, "pic").replaceFirst("^http:", "https:");
        Bar bar = Json.number(v, "rights.pay", 0) + Json.number(v, "rights.ugc_pay", 0) + Json.number(v, "rights.arc_pay", 0) > 0 ? Bar.PAID : null;
        List<JsonObject> parts = Json.list(v, "pages");
        List<OnlineSong> out = new ArrayList<>();
        for (JsonObject p : parts) {
            long number = Json.number(p, "page", out.size() + 1);
            String name = parts.size() > 1 && !Json.text(p, "part").isEmpty() ? Json.text(p, "part") : title;
            out.add(new OnlineSong(Site.BILIBILI, bvid + "/" + Json.text(p, "cid"), name, by, "", Json.number(p, "duration", 0) * 1000, cover.isEmpty() ? "" : cover + "@800w.jpg",
                    "https://www.bilibili.com/video/" + bvid + (number > 1 ? "?p=" + number : ""), bar));
        }
        if (out.isEmpty()) throw Told.io("bilibili.empty");
        if (link.page() > 0 && link.page() <= out.size()) return Page.of(out.get(link.page() - 1));
        return out.size() == 1 ? Page.of(out.getFirst()) : new Page(title, out);
    }

    @Override
    public Take take(OnlineSong song) throws IOException, InterruptedException {
        String[] id = song.id().split("/");
        JsonObject reply = ask("/x/player/playurl?fnval=16&fnver=0&fourk=0&bvid=" + id[0] + "&cid=" + id[1]);
        // 只解得开普通的 AAC。最低那一档是 HE-AAC，听起来发闷，排在最后。
        List<JsonObject> found = new ArrayList<>(Json.list(reply, "dash.audio"));
        found.sort(Comparator.comparing((JsonObject a) -> !Json.text(a, "codecs").equals("mp4a.40.2")).thenComparing(a -> -Json.number(a, "bandwidth", 0)));
        if (found.isEmpty()) throw Told.io("bilibili.audio");
        // 前面的地址常常是临时的边缘节点，备用的主站地址更稳。
        Set<String> audio = new LinkedHashSet<>();
        JsonObject best = found.getFirst();
        for (String key : List.of("backupUrl", "backup_url")) if (Json.at(best, key) instanceof com.google.gson.JsonArray all) all.forEach(u -> audio.add(u.getAsString()));
        for (String key : List.of("baseUrl", "base_url")) if (!Json.text(best, key).isEmpty()) audio.add(Json.text(best, key));
        return new Take(List.copyOf(audio), HEADERS, null);
    }
}
