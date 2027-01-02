package dev.skychorus.client.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.skychorus.Fixtures;
import dev.skychorus.client.compat.NetMusicDiscs.Disc;
import dev.skychorus.client.online.OnlineCache;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.protocol.Payloads.Burn;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class NetMusicDiscsTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static Disc disc(String json) { return NetMusicDiscs.read(JsonParser.parseString(json), false); }

    @Test
    public void nothingHappensWithoutNetMusic() {
        assertFalse(NetMusic.present());
        assertTrue(NetMusicDiscs.carried(null).isEmpty());
    }

    @Test
    public void discsPointToTheirSongs() {
        Disc d = disc("{\"url\":\"https://music.163.com/song/media/outer/url?id=1234567.mp3\",\"name\":\"晚风\",\"time_second\":200,\"trans_name\":\"\",\"vip\":false,\"readOnly\":true,\"artists\":[\"甲\",\"乙\"]}");
        assertEquals(Site.NETEASE, d.song().site());
        assertEquals("1234567", d.song().id());
        assertEquals("晚风 - 甲、乙", d.song().name());
        assertEquals(200_000, d.song().durationMs());
        assertNull("平台的歌不用再问一遍", d.host());
        assertEquals(Bar.VIP, disc("{\"url\":\"https://music.163.com/song/media/outer/url?id=1234567.mp3\",\"name\":\"x\",\"vip\":true}").song().bar());

        Disc other = disc("{\"url\":\"https://songs.example/play?token=1\",\"name\":\"别人刻的\",\"time_second\":60}");
        assertEquals("陌生网站要先说清楚", "songs.example", other.host());
        assertEquals(Site.DIRECT, other.song().site());
        Disc file = disc("{\"url\":\"file:///C:/Users/x/a.mp3\",\"name\":\"本地刻的\",\"time_second\":60}");
        assertTrue(file.refuse(), file.refuse().contains("自己电脑"));
        for (String bad : List.of("{}", "[]", "3", "{\"url\":\"\",\"name\":\"x\"}", "{\"url\":\"https://a.example/x.mp3\"}", "{\"url\":{\"a\":1},\"name\":\"x\"}", "{\"url\":\"u\",\"name\":\"x\",\"artists\":5}")) assertNull(bad, disc(bad));
    }

    @Test
    public void itsOwnListIsReadable() throws IOException {
        Path file = folder.getRoot().toPath().resolve("music.json");
        assertTrue("没有歌单也不出错", NetMusicDiscs.list(file).isEmpty());
        Files.writeString(file, "[{\"url\":\"https://music.163.com/song/media/outer/url?id=11111.mp3\",\"name\":\"一\",\"time_second\":10,\"trans_name\":null,\"vip\":false,\"read_only\":false,\"artists\":[]},null,{\"name\":\"没有网址\"}]");
        assertEquals(1, NetMusicDiscs.list(file).size());
        assertTrue(NetMusicDiscs.list(file).getFirst().listed());
        Files.writeString(file, "写坏了");
        assertThrows(IOException.class, () -> NetMusicDiscs.list(file));
        assertTrue(NetMusicDiscs.listed(folder.getRoot().toPath()).isEmpty());
    }

    // ---- 刻录

    private Path cached(String where, String about, String type) throws IOException {
        Path home = Files.createDirectories(folder.getRoot().toPath().resolve("skychorus/client/cache/online").resolve(where));
        Files.writeString(home.resolve("about.json"), about);
        return Files.write(home.resolve("audio." + type), Fixtures.wav(1, where.length()));
    }

    private static Song song(String stem, Path audio) { return new Song(stem, audio, null, null, null, null); }

    private String refused(Song song) {
        return assertThrows(IOException.class, () -> NetMusicDiscs.inscribe(song, new OnlineCache(folder.getRoot().toPath()), 1_000)).getMessage();
    }

    @Test
    public void onlineSongsCanBeBurned() throws IOException {
        var cache = new OnlineCache(folder.getRoot().toPath());
        Path audio = cached("netease/123456", "{\"site\":\"netease\",\"id\":\"123456\",\"title\":\"晚风\",\"artist\":\"甲/乙\",\"album\":\"黄昏\",\"link\":\"https://music.163.com/song?id=123456\",\"hash\":\"\",\"audio\":\"audio.mp3\"}", "mp3");
        Burn burn = NetMusicDiscs.inscribe(song("晚风 - 甲、乙", audio), cache, 200_400);
        assertEquals(new Burn("https://music.163.com/song/media/outer/url?id=123456.mp3", "晚风", List.of("甲", "乙"), 201), burn);
        // 刻出来的再读回去，还是同一首。
        Disc back = disc("{\"url\":\"" + burn.url() + "\",\"name\":\"" + burn.name() + "\",\"time_second\":201,\"artists\":[\"甲\",\"乙\"]}");
        assertEquals("123456", back.song().id());

        audio = cached("direct/abc", "{\"site\":\"direct\",\"id\":\"\",\"title\":\"直链\",\"artist\":\"\",\"album\":\"\",\"link\":\"https://songs.example/play?token=1\",\"hash\":\"\",\"audio\":\"audio.flac\"}", "flac");
        assertEquals(new Burn("https://songs.example/play?token=1", "直链", List.of(), 1), NetMusicDiscs.inscribe(song("直链", audio), cache, 0));
    }

    @Test
    public void keptSongsRememberWhereTheyCameFrom() throws IOException {
        var cache = new OnlineCache(folder.getRoot().toPath());
        Path audio = Files.write(folder.getRoot().toPath().resolve("晚风 - 甲.wav"), Fixtures.wav(1, 7));
        Files.createDirectories(cache.root());
        Files.writeString(cache.root().resolve("sources.json"), "{\"" + Sha256.of(audio) + "\":\"https://music.163.com/song?id=123456\"}");
        assertEquals(new Burn("https://music.163.com/song/media/outer/url?id=123456.mp3", "晚风", List.of("甲"), 3), NetMusicDiscs.inscribe(song("晚风 - 甲", audio), cache, 3_000));
    }

    @Test
    public void whatOthersCannotFetchIsRefusedWithAReason() throws IOException {
        Path audio = Files.write(folder.getRoot().toPath().resolve("自己的.wav"), Fixtures.wav(1, 7));
        String why = refused(song("自己的", audio));
        assertTrue(why, why.contains("自己的") && why.contains("不是从网上取来的"));
        String about = "{\"site\":\"%s\",\"id\":\"x1\",\"title\":\"晚风\",\"artist\":\"甲\",\"album\":\"\",\"link\":\"%s\",\"hash\":\"\",\"audio\":\"audio.%s\"}";
        why = refused(song("晚风", cached("bilibili/x1", about.formatted("bilibili", "https://www.bilibili.com/video/BV1xx411c7mD", "m4a"), "m4a")));
        assertTrue(why, why.contains("失效"));
        why = refused(song("晚风", cached("direct/x1", about.formatted("direct", "https://songs.example/a.ogg", "ogg"), "ogg")));
        assertTrue(why, why.contains("OGG"));
        why = refused(song("晚风", cached("direct/x2", about.formatted("direct", "https://songs.example/" + "x".repeat(1_000) + ".mp3", "mp3"), "mp3")));
        assertTrue(why, why.contains("太长"));
    }
}
