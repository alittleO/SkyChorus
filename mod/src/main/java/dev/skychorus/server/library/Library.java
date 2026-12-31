package dev.skychorus.server.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Show;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;

/**
 * 公共曲库。录音、歌词和封面都按内容摘要存放，同样的内容只存一份。曲目用独立编号把它们连起来。
 * 修改只在曲库线程上进行，查询给出的是不变的快照，任何线程都能用。
 */
public final class Library {
    /** 服主自己放进来的录音也有个上限，免得误放一个巨大的文件。 */
    private static final long MOST_AUDIO = 512L << 20;

    /** 入库的结果：新曲目、已有曲目的新歌词，或者和已有的一模一样。 */
    public enum Kind { NEW, WORDS, SAME }
    public record Outcome(Track track, Kind kind) {}

    private record Contents(Map<String, Track> tracks, Map<String, Path> files) {}

    private final ServerFolder folder;
    private volatile Contents contents = new Contents(Map.of(), Map.of());

    public Library(ServerFolder folder) { this.folder = folder; }

    /** 从磁盘读回全部曲目。坏了的单个文件跳过，不影响其他歌。 */
    public void load() throws IOException {
        Map<String, Track> found = new HashMap<>();
        if (Files.isDirectory(folder.tracks())) {
            List<Path> files;
            try (var list = Files.list(folder.tracks())) {
                files = list.filter(f -> f.toString().endsWith(".json")).sorted().toList();
            }
            for (Path file : files) {
                try {
                    Track t = ServerFolder.read(file, Track.CODEC);
                    found.put(t.id(), t);
                } catch (IOException e) {
                    SkyChorus.LOG.error("[SkyChorus] 曲目 {} 读不了，已跳过：{}", file.getFileName(), e.getMessage());
                }
            }
        }
        index(found);
    }

    private void index(Map<String, Track> all) {
        Map<String, Track> sorted = new LinkedHashMap<>();
        all.values().stream().sorted(Comparator.comparing((Track t) -> t.title().toLowerCase(Locale.ROOT)).thenComparing(Track::id)).forEach(t -> sorted.put(t.id(), t));
        Map<String, Path> files = new HashMap<>();
        sorted.values().stream().filter(t -> !t.retired()).forEach(t -> t.parts().forEach(p -> files.put(p.hash(), place(p))));
        contents = new Contents(Collections.unmodifiableMap(sorted), Map.copyOf(files));
    }

    private Path place(Part part) {
        Path home = Part.AUDIO.contains(part.type()) ? folder.recordings() : Part.IMAGES.contains(part.type()) ? folder.covers() : folder.texts();
        return home.resolve(part.file());
    }

    // ---- 查询，任何线程

    /** 没有下架的全部曲目，按歌名排列。 */
    public List<Track> tracks() { return contents.tracks.values().stream().filter(t -> !t.retired()).toList(); }

    /** 没有这个编号，或者已经下架时为 null。 */
    public Track track(String id) {
        Track t = contents.tracks.get(id);
        return t == null || t.retired() ? null : t;
    }

    /** 用这份录音的曲目，没有时为 null。 */
    public Track recording(String hash) { return tracks().stream().filter(t -> t.audio().hash().equals(hash)).findFirst().orElse(null); }

    /** 可以分发的一份内容在哪里。下架了或没有时为 null。 */
    public Path find(String hash) { return contents.files.get(hash); }

    /** 已经下架、也没有别的曲目还在用的内容。客户端据此清理缓存。 */
    public List<String> gone() {
        Contents c = contents;
        return c.tracks.values().stream().filter(Track::retired).flatMap(t -> t.parts().stream()).map(Part::hash)
                .filter(h -> !c.files.containsKey(h)).distinct().toList();
    }

    // ---- 修改，只在曲库线程

    /**
     * 把一首歌放进曲库。同一份录音已经在库里时，只添一版歌词。
     *
     * @param song  录音可以为 null，这时必须给出 bound
     * @param bound 只投歌词时，要绑定的录音摘要
     * @param title 为空时用录音自带的歌名，再没有就用文件名
     */
    public Outcome publish(Song song, String bound, String title, String artist, String from) throws IOException {
        AudioProbe probe = song.audio() == null ? null : AudioProbe.read(song.audio());
        Part audio = probe == null ? null : store(song.audio(), probe.type(), folder.recordings(), MOST_AUDIO);
        Sheet sheet = sheet(song);
        Track same = recording(audio == null ? bound : audio.hash());
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        if (same != null) {
            // 这次没带的几项沿用上一版，只补一份译文也不会把封面弄丢。
            Sheet old = same.current().sheet(), next = new Sheet(or(sheet.lyrics(), old.lyrics()), or(sheet.translation(), old.translation()), or(sheet.show(), old.show()), or(sheet.cover(), old.cover()));
            if (next.equals(old)) return new Outcome(same, Kind.SAME);
            Track changed = same.with(new Track.Edition(same.current().number() + 1, next, from, now));
            save(changed);
            return new Outcome(changed, Kind.WORDS);
        }
        if (audio == null) throw Told.io("store.recording");
        Tags tags = Tags.read(song.audio());
        var track = new Track(newId(), tidy(title, tags.title(), song.stem()), tidy(artist, tags.artist(), ""), tidy("", tags.album(), ""), probe.durationMs(), audio,
                List.of(new Track.Edition(1, sheet, from, now)), false, from, now);
        save(track);
        return new Outcome(track, Kind.NEW);
    }

    private static Part or(Part next, Part old) { return next.present() ? next : old; }

    private static String tidy(String... choices) {
        for (String s : choices) {
            String clean = s == null ? "" : s.replaceAll("\\p{Cntrl}", " ").strip();
            if (!clean.isEmpty()) return clean.length() > 200 ? clean.substring(0, 200) : clean;
        }
        return "";
    }

    private String newId() {
        String id;
        do id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        while (contents.tracks.containsKey(id));
        return id;
    }

    /** 核对并收下歌词、译文、演出标记和封面。有问题时整首都不入库，说清是哪一份。 */
    private Sheet sheet(Song song) throws IOException {
        return new Sheet(words(song.lyrics(), Told.tr("word.lyrics")), words(song.translation(), Told.tr("word.translation")), show(song.show()), cover(song.cover()));
    }

    private Part words(Path file, Component what) throws IOException {
        if (file == null) return Part.NONE;
        checkWords(file, what);
        return store(file, Part.type(file.getFileName().toString()), folder.texts(), 4 << 20);
    }

    /** 能按歌词读出句子。只当纯文本看。 */
    static void checkWords(Path file, Component what) throws IOException {
        try {
            if (Lyrics.read(Lyrics.decode(Files.readAllBytes(file))).lines().isEmpty()) throw Told.io("store.untimed", what);
        } catch (IllegalArgumentException e) {
            throw Told.io("store.unread", what, Told.why(e));
        }
    }

    private Part show(Path file) throws IOException {
        if (file == null) return Part.NONE;
        checkShow(file);
        return store(file, "json", folder.texts(), 4 << 20);
    }

    static void checkShow(Path file) throws IOException {
        try {
            Show.parse(Files.readString(file));
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException e) {
            throw Told.io("store.show", Told.why(e));
        }
    }

    private Part cover(Path file) throws IOException { return file == null ? Part.NONE : store(file, checkCover(file), folder.covers(), 32 << 20); }

    /** 按内容认图片，返回该用的扩展名。 */
    static String checkCover(Path file) throws IOException {
        byte[] head = new byte[8];
        try (InputStream in = Files.newInputStream(file)) {
            in.readNBytes(head, 0, 8);
        }
        if ((head[0] & 255) == 0xFF && (head[1] & 255) == 0xD8) return "jpg";
        if ((head[0] & 255) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') return "png";
        throw Told.io("store.cover");
    }

    /** 边复制边算摘要，算的就是存下来的那一份。已经有了就丢掉副本。原文件不动。 */
    private Part store(Path source, String type, Path home, long most) throws IOException {
        if (Files.size(source) > most) throw Told.io("store.big", source.getFileName());
        Files.createDirectories(home);
        Path copy = Files.createTempFile(home, ".incoming", ".tmp");
        try {
            MessageDigest digest = Sha256.start();
            try (InputStream in = Files.newInputStream(source); OutputStream out = Files.newOutputStream(copy)) {
                byte[] buffer = new byte[1 << 18];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            var part = new Part(Sha256.hex(digest), type, Files.size(copy));
            Path target = home.resolve(part.file());
            if (!Files.exists(target) || Files.size(target) != part.size()) Files.move(copy, target, StandardCopyOption.REPLACE_EXISTING);
            return part;
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    private void save(Track track) throws IOException {
        ServerFolder.write(folder.tracks().resolve(track.id() + ".json"), Track.CODEC, track);
        Map<String, Track> next = new HashMap<>(contents.tracks);
        next.put(track.id(), track);
        index(next);
        writeIndex(contents.tracks.values());
    }

    /** 给人看的目录，随时可以重新生成。 */
    private void writeIndex(Collection<Track> all) {
        var list = new JsonArray();
        for (Track t : all) {
            if (t.retired()) continue;
            var row = new JsonObject();
            row.addProperty("id", t.id());
            row.addProperty("title", t.title());
            row.addProperty("artist", t.artist());
            row.addProperty("durationMs", t.durationMs());
            row.addProperty("recording", t.audio().file());
            row.addProperty("edition", t.current().number());
            list.add(row);
        }
        try {
            ServerFolder.write(folder.derived().resolve("index.json"), list);
        } catch (IOException e) {
            SkyChorus.LOG.warn("[SkyChorus] 曲库目录没有写成，不影响使用：{}", e.getMessage());
        }
    }

    /**
     * 下架。不再开播，也不再分发。文件留在服务器上，需要时服主自己删。
     *
     * @return 从此没有曲目再用的内容
     */
    public List<String> retire(String id) throws IOException {
        Track t = track(id);
        if (t == null) throw Told.io("store.number", id);
        save(t.retire());
        return t.parts().stream().map(Part::hash).filter(h -> find(h) == null).distinct().toList();
    }
}
