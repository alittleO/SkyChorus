package dev.skychorus.client.config;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 存个人设置的 JSON 文件。 */
final class JsonFile {
    private JsonFile() {}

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

    /** 手改坏的文件留一份，下次保存才不会把内容弄丢。返回留在哪里。 */
    static Path aside(Path file) {
        Path kept = file.resolveSibling(file.getFileName().toString().replace(".json", ".damaged.json"));
        try {
            Files.copy(file, kept, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // 备份不了也不影响使用默认设置。
        }
        return kept;
    }
}
