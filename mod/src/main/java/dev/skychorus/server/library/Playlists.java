package dev.skychorus.server.library;

import com.mojang.serialization.Codec;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 公共歌单，一份一个文件，里面只有曲目编号。修改只在曲库线程上进行，查询给出快照。 */
public final class Playlists {
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,30}");
    private static final Codec<List<String>> TRACKS = Codec.STRING.listOf(0, 5_000).fieldOf("tracks").codec();
    private final ServerFolder folder;
    private volatile Map<String, List<String>> all = Map.of();

    Playlists(ServerFolder folder) { this.folder = folder; }

    void load() throws IOException {
        Map<String, List<String>> found = new TreeMap<>();
        if (!Files.isDirectory(folder.playlists())) return;
        List<Path> files;
        try (var list = Files.list(folder.playlists())) {
            files = list.filter(f -> f.toString().endsWith(".json")).toList();
        }
        for (Path file : files) {
            String name = file.getFileName().toString().replaceFirst("\\.json$", "");
            try {
                if (NAME.matcher(name).matches()) found.put(name, ServerFolder.read(file, TRACKS));
            } catch (IOException e) {
                SkyChorus.LOG.error("[SkyChorus] 歌单 {} 读不了，已跳过：{}", name, e.getMessage());
            }
        }
        all = found;
    }

    public Map<String, List<String>> all() { return all; }

    /** 没有这份歌单时为空。 */
    public List<String> tracks(String name) { return all.getOrDefault(name, List.of()); }

    /** 加在末尾。歌单不存在时新建。 */
    public void add(String name, String track) throws IOException {
        if (!NAME.matcher(name).matches()) throw Told.io("list.name");
        List<String> next = new ArrayList<>(tracks(name));
        next.add(track);
        put(name, next);
    }

    /** 去掉一首。去掉最后一首时，歌单也一起没了。 */
    public void remove(String name, String track) throws IOException {
        List<String> next = new ArrayList<>(tracks(name));
        if (!next.removeIf(track::equals)) throw Told.io("list.track");
        put(name, next);
    }

    /** 曲目下架后，从每份歌单里去掉。 */
    void forget(String track) throws IOException { for (var list : all.entrySet()) if (list.getValue().contains(track)) remove(list.getKey(), track); }

    private void put(String name, List<String> tracks) throws IOException {
        Path file = folder.playlists().resolve(name + ".json");
        Map<String, List<String>> next = new TreeMap<>(all);
        if (tracks.isEmpty()) {
            Files.deleteIfExists(file);
            next.remove(name);
        } else {
            ServerFolder.write(file, TRACKS, List.copyOf(tracks));
            next.put(name, List.copyOf(tracks));
        }
        all = next;
    }
}
