package dev.skychorus;

import com.google.gson.JsonParser;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

/** 测试里反复要用的小文件，内容都是当场生成的。 */
public final class Fixtures {
    public static final String WORDS = "[00:01.00]风停在操场尽头\n[00:03.00]我们抬头等一句歌\n";

    private Fixtures() {}

    /** 8 kHz 单声道 8 位的噪声。seed 不同，内容就不同。 */
    public static byte[] wav(int seconds, int seed) {
        byte[] noise = new byte[seconds * 8000];
        new Random(seed).nextBytes(noise);
        return ByteBuffer.allocate(44 + noise.length).order(ByteOrder.LITTLE_ENDIAN).putInt(0x46464952).putInt(36 + noise.length).putInt(0x45564157)
                .putInt(0x20746D66).putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(8000).putShort((short)1).putShort((short)8)
                .putInt(0x61746164).putInt(noise.length).put(noise).array();
    }

    public static Path put(Path folder, String name, byte[] data) throws IOException {
        Files.createDirectories(folder);
        return Files.write(folder.resolve(name), data);
    }

    public static Path put(Path folder, String name, String text) throws IOException { return put(folder, name, text.getBytes(StandardCharsets.UTF_8)); }

    public static Part part(Path file) throws IOException { return new Part(Sha256.of(file), Part.type(file.getFileName().toString()), Files.size(file)); }
    public static Part part(byte[] data, String type) { return new Part(Sha256.of(data), type, data.length); }

    /** 让这个进程改说一种语言，读的是模组自己的语言文件。找不到的键照原样给出，和游戏里一样。 */
    public static void speak(String code) {
        Map<String, String> words = words(code);
        Language.inject(new Language() {
            @Override public String getOrDefault(String key, String fallback) { return words.getOrDefault(key, fallback); }
            @Override public boolean has(String key) { return words.containsKey(key); }
            @Override public Map<String, String> getLanguageData() { return words; }
            @Override public boolean isDefaultRightToLeft() { return false; }
            @Override public FormattedCharSequence getVisualOrder(FormattedText text) { throw new UnsupportedOperationException(); }
        });
    }

    public static Map<String, String> words(String code) {
        Map<String, String> words = new LinkedHashMap<>();
        try (var in = new InputStreamReader(Fixtures.class.getResourceAsStream("/assets/skychorus/lang/" + code + ".json"), StandardCharsets.UTF_8)) {
            JsonParser.parseReader(in).getAsJsonObject().entrySet().forEach(e -> words.put(e.getKey(), e.getValue().getAsString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return words;
    }
}
