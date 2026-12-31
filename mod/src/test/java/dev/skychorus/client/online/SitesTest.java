package dev.skychorus.client.online;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.client.online.OnlineSource.Barred;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.timeline.Lyrics;
import java.io.IOException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** 各平台的回复怎么读。回复的样子照真的写，歌名和歌词是编的。 */
public class SitesTest {
    static { Fixtures.speak("zh_cn"); }

    private final Web web = new Web(a -> true);
    private FakeSite site;
    private NetEase netease;
    private QqMusic qq;
    private Bilibili bili;

    @Before
    public void open() throws IOException {
        site = new FakeSite();
        netease = new NetEase(web, site.at(""));
        qq = new QqMusic(web, site.at(""), site.at(""));
        bili = new Bilibili(web, site.at(""));
    }

    @After public void close() { site.close(); }

    private static String song(int id, String rights) {
        return "{\"id\":" + id + ",\"name\":\"晚风\",\"ar\":[{\"id\":1,\"name\":\"甲\"},{\"id\":2,\"name\":\"乙\"}],\"al\":{\"name\":\"海边\",\"picUrl\":\"http://p1.music.126.net/x.jpg\"},\"dt\":200500" + rights + "}";
    }

    @Test
    public void neteaseSearch() throws Exception {
        site.reply("/api/cloudsearch/pc", "{\"code\":200,\"result\":{\"songs\":[" + song(11, ",\"privilege\":{\"st\":0,\"pl\":320000,\"fee\":8}") + "," + song(12, ",\"privilege\":{\"st\":0,\"pl\":0,\"fee\":1}") + ","
                + song(13, ",\"privilege\":{\"st\":-200,\"pl\":0,\"fee\":0}") + "," + song(14, ",\"privilege\":{\"st\":0,\"pl\":0,\"fee\":4}") + "]}}");
        var found = netease.search("晚风 甲");
        assertTrue(site.asked.getFirst().contains("s=晚风 甲"));
        assertEquals(4, found.size());
        var first = found.getFirst();
        assertEquals(new OnlineSong(Site.NETEASE, "11", "晚风", "甲/乙", "海边", 200500, "https://p1.music.126.net/x.jpg?param=600y600", "https://music.163.com/song?id=11", null), first);
        assertEquals("晚风 - 甲/乙", first.name());
        assertEquals(Bar.VIP, found.get(1).bar());
        assertEquals(Bar.GONE, found.get(2).bar());
        assertEquals(Bar.PAID, found.get(3).bar());
    }

    @Test
    public void neteaseLists() throws Exception {
        site.reply("/api/v6/playlist/detail", "{\"code\":200,\"playlist\":{\"name\":\"黄昏歌单\",\"trackIds\":[{\"id\":11},{\"id\":12}]}}")
                .reply("/api/v3/song/detail", "{\"code\":200,\"songs\":[" + song(11, "") + "," + song(12, "") + "],\"privileges\":[{\"id\":12,\"st\":0,\"pl\":0,\"fee\":1},{\"id\":11,\"st\":0,\"pl\":128000,\"fee\":0}]}")
                .reply("/api/v1/album/5", "{\"code\":200,\"album\":{\"name\":\"海边\"},\"songs\":[" + song(11, "") + "]}");
        var list = netease.open(OnlineLink.of("https://music.163.com/playlist?id=99"));
        assertEquals("黄昏歌单", list.title());
        assertEquals("权限表和歌的次序可以不同", "[null, VIP]", list.songs().stream().map(OnlineSong::bar).toList().toString());
        assertEquals("海边", netease.open(OnlineLink.of("https://music.163.com/album?id=5")).title());
        assertEquals("单曲不要标题", "", netease.open(OnlineLink.of("https://music.163.com/song?id=11")).title());
    }

    @Test
    public void neteaseClosedList() {
        site.reply("/api/v6/playlist/detail", "{\"code\":401}");
        assertEquals("这份歌单没有公开", assertThrows(IOException.class, () -> netease.open(OnlineLink.of("https://music.163.com/playlist?id=99"))).getMessage());
    }

    private OnlineSong at(Site s, String id) { return new OnlineSong(s, id, "晚风", "甲", "", 200_000, "", "", null); }

    @Test
    public void neteaseAudioAndLyrics() throws Exception {
        site.jump("url?id=11.mp3", "http://m801.music.126.net/x.mp3").jump("url?id=12.mp3", "http://music.163.com/404")
                .reply("/api/song/lyric", "{\"code\":200,\"lrc\":{\"lyric\":\"[00:01.00]普通的一句\\n\"},\"tlyric\":{\"lyric\":\"[00:01.00]a plain line\\n\"},\"yrc\":{\"lyric\":\"[1000,900](1000,400,0)逐(1400,500,0)字\\n\"}}");
        var take = netease.take(at(Site.NETEASE, "11"));
        assertEquals("http://m801.music.126.net/x.mp3", take.audio().getFirst());
        var lyrics = Lyrics.parse(take.lyrics());
        assertTrue("有逐字的用逐字", lyrics.worded());
        assertEquals("a plain line", lyrics.lines().getFirst().translation());
        assertEquals("没有公开音频就到此为止", Bar.GONE, assertThrows(Barred.class, () -> netease.take(at(Site.NETEASE, "12"))).bar);
        assertEquals(Bar.VIP, assertThrows(Barred.class, () -> netease.take(at(Site.NETEASE, "12").barred(Bar.VIP))).bar);
        assertNull("纯音乐没有歌词", NetEase.lyrics("", "[00:00.00]作曲 : 甲\n[00:05.00]纯音乐，请欣赏\n", ""));
        assertNull(NetEase.lyrics("", "没有时间的一段字", ""));
    }

    @Test
    public void qqMusic() throws Exception {
        String track = "{\"mid\":\"001abcdefghijk\",\"name\":\"晚风\",\"singer\":[{\"name\":\"甲\"}],\"album\":{\"name\":\"海边\",\"mid\":\"00Album\"},\"interval\":200,\"pay\":{\"pay_play\":1}}";
        site.reply("DoSearchForQQMusicDesktop", "{\"r\":{\"code\":0,\"data\":{\"body\":{\"song\":{\"list\":[" + track + "]}}}}}")
                .reply("get_song_detail_yqq", "{\"r\":{\"code\":0,\"data\":{\"track_info\":" + track.replace("\"pay_play\":1", "\"pay_play\":0") + "}}}")
                .reply("\"free\"", "{\"r\":{\"code\":0,\"data\":{\"sip\":[\"http://a.example/\",\"http://b.example/\"],\"midurlinfo\":[{\"purl\":\"C400x.m4a?vkey=1\"}]}}}")
                .reply("CgiGetVkey", "{\"r\":{\"code\":0,\"data\":{\"sip\":[\"http://a.example/\"],\"midurlinfo\":[{\"purl\":\"\"}]}}}")
                .reply("/lyric/", "{\"lyric\":\"[00:01.00]it&apos;s late&#10;\",\"trans\":\"[00:01.00]夜深了\"}");
        var found = qq.search("晚风").getFirst();
        assertEquals(Bar.VIP, found.bar());
        assertEquals(200_000, found.durationMs());
        assertTrue(found.cover().endsWith("00Album.jpg"));
        assertNull(qq.open(OnlineLink.of("https://y.qq.com/n/ryqq/songDetail/001abcdefghijk")).songs().getFirst().bar());
        var take = qq.take(at(Site.QQ, "free"));
        assertEquals("[http://a.example/C400x.m4a?vkey=1, http://b.example/C400x.m4a?vkey=1]", take.audio().toString());
        assertEquals("it's late", Lyrics.parse(take.lyrics()).lines().getFirst().text());
        assertEquals("夜深了", Lyrics.parse(take.lyrics()).lines().getFirst().translation());
        assertEquals(Bar.VIP, assertThrows(Barred.class, () -> qq.take(at(Site.QQ, "vip"))).bar);
    }

    @Test
    public void bilibili() throws Exception {
        String head = "{\"code\":0,\"data\":{\"bvid\":\"BV1xx411c7mD\",\"title\":\"合集\",\"pic\":\"http://i0.hdslb.com/a.jpg\",\"owner\":{\"name\":\"某人\"},\"pages\":[";
        site.reply("bvid=BV1xx411c7mD&cid=7", "{\"code\":0,\"data\":{\"dash\":{\"audio\":[{\"codecs\":\"mp4a.40.5\",\"bandwidth\":900,\"baseUrl\":\"https://he\"},{\"codecs\":\"mp4a.40.2\",\"bandwidth\":100,\"baseUrl\":\"https://low\"},"
                        + "{\"codecs\":\"mp4a.40.2\",\"bandwidth\":200,\"baseUrl\":\"https://best\",\"backupUrl\":[\"https://backup\"]}]}}}")
                .reply("view?bvid=BV1xx411c7mD", head + "{\"cid\":7,\"page\":1,\"part\":\"第一首\",\"duration\":200},{\"cid\":8,\"page\":2,\"part\":\"第二首\",\"duration\":100}]}}")
                .reply("view?aid=170001", head + "{\"cid\":7,\"page\":1,\"part\":\"x\",\"duration\":200}]}}")
                .reply("view?bvid=BV1xx411c7mE", "{\"code\":-404,\"message\":\"啥都木有\"}");
        var page = bili.open(OnlineLink.of("BV1xx411c7mD"));
        assertEquals("合集", page.title());
        assertEquals("[第一首, 第二首]", page.songs().stream().map(OnlineSong::title).toList().toString());
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD?p=2", page.songs().get(1).link());
        assertEquals("链接写明了第几个就只要那一个", "第二首", bili.open(OnlineLink.of("https://www.bilibili.com/video/BV1xx411c7mD?p=2")).songs().getFirst().title());
        assertEquals("只有一个时用视频标题", "合集", bili.open(OnlineLink.of("av170001")).songs().getFirst().title());
        assertEquals("[https://backup, https://best]", bili.take(page.songs().getFirst()).audio().toString());
        assertTrue(assertThrows(IOException.class, () -> bili.open(OnlineLink.of("BV1xx411c7mE"))).getMessage().contains("没有这个视频"));
    }
}
