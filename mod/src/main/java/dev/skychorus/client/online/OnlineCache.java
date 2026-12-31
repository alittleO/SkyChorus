package dev.skychorus.client.online;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 在线取来的歌，放在 skychorus/client/cache/online/平台/编号/ 下，每首一格：录音、歌词、封面和一份说明。
 * 整个目录可以随时删掉。不会写进收件箱，除非玩家自己按下保存。
 */
public final class OnlineCache {
    /** 每一格里的说明。文件名只在这一格里有效。 */
    public record About(String site, String id, String title, String artist, String album, String link, String hash, String audio, String lyrics, String cover) {
        String name() { return artist == null || artist.isEmpty() ? title : title + " - " + artist; }
    }

    private static final String ABOUT = "about.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Path root;

    public OnlineCache(Path gameDirectory) { root = gameDirectory.resolve("skychorus").resolve("client").resolve("cache").resolve("online"); }

    public Path root() { return root; }

    Path home(OnlineSong song) {
        String id = song.site() == Site.DIRECT ? Sha256.of(song.link().getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0, 24) : song.id().replace('/', '-');
        // 编号来自平台的回复，不能让它指到别处去。
        if (!id.matches("[0-9A-Za-z_-]{1,64}")) throw Told.bad("fetch.id");
        return root.resolve(song.site().name().toLowerCase(Locale.ROOT)).resolve(id);
    }

    /** 以前取过的。没有，或者缺了录音时为 null。 */
    public Song load(OnlineSong song) {
        Path home = home(song);
        About about = about(home);
        if (about == null || !Files.isRegularFile(home.resolve(about.audio))) return null;
        try {
            Files.setLastModifiedTime(home.resolve(ABOUT), FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
            // 只影响清理的先后。
        }
        return song(home, about);
    }

    private static Song song(Path home, About a) { return new Song(a.name(), home.resolve(a.audio), present(home, a.lyrics), null, null, present(home, a.cover)); }

    private static Path present(Path home, String name) {
        Path file = name == null ? null : home.resolve(name);
        return file != null && Files.isRegularFile(file) ? file : null;
    }

    private static About about(Path home) {
        try {
            About a = Files.exists(home.resolve(ABOUT)) ? GSON.fromJson(Files.readString(home.resolve(ABOUT)), About.class) : null;
            return a == null || a.title == null || !plain(a.audio) || a.lyrics != null && !plain(a.lyrics) || a.cover != null && !plain(a.cover) ? null : a;
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    private static boolean plain(String name) { return name != null && name.matches("[0-9a-z]+\\.[0-9a-z]+"); }

    /**
     * 收下刚取来的一首。说明最后写，写成了才算数。
     *
     * @param audio  已经下载在同一格里的临时文件
     * @param type   按内容认出的扩展名
     * @param lyrics 没有时为 null
     * @param cover  没有时为 null
     */
    Song keep(OnlineSong song, Path audio, String type, String lyrics, byte[] cover) throws IOException {
        Path home = home(song);
        String picture = cover == null ? null : image(cover);
        var about = new About(song.site().name().toLowerCase(Locale.ROOT), song.id(), song.title(), song.artist(), song.album(), song.link(), Sha256.of(audio),
                "audio." + type, lyrics == null ? null : "lyrics.lrc", picture == null ? null : "cover." + picture);
        Files.move(audio, home.resolve(about.audio), StandardCopyOption.REPLACE_EXISTING);
        if (lyrics != null) Files.writeString(home.resolve(about.lyrics), lyrics);
        if (picture != null) Files.write(home.resolve(about.cover), cover);
        Files.writeString(home.resolve(ABOUT), GSON.toJson(about));
        remember(about.hash, song.link());
        return song(home, about);
    }

    /** 看开头几个字节认图片。只要读得懂的两种。 */
    private static String image(byte[] b) {
        if (b.length > 3 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8) return "jpg";
        return b.length > 4 && (b[0] & 255) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' ? "png" : null;
    }

    /** 这首是不是在线取来、还放在缓存里的。 */
    public boolean holds(Song song) { return song != null && song.audio() != null && song.audio().startsWith(root); }

    /** 缓存里这首歌的说明。不在缓存里时为 null。 */
    public About about(Song song) { return holds(song) ? about(song.audio().getParent()) : null; }

    // ---- 来源

    private Path sources() { return root.resolve("sources.json"); }

    /** 录音是从哪里取来的。存进收件箱、改了名字也认得。不是在线取来的为空串。 */
    public synchronized String source(String hash) { return ledger().getOrDefault(hash, ""); }

    private Map<String, String> ledger() {
        try {
            Map<String, String> all = Files.exists(sources()) ? GSON.fromJson(Files.readString(sources()), new TypeToken<LinkedHashMap<String, String>>() {}.getType()) : null;
            return all == null ? new LinkedHashMap<>() : all;
        } catch (IOException | JsonParseException e) {
            return new LinkedHashMap<>();
        }
    }

    private synchronized void remember(String hash, String link) throws IOException {
        Map<String, String> all = ledger();
        if (link.equals(all.put(hash, link))) return;
        Path next = root.resolve("sources.tmp");
        Files.writeString(next, GSON.toJson(all));
        Files.move(next, sources(), StandardCopyOption.REPLACE_EXISTING);
    }

    // ---- 保存与清理

    /** 文件名里不能用的字换成样子相近的全角字。 */
    public static String safe(String name) {
        var out = new StringBuilder();
        for (char c : name.toCharArray()) {
            int at = "/\\:*?\"<>|".indexOf(c);
            out.append(at >= 0 ? "、、：＊？＂＜＞｜".charAt(at) : c < 32 ? ' ' : c);
        }
        String s = out.toString().strip().replaceFirst("[. ]+$", "");
        return s.isEmpty() ? "song" : s.length() > 120 ? s.substring(0, 120).strip() : s;
    }

    /**
     * 复制一份到收件箱，名字写成“歌名 - 歌手”。同名的不覆盖，内容一样就当作已经有了。
     *
     * 后来找到的歌词按录音的摘要另外存着，换了地方照样认得，不必一起复制。
     *
     * @return 存成了什么名字。已经有了时为 null
     */
    public String save(Song song, Path inbox) throws IOException {
        Files.createDirectories(inbox);
        String audio = song.audio().getFileName().toString(), type = audio.substring(audio.lastIndexOf('.')), stem = safe(song.stem()), name = stem;
        for (int i = 2; ; i++) {
            Path there = inbox.resolve(name + type);
            if (Files.exists(there) && Files.size(there) == Files.size(song.audio()) && Files.mismatch(there, song.audio()) < 0) return null;
            if (taken(inbox, name)) name = stem + " (" + i + ")";
            else break;
        }
        Files.copy(song.audio(), inbox.resolve(name + type));
        if (song.lyrics() != null) Files.copy(song.lyrics(), inbox.resolve(name + ".lrc"));
        if (song.cover() != null) {
            String cover = song.cover().getFileName().toString();
            Files.copy(song.cover(), inbox.resolve(name + cover.substring(cover.lastIndexOf('.'))));
        }
        return name + type;
    }

    /** 只要有任何一个同名文件就换名字，免得和别的歌的歌词配错。 */
    private static boolean taken(Path inbox, String name) throws IOException {
        String wanted = name.toLowerCase(Locale.ROOT) + ".";
        try (Stream<Path> all = Files.list(inbox)) {
            return all.anyMatch(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).startsWith(wanted));
        }
    }

    /** 超过上限时，整格整格地删，先删最久没听的。十分钟内用过的先留着，多半正在放。 */
    public void trim(long most) {
        record Kept(Path home, long size, long used) {}
        List<Kept> all = new ArrayList<>();
        for (Site site : Site.values()) {
            for (Path home : list(root.resolve(site.name().toLowerCase(Locale.ROOT)))) {
                try {
                    long size = 0;
                    for (Path f : list(home)) size += Files.size(f);
                    Path mark = home.resolve(ABOUT);
                    all.add(new Kept(home, size, Files.getLastModifiedTime(Files.exists(mark) ? mark : home).toMillis()));
                } catch (IOException ignored) {
                    // 刚好被删掉的，不用算。
                }
            }
        }
        long left = all.stream().mapToLong(Kept::size).sum();
        all.sort(Comparator.comparingLong(Kept::used));
        for (Kept k : all) {
            if (left <= most || System.currentTimeMillis() - k.used < 600_000) return;
            drop(k.home);
            left -= k.size;
        }
    }

    private static List<Path> list(Path folder) {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> all = Files.list(folder)) {
            return all.toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** 没有取成时，把空着的那一格去掉。里面还有东西就留着，也许另一次正取到一半。 */
    static void empty(Path home) { if (list(home).isEmpty()) delete(home); }

    private static void drop(Path home) {
        for (Path f : list(home)) delete(f);
        delete(home);
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            SkyChorus.LOG.warn("[SkyChorus] 缓存 {} 删不掉，{}", file.getFileName(), e.getMessage());
        }
    }
}
