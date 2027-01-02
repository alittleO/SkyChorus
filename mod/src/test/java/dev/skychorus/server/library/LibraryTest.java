package dev.skychorus.server.library;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.server.library.Library.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LibraryTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private ServerFolder folder;
    private Library library;
    private ServerInbox inbox;

    @Before
    public void open() throws IOException {
        folder = ServerFolder.of(temporary.getRoot().toPath(), null);
        folder.create();
        library = new Library(folder);
        inbox = new ServerInbox(folder);
    }

    private Song drop(String stem, int seed, String words) throws IOException {
        Fixtures.put(folder.inbox(), stem + ".wav", Fixtures.wav(5, seed));
        if (words != null) Fixtures.put(folder.inbox(), stem + ".lrc", words);
        return inbox.get(stem + ".wav");
    }

    private Library.Outcome publish(Song song) throws IOException { return library.publish(song, "", "", "", "inbox"); }

    private static long count(Path home) throws IOException {
        try (var files = Files.list(home)) {
            return files.count();
        }
    }

    @Test
    public void theSameRecordingIsStoredOnce() throws IOException {
        var first = publish(drop("操场", 1, Fixtures.WORDS));
        assertEquals(Kind.NEW, first.kind());
        assertEquals("操场", first.track().title());
        assertEquals(5_000, first.track().durationMs());
        var renamed = publish(drop("换个名字", 1, null));
        assertEquals("换了文件名也认得", Kind.SAME, renamed.kind());
        assertEquals(first.track().id(), renamed.track().id());
        var other = publish(drop("另一首", 2, Fixtures.WORDS));
        assertEquals(2, library.tracks().size());
        assertEquals(2, count(folder.recordings()));
        assertEquals("两首歌的歌词一样，也只存一份", 1, count(folder.texts()));
        assertNotEquals(first.track().id(), other.track().id());
        Path stored = library.find(first.track().audio().hash());
        assertEquals("文件名就是摘要", Sha256.of(stored) + ".wav", stored.getFileName().toString());
        assertTrue("原件留在收件箱", Files.exists(folder.inbox().resolve("操场.wav")));
    }

    @Test
    public void aBroadcastKeepsTheEditionItStartedWith() throws IOException {
        SongRef aired = publish(drop("操场", 1, Fixtures.WORDS)).track().ref();
        assertTrue(aired.sane());
        var next = publish(drop("操场", 1, Fixtures.WORDS + "[00:04.00]新加的一句\n"));
        assertEquals("录音不变，只添一版歌词", Kind.WORDS, next.kind());
        assertEquals(2, next.track().current().number());
        assertEquals(aired.hash(), next.track().ref().hash());
        assertNotEquals(aired.sheet().lyrics(), next.track().ref().sheet().lyrics());
        assertEquals("旧的一版还取得到", Fixtures.WORDS, Files.readString(library.find(aired.sheet().lyrics().hash())));

        Fixtures.put(folder.inbox(), "操场.zh.lrc", "[00:01.00]translation\n");
        Files.delete(folder.inbox().resolve("操场.lrc"));
        var translated = publish(inbox.get("操场.wav"));
        assertEquals("这次没带歌词，沿用上一版", next.track().ref().sheet().lyrics(), translated.track().ref().sheet().lyrics());
        assertTrue(translated.track().ref().sheet().translation().present());
    }

    @Test
    public void everythingIsReadBackAfterARestart() throws IOException {
        Track track = publish(drop("操场", 1, Fixtures.WORDS)).track();
        publish(drop("操场", 1, "[00:02.00]第二版\n"));
        var lists = new Playlists(folder);
        lists.add("放学后", track.id());
        Fixtures.put(folder.tracks(), "坏掉的.json", "{");
        var again = new Library(folder);
        again.load();
        assertEquals("坏了一个不影响别的", library.tracks(), again.tracks());
        assertNotNull(again.find(track.audio().hash()));
        var listsAgain = new Playlists(folder);
        listsAgain.load();
        assertEquals(List.of(track.id()), listsAgain.tracks("放学后"));
        assertThrows(IOException.class, () -> lists.add("../别处", track.id()));
        listsAgain.forget(track.id());
        assertTrue("空了的歌单一起消失", listsAgain.all().isEmpty());
        assertEquals(0, count(folder.playlists()));
    }

    @Test
    public void retiringOnlyReleasesWhatNobodyElseUses() throws IOException {
        Track first = publish(drop("操场", 1, Fixtures.WORDS)).track(), second = publish(drop("另一首", 2, Fixtures.WORDS)).track();
        List<String> gone = library.retire(first.id());
        assertEquals("歌词还有别的曲目在用", List.of(first.audio().hash()), gone);
        assertNull(library.find(first.audio().hash()));
        assertNull(library.track(first.id()));
        assertNotNull(library.find(second.current().sheet().lyrics().hash()));
        assertEquals("以后进服的人也会收到清理名单", gone, library.gone());
        assertThrows(IOException.class, () -> library.retire(first.id()));
        assertEquals("重新发布算一首新的", Kind.NEW, publish(drop("操场", 1, Fixtures.WORDS)).kind());
        assertTrue(library.gone().isEmpty());
    }

    @Test
    public void theInboxShowsOnlyWhatChanged() throws IOException {
        Song song = drop("操场", 1, Fixtures.WORDS);
        assertEquals(1, inbox.waiting().size());
        publish(song);
        inbox.published(song);
        assertTrue(inbox.waiting().isEmpty());
        Fixtures.put(folder.inbox(), "操场.zh.lrc", "[00:01.00]translation\n");
        assertEquals("添了译文，又该看一眼", 1, inbox.waiting().size());
        assertThrows(IOException.class, () -> inbox.get("../library/recordings/x.wav"));
    }

    @Test
    public void nothingBrokenGetsIn() throws IOException {
        Fixtures.put(folder.inbox(), "假的.ogg", "这不是录音");
        assertThrows(IOException.class, () -> publish(inbox.get("假的.ogg")));
        Song song = drop("操场", 1, "没有时间的句子");
        assertThrows(IOException.class, () -> publish(song));
        Fixtures.put(folder.inbox(), "操场.lrc", Fixtures.WORDS);
        Fixtures.put(folder.inbox(), "操场.jpg", "不是图片");
        assertThrows(IOException.class, () -> publish(inbox.get("操场.wav")));
        assertTrue(library.tracks().isEmpty());
        try (var files = Files.walk(folder.root())) {
            assertFalse("失败了也不留临时文件", files.anyMatch(f -> f.toString().endsWith(".tmp")));
        }
    }

    @Test
    public void onlineSongsNeedAnAllowedSource() throws IOException {
        var config = ServerConfig.DEFAULT;
        config.admit("");
        String said = assertThrows("默认什么都不收", IOException.class, () -> config.admit("https://music.163.com/song?id=1")).getMessage();
        assertTrue(said, said.contains("/skystation source add music.163.com"));
        var open = config.source("music.163.com", true);
        open.admit("https://music.163.com/song?id=1");
        for (String bad : List.of("https://music.163.com.evil.example/x.mp3", "https://evil.example/music.163.com", "file:///etc/passwd", "随便写的")) assertThrows(bad, IOException.class, () -> open.admit(bad));
        assertThrows(IOException.class, () -> open.source("music.163.com", false).admit("https://music.163.com/song?id=1"));
        assertEquals("加两遍也只有一项", 1, open.source("music.163.com", true).sources().size());
    }

    @Test
    public void settingsSurviveAndStayInBounds() throws IOException {
        var config = new ServerConfig("", ServerConfig.Quota.DEFAULT, ServerConfig.Speed.DEFAULT, "https://songs.example/skychorus", true, java.util.Map.of(), java.util.Map.of(), List.of("https://Music.163.com/x", "不是域名", "bilibili.com"));
        var who = java.util.UUID.randomUUID();
        config.manager(who, "台长").save(folder);
        var back = ServerConfig.load(folder);
        assertEquals("编号固定下来，客户端的缓存才认得", config.id(), back.id());
        assertEquals("https://songs.example/skychorus/", back.mirror());
        assertEquals("台长", back.managers().get(who));
        assertTrue(back.manager(who, null).managers().isEmpty());
        assertEquals("手写的名单理一遍，认不出的去掉", List.of("bilibili.com", "music.163.com"), back.sources());
        assertEquals("改别的设置时名单还在", back.sources(), back.open(false).contributor(who, "甲").sources());
        for (String bad : List.of("ftp://a/b", "file:///c:/x", "https://user:pw@a/b", "https://a/b?token=1", "随便写的", "javascript:alert(1)")) assertEquals(bad, "", ServerConfig.address(bad));
        Files.writeString(folder.config(), "{\"quota\": {\"song_mib\": 99999, \"minutes\": -3}}");
        assertEquals(512, ServerConfig.load(folder).quota().songMiB());
        assertEquals(1, ServerConfig.load(folder).quota().minutes());
        Files.writeString(folder.config(), "手改坏了");
        assertEquals("默认 512 MiB", 512, ServerConfig.load(folder).quota().songMiB());
        assertEquals("读不懂时不去覆盖", "手改坏了", Files.readString(folder.config()));
    }

    @Test
    public void theSongLimitCanBeChanged() throws IOException {
        // 文件里只有和默认不同的数。没写的跟着新默认走，写了的是服主自己的设置，不去动它。
        Files.createDirectories(folder.config().getParent());
        Files.writeString(folder.config(), "{\"quota\": {\"song_mib\": 25, \"minutes\": 7, \"total_mib\": 300}, \"open_submissions\": true}");
        var old = ServerConfig.load(folder);
        assertEquals(25, old.quota().songMiB());
        old.limit(200).save(folder);
        var next = ServerConfig.load(folder);
        assertEquals("只改这一项", new ServerConfig.Quota(200, 7, 256, 4, 5, 300), next.quota());
        assertEquals(old.id(), next.id());
        assertTrue(next.open());
        assertEquals("太大收到 512", 512, next.limit(99_999).quota().songMiB());
        assertEquals("太小收到 1", 1, next.limit(-5).quota().songMiB());
        assertEquals(200, next.quota().limits().songMiB());
    }
}
