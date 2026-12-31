package dev.skychorus.client.lyrics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Sha256;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 找来的歌词，按录音内容的摘要存放。换文件名、移动文件都认得，也不会写到收件箱里。
 * 整个目录可以随时删掉，之后需要时会重新查找。
 */
public final class LyricStore {
    /** @param bound 玩家亲自确认过，优先级高于同名文件 */
    public record Saved(LyricMatch match, boolean bound) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Path folder;

    public LyricStore(Path gameDirectory) {
        folder = gameDirectory.resolve("skychorus").resolve("client").resolve("cache").resolve("lyrics");
    }

    /** 从来没有存过东西，就不必为了查找去算摘要。 */
    public boolean isEmpty() {
        try (var files = Files.list(folder)) {
            return files.findAny().isEmpty();
        } catch (IOException e) {
            return true;
        }
    }

    /** 没有存过，或文件坏了时返回 null。 */
    public Saved load(String key) {
        Path file = file(key);
        try {
            Saved saved = Files.exists(file) ? GSON.fromJson(Files.readString(file), Saved.class) : null;
            return saved == null || saved.match == null ? null : saved;
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    public void save(String key, Saved saved) throws IOException {
        Files.createDirectories(folder);
        Path next = folder.resolve(key + ".tmp");
        Files.writeString(next, GSON.toJson(saved));
        Files.move(next, file(key), StandardCopyOption.REPLACE_EXISTING);
    }

    public boolean forget(String key) throws IOException { return Files.deleteIfExists(file(key)); }

    private Path file(String key) {
        if (!Sha256.valid(key)) throw Told.bad("store.digest");
        return folder.resolve(key + ".json");
    }
}
