package dev.skychorus.common.online;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.online.OnlineLink.Kind;
import dev.skychorus.common.online.OnlineLink.Site;
import org.junit.Test;

public class OnlineLinkTest {
    static { Fixtures.speak("zh_cn"); }

    private static void is(String typed, Site site, Kind kind, String id) {
        OnlineLink link = OnlineLink.of(typed);
        assertEquals(typed, site + " " + kind + " " + id, link.site() + " " + link.kind() + " " + link.id());
    }

    private static void refused(String typed, String why) {
        String said = assertThrows(typed, IllegalArgumentException.class, () -> OnlineLink.of(typed)).getMessage();
        assertTrue(said, said.contains(why));
    }

    @Test
    public void netease() {
        for (String s : new String[] {"https://music.163.com/song?id=1234567", "https://music.163.com/#/song?id=1234567&userid=1", "music.163.com/#/song?id=1234567", "https://y.music.163.com/m/song?id=1234567&uct2=x",
                "https://music.163.com/song/1234567/?userid=9", "http://music.163.com/song/media/outer/url?id=1234567.mp3", "1234567", " 分享某人的单曲《晚风》: https://music.163.com/song/1234567/?userid=9 (来自@网易云音乐) "}) is(s, Site.NETEASE, Kind.SONG, "1234567");
        assertEquals("链接都写成同一种，缓存和唱片才对得上", "https://music.163.com/song?id=1234567", OnlineLink.of("https://y.music.163.com/m/song?id=1234567&uct2=x").link());
        is("https://music.163.com/#/playlist?id=3778678", Site.NETEASE, Kind.LIST, "3778678");
        is("https://music.163.com/discover/toplist?id=3778678", Site.NETEASE, Kind.LIST, "3778678");
        is("https://music.163.com/#/album?id=18905", Site.NETEASE, Kind.ALBUM, "18905");
        is("https://163cn.tv/AbCdEf", Site.NETEASE, Kind.SHORT, "");
        refused("https://music.163.com/#/mv?id=5", "MV");
        refused("https://music.163.com/#/program?id=5", "电台");
        refused("https://music.163.com/#/song", "编号");
    }

    @Test
    public void qqAndBilibili() {
        is("https://y.qq.com/n/ryqq/songDetail/0013ZoF71ab1Dz", Site.QQ, Kind.SONG, "0013ZoF71ab1Dz");
        is("https://i.y.qq.com/v8/playsong.html?songmid=0013ZoF71ab1Dz&ADTAG=x", Site.QQ, Kind.SONG, "0013ZoF71ab1Dz");
        is("https://i.y.qq.com/v8/playsong.html?songid=12345", Site.QQ, Kind.SONG, "12345");
        refused("https://y.qq.com/n/ryqq/playlist/123", "歌单");
        is("BV1GJ411x7h7", Site.BILIBILI, Kind.SONG, "BV1GJ411x7h7");
        is("av170001", Site.BILIBILI, Kind.SONG, "av170001");
        is("https://b23.tv/BV1GJ411x7h7", Site.BILIBILI, Kind.SONG, "BV1GJ411x7h7");
        is("https://b23.tv/x1y2z3", Site.BILIBILI, Kind.SHORT, "");
        assertEquals(3, OnlineLink.of("【某视频】 https://www.bilibili.com/video/BV1GJ411x7h7?p=3&vd_source=abc").page());
        refused("https://www.bilibili.com/bangumi/play/ep1", "视频");
    }

    @Test
    public void directFilesAndPlainWords() {
        is("https://example.org/a/晚风.flac?x=1", Site.DIRECT, Kind.SONG, "");
        assertEquals("晚风", OnlineLink.of("https://example.org/a/晚风.flac").name());
        assertEquals("地址里的汉字要转义", "https://example.org/%E9%A3%8E%20.mp3", OnlineLink.of("https://example.org/%E9%A3%8E%20.mp3").link().replace("%2520", "%20"));
        refused("https://example.org/page.html", "看不出");
        for (String words : new String[] {"晚风", "1989", "Evening Wind", "BV", "av", "周 杰 伦 163"}) assertNull(words, OnlineLink.of(words));
        // 本机文件和别的协议都不是链接，当作普通的字去搜。
        assertNull(OnlineLink.of("file:///C:/x.mp3"));
        assertNull(OnlineLink.of("C:\\x.mp3"));
        refused("x".repeat(2001), "太长");
        // 伪装成平台的域名不能认错。
        refused("https://music.163.com.example.org/song?id=1234567", "看不出");
        refused("https://example.org/?u=music.163.com/song?id=1234567", "看不出");
    }
}
