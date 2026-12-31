package dev.skychorus.server.library;

import com.mojang.serialization.Codec;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Song;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 服主批量放歌的目录 server/inbox。只读，发布时复制一份进曲库，原件一直留在这里。
 * 发布过、之后没有改动的不再列出来。只在曲库线程上使用。
 */
final class ServerInbox {
    private static final Codec<Map<String, String>> DONE = Codec.unboundedMap(Codec.STRING, Codec.STRING);
    private final ServerFolder folder;

    ServerInbox(ServerFolder folder) { this.folder = folder; }

    /** 还没发布的歌，按文件名排列。 */
    List<Song> waiting() throws IOException {
        Map<String, String> done = done();
        List<Song> out = new ArrayList<>();
        for (Song song : Song.pair(Song.files(folder.inbox())).values()) if (!print(song).equals(done.get(song.file()))) out.add(song);
        return out;
    }

    /** 凭文件名找一首。只在目录里已有的文件中找，所以不会走到别处去。 */
    Song get(String file) throws IOException {
        Song song = Song.pair(Song.files(folder.inbox())).get(file.toLowerCase(Locale.ROOT));
        if (song == null) throw Told.io("store.inbox", file);
        return song;
    }

    void published(Song song) throws IOException {
        Map<String, String> done = new HashMap<>(done());
        done.put(song.file(), print(song));
        ServerFolder.write(record(), DONE, done);
    }

    private Path record() { return folder.derived().resolve("scan.json"); }

    /** 记录丢了也没关系，再发布一次会认出是同一份。 */
    private Map<String, String> done() {
        try {
            return Files.exists(record()) ? ServerFolder.read(record(), DONE) : Map.of();
        } catch (IOException e) {
            return Map.of();
        }
    }

    /** 一首歌全部文件的名字、大小和修改时间。随便哪个变了都算改过。 */
    private static String print(Song song) throws IOException {
        var out = new StringBuilder();
        for (Path file : Stream.of(song.audio(), song.lyrics(), song.translation(), song.show(), song.cover()).filter(Objects::nonNull).toList()) {
            out.append(file.getFileName()).append('|').append(Files.size(file)).append('|').append(Files.getLastModifiedTime(file).toMillis()).append(';');
        }
        return out.toString();
    }
}
