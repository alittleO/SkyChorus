package dev.skychorus.client.debug;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import dev.skychorus.common.song.Song;
import dev.skychorus.common.timeline.Show;
import dev.skychorus.common.timeline.Show.Event;
import dev.skychorus.common.timeline.Show.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ShowDraftTest {
    private static final String DIM = "{\"events\":[{\"atMs\":9000,\"type\":\"starDim\"}]}";
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Path own, file;
    private ShowDraft draft;

    @Before
    public void open() {
        Path game = folder.getRoot().toPath();
        own = game.resolve("歌.show.json");
        file = game.resolve("skychorus/client/drafts/歌.show.json");
        draft = new ShowDraft(game);
    }

    private static void write(Path path, String json, long time) throws IOException {
        Files.writeString(path, json);
        Files.setLastModifiedTime(path, FileTime.fromMillis(time));
    }

    private List<Long> marks() throws IOException {
        return Show.parse(Files.readString(file)).events().stream().map(Event::atMs).toList();
    }

    @Test
    public void replayingKeepsEarlierMarks() throws IOException {
        var song = new Song("歌", own.resolveSibling("歌.ogg"), null, null, null, null);
        assertEquals(1, draft.mark(song, Kind.BLOOM, 64_000).count());
        // 新的一遍，或重开游戏之后。
        var saved = new ShowDraft(folder.getRoot().toPath()).mark(song, Kind.BLOOM, 32_000);
        assertEquals(file, saved.file());
        assertEquals(2, saved.count());
        assertEquals(List.of(32_000L, 64_000L), marks());
    }

    @Test
    public void theNewerFileIsTheBase() throws IOException {
        var song = new Song("歌", own.resolveSibling("歌.ogg"), null, null, own, null);
        write(own, DIM, 1_000);
        draft.mark(song, Kind.BLOOM, 32_000);
        assertEquals("以歌曲已有的标记为底", List.of(9_000L, 32_000L), marks());
        assertEquals("收件箱的原文件不动", DIM, Files.readString(own));
        // 手改草案后接着打点。
        write(file, "{\"events\":[{\"atMs\":500,\"type\":\"starBloom\"}]}", 2_000);
        draft.mark(song, Kind.BLOOM, 32_000);
        assertEquals(List.of(500L, 32_000L), marks());
        // 收件箱里换了更新的标记，就从它重新开始。
        write(file, Files.readString(file), 2_000);
        write(own, DIM, 3_000);
        draft.mark(song, Kind.BLOOM, 40_000);
        assertEquals(List.of(9_000L, 40_000L), marks());
    }

    @Test
    public void damagedDraftIsNotOverwritten() throws IOException {
        var song = new Song("歌", own.resolveSibling("歌.ogg"), null, null, own, null);
        write(own, "{坏的", 1_000);
        assertEquals("收件箱里的坏标记不妨碍新草案", 1, draft.mark(song, Kind.BLOOM, 10).count());
        write(file, "{改坏了", 2_000);
        assertThrows(IOException.class, () -> draft.mark(song, Kind.BLOOM, 20));
        assertEquals("{改坏了", Files.readString(file));
    }
}
