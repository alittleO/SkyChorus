package dev.skychorus.client.online;

import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Site;

/**
 * 在线找到的一首歌，还没有取。
 *
 * @param durationMs 不知道时为 0
 * @param cover      封面的网址，没有时为空
 * @param link       在浏览器里打开它的网址。投稿时说明来源用的也是它
 * @param bar        为什么放不了。放得了时为 null
 */
public record OnlineSong(Site site, String id, String title, String artist, String album, long durationMs, String cover, String link, Bar bar) {
    /** 拿不到公开音频的几种原因。遇到时只说明，不想办法绕过去。 */
    public enum Bar {
        VIP("会员", "是%s的会员歌曲，没有公开音频"),
        PAID("付费", "要在%s单独购买，没有公开音频"),
        GONE("无版权", "在%s已经下架，或者没有版权");
        public final String tag;
        private final String why;

        Bar(String tag, String why) {
            this.tag = tag;
            this.why = why;
        }
    }

    /** 显示和存进收件箱时的名字，写成“歌名 - 歌手”。 */
    public String name() { return artist.isEmpty() ? title : title + " - " + artist; }

    /** 向玩家说明为什么放不了，以及还能怎么办。 */
    String refusal(Bar why) {
        return "《" + title + "》" + why.why.formatted(site.title) + "。可以在电脑上放，再打开“跟随电脑播放器”";
    }

    OnlineSong barred(Bar next) { return new OnlineSong(site, id, title, artist, album, durationMs, cover, link, next); }

    static OnlineSong direct(OnlineLink link) { return new OnlineSong(Site.DIRECT, "", link.name(), "", "", 0, "", link.link(), null); }
}
