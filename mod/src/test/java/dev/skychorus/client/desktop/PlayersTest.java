package dev.skychorus.client.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import java.util.List;
import org.junit.Test;

public class PlayersTest {
    static { Fixtures.speak("zh_cn"); }

    private static MediaState state(String app, boolean current, boolean playing) { return new MediaState(app, current, playing, "晚风", "甲", "", 0, 0, 0, 1); }
    private static String pick(String chosen, String before, MediaState... all) {
        MediaState s = Players.pick(List.of(all), chosen, before);
        return s == null ? null : s.app();
    }

    @Test
    public void namesPeopleKnow() {
        assertEquals("网易云音乐", Players.name("cloudmusic.exe"));
        assertEquals("QQ 音乐", Players.name("QQMusic.exe"));
        assertEquals("汽水音乐", Players.name("com.luna.sodamusic"));
        assertEquals("Spotify", Players.name("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify"));
        assertEquals("Apple Music", Players.name("AppleInc.AppleMusicWin_nzyj5cx40ttqa!App"));
        assertEquals("Edge 浏览器", Players.name("MSEdge"));
        assertEquals("Firefox 浏览器", Players.name("308046B0AF4A39CB"));
        assertEquals("SomePlayer", Players.name("C:\\Tools\\SomePlayer.exe"));
        assertEquals("Vendor.Player", Players.name("Vendor.Player_abcdefghjkmnp!App"));
        assertEquals("播放器", Players.name(""));
        assertTrue(Players.browser("chrome.exe"));
        assertFalse(Players.browser("cloudmusic.exe"));
    }

    @Test
    public void theOneThatPlaysMusicWins() {
        assertEquals("正在放的优先于系统认为的", "cloudmusic.exe", pick("", null, state("Chrome", true, false), state("cloudmusic.exe", false, true)));
        assertEquals("都在放时听歌的软件优先于浏览器", "cloudmusic.exe", pick("", null, state("Chrome", true, true), state("cloudmusic.exe", false, true)));
        assertEquals("听歌的软件停着，浏览器在放", "Chrome", pick("", null, state("Chrome", false, true), state("cloudmusic.exe", true, false)));
        assertEquals("差不多时不换", "Spotify.exe", pick("", "Spotify.exe", state("cloudmusic.exe", true, true), state("Spotify.exe", false, true)));
        assertEquals("玩家指定过就只跟它", "Chrome", pick("chrome", null, state("cloudmusic.exe", true, true), state("Chrome", false, false)));
        assertNull("指定的没有开着，也不去跟别的", pick("spotify.exe", null, state("cloudmusic.exe", true, true)));
        assertNull(pick("", null));
        assertNull("没有歌名的不算", pick("", null, new MediaState("x", true, true, "", "", "", 0, 0, 0, 1)));
    }

    @Test
    public void appleMusicPutsTheAlbumInTheSinger() {
        String apple = "AppleInc.AppleMusicWin_nzyj5cx40ttqa!App";
        MediaState s = Players.tidy(new MediaState(apple, true, true, "晚风", "甲 — 傍晚的歌 - Single", "", 1, 2, 3, 1));
        assertEquals("甲", s.artist());
        assertEquals("傍晚的歌", s.album());
        assertEquals("自己写了专辑的不改", "黄昏", Players.tidy(new MediaState(apple, true, true, "晚风", "甲 — 黄昏", "黄昏", 1, 2, 3, 1)).album());
        assertEquals("没有专辑的照旧", "甲", Players.tidy(new MediaState(apple, true, true, "晚风", "甲", "", 1, 2, 3, 1)).artist());
        assertEquals("别的播放器不动", "甲 — 乙", Players.tidy(new MediaState("Spotify.exe", true, true, "晚风", "甲 — 乙", "", 1, 2, 3, 1)).artist());
    }

    @Test
    public void offsetsAreKeptPerPlayer() {
        String all = Offsets.with("", "CloudMusic.exe", 200);
        all = Offsets.with(all, "spotify.exe", -100);
        assertEquals("cloudmusic.exe=200;spotify.exe=-100", all);
        assertEquals(200, Offsets.get(all, "cloudmusic.exe"));
        assertEquals(0, Offsets.get(all, "chrome"));
        assertEquals("调回零就不记了", "spotify.exe=-100", Offsets.with(all, "cloudmusic.exe", 0));
        assertEquals("手改坏的那一段跳过", 5, Offsets.get("乱写;a=b;=3;x=5", "x"));
        assertEquals(Offsets.MOST, Offsets.get("x=99999999", "x"));
        for (int i = 0; i < 100; i++) all = Offsets.with(all, "player" + i + ".exe", i + 1);
        assertTrue("不会长到存不下", all.length() <= 500);
        assertEquals(100, Offsets.get(all, "player99.exe"));
    }
}
