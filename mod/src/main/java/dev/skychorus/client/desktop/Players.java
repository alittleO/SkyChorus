package dev.skychorus.client.desktop;

import dev.skychorus.common.Told;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 电脑播放器：系统里的名字对应哪个软件，几个同时在时跟哪一个。 */
final class Players {
    /** 名字里含有左边的就是右边的软件。player. 开头的是语言文件里的键。 */
    private static final Map<String, String> KNOWN = new LinkedHashMap<>();
    private static final Map<String, String> BROWSERS = new LinkedHashMap<>();

    static {
        KNOWN.put("cloudmusic", "player.netease");
        KNOWN.put("qqmusic", "player.qq");
        KNOWN.put("sodamusic", "player.soda");
        KNOWN.put("soda_music", "player.soda");
        KNOWN.put("汽水音乐", "player.soda");
        KNOWN.put("spotify", "Spotify");
        KNOWN.put("applemusic", "Apple Music");
        KNOWN.put("itunes", "iTunes");
        KNOWN.put("kugou", "player.kugou");
        KNOWN.put("kwmusic", "player.kuwo");
        KNOWN.put("lx-music", "player.lx");
        KNOWN.put("lxmusic", "player.lx");
        KNOWN.put("foobar2000", "foobar2000");
        KNOWN.put("aimp", "AIMP");
        KNOWN.put("musicbee", "MusicBee");
        KNOWN.put("tidal", "TIDAL");
        KNOWN.put("zunemusic", "player.windows");
        KNOWN.put("vlc", "VLC");
        KNOWN.put("potplayer", "PotPlayer");
        BROWSERS.put("msedge", "Edge");
        BROWSERS.put("microsoftedge", "Edge");
        BROWSERS.put("chrome", "Chrome");
        BROWSERS.put("firefox", "Firefox");
        // 火狐按安装位置算出的编号，默认位置是这一个。
        BROWSERS.put("308046b0af4a39cb", "Firefox");
        BROWSERS.put("opera", "Opera");
        BROWSERS.put("brave", "Brave");
        BROWSERS.put("360", "360");
        BROWSERS.put("qqbrowser", "QQ");
    }

    private Players() {}

    /** 给玩家看的名字。 */
    static String name(String app) {
        String known = find(KNOWN, app), browser = find(BROWSERS, app);
        if (known != null) return known.startsWith("player.") ? Told.say(known) : known;
        if (browser != null) return Told.say("player.browser", browser);
        // 商店应用写成“包名_签名!入口”，普通程序就是文件名。
        String s = app.replaceFirst("!.*$", "").replaceFirst("_[0-9a-z]{13}$", "").replaceFirst("(?i)\\.exe$", "");
        s = s.substring(Math.max(s.lastIndexOf('\\'), s.lastIndexOf('/')) + 1);
        return s.isBlank() ? Told.say("player.other") : s;
    }

    private static String find(Map<String, String> names, String app) {
        String s = app.toLowerCase(Locale.ROOT);
        for (var e : names.entrySet()) if (s.contains(e.getKey())) return e.getValue();
        return null;
    }

    /** Apple Music 把“歌手 — 专辑”一起写进歌手，专辑那一栏空着。拆回两样，显示和找歌词都用得上。 */
    static MediaState tidy(MediaState s) {
        int dash = s.artist().indexOf(" — ");
        if (dash <= 0 || !s.app().toLowerCase(Locale.ROOT).contains("applemusic")) return s;
        String singer = s.artist().substring(0, dash).strip(), album = s.artist().substring(dash + 3).replaceFirst(" - (Single|EP)$", "").strip();
        return new MediaState(s.app(), s.current(), s.playing(), s.title(), singer, s.album().isBlank() ? album : s.album(), s.positionMs(), s.durationMs(), s.updatedAt(), s.rate());
    }

    static boolean browser(String app) { return find(KNOWN, app) == null && find(BROWSERS, app) != null; }

    /**
     * 跟哪一个。玩家指定过就只跟那一个；没有指定时先看谁在放，再看是不是专门听歌的，最后才看系统的意见。
     * 差不多时不换，免得来回跳。
     *
     * @param chosen 玩家指定的，没有时为空
     * @param before 上次跟的，没有时为 null
     * @return 没有合适的为 null
     */
    static MediaState pick(List<MediaState> all, String chosen, String before) {
        if (!chosen.isEmpty()) return all.stream().filter(s -> s.app().equalsIgnoreCase(chosen)).findFirst().orElse(null);
        MediaState best = null;
        double most = 0;
        for (MediaState s : all) {
            if (!s.named()) continue;
            double score = 1 + (s.playing() ? 8 : 0) + (find(KNOWN, s.app()) != null ? 4 : browser(s.app()) ? 0 : 2) + (s.app().equals(before) ? 1.5 : 0) + (s.current() ? 1 : 0);
            if (score > most) {
                most = score;
                best = s;
            }
        }
        return best;
    }
}
