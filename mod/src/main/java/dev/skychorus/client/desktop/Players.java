package dev.skychorus.client.desktop;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 电脑播放器：系统里的名字对应哪个软件，几个同时在时跟哪一个。 */
final class Players {
    /** 名字里含有左边的就是右边的软件。 */
    private static final Map<String, String> KNOWN = new LinkedHashMap<>();
    private static final Map<String, String> BROWSERS = new LinkedHashMap<>();

    static {
        KNOWN.put("cloudmusic", "网易云音乐");
        KNOWN.put("qqmusic", "QQ 音乐");
        KNOWN.put("sodamusic", "汽水音乐");
        KNOWN.put("soda_music", "汽水音乐");
        KNOWN.put("汽水音乐", "汽水音乐");
        KNOWN.put("spotify", "Spotify");
        KNOWN.put("applemusic", "Apple Music");
        KNOWN.put("itunes", "iTunes");
        KNOWN.put("kugou", "酷狗音乐");
        KNOWN.put("kwmusic", "酷我音乐");
        KNOWN.put("lx-music", "洛雪音乐");
        KNOWN.put("lxmusic", "洛雪音乐");
        KNOWN.put("foobar2000", "foobar2000");
        KNOWN.put("aimp", "AIMP");
        KNOWN.put("musicbee", "MusicBee");
        KNOWN.put("tidal", "TIDAL");
        KNOWN.put("zunemusic", "媒体播放器");
        KNOWN.put("vlc", "VLC");
        KNOWN.put("potplayer", "PotPlayer");
        BROWSERS.put("msedge", "Edge 浏览器");
        BROWSERS.put("microsoftedge", "Edge 浏览器");
        BROWSERS.put("chrome", "Chrome 浏览器");
        BROWSERS.put("firefox", "Firefox 浏览器");
        // 火狐按安装位置算出的编号，默认位置是这一个。
        BROWSERS.put("308046b0af4a39cb", "Firefox 浏览器");
        BROWSERS.put("opera", "Opera 浏览器");
        BROWSERS.put("brave", "Brave 浏览器");
        BROWSERS.put("360", "360 浏览器");
        BROWSERS.put("qqbrowser", "QQ 浏览器");
    }

    private Players() {}

    /** 给玩家看的名字。 */
    static String name(String app) {
        String known = find(KNOWN, app);
        if (known == null) known = find(BROWSERS, app);
        if (known != null) return known;
        // 商店应用写成“包名_签名!入口”，普通程序就是文件名。
        String s = app.replaceFirst("!.*$", "").replaceFirst("_[0-9a-z]{13}$", "").replaceFirst("(?i)\\.exe$", "");
        s = s.substring(Math.max(s.lastIndexOf('\\'), s.lastIndexOf('/')) + 1);
        return s.isBlank() ? "播放器" : s;
    }

    private static String find(Map<String, String> names, String app) {
        String s = app.toLowerCase(Locale.ROOT);
        for (var e : names.entrySet()) if (s.contains(e.getKey())) return e.getValue();
        return null;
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
