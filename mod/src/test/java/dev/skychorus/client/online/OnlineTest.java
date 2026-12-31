package dev.skychorus.client.online;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 从找到歌、取来、放进缓存，到存进收件箱。全部在本机上走一遍。 */
public class OnlineTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0};
    private final LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final String[] said = new String[1];
    private final Song[] got = new Song[1];
    private Path game, inbox;
    private FakeSite site;
    private OnlineCache cache;
    private Online online;

    @Before
    public void open() throws IOException {
        site = new FakeSite();
        game = folder.getRoot().toPath();
        inbox = game.resolve("skychorus/client/inbox");
        cache = new OnlineCache(game);
        var web = new Web(a -> true);
        online = new Online(cache, new Config(game), web, main::add, Map.of(Site.NETEASE, new NetEase(web, site.at("")), Site.BILIBILI, new Bilibili(web, site.at(""))));
        site.jump("url?id=11.mp3", site.at("/audio/11")).jump("url?id=12.mp3", "http://music.163.com/404").jump("url?id=13.mp3", site.at("/audio/short"))
                .reply("/audio/11", Fixtures.wav(70, 1)).reply("/audio/short", Fixtures.wav(30, 2)).reply("/cover", PNG)
                .reply("/api/song/lyric", "{\"code\":200,\"lrc\":{\"lyric\":\"[00:01.00]风停在操场尽头\\n\"}}").reply("/page.mp3", "<!DOCTYPE html><html>").slow("/slow.wav", Fixtures.wav(9, 3), 20_000);
    }

    @After public void close() { site.close(); }

    private OnlineSong song(String id, Bar bar) { return new OnlineSong(Site.NETEASE, id, "晚风/海边?", "甲/乙", "黄昏", 70_000, site.at("/cover"), "https://music.163.com/song?id=" + id, bar); }

    private OnlineSong direct(String path) { return new OnlineSong(Site.DIRECT, "", "直链", "", "", 0, "", site.at(path), null); }

    private void fetch(OnlineSong song) throws InterruptedException {
        said[0] = null;
        got[0] = null;
        online.fetch(song, s -> got[0] = s, r -> said[0] = r);
        main.poll(20, TimeUnit.SECONDS).run();
    }

    private List<String> files(Path in) throws IOException {
        if (!Files.exists(in)) return List.of();
        try (var all = Files.walk(in)) {
            return all.filter(Files::isRegularFile).map(f -> in.relativize(f).toString().replace('\\', '/')).sorted().toList();
        }
    }

    @Test
    public void fetchedOnceAndKeptApart() throws Exception {
        fetch(song("11", null));
        assertNull(said[0], said[0]);
        assertEquals("[netease/11/about.json, netease/11/audio.wav, netease/11/cover.png, netease/11/lyrics.lrc, sources.json]", files(cache.root()).toString());
        assertFalse("不碰收件箱", Files.exists(inbox));
        assertEquals("晚风/海边? - 甲/乙", got[0].stem());
        assertNotNull(got[0].cover());
        assertTrue(cache.holds(got[0]));
        assertEquals("https://music.163.com/song?id=11", cache.source(Sha256.of(got[0].audio())));
        assertEquals("", cache.source("ab".repeat(32)));
        int before = site.asked.size();
        fetch(song("11", null));
        assertEquals("第二次不再联网", before, site.asked.size());
        assertNotNull(got[0]);
        assertNull(online.busy());
    }

    @Test
    public void savedOnlyWhenAsked() throws Exception {
        fetch(song("11", null));
        assertEquals("文件名里不能用的字换掉", "晚风、海边？ - 甲、乙.wav", cache.save(got[0], inbox));
        assertEquals("[晚风、海边？ - 甲、乙.lrc, 晚风、海边？ - 甲、乙.png, 晚风、海边？ - 甲、乙.wav]", files(inbox).toString());
        assertNull("存过的不再存一份", cache.save(got[0], inbox));
        assertEquals("存出去以后也认得来源", "https://music.163.com/song?id=11", cache.source(Sha256.of(inbox.resolve("晚风、海边？ - 甲、乙.wav"))));
        // 收件箱里已经有别的同名歌时，不覆盖，也不和它的歌词配错。
        Files.write(inbox.resolve("晚风、海边？ - 甲、乙.wav"), Fixtures.wav(1, 9));
        assertEquals("晚风、海边？ - 甲、乙 (2).wav", cache.save(got[0], inbox));
        assertEquals(6, files(inbox).size());
    }

    @Test
    public void whatCannotBePlayedIsExplained() throws Exception {
        fetch(song("12", Bar.VIP));
        assertTrue(said[0], said[0].contains("会员歌曲") && said[0].contains("跟随电脑播放器"));
        assertTrue("已经知道放不了，就不去试", site.asked.isEmpty());
        fetch(song("12", null));
        assertTrue(said[0], said[0].contains("没有版权"));
        fetch(song("13", null));
        assertTrue(said[0], said[0].contains("试听片段"));
        fetch(direct("/page.mp3"));
        assertTrue(said[0], said[0].contains("不是音频"));
        fetch(direct("/nothing.mp3"));
        assertTrue(said[0], said[0].contains("没有东西"));
        assertEquals("失败的一样都不留", List.of(), files(cache.root()));
        try (var left = Files.walk(cache.root())) {
            assertFalse("空的格子也清掉", left.anyMatch(p -> p.getParent().getFileName().toString().equals("netease")));
        }
    }

    @Test
    public void clickingAnotherDropsTheFirst() throws Exception {
        online.fetch(direct("/slow.wav"), s -> said[0] = "不该来", r -> said[0] = "也不该说");
        for (int i = 0; i < 1_000 && online.progress() == null; i++) Thread.sleep(10);
        assertNotNull(online.progress());
        online.fetch(song("11", null), s -> got[0] = s, r -> said[0] = r);
        for (int i = 0; i < 2; i++) main.poll(20, TimeUnit.SECONDS).run();
        assertNull(said[0], said[0]);
        assertNotNull(got[0]);
        assertFalse(files(cache.root()).toString().contains("tmp"));
    }

    @Test
    public void discsGetTheirCoverFromThePlatform() throws Exception {
        site.reply("/api/v3/song/detail", "{\"code\":200,\"songs\":[{\"id\":11,\"name\":\"晚风\",\"ar\":[{\"name\":\"甲\"}],\"al\":{\"name\":\"黄昏\",\"picUrl\":\"" + site.at("/cover") + "\"},\"dt\":70000}]}");
        fetch(new OnlineSong(Site.NETEASE, "11", "唱片上的名字", "", "", 0, "", "https://music.163.com/song?id=11", null));
        assertNull(said[0], said[0]);
        assertEquals("晚风 - 甲", got[0].stem());
    }

    @Test
    public void theLeastPlayedGoFirst() throws Exception {
        fetch(song("11", null));
        fetch(direct("/audio/11"));
        Path old = cache.root().resolve("netease/11/about.json");
        cache.trim(0);
        assertTrue("刚放过的先留着", Files.exists(old));
        Files.setLastModifiedTime(old, FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
        cache.trim(600_000);
        assertFalse(Files.exists(old.getParent()));
        assertEquals("[about.json, audio.wav]", files(cache.root().resolve("direct")).stream().map(f -> f.replaceFirst(".*/", "")).toList().toString());
    }

    @Test
    public void linksAndWordsGoTheirOwnWay() throws Exception {
        site.reply("/api/cloudsearch", "{\"code\":200,\"result\":{\"songs\":[]}}").jump("/short", "https://example.org/a.mp3");
        String[] seen = new String[1];
        online.find("晚风", Site.NETEASE, p -> seen[0] = "找到 " + p.songs().size(), r -> seen[0] = r);
        main.poll(20, TimeUnit.SECONDS).run();
        assertEquals("找到 0", seen[0]);
        online.find(site.at("/a/晚风.mp3").replace("127.0.0.1", "songs.example"), Site.NETEASE, p -> seen[0] = p.songs().getFirst().title(), r -> seen[0] = r);
        main.poll(20, TimeUnit.SECONDS).run();
        assertEquals("晚风", seen[0]);
        online.find("https://example.org/page", Site.NETEASE, p -> seen[0] = "?", r -> seen[0] = r);
        main.poll(20, TimeUnit.SECONDS).run();
        assertTrue(seen[0], seen[0].contains("看不出"));
        // 后一次让前一次作废。
        online.find("一", Site.NETEASE, p -> seen[0] = "旧", r -> seen[0] = "旧");
        online.find("二", Site.NETEASE, p -> seen[0] = "新", r -> seen[0] = r);
        for (int i = 0; i < 2; i++) main.poll(20, TimeUnit.SECONDS).run();
        assertEquals("新", seen[0]);
    }

    @Test
    public void idsCannotEscapeTheCache() {
        for (String bad : List.of("../../x", "a\\b", "", "x".repeat(65))) {
            org.junit.Assert.assertThrows(bad, IllegalArgumentException.class, () -> cache.home(song(bad, null)));
        }
    }
}
