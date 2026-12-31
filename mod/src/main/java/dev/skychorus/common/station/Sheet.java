package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.stream.Stream;

/** 一次广播冻结下来的歌词、译文、演出标记和封面。中途曲库里换了新版本，正在听的人不受影响。 */
public record Sheet(Part lyrics, Part translation, Part show, Part cover) {
    public static final Sheet NONE = new Sheet(Part.NONE, Part.NONE, Part.NONE, Part.NONE);
    public static final Codec<Sheet> CODEC = RecordCodecBuilder.create(i -> i.group(
            Part.CODEC.optionalFieldOf("lyrics", Part.NONE).forGetter(Sheet::lyrics),
            Part.CODEC.optionalFieldOf("translation", Part.NONE).forGetter(Sheet::translation),
            Part.CODEC.optionalFieldOf("show", Part.NONE).forGetter(Sheet::show),
            Part.CODEC.optionalFieldOf("cover", Part.NONE).forGetter(Sheet::cover)).apply(i, Sheet::new));

    /** 其中实际有的几份。 */
    public List<Part> parts() { return Stream.of(lyrics, translation, show, cover).filter(Part::present).toList(); }

    /** 每一项要么没有，要么类型对得上。 */
    public boolean sane() {
        return fits(lyrics, Part.WORDS) && fits(translation, Part.WORDS) && fits(show, Part.SHOWS) && fits(cover, Part.IMAGES);
    }

    private static boolean fits(Part part, List<String> types) { return !part.present() || part.sane() && types.contains(part.type()); }
}
