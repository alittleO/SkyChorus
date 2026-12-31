package dev.skychorus.client.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.lyrics.LyricQuery;
import dev.skychorus.common.song.Tags;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InboxTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Path game, extra;
    private Inbox inbox;

    @Before
    public void open() throws IOException {
        game = folder.newFolder("game").toPath();
        extra = folder.newFolder("dev").toPath();
        inbox = new Inbox(game, extra.toString());
    }

    private static Path put(Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        return Files.writeString(dir.resolve(name), name);
    }

    @Test
    public void emptyInboxIsCreatedInTheRunDirectory() throws IOException {
        assertTrue(inbox.songs().isEmpty());
        assertTrue(Files.isDirectory(game.resolve("skychorus/client/inbox")));
        assertTrue("额外目录不存在时不去创建", new Inbox(game, folder.getRoot().toPath().resolve("none").toString()).songs().isEmpty());
        assertTrue(Files.notExists(folder.getRoot().toPath().resolve("none")));
    }

    /** 跟随电脑播放器时，收件箱里自己放的歌词要认得出来，哪怕只有歌词，哪怕播放器只放一分钟试听。 */
    @Test
    public void ownLyricsAreFoundForTheDesktopPlayer() throws IOException {
        Fixtures.put(inbox.home(), "晚风 - 甲.wav", Fixtures.wav(4, 1));
        put(inbox.home(), "晚风 - 甲.lrc");
        put(inbox.home(), "树影 - 乙.lrc");
        put(inbox.home(), "树影 - 乙.zh.lrc");
        put(inbox.home(), "没写歌手.lrc");
        assertEquals("晚风 - 甲.lrc", inbox.same(new LyricQuery("晚风", "甲", "", 4)).lyrics().getFileName().toString());
        assertNull("时长不同的是另一个版本", inbox.same(new LyricQuery("晚风", "甲", "", 200)));
        assertEquals("一分钟的试听照样认得", "晚风 - 甲.lrc", inbox.same(new LyricQuery("晚风", "甲", "专辑", 60)).lyrics().getFileName().toString());
        assertNull(inbox.same(new LyricQuery("晚风", "丙丁", "专辑", 60)));
        var words = inbox.same(new LyricQuery("树影", "乙", "专辑", 200));
        assertEquals("只放了歌词也算", "树影 - 乙.lrc", words.lyrics().getFileName().toString());
        assertEquals("树影 - 乙.zh.lrc", words.translation().getFileName().toString());
        assertNull(words.audio());
        assertNull("分不清是谁唱的就不用", inbox.same(new LyricQuery("没写歌手", "乙", "", 200)));
        assertEquals("只有歌词的不进歌单", 1, inbox.songs().size());
    }

    @Test
    public void sameNameFilesArePaired() throws IOException {
        put(inbox.home(), "放学以后.ogg");
        put(inbox.home(), "放学以后.LRC");
        put(inbox.home(), "放学以后.show.json");
        put(inbox.home(), "放学以后.zh.lrc");
        put(inbox.home(), "说明.txt");
        var song = inbox.find("放学以后");
        assertEquals("放学以后.ogg", song.file());
        assertEquals("放学以后.LRC", song.lyrics().getFileName().toString());
        assertEquals("放学以后.zh.lrc", song.translation().getFileName().toString());
        assertNull(song.cover());
        put(inbox.home(), "放学以后.ttml");
        put(inbox.home(), "放学以后.JPG");
        song = inbox.find("放学以后");
        assertEquals("逐字的 TTML 优先", "放学以后.ttml", song.lyrics().getFileName().toString());
        assertEquals("放学以后.JPG", song.cover().getFileName().toString());
        assertEquals("放学以后.show.json", song.show().getFileName().toString());
        assertEquals(1, inbox.songs().size());
        put(inbox.home(), "Night Flight.MP3");
        assertEquals("大小写和扩展名都可以随意", "Night Flight.MP3", inbox.find(" night flight ").file());
        assertNull(inbox.find("night flight.mp3").lyrics());
    }

    @Test
    public void twoRecordingsMustBeNamed() throws IOException {
        put(inbox.home(), "a.ogg");
        put(inbox.home(), "a.mp3");
        assertThrows(IllegalArgumentException.class, () -> inbox.find("a"));
        assertEquals("a.mp3", inbox.find("a.mp3").file());
        assertThrows(IllegalArgumentException.class, () -> inbox.find("b"));
    }

    @Test
    public void unsupportedRecordingsAreExplained() throws IOException {
        put(inbox.home(), "母带.dff");
        put(extra, "现场.WMA");
        assertTrue(inbox.songs().isEmpty());
        for (String s : new String[] {"母带", "母带.dff", "现场"}) {
            String message = assertThrows(IllegalArgumentException.class, () -> inbox.find(s)).getMessage();
            assertTrue(message, message.contains("格式还放不了"));
        }
        assertTrue(assertThrows(IllegalArgumentException.class, () -> inbox.find("没有")).getMessage().contains("没有“没有”"));
    }

    @Test
    public void runDirectoryWinsOverTheDevelopmentInbox() throws IOException {
        put(extra, "a.ogg");
        put(extra, "b.ogg");
        assertEquals(extra, inbox.find("a").audio().getParent());
        put(inbox.home(), "a.ogg");
        assertEquals(inbox.home(), inbox.find("a").audio().getParent());
        assertEquals(extra, inbox.find("b").audio().getParent());
    }

    @Test
    public void inputIsNeverUsedAsAPath() throws IOException {
        put(game, "secret.ogg");
        for (String s : new String[] {"../../../secret.ogg", "..\\..\\..\\secret", game.resolve("secret.ogg").toString()}) {
            assertThrows(s, IllegalArgumentException.class, () -> inbox.find(s));
        }
    }

    @Test
    public void brokenCompanionsDoNotStopTheMusic() throws IOException {
        // 静音帧拼成的 MP3，歌词正常，标记文件是坏的。
        byte[] frame = new byte[417];
        frame[0] = -1;
        frame[1] = (byte)0xFB;
        frame[2] = (byte)0x90;
        frame[3] = 0x40;
        byte[] audio = new byte[417 * 10];
        for (int i = 0; i < 10; i++) System.arraycopy(frame, 0, audio, i * 417, 417);
        Files.createDirectories(inbox.home());
        Files.write(inbox.home().resolve("歌.mp3"), audio);
        Files.write(inbox.home().resolve("别的.mp3"), audio);
        Files.writeString(inbox.home().resolve("别的.lrc"), "没有时间的歌词");
        assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", inbox.home().resolve("别的.png").toFile()));
        Files.writeString(inbox.home().resolve("歌.jpg"), "不是图片");
        Track plain = Inbox.load(inbox.find("别的"), null);
        assertEquals(java.util.List.of("歌词文件里没有可以显示的句子"), plain.notes());
        assertTrue("封面留给界面显示", plain.cover() != null && plain.cover().at(24).length == 24 * 24);
        plain.discard();
        Files.writeString(inbox.home().resolve("歌.lrc"), "[00:00.10]晚风");
        Files.writeString(inbox.home().resolve("歌.show.json"), "{坏的");
        Track track = Inbox.load(inbox.find("歌"), null);
        assertEquals("晚风", track.lyrics().lines().get(0).text());
        assertTrue(track.show().events().isEmpty());
        assertEquals(1, track.notes().size());
        assertTrue("坏图片当作没有封面", track.cover() == null && track.palette() == null);
        assertEquals(261, track.durationMs());
        track.discard();
    }

    @Test
    public void lyricsAreTakenFromTheBestPlace() throws IOException {
        var store = new dev.skychorus.client.lyrics.LyricStore(game);
        Path audio = put(inbox.home(), "歌.ogg");
        var notes = new java.util.ArrayList<String>();
        var tags = new Tags(null, null, null, "[00:01.00]录音自带", null);
        java.util.function.Supplier<Inbox.Words> words = () -> {
            try {
                return Inbox.words(inbox.find("歌"), tags, store, notes);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        assertEquals("录音自带", words.get().lyrics().lines().get(0).text());
        Files.writeString(inbox.home().resolve("歌.lrc"), "[00:01.00]Evening\n[00:05.00]Bell");
        Files.writeString(inbox.home().resolve("歌.zh.lrc"), "[00:01.10]傍晚\n[00:09.00]没有对应");
        var local = words.get();
        assertEquals("歌.lrc", local.origin());
        assertEquals("傍晚", local.lyrics().lines().get(0).translation());
        assertNull("差得太远的译文不硬配", local.lyrics().lines().get(1).translation());
        var match = new dev.skychorus.client.lyrics.LyricMatch("LRCLIB", 1, "歌", "谁", "", 10, false, false, "[00:01.00]网上的");
        String key = dev.skychorus.common.song.Sha256.of(audio);
        store.save(key, new dev.skychorus.client.lyrics.LyricStore.Saved(match, false));
        assertEquals("自动找来的不盖过本地文件", "Evening", words.get().lyrics().lines().get(0).text());
        store.save(key, new dev.skychorus.client.lyrics.LyricStore.Saved(match, true));
        assertEquals("亲自确认过的排在最前", "网上的", words.get().lyrics().lines().get(0).text());
        assertTrue(store.forget(key));
        assertEquals("歌.lrc", words.get().origin());
        assertTrue(notes.isEmpty());
    }
}
