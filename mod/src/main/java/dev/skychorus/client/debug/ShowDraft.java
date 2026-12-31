package dev.skychorus.client.debug;

import dev.skychorus.common.Told;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Show;
import dev.skychorus.common.timeline.Show.Event;
import dev.skychorus.common.timeline.Show.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 试听时打的点，攒成一份 .show.json 草案。写在运行目录的 drafts 里，不碰收件箱的原文件，
 * 复制过去就能直接替换。
 */
final class ShowDraft {
    /** 草案的位置，以及里面一共有几个标记。 */
    record Saved(Path file, int count) {}

    private final Path folder;

    ShowDraft(Path gameDirectory) { folder = gameDirectory.resolve("skychorus").resolve("client").resolve("drafts"); }

    /**
     * 记下一个点并立即写盘。每次都以草案和收件箱里较新的一份为底，
     * 所以重放会接着攒，手改过的内容也不会丢。草案读不懂时不去覆盖它。
     */
    Saved mark(Song song, Kind kind, long ms) throws IOException {
        Path file = folder.resolve(song.stem() + ".show.json");
        boolean resume = Files.exists(file) && (song.show() == null
                || Files.getLastModifiedTime(file).compareTo(Files.getLastModifiedTime(song.show())) >= 0);
        List<Event> events = new ArrayList<>();
        try {
            if (resume) events.addAll(read(file));
            else if (song.show() != null) events.addAll(read(song.show()));
        } catch (IllegalArgumentException e) {
            // 收件箱里的标记坏了，开播时已经提示过，从空白开始。
            if (resume) throw new IOException(Told.say("show.draft", e.getMessage()), e);
        }
        events.add(new Event(kind, ms, kind.duration, kind.strength));
        Files.createDirectories(folder);
        return new Saved(Files.writeString(file, Show.of(events).toJson()), events.size());
    }

    private static List<Event> read(Path file) throws IOException {
        return Show.parse(Lyrics.decode(Files.readAllBytes(file))).events();
    }
}
