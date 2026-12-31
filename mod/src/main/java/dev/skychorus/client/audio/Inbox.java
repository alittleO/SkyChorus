package dev.skychorus.client.audio;

import dev.skychorus.client.lyrics.LyricQuery;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.sky.Cover;
import dev.skychorus.client.sky.Palette;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Adts;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Mp4;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Show;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import org.lwjgl.system.MemoryUtil;

/**
 * 试听收件箱。先看游戏运行目录，再看启动参数 -Dskychorus.inbox 指定的目录。
 * 只读取，不改动、不移动、不长期占用原文件。
 */
public final class Inbox {
    private static final long MAX_AUDIO = 512L << 20, MAX_TEXT = 4 << 20, MAX_COVER = 32 << 20;
    /** 认得出是录音，但还放不了的格式。只用来给出明白的提示。 */
    private static final List<String> UNSUPPORTED = List.of(".dsf", ".dff", ".ape", ".wv", ".tta", ".wma", ".aif", ".aiff", ".cue", ".ncm");

    private final Path home;
    private final List<Path> extra = new ArrayList<>();

    /** @param extraPaths 用系统路径分隔符隔开的额外目录，可以为 null */
    public Inbox(Path gameDirectory, String extraPaths) {
        home = gameDirectory.resolve("skychorus").resolve("client").resolve("inbox");
        if (extraPaths == null) return;
        for (String p : extraPaths.split(File.pathSeparator)) {
            try {
                if (!p.isBlank()) extra.add(Path.of(p.strip()));
            } catch (InvalidPathException ignored) {
                // 写错的路径等同于没有指定。
            }
        }
    }

    public Path home() { return home; }

    /** 能播的歌，按文件名排序。运行目录里的同名文件优先。 */
    public Collection<Song> songs() throws IOException {
        Files.createDirectories(home);
        Map<String, Song> found = new TreeMap<>();
        for (Map<String, Path> files : folders()) found.putAll(Song.pair(files));
        return found.values();
    }

    /** 各个目录里的文件，键是小写的文件名。运行目录排在最后。 */
    private List<Map<String, Path>> folders() throws IOException {
        List<Path> roots = new ArrayList<>(extra);
        roots.add(home);
        List<Map<String, Path>> out = new ArrayList<>();
        for (Path root : roots) if (Files.isDirectory(root)) out.add(Song.files(root));
        return out;
    }

    /** 按文件名查找，扩展名可省。只比对列出的文件，不把输入当作路径。 */
    public Song find(String query) throws IOException {
        String wanted = query.strip().toLowerCase(Locale.ROOT);
        List<Song> same = new ArrayList<>();
        for (Song song : songs()) {
            if (song.file().toLowerCase(Locale.ROOT).equals(wanted)) return song;
            if (song.stem().toLowerCase(Locale.ROOT).equals(wanted)) same.add(song);
        }
        if (same.isEmpty()) {
            for (Map<String, Path> files : folders()) {
                for (String name : files.keySet()) {
                    String stem = Song.stem(name, UNSUPPORTED);
                    if (stem == null || !name.equals(wanted) && !stem.equals(wanted)) continue;
                    throw Told.bad("inbox.other", files.get(name).getFileName(), AudioProbe.known());
                }
            }
            throw Told.bad("inbox.none", query.strip());
        }
        if (same.size() > 1) {
            throw Told.bad("inbox.same", String.join(Told.say("comma"), same.stream().map(Song::file).toList()));
        }
        return same.get(0);
    }

    /** 电脑播放器在放的这一首，收件箱里有没有。先比文件名，再比时长。只放了歌词、没有录音的排在后面。没有时为 null。 */
    public Song same(LyricQuery wanted) throws IOException {
        List<Song> all = new ArrayList<>(songs());
        for (Map<String, Path> files : folders()) all.addAll(Song.unsung(files));
        for (Song song : all) {
            var named = LyricQuery.of(Tags.NONE, song.stem(), 0);
            // 有人把歌手写在前面。
            if (!wanted.same(named.title(), named.artist()) && (named.artist().isEmpty() || !wanted.same(named.artist(), named.title()))) continue;
            // 播放器没有报时长、报的是试听的时长，或者这里只有歌词时，歌名和歌手都对得上就算。有一边没写歌手，就要靠时长认。
            if ((wanted.seconds() <= 0 || wanted.sampled() || song.audio() == null) && !named.artist().isEmpty() && !wanted.artist().isEmpty()) return song;
            if (song.audio() == null) continue;
            try {
                if (wanted.seconds() > 0 && Math.abs(AudioProbe.read(song.audio()).durationMs() / 1000.0 - wanted.seconds()) <= 3) return song;
            } catch (IOException ignored) {
                // 读不懂的录音，看下一首。
            }
        }
        return null;
    }

    /** 找到的歌词，以及它从哪里来。 */
    public record Words(Lyrics lyrics, String origin) {}

    /** 各个目录里的全部文件。目录不存在时跳过。 */
    public List<Path> files() throws IOException { return folders().stream().flatMap(f -> f.values().stream()).toList(); }

    /** 这份录音在收件箱里是哪一首。不在收件箱里时为 null。 */
    public Song owner(Path audio) throws IOException {
        for (Map<String, Path> files : folders()) {
            for (Song song : Song.pair(files).values()) if (song.audio().equals(audio)) return song;
        }
        return null;
    }

    /** 读入整首歌。较慢，在后台线程调用。歌词、标记或封面有问题时照样能播。 */
    public static Track load(Song song, LyricStore store) throws IOException { return load(song, store, null); }

    /** @param origin 歌词文件从哪里来。为 null 时说它的文件名 */
    public static Track load(Song song, LyricStore store, String origin) throws IOException {
        List<String> notes = new ArrayList<>();
        Tags tags = Tags.read(song.audio());
        // 广播里冻结的歌词优先，大家看到的才是同一份。
        Words words = words(song, tags, origin == null ? store : null, notes);
        if (origin != null && song.lyrics() != null && !words.lyrics.lines().isEmpty()) words = new Words(words.lyrics, origin);
        Show show = text(song.show(), Told.say("inbox.part.show"), Show.NONE, Show::parse, notes);
        notes.addAll(show.notes());
        PcmSource source = open(song.audio());
        notes.addAll(source.notes());
        List<byte[]> pictures = pictures(song, tags);
        return new Track(song, source, tags, first(pictures, Palette::of), first(pictures, Cover::of), words.lyrics, words.origin, show, notes);
    }

    /** 依次看玩家绑定的、同名文件、录音自带的、以前联网找到的。乱码或没有时间轴的跳过。 */
    public static Words words(Song song, Tags tags, LyricStore store, List<String> notes) throws IOException {
        LyricStore.Saved saved = store == null || store.isEmpty() ? null : store.load(Track.key(song, tags));
        if (saved != null && saved.bound()) return words(saved);
        Words local = local(song, tags, notes);
        return local.lyrics.lines().isEmpty() && saved != null ? words(saved) : local;
    }

    public static Words words(LyricStore.Saved saved) {
        String text = saved.match().text();
        return new Words(text == null ? Lyrics.NONE : Lyrics.read(text),
                saved.match().from() + (saved.bound() ? Told.say("inbox.bound") : ""));
    }

    /** 不联网能找到的歌词。 */
    public static Words local(Song song, Tags tags, List<String> notes) {
        if (song.lyrics() != null) {
            int before = notes.size();
            Lyrics lyrics = text(song.lyrics(), Told.say("inbox.part.lyrics"), Lyrics.NONE, Lyrics::read, notes);
            if (lyrics.lines().isEmpty() && notes.size() == before) notes.add(Told.say("inbox.lines"));
            if (lyrics.garbled()) notes.add(Told.say("inbox.garbled"));
            if (song.translation() != null) {
                lyrics = lyrics.withTranslation(text(song.translation(), Told.say("inbox.part.translation"), Lyrics.NONE, Lyrics::read, notes));
            }
            if (!lyrics.lines().isEmpty()) return new Words(lyrics, song.lyrics().getFileName().toString());
        }
        if (tags.lyrics() != null && Tags.timed(tags.lyrics())) {
            try {
                Lyrics lyrics = Lyrics.read(tags.lyrics());
                if (!lyrics.lines().isEmpty() && !lyrics.garbled()) return new Words(lyrics, Told.say("inbox.embedded"));
            } catch (IllegalArgumentException ignored) {
                // 标签里放的不是歌词格式，当作没有。
            }
        }
        return new Words(Lyrics.NONE, Told.say("inbox.words"));
    }

    /** 同名图片优先，其次录音自带的封面。 */
    private static List<byte[]> pictures(Song song, Tags tags) {
        List<byte[]> found = new ArrayList<>();
        try {
            if (song.cover() != null && Files.size(song.cover()) <= MAX_COVER) found.add(Files.readAllBytes(song.cover()));
        } catch (IOException ignored) {
            // 图片读不了就看录音里有没有。
        }
        if (tags.cover() != null) found.add(tags.cover());
        return found;
    }

    /** 第一张读得懂的。都读不懂时为 null。 */
    private static <T> T first(List<byte[]> pictures, Function<byte[], T> read) {
        for (byte[] picture : pictures) {
            T out = read.apply(picture);
            if (out != null) return out;
        }
        return null;
    }

    private static <T> T text(Path file, String what, T none, Function<String, T> parse, List<String> notes) {
        if (file == null) return none;
        try {
            if (Files.size(file) > MAX_TEXT) throw Told.bad("inbox.small");
            return parse.apply(Lyrics.decode(Files.readAllBytes(file)));
        } catch (IOException | IllegalArgumentException e) {
            notes.add(Told.say("inbox.unread", what, e.getMessage()));
            return none;
        }
    }

    /** 按内容而不是扩展名判断格式。整个读进内存，播放时不再碰磁盘，也不占用原文件。 */
    static PcmSource open(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file)) {
            long size = channel.size();
            if (size > MAX_AUDIO) throw Told.io("inbox.big");
            String type = AudioProbe.type(channel);
            if (type.equals("mp3")) return new Mp3Source(Files.readAllBytes(file));
            Mp4 m4a = type.equals("m4a") ? Mp4.read(channel) : null;
            ByteBuffer data = MemoryUtil.memAlloc((int)size).order(ByteOrder.BIG_ENDIAN);
            Runnable release = () -> MemoryUtil.memFree(data);
            try {
                while (data.hasRemaining() && channel.read(data, data.position()) >= 0) { }
                data.clear();
                // 前三种自己归还内存，打开失败时也一样。
                PcmSource source = switch (type) {
                    case "ogg" -> new OggSource(data);
                    case "wav" -> new WavSource(data, release);
                    case "flac" -> new FlacSource(data, release);
                    default -> null;
                };
                if (source != null) return Downmix.of(source);
            } catch (IOException e) {
                release.run();
                throw e;
            }
            return packets(type, m4a, data, release);
        }
    }

    /** 一包一包存放的格式。m4a 是读好的目录，别的格式为 null。打开失败时也会归还内存。 */
    static PcmSource packets(String type, Mp4 m4a, ByteBuffer data, Runnable release) throws IOException {
        try {
            return Downmix.of(switch (type) {
                case "opus" -> new OpusSource(data, release);
                case "aac" -> AacSource.adts(data, release);
                default -> m4a.codec().equals("alac") ? new AlacSource(data, release, m4a) : AacSource.of(data, release, m4a);
            });
        } catch (IOException | RuntimeException e) {
            release.run();
            if (e instanceof IndexOutOfBoundsException) throw Told.io("inbox.cut");
            throw e;
        }
    }
}
