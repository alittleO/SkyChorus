package dev.skychorus.client.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.skychorus.Fixtures;
import dev.skychorus.client.compat.NetMusicDiscs.Disc;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.online.OnlineLink.Site;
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
        assertFalse(NetMusicDiscs.present());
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
}
