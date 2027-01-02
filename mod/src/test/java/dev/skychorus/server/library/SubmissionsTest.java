package dev.skychorus.server.library;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.Told;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.library.LibraryAction.Submit;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.server.library.ServerConfig.Quota;
import dev.skychorus.server.library.Submissions.Held;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.rules.TemporaryFolder;

/** 投稿从上传到有结果的每一步，以及不该发生的每一种情况。 */
public class SubmissionsTest {
    static { Fixtures.speak("zh_cn"); }

    private static final Quota QUOTA = new Quota(1, 1, 16, 1, 2, 1);
    private static final UUID ME = UUID.randomUUID(), OTHER = UUID.randomUUID();
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private ServerFolder folder;
    private Library library;
    private Submissions papers;
    /** 投稿人手里的文件，按摘要找。 */
    private final Map<String, byte[]> hands = new HashMap<>();

    @Before
    public void open() throws IOException {
        folder = ServerFolder.of(temporary.getRoot().toPath(), null);
        library = new Library(folder);
        papers = new Submissions(folder, library);
    }

    private Part have(byte[] data, String type) {
        Part part = Fixtures.part(data, type);
        hands.put(part.hash(), data);
        return part;
    }

    private Submit song(int seconds, int seed, String words) {
        Part audio = have(Fixtures.wav(seconds, seed), "wav"), lyrics = words == null ? Part.NONE : have(words.getBytes(StandardCharsets.UTF_8), "lrc");
        return new Submit(new SongRef(audio.hash(), "操场.wav", "操场", seconds * 1000L, audio.size(), "", 0, new Sheet(lyrics, Part.NONE, Part.NONE, Part.NONE)), "校园乐队", false);
    }

    private Held upload(Held held) throws IOException {
        for (Part p : held.wanted()) Fixtures.put(papers.home(held.paper().id()), p.file(), hands.get(p.hash()));
        return papers.received(held.paper().id(), QUOTA);
    }

    private static void refused(String why, ThrowingRunnable work) {
        IOException e = assertThrows(IOException.class, work);
        assertTrue(e.getMessage(), e.getMessage().contains(why));
    }

    @Test
    public void fromUploadToTheLibrary() throws IOException {
        Held held = papers.open(ME, "阿晴", song(5, 1, Fixtures.WORDS), QUOTA);
        String id = held.paper().id(), hash = held.paper().song().hash();
        assertEquals(Stage.UPLOADING, held.paper().stage());
        refused("还没传完", () -> papers.approve(id));
        assertNull("没传完的谁也取不到", papers.find(hash));

        assertEquals(Stage.PENDING, upload(held).paper().stage());
        assertNotNull("审核的人可以试听", papers.find(hash));
        assertNull("审核之前不在公共曲库里", library.find(hash));
        assertTrue(library.tracks().isEmpty());

        Track track = papers.approve(id).track();
        assertEquals("校园乐队", track.artist());
        assertEquals("阿晴", track.from());
        assertNotNull(library.find(hash));
        assertNull(papers.find(hash));
        refused("已经通过了", () -> papers.reject(id, "反悔"));
        refused("已经通过了", () -> papers.approve(id));
        assertTrue("别人看不到我的结果", papers.results(OTHER).isEmpty());
        assertEquals(Stage.APPROVED, papers.results(ME).getFirst().stage());
        assertFalse("告诉过投稿人以后不留痕迹", Files.exists(papers.home(id)));
    }

    @Test
    public void theSourceStaysWithTheSong() throws IOException {
        Submit plain = song(5, 1, Fixtures.WORDS), online = new Submit(plain.song(), plain.artist(), false, 0, " https://music.163.com/song?id=1\n");
        Held held = upload(papers.open(ME, "阿晴", online, QUOTA));
        assertEquals("https://music.163.com/song?id=1", held.paper().source());
        var again = new Submissions(folder, library);
        again.load();
        assertEquals("重启以后审核的人还看得到", "https://music.163.com/song?id=1", again.get(held.paper().id()).paper().source());
        assertEquals("阿晴 · https://music.163.com/song?id=1", papers.approve(held.paper().id()).track().from());
        refused("太长", () -> papers.open(ME, "阿晴", new Submit(song(5, 2, null).song(), "", false, 0, "x".repeat(501)), QUOTA));
    }

    @Test
    public void returnedWithAReason() throws IOException {
        Held held = upload(papers.open(ME, "阿晴", song(5, 1, Fixtures.WORDS), QUOTA));
        String id = held.paper().id();
        refused("原因", () -> papers.reject(id, "  "));
        papers.reject(id, "副歌的时间不对\n再调一下");
        try (var files = Files.list(papers.home(id))) {
            assertEquals("退回后录音立刻删掉，只留一句话", 1, files.count());
        }
        // 投稿人不在线，服务端重启过。
        var again = new Submissions(folder, library);
        again.load();
        assertEquals("副歌的时间不对 再调一下", again.results(ME).getFirst().reason());
        assertTrue(again.all().isEmpty());
        assertEquals("改好了可以再投", Stage.PENDING, upload(papers.open(ME, "阿晴", song(5, 1, "[00:01.00]改过的\n"), QUOTA)).paper().stage());
    }

    @Test
    public void lyricsAloneJoinARecordingAlreadyThere() throws IOException {
        Submit first = song(5, 1, Fixtures.WORDS);
        refused("还没有这首录音", () -> papers.open(ME, "阿晴", new Submit(first.song(), "", true), QUOTA));
        papers.approve(upload(papers.open(ME, "阿晴", first, QUOTA)).paper().id());
        refused("歌词也一样", () -> papers.open(OTHER, "小林", first, QUOTA));

        Held held = papers.open(OTHER, "小林", song(5, 1, "[00:01.00]逐句校对过\n"), QUOTA);
        assertTrue("录音已经有了，自动改成只投歌词", held.paper().wordsOnly());
        assertEquals("不再要一遍录音", 1, held.wanted().size());
        var outcome = papers.approve(upload(held).paper().id());
        assertEquals(Library.Kind.WORDS, outcome.kind());
        assertEquals(2, outcome.track().current().number());
        assertEquals("小林", outcome.track().current().from());
        assertEquals(1, library.tracks().size());
    }

    @Test
    public void quotasAreChecked() throws IOException {
        refused("超过 1 分钟", () -> papers.open(ME, "阿晴", song(61, 1, null), QUOTA));
        refused("超过 1 MiB", () -> papers.open(ME, "阿晴", song(140, 1, null), new Quota(1, 60, 16, 1, 2, 1)));
        refused("16 KiB", () -> papers.open(ME, "阿晴", song(5, 1, "[00:01.00]长".repeat(2000)), QUOTA));
        papers.open(ME, "阿晴", song(5, 1, null), QUOTA);
        refused("同样的稿子", () -> papers.open(OTHER, "小林", song(5, 1, null), QUOTA));
        papers.open(ME, "阿晴", song(5, 2, null), QUOTA);
        refused("2 份", () -> papers.open(ME, "阿晴", song(5, 3, null), QUOTA));
        for (int i = 10; i < 12; i++) papers.open(UUID.randomUUID(), "x", song(50, i, null), QUOTA);
        refused("稿子太多", () -> papers.open(OTHER, "小林", song(50, 20, null), QUOTA));
    }

    @Test
    public void oneSongAlwaysFitsWithinItsOwnLimit() throws IOException {
        // 单曲 2 MiB，合计却只有 1 MiB：先来的一首照收，后面的等它审完。
        Quota tight = new Quota(2, 60, 16, 1, 2, 1);
        papers.open(ME, "阿晴", song(140, 1, Fixtures.WORDS), tight);
        refused("稿子太多", () -> papers.open(OTHER, "小林", song(5, 2, null), tight));
        Quota normal = Quota.DEFAULT;
        assertTrue("默认的合计装得下顶格的一首连同歌词和封面", normal.totalMiB() > normal.songMiB() + normal.coverMiB() + 1);
    }

    @Test
    public void whatArrivesIsCheckedAgain() throws IOException {
        // 自称五秒的 WAV，实际是别的东西，或者长得多。
        byte[] fake = "其实是文字".getBytes(StandardCharsets.UTF_8), late = Fixtures.wav(90, 4);
        for (byte[] data : new byte[][] {fake, late}) {
            Part audio = have(data, "wav");
            Held held = papers.open(ME, "阿晴", new Submit(new SongRef(audio.hash(), "a.wav", "a", 5000, audio.size(), "", 0, Sheet.NONE), "", false), QUOTA);
            Held done = upload(held);
            assertEquals(Stage.REJECTED, done.paper().stage());
            assertFalse(done.paper().reason().isEmpty());
            assertEquals(1, papers.results(ME).size());
        }
        assertEquals("歌词读不懂也退回", Stage.REJECTED, upload(papers.open(ME, "阿晴", song(5, 1, "没有时间"), QUOTA)).paper().stage());
        refused("不完整", () -> papers.open(ME, "阿晴", new Submit(new SongRef("ab".repeat(32), "../x.wav", "x", 5000, 10, "", 0, Sheet.NONE), "", false), QUOTA));
    }

    @Test
    public void withdrawnOrInterruptedLeavesNothing() throws IOException {
        Held held = upload(papers.open(ME, "阿晴", song(5, 1, null), QUOTA));
        papers.withdraw(held.paper().id());
        assertFalse(Files.exists(papers.home(held.paper().id())));
        refused("没有编号", () -> papers.approve(held.paper().id()));

        Held half = papers.open(ME, "阿晴", song(5, 2, null), QUOTA), waiting = upload(papers.open(ME, "阿晴", song(5, 3, null), QUOTA));
        Path partial = Fixtures.put(papers.home(half.paper().id()), half.paper().song().hash() + ".wav.part", "一半");
        var again = new Submissions(folder, library);
        again.load();
        assertFalse("重启后，传到一半的清掉", Files.exists(partial.getParent()));
        assertEquals("传完的还在等", waiting, again.get(waiting.paper().id()));
        assertEquals(1, again.all().size());
    }

    /** 同一个原因，英文客户端看到英文，中文客户端看到中文。存进文件再读回来也一样。 */
    @Test
    public void reasonsFollowTheReadersLanguage() throws IOException {
        Part a = have("not a song".getBytes(StandardCharsets.UTF_8), "wav");
        Held held = papers.open(ME, "阿晴", new Submit(new SongRef(a.hash(), "a.wav", "a", 5000, a.size(), "", 0, Sheet.NONE), "", false), QUOTA);
        String kept = upload(held).paper().reason();
        try {
            Component[] all = {Told.unpack(kept), why(() -> papers.approve(held.paper().id())), why(() -> papers.approve("99")), why(() -> ServerConfig.DEFAULT.admit("https://example.org/a.flac")),
                    why(() -> papers.open(ME, "阿晴", song(61, 1, null), QUOTA))};
            for (Component reason : all) {
                Fixtures.speak("en_us");
                String english = reason.getString();
                Fixtures.speak("zh_cn");
                assertFalse(english, HAN.matcher(english).find() || english.contains("skychorus.") || english.contains("%s"));
                assertTrue(reason.getString(), HAN.matcher(reason.getString()).find());
            }
        } finally {
            Fixtures.speak("zh_cn");
        }
    }

    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");

    private static Component why(ThrowingRunnable what) { return Told.why(assertThrows(IOException.class, what)); }
}
