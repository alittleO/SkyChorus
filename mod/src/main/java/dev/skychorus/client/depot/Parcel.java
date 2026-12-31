package dev.skychorus.client.depot;

import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.online.OnlineCache;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * 自己收件箱里的一首歌，整理成可以交给别人的一份：每个文件的摘要、大小和位置。开播和投稿都用它。
 *
 * @param files  摘要到文件。只有登记出去的才会被取走
 * @param source 录音是从哪个网址取来的。自己的录音为空
 */
public record Parcel(SongRef song, String artist, Map<String, Path> files, String source) {
    /**
     * 要读完整个录音，在后台调用。
     *
     * @param shared 联网找到的歌词没有现成的文件，写在这里
     */
    public static Parcel of(Song song, LyricStore store, Path shared, OnlineCache online) throws IOException {
        AudioProbe probe = AudioProbe.read(song.audio());
        Tags tags = Tags.read(song.audio());
        Map<String, Path> files = new HashMap<>();
        Part audio = part(song.audio(), probe.type(), files);

        // 和随身听里看到的是同一份歌词。录音自带的跟着录音走，不用另外给。
        LyricStore.Saved saved = store.load(audio.hash());
        String found = saved == null ? null : saved.match().text();
        Path lyrics = song.lyrics(), translation = song.translation();
        if (found != null && (saved.bound() || Inbox.local(song, tags, new ArrayList<>()).lyrics().lines().isEmpty())) {
            Files.createDirectories(shared);
            byte[] text = found.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            lyrics = shared.resolve(Sha256.of(text) + (found.stripLeading().startsWith("<") ? ".ttml" : ".lrc"));
            Files.write(lyrics, text);
            translation = null;
        }
        Sheet sheet = new Sheet(part(lyrics, files), part(translation, files), part(song.show(), files), part(song.cover(), files));
        // 在线取来的，歌名和歌手以平台给的为准。标签里常常是空的。
        OnlineCache.About about = online.about(song);
        String title = about != null ? about.title() : tags.title() == null || tags.title().isBlank() ? song.stem() : tags.title().strip();
        String artist = about != null && about.artist() != null ? about.artist() : tags.artist() == null ? "" : tags.artist().strip();
        if (title.length() > 200) title = title.substring(0, 200);
        String file = OnlineCache.safe(song.stem()) + "." + probe.type();
        return new Parcel(new SongRef(audio.hash(), file, title, probe.durationMs(), audio.size(), "", 0, sheet),
                artist, files, online.source(audio.hash()));
    }

    private static Part part(Path file, Map<String, Path> files) throws IOException {
        return file == null ? Part.NONE : part(file, Part.type(file.getFileName().toString()), files);
    }

    private static Part part(Path file, String type, Map<String, Path> files) throws IOException {
        var part = new Part(Sha256.of(file), type, Files.size(file));
        files.put(part.hash(), file);
        return part;
    }
}
