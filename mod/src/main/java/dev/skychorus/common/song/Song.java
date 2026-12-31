package dev.skychorus.common.song;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 同一目录里同名的一组文件。除了 audio 都可以为 null，只有歌词的一组连 audio 也没有。lyrics 是 .ttml 或 .lrc，translation 是 .zh.lrc。 */
public record Song(String stem, Path audio, Path lyrics, Path translation, Path show, Path cover) {
    public static final List<String> PLAYABLE = List.of(".flac", ".ogg", ".mp3", ".wav", ".opus", ".m4a", ".aac");

    public String file() { return audio.getFileName().toString(); }

    /** 目录里的文件，键是小写的文件名。目录不存在时为空。 */
    public static Map<String, Path> files(Path folder) throws IOException {
        Map<String, Path> files = new LinkedHashMap<>();
        if (!Files.isDirectory(folder)) return files;
        try (var list = Files.list(folder)) {
            list.filter(Files::isRegularFile).forEach(f -> files.put(f.getFileName().toString().toLowerCase(Locale.ROOT), f));
        }
        return files;
    }

    /** 把一个目录里的录音和它们的同名文件配好，按文件名排序。键是小写的文件名。 */
    public static Map<String, Song> pair(Map<String, Path> files) {
        Map<String, Song> found = new TreeMap<>();
        files.forEach((key, file) -> {
            String stem = stem(key, PLAYABLE);
            if (stem == null) return;
            found.put(key, new Song(file.getFileName().toString().substring(0, stem.length()), file,
                    any(files, stem, ".ttml", ".lrc"), any(files, stem, ".zh.lrc"), any(files, stem, ".show.json"),
                    any(files, stem, ".jpg", ".jpeg", ".png")));
        });
        return found;
    }

    /** 去掉扩展名的文件名。扩展名不在 types 里时为 null。 */
    public static String stem(String name, List<String> types) {
        for (String type : types) if (name.endsWith(type)) return name.substring(0, name.length() - type.length());
        return null;
    }

    /** 只有歌词、没有同名录音的。它们不能播，跟随电脑播放器时才用得上。audio 为 null。 */
    public static List<Song> unsung(Map<String, Path> files) {
        Map<String, Song> found = new TreeMap<>();
        files.forEach((key, file) -> {
            String stem = stem(key, List.of(".ttml", ".lrc"));
            if (stem == null || stem.endsWith(".zh") || any(files, stem, PLAYABLE.toArray(String[]::new)) != null) return;
            found.putIfAbsent(stem, new Song(file.getFileName().toString().substring(0, stem.length()), null, any(files, stem, ".ttml", ".lrc"), any(files, stem, ".zh.lrc"), null, null));
        });
        return List.copyOf(found.values());
    }

    /** 排在前面的扩展名优先。 */
    private static Path any(Map<String, Path> files, String stem, String... types) {
        for (String type : types) if (files.containsKey(stem + type)) return files.get(stem + type);
        return null;
    }
}
