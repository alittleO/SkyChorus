package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.song.Sha256;
import java.util.List;
import java.util.Locale;

/**
 * 一份内容：录音、歌词、译文、演出标记或封面。只说是什么，不带内容，也不含任何路径。
 *
 * @param hash 内容的 SHA-256
 * @param type 不带点的扩展名
 * @param size 字节数，旧存档里没有记时为 0
 */
public record Part(String hash, String type, long size) {
    /** 没有这一项。 */
    public static final Part NONE = new Part("", "", 0);
    public static final List<String> AUDIO = List.of("flac", "ogg", "mp3", "wav", "opus", "m4a", "aac"), WORDS = List.of("ttml", "lrc"),
            SHOWS = List.of("json"), IMAGES = List.of("jpg", "png");
    public static final Codec<Part> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("hash").forGetter(Part::hash),
            Codec.STRING.fieldOf("type").forGetter(Part::type),
            Codec.LONG.fieldOf("size").forGetter(Part::size)).apply(i, Part::new));

    public boolean present() { return !hash.isEmpty(); }

    /** 存在磁盘上的名字。只由摘要和认得的类型组成，可以放心拼进路径。 */
    public String file() {
        if (!sane()) throw new IllegalArgumentException("not a valid part");
        return hash + "." + type;
    }

    public boolean sane() {
        return Sha256.valid(hash) && size >= 0 && (AUDIO.contains(type) || WORDS.contains(type) || SHOWS.contains(type) || IMAGES.contains(type));
    }

    /** 从文件名认类型。认不出时为空。 */
    public static String type(String file) {
        String type = file.substring(file.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return type.equals("jpeg") ? "jpg" : type;
    }
}
