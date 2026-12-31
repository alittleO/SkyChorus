package dev.skychorus.server.library;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;

/** 服务端数据放在哪里，以及怎样安全地读写其中的 JSON。目录划分见 docs/文件布局.md。 */
public record ServerFolder(Path root) {
    /** 默认在服务端运行目录下。开发时用 -Dskychorus.server 指定别处。 */
    static ServerFolder of(Path run, String chosen) {
        return new ServerFolder(chosen == null || chosen.isBlank() ? run.resolve("skychorus").resolve("server") : Path.of(chosen.strip()));
    }

    Path config() { return root.resolve("config.json"); }
    Path inbox() { return root.resolve("inbox"); }
    Path pending() { return root.resolve("pending"); }
    Path recordings() { return root.resolve("library").resolve("recordings"); }
    Path texts() { return root.resolve("library").resolve("texts"); }
    Path covers() { return root.resolve("library").resolve("covers"); }
    Path tracks() { return root.resolve("library").resolve("tracks"); }
    Path playlists() { return root.resolve("playlists"); }
    Path stations() { return root.resolve("stations"); }
    Path derived() { return root.resolve("derived"); }

    void create() throws IOException {
        for (Path p : List.of(inbox(), pending(), recordings(), texts(), covers(), tracks(), playlists(), stations(), derived())) Files.createDirectories(p);
    }

    /** 先写到旁边再改名，中途断电也不会留下半个文件。 */
    static void write(Path file, JsonElement json) throws IOException {
        Files.createDirectories(file.getParent());
        Path next = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(next, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json) + "\n");
        try {
            Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static <T> void write(Path file, Codec<T> codec, T value) throws IOException {
        write(file, codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow());
    }

    /** @throws IOException 文件读不了，或者内容不对 */
    static <T> T read(Path file, Codec<T> codec) throws IOException {
        try {
            return codec.parse(JsonOps.INSTANCE, JsonParser.parseString(Files.readString(file))).getOrThrow(IOException::new);
        } catch (JsonParseException | IllegalArgumentException e) {
            throw Told.io("store.json", file.getFileName());
        }
    }

    /** 删掉一个目录和里面的文件。只用在自己建的投稿目录上。 */
    static void delete(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return;
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) {
            files = list.toList();
        }
        for (Path file : files) Files.delete(file);
        Files.delete(folder);
    }
}
