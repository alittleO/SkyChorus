package dev.skychorus.server.library;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import java.util.ArrayList;
import java.util.List;

/**
 * 公共曲库里的一首歌，存成 library/tracks/编号.json。录音不变，歌词可以有许多版，最后一版是现行的。
 *
 * @param from 谁放进来的
 * @param at   什么时候，ISO 格式
 */
public record Track(String id, String title, String artist, String album, long durationMs, Part audio, List<Edition> editions, boolean retired, String from, String at) {
    /** 歌词、译文、演出标记和封面的一个版本。 */
    public record Edition(int number, Sheet sheet, String from, String at) {
        static final Codec<Edition> CODEC = RecordCodecBuilder.create(i -> i.group(Codec.INT.fieldOf("number").forGetter(Edition::number),
                Sheet.CODEC.fieldOf("sheet").forGetter(Edition::sheet), Codec.STRING.optionalFieldOf("from", "").forGetter(Edition::from),
                Codec.STRING.optionalFieldOf("at", "").forGetter(Edition::at)).apply(i, Edition::new));
    }

    static final Codec<Track> CODEC = RecordCodecBuilder.<Track>create(i -> i.group(
            Codec.STRING.fieldOf("id").forGetter(Track::id), Codec.STRING.fieldOf("title").forGetter(Track::title),
            Codec.STRING.optionalFieldOf("artist", "").forGetter(Track::artist), Codec.STRING.optionalFieldOf("album", "").forGetter(Track::album),
            Codec.LONG.fieldOf("duration").forGetter(Track::durationMs), Part.CODEC.fieldOf("audio").forGetter(Track::audio),
            Edition.CODEC.listOf(1, 10_000).fieldOf("editions").forGetter(Track::editions), Codec.BOOL.optionalFieldOf("retired", false).forGetter(Track::retired),
            Codec.STRING.optionalFieldOf("from", "").forGetter(Track::from), Codec.STRING.optionalFieldOf("at", "").forGetter(Track::at)).apply(i, Track::new))
            .validate(t -> t.ref().sane() ? com.mojang.serialization.DataResult.success(t) : com.mojang.serialization.DataResult.error(() -> "incomplete track"));

    public Edition current() { return editions.getLast(); }

    /** 冻结现行版本，用来开播。之后曲库再怎么改，已经开播的这一份都不变。 */
    public SongRef ref() {
        return new SongRef(audio.hash(), clean(title) + "." + audio.type(), title, durationMs, audio.size(), id, current().number, current().sheet);
    }

    /** 每个版本用到的全部内容。正在广播旧版本时，那一版也还要能取到。 */
    List<Part> parts() {
        List<Part> out = new ArrayList<>(List.of(audio));
        editions.forEach(e -> out.addAll(e.sheet.parts()));
        return out;
    }

    Track with(Edition next) {
        List<Edition> all = new ArrayList<>(editions);
        all.add(next);
        return new Track(id, title, artist, album, durationMs, audio, List.copyOf(all), retired, from, at);
    }

    Track retire() { return new Track(id, title, artist, album, durationMs, audio, editions, true, from, at); }

    /** 歌名里不能用在文件名里的字换成空格。 */
    private static String clean(String title) {
        String name = title.replaceAll("[/\\\\:\\p{Cntrl}]", " ").strip();
        return name.isEmpty() ? "song" : name.length() > 200 ? name.substring(0, 200) : name;
    }
}
