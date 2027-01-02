package dev.skychorus.client.compat;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.client.online.OnlineCache;
import dev.skychorus.common.Told;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Kind;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.protocol.Payloads.Burn;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** 读 NetMusic（网络音乐机）的唱片和歌单，认出是哪首歌，也把在线歌写成能刻进唱片的样子。没装时什么也不做。 */
public final class NetMusicDiscs {
    private static final int MOST = 500;
    private static final long MOST_LIST = 8 << 20;

    /**
     * 一张唱片，或歌单里的一首。
     *
     * @param song   交给在线取歌的样子
     * @param host   第三方网址的主机名。唱片可能是别人给的，连过去之前要让玩家点头。平台的歌为 null
     * @param refuse 放不了的原因。放得了时为 null
     * @param listed 来自歌单，不在身上
     */
    public record Disc(OnlineSong song, String host, String refuse, boolean listed) {}

    private NetMusicDiscs() {}

    /** 身上带着的唱片，同一首只列一次。拿在手上的在前。 */
    public static List<Disc> carried(Player player) {
        if (!NetMusic.present() || player == null) return List.of();
        Map<String, Disc> out = new LinkedHashMap<>();
        List<ItemStack> all = new ArrayList<>(List.of(player.getMainHandItem(), player.getOffhandItem()));
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) all.add(player.getInventory().getItem(i));
        for (ItemStack stack : all) {
            Disc disc = read(stack);
            if (disc != null) out.putIfAbsent(disc.song.link(), disc);
        }
        return List.copyOf(out.values());
    }

    /** 这张唱片上的歌。空白的和不是唱片的为 null。 */
    static Disc read(ItemStack stack) {
        JsonElement written = NetMusic.read(stack);
        return written == null ? null : read(written, false);
    }

    /** 从 picked 起能一张张接着放的唱片。要连到陌生网站的，玩家没有点头就不排进去。 */
    public static List<OnlineSong> list(List<Disc> all, Disc picked) {
        return all.stream().filter(d -> d.equals(picked) || d.refuse == null && d.host == null).map(Disc::song).toList();
    }

    /** config/net_music/music.json，NetMusic 自己的歌单。没有时为空。 */
    public static List<Disc> listed(Path gameDirectory) throws IOException { return list(gameDirectory.resolve("config").resolve("net_music").resolve("music.json")); }

    static List<Disc> list(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return List.of();
        if (Files.size(file) > MOST_LIST) throw Told.io("disc.big");
        List<Disc> out = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            if (root.isJsonNull()) return out;
            if (!root.isJsonArray()) throw Told.io("disc.unread");
            for (JsonElement e : root.getAsJsonArray()) {
                Disc disc = out.size() < MOST ? read(e, true) : null;
                if (disc != null) out.add(disc);
            }
        } catch (JsonParseException e) {
            throw Told.io("disc.unread");
        }
        return out;
    }

    /** 唱片组件和歌单写法相同，只有几个字段的名字不一样。写得不对时为 null。 */
    private record Written(String url, String name, Integer time_second, String trans_name, Boolean vip, List<String> artists) {}

    static Disc read(JsonElement json, boolean listed) {
        Written w;
        try {
            w = json.isJsonObject() ? new Gson().fromJson(json, Written.class) : null;
        } catch (JsonParseException e) {
            return null;
        }
        if (w == null || w.url == null || w.url.isBlank() || w.name == null) return null;
        String name = w.name.isBlank() ? Told.say("disc.unnamed") : w.name.strip(), artist = w.artists == null ? "" : String.join(Told.say("comma"), w.artists.stream().filter(a -> a != null && !a.isBlank()).toList());
        long ms = w.time_second == null || w.time_second < 0 ? 0 : w.time_second * 1000L;
        String url = w.url.strip(), host = Sources.host(url);
        if (host == null) {
            return new Disc(new OnlineSong(Site.DIRECT, "", name, artist, "", ms, "", url, null), null, Told.say("disc.local", name), listed);
        }
        try {
            OnlineLink link = OnlineLink.of(url);
            if (link != null && link.kind() == Kind.SONG && link.site() != Site.DIRECT) {
                return new Disc(new OnlineSong(link.site(), link.id(), name, artist, "", ms, "", link.link(), Boolean.TRUE.equals(w.vip) ? Bar.VIP : null), null, null, listed);
            }
        } catch (IllegalArgumentException ignored) {
            // 看不出扩展名的网址，照样可以是录音，取来再看内容。
        }
        return new Disc(new OnlineSong(Site.DIRECT, "", name, artist, "", ms, "", url, null), host, null, listed);
    }

    // ---- 刻录

    /** NetMusic 放得出的录音。 */
    private static final List<String> PLAYS = List.of(".mp3", ".flac", ".wav", ".aac", ".m4a");

    /**
     * 这首歌刻进唱片该写什么。唱片上只有网址，所以只有别人也取得到的在线歌能刻。
     * 存进收件箱的在线歌也认得来处。要读录音的摘要，较慢。
     *
     * @throws IOException 刻不了的原因，可以直接给玩家看
     */
    public static Burn inscribe(Song song, OnlineCache cache, long durationMs) throws IOException {
        var about = cache.about(song);
        String link = about != null ? about.link() : cache.source(Sha256.of(song.audio())), title = song.stem(), artist = "";
        if (about != null) {
            title = about.title();
            artist = about.artist() == null ? "" : about.artist();
        } else if (!link.isEmpty()) {
            Tags tags = Tags.read(song.audio());
            int dash = title.lastIndexOf(" - ");
            if (tags.title() != null && !tags.title().isBlank()) {
                title = tags.title();
                artist = tags.artist() == null ? "" : tags.artist();
            } else if (dash > 0) {
                artist = title.substring(dash + 3);
                title = title.substring(0, dash);
            }
        }
        if (link.isEmpty()) throw Told.io("disc.burn.local", title);
        Site site = Site.DIRECT;
        String id = "";
        try {
            OnlineLink from = OnlineLink.of(link);
            if (from != null) {
                site = from.site();
                id = from.id();
            }
        } catch (IllegalArgumentException ignored) {
            // 看不出扩展名的网址，也是直接指向录音的。
        }
        // 别的平台给的录音网址过几个小时就失效，刻上去也放不出来。
        if (site != Site.NETEASE && site != Site.DIRECT) throw Told.io("disc.burn.site", title, site.title());
        String file = song.file(), type = file.substring(file.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        if (site == Site.DIRECT && !PLAYS.contains(type)) throw Told.io("disc.burn.type", title, type.substring(1).toUpperCase(Locale.ROOT));
        String url = site == Site.NETEASE ? "https://music.163.com/song/media/outer/url?id=" + id + ".mp3" : link;
        if (url.length() > Burn.URL) throw Told.io("disc.burn.long", title);
        List<String> artists = Arrays.stream(artist.split("[/\\u3001]")).map(String::strip).filter(a -> !a.isEmpty()).limit(Burn.ARTISTS).map(a -> cut(a, Burn.ARTIST)).toList();
        return new Burn(url, cut(title, Burn.NAME), artists, (int)Math.max(1, Math.ceil(durationMs / 1000.0)));
    }

    private static String cut(String text, int most) { return text.length() > most ? text.substring(0, most) : text; }
}
