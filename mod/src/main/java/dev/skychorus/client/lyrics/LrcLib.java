package dev.skychorus.client.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.skychorus.common.Told;
import dev.skychorus.common.timeline.Lyrics;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** LRCLIB，免费、不需要账号。先按标签和时长精确查，查不到再搜索。 */
public final class LrcLib implements LyricProvider {
    public static final String NAME = "LRCLIB";
    private static final int MAX_REPLY = 4 << 20;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final String base;

    public LrcLib() { this("https://lrclib.net"); }

    LrcLib(String base) { this.base = base; }

    @Override public String name() { return NAME; }

    @Override
    public List<LyricMatch> find(LyricQuery q) throws IOException, InterruptedException {
        Map<Long, LyricMatch> found = new LinkedHashMap<>();
        if (!q.artist().isEmpty() && q.seconds() >= 1) {
            for (String title : q.titles()) {
                Map<String, String> p = new LinkedHashMap<>();
                p.put("track_name", title);
                p.put("artist_name", q.artist());
                if (!q.album().isEmpty()) p.put("album_name", q.album());
                p.put("duration", String.valueOf(Math.round(q.seconds())));
                add(found, ask("/api/get", p));
                if (settled(found, q)) return List.copyOf(found.values());
            }
        }
        for (String title : q.titles()) {
            Map<String, String> p = new LinkedHashMap<>();
            p.put("track_name", title);
            if (!q.artist().isEmpty()) p.put("artist_name", q.artist());
            add(found, ask("/api/search", p));
            if (settled(found, q)) return List.copyOf(found.values());
        }
        // 歌手名写法不同时，只按歌名再找一次。
        if (!q.artist().isEmpty()) add(found, ask("/api/search", Map.of("track_name", LyricQuery.clean(q.title()))));
        return List.copyOf(found.values());
    }

    @Override
    public LyricMatch complete(LyricMatch match) throws IOException, InterruptedException {
        if (match.text() != null || match.instrumental()) return match;
        JsonElement reply = ask("/api/get/" + match.id(), Map.of());
        LyricMatch full = reply != null && reply.isJsonObject() ? read(reply.getAsJsonObject()) : null;
        return full == null ? match : match.with(full);
    }

    private static boolean settled(Map<Long, LyricMatch> found, LyricQuery q) {
        return found.values().stream().anyMatch(m -> q.accepts(m) && !m.instrumental());
    }

    /** 没有这首歌时返回 null。 */
    private JsonElement ask(String path, Map<String, String> parameters) throws IOException, InterruptedException {
        var url = new StringBuilder(base).append(path);
        char join = '?';
        for (var p : parameters.entrySet()) {
            url.append(join).append(p.getKey()).append('=').append(URLEncoder.encode(p.getValue(), StandardCharsets.UTF_8));
            join = '&';
        }
        var request = HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(15))
                .header("User-Agent", "lyrics-client/1.0").header("Accept", "application/json").build();
        var reply = client.send(request, BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() == 404) return null;
            if (reply.statusCode() == 429) throw Told.io("words.busy");
            if (reply.statusCode() != 200) throw Told.io("words.reply", reply.statusCode());
            byte[] bytes = body.readNBytes(MAX_REPLY + 1);
            if (bytes.length > MAX_REPLY) throw Told.io("words.big");
            JsonElement json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (json.isJsonPrimitive()) throw new JsonParseException(Told.say("words.shape"));
            return json;
        } catch (JsonParseException e) {
            throw new IOException(Told.say("words.unread"), e);
        }
    }

    private static void add(Map<Long, LyricMatch> found, JsonElement reply) {
        List<JsonElement> items = new ArrayList<>();
        if (reply instanceof JsonArray list) list.forEach(items::add);
        else if (reply != null) items.add(reply);
        for (JsonElement item : items) {
            LyricMatch m = item.isJsonObject() ? read(item.getAsJsonObject()) : null;
            if (m != null) found.putIfAbsent(m.id(), m);
        }
    }

    /** 逐字的 Lyricsfile 优先，其次带时间的 LRC。只有纯文本的候选用不上，返回 null。 */
    static LyricMatch read(JsonObject o) {
        String file = text(o, "lyricsfile"), synced = text(o, "syncedLyrics");
        boolean instrumental = o.has("instrumental") && !o.get("instrumental").isJsonNull() && o.get("instrumental").getAsBoolean();
        boolean promised = o.has("hasWordSync") && !o.get("hasWordSync").isJsonNull() && o.get("hasWordSync").getAsBoolean();
        boolean worded = worded(file);
        String best = worded ? file : !synced.isEmpty() ? synced : usable(file) ? file : null;
        // 搜索结果可能只说有逐字、不带原文，选中以后再取。
        if (promised && !worded) best = null;
        if (best == null && !promised && !instrumental) return null;
        double seconds = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsDouble() : 0;
        return new LyricMatch(NAME, o.get("id").getAsLong(), text(o, "trackName"), text(o, "artistName"),
                text(o, "albumName"), seconds, worded || promised, instrumental, best);
    }

    private static boolean worded(String file) {
        try {
            return !file.isEmpty() && Lyrics.read(file).worded();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean usable(String file) {
        try {
            return !file.isEmpty() && !Lyrics.read(file).lines().isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }
}
