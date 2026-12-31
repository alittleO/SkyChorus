package dev.skychorus.common.online;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 玩家粘贴的一段文字指向哪里：哪个平台的哪一首、哪份歌单，或者一个直接指向音频的网址。只看文字，不联网。
 *
 * @param id   平台自己的编号。DIRECT 和 SHORT 没有编号
 * @param page B 站分 P 的第几个，没写明时为 0
 * @param link 可以在浏览器里打开的网址。SHORT 是等着展开的短链接
 */
public record OnlineLink(Site site, Kind kind, String id, int page, String link) {
    /** 从哪里来。 */
    public enum Site {
        NETEASE("网易云音乐"), QQ("QQ 音乐"), BILIBILI("B 站"), DIRECT("网址");
        public final String title;
        Site(String title) { this.title = title; }
    }

    /** 单曲、歌单、专辑，以及要先问一次才知道去哪里的短链接。 */
    public enum Kind { SONG, LIST, ALBUM, SHORT }

    public static final String KNOWN = "支持网易云音乐、QQ 音乐、B 站的链接，和直接指向 mp3、flac、ogg、opus、m4a、wav 文件的网址";
    private static final List<String> AUDIO = List.of(".mp3", ".flac", ".ogg", ".opus", ".m4a", ".aac", ".wav");
    private static final Pattern URL = Pattern.compile("https?://[\\x21-\\x7E&&[^\"'<>]]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO = Pattern.compile("(?<![0-9A-Za-z])(BV[0-9A-Za-z]{10}|[Aa][Vv][0-9]{1,16})(?![0-9A-Za-z])");
    private static final Pattern MID = Pattern.compile("(?:songmid=|/songDetail/|/song/)([0-9A-Za-z]{14})(?![0-9A-Za-z])");
    private static final int LONGEST = 2000;

    /**
     * @return 不是链接也不是编号、该当作关键词时为 null
     * @throws IllegalArgumentException 是链接，但放不了。消息可以直接给玩家看
     */
    public static OnlineLink of(String typed) {
        String text = typed.strip();
        if (text.length() > LONGEST) throw new IllegalArgumentException("这段文字太长了");
        // 网易云的歌曲号。太短的数字多半是歌名，例如 1989。
        if (text.matches("[0-9]{5,12}")) return song(Site.NETEASE, text);
        Matcher video = VIDEO.matcher(text);
        if (video.matches()) return video(video.group(1), 0);
        String lower = text.toLowerCase(Locale.ROOT);
        String url = null;
        if (lower.matches("https?://\\S+")) url = text;
        else if (lower.matches("(?:[a-z0-9-]+\\.)*(?:163\\.com|163cn\\.tv|y\\.qq\\.com|bilibili\\.com|b23\\.tv)/\\S+")) url = "https://" + text;
        else {
            // 手机上“分享”出来的是一句话，链接夹在中间。
            Matcher m = URL.matcher(text);
            if (m.find()) url = m.group();
        }
        return url == null ? null : read(url);
    }

    private static OnlineLink read(String url) {
        String host = Sources.host(url);
        if (host == null) throw new IllegalArgumentException("这个网址不完整");
        if (under(host, "163cn.tv") || under(host, "b23.tv")) {
            Matcher m = VIDEO.matcher(url);
            return m.find() ? video(m.group(1), number(url, "p")) : new OnlineLink(under(host, "b23.tv") ? Site.BILIBILI : Site.NETEASE, Kind.SHORT, "", 0, url);
        }
        if (under(host, "music.163.com")) return netease(url);
        if (under(host, "y.qq.com")) return qq(url);
        if (under(host, "bilibili.com")) {
            Matcher m = VIDEO.matcher(url);
            if (m.find()) return video(m.group(1), number(url, "p"));
            throw new IllegalArgumentException("B 站只认视频链接，也就是带 BV 号或 av 号的");
        }
        String path = url.replaceFirst("[?#].*$", "").toLowerCase(Locale.ROOT);
        if (AUDIO.stream().noneMatch(path::endsWith)) throw new IllegalArgumentException("看不出这个网址里有歌。" + KNOWN);
        return new OnlineLink(Site.DIRECT, Kind.SONG, "", 0, tidy(url));
    }

    private static OnlineLink netease(String url) {
        // 网页版把真正的地址写在井号后面。
        String plain = url.replace("/#/", "/").replace("/m/", "/"), path = plain.replaceFirst("^[^/]+//[^/]+", "").replaceFirst("[?#].*$", "");
        String id = query(plain, "id");
        Matcher m = Pattern.compile("/(\\d+)(?:/|$)").matcher(path);
        if (id == null && m.find()) id = m.group(1);
        // 外链播放器的地址写成 id=123.mp3。
        id = id == null ? "" : id.replaceFirst("\\.mp3$", "");
        if (path.contains("program") || path.contains("/dj")) throw new IllegalArgumentException("网易云的电台节目还放不了，换成单曲试试");
        if (path.contains("/mv") || path.contains("/video")) throw new IllegalArgumentException("网易云的 MV 和视频还放不了，换成单曲试试");
        if (!id.matches("[0-9]{1,12}")) throw new IllegalArgumentException("这个网易云链接里没有歌曲或歌单的编号");
        if (path.contains("playlist") || path.contains("toplist")) return new OnlineLink(Site.NETEASE, Kind.LIST, id, 0, "https://music.163.com/playlist?id=" + id);
        if (path.contains("album")) return new OnlineLink(Site.NETEASE, Kind.ALBUM, id, 0, "https://music.163.com/album?id=" + id);
        if (!path.contains("song")) throw new IllegalArgumentException("这个网易云链接不是单曲、专辑或歌单");
        return song(Site.NETEASE, id);
    }

    private static OnlineLink qq(String url) {
        Matcher m = MID.matcher(url);
        if (m.find()) return song(Site.QQ, m.group(1));
        String number = query(url, "songid");
        if (number != null && number.matches("[0-9]{1,12}")) return song(Site.QQ, number);
        if (url.contains("fcgi-bin/u?")) return new OnlineLink(Site.QQ, Kind.SHORT, "", 0, url);
        throw new IllegalArgumentException(url.contains("playlist") || url.contains("taoge") ? "QQ 音乐的歌单还读不了，贴单曲的链接，或者直接搜歌名"
                : "这个 QQ 音乐链接不是单曲");
    }

    private static OnlineLink video(String id, int page) {
        String tidy = id.startsWith("BV") ? id : id.toLowerCase(Locale.ROOT);
        return new OnlineLink(Site.BILIBILI, Kind.SONG, tidy, page, "https://www.bilibili.com/video/" + tidy + (page > 1 ? "?p=" + page : ""));
    }

    /** 单曲在自家网站上的页面。编号由各平台自己给出。 */
    public static OnlineLink song(Site site, String id) {
        return new OnlineLink(site, Kind.SONG, id, 0, switch (site) {
            case NETEASE -> "https://music.163.com/song?id=" + id;
            case QQ -> id.matches("[0-9]{1,12}") ? "https://i.y.qq.com/v8/playsong.html?songid=" + id : "https://y.qq.com/n/ryqq/songDetail/" + id;
            case BILIBILI -> "https://www.bilibili.com/video/" + id;
            case DIRECT -> throw new IllegalArgumentException("网址没有编号");
        });
    }

    /** 直接指向文件的网址里写着的文件名，不含扩展名。 */
    public String name() {
        String path = link.replaceFirst("[?#].*$", ""), last = path.substring(path.lastIndexOf('/') + 1);
        try {
            last = URLDecoder.decode(last.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // 写坏的转义照原样显示。
        }
        int dot = last.lastIndexOf('.');
        return dot > 0 ? last.substring(0, dot) : last;
    }

    private static boolean under(String host, String domain) { return host.equals(domain) || host.endsWith("." + domain); }

    private static String query(String url, String key) {
        Matcher m = Pattern.compile("[?&]" + key + "=([^&#]*)").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private static int number(String url, String key) {
        String value = query(url, key);
        return value != null && value.matches("[0-9]{1,4}") ? Integer.parseInt(value) : 0;
    }

    /** 从地址栏复制来的网址常常带着没有转义的汉字和空格。 */
    private static String tidy(String url) {
        var out = new StringBuilder();
        for (byte b : url.replaceFirst("#.*$", "").getBytes(StandardCharsets.UTF_8)) {
            int c = b & 255;
            if (c > 32 && c < 127 && "\"<>\\^`{|}".indexOf(c) < 0) out.append((char)c);
            else out.append('%').append(String.format("%02X", c));
        }
        try {
            return URI.create(out.toString()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("这个网址不完整");
        }
    }
}
