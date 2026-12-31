package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.song.Sha256;
import java.util.ArrayList;
import java.util.List;

/**
 * 世界广播里的一首歌，开播时就冻结成某一版。只说明是哪一首，不带内容，也不含本机路径。
 * 听的人凭摘要在自己这边找，没有的再向服务器要。
 *
 * @param hash    录音内容的 SHA-256
 * @param file    文件名，含扩展名
 * @param size    录音的字节数，不知道时为 0
 * @param track   公共曲库里的编号。房主直接放自己收件箱里的歌时为空
 * @param version 曲库里这份歌词是第几版
 */
public record SongRef(String hash, String file, String title, long durationMs, long size, String track, int version, Sheet sheet) {
    private static final int LONGEST = 256;
    public static final Codec<SongRef> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("hash").forGetter(SongRef::hash),
            Codec.STRING.fieldOf("file").forGetter(SongRef::file),
            Codec.STRING.fieldOf("title").forGetter(SongRef::title),
            Codec.LONG.fieldOf("duration").forGetter(SongRef::durationMs),
            Codec.LONG.optionalFieldOf("size", 0L).forGetter(SongRef::size),
            Codec.STRING.optionalFieldOf("track", "").forGetter(SongRef::track),
            Codec.INT.optionalFieldOf("version", 0).forGetter(SongRef::version),
            Sheet.CODEC.optionalFieldOf("sheet", Sheet.NONE).forGetter(SongRef::sheet)).apply(i, SongRef::new));

    /** 只有录音，没有登记过歌词。 */
    public SongRef(String hash, String file, String title, long durationMs) { this(hash, file, title, durationMs, 0, "", 0, Sheet.NONE); }

    /** 只凭编号点歌。其余内容由服务器从曲库里补全。 */
    public static SongRef track(String id, String title) { return new SongRef("", "", title, 0, 0, id, 0, Sheet.NONE); }

    public Part audio() { return new Part(hash, Part.type(file), size); }

    /** 听这首歌要用到的全部内容，录音排在第一。 */
    public List<Part> parts() {
        List<Part> out = new ArrayList<>(List.of(audio()));
        out.addAll(sheet.parts());
        return out;
    }

    /** 文件名里不允许出现路径，时长要合理。 */
    public boolean sane() {
        return Sha256.valid(hash) && !file.isEmpty() && file.length() <= LONGEST && title.length() <= LONGEST && track.length() <= 32
                && file.chars().noneMatch(c -> c == '/' || c == '\\' || c == ':' || c < 32)
                && durationMs > 0 && durationMs <= 6 * 3_600_000L && size >= 0 && Part.AUDIO.contains(Part.type(file)) && sheet.sane();
    }
}
