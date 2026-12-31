package dev.skychorus.common.library;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.station.SongRef;
import java.util.List;
import java.util.Locale;

/**
 * 服务端给一个玩家看的曲库。普通投稿人只看得到自己的稿子。
 *
 * @param total   符合搜索的曲目一共有多少，tracks 只装得下前一部分
 * @param pending 等着审核的稿子
 * @param inbox   server/inbox 里还没发布的文件
 * @param mine    自己投过的稿子
 * @param sources 服主允许投稿的在线来源，都是域名
 */
public record Catalog(List<Entry> tracks, int total, List<Paper> pending, List<String> inbox, List<Paper> mine, List<String> sources) {
    public static final Catalog EMPTY = new Catalog(List.of(), 0, List.of(), List.of(), List.of(), List.of());
    /** 一次最多列出多少项。 */
    public static final int MOST = 200;

    /** 公共曲库里的一首。song 是现行版本。 */
    public record Entry(SongRef song, String artist, int versions) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(SongRef.CODEC.fieldOf("song").forGetter(Entry::song),
                Codec.STRING.fieldOf("artist").forGetter(Entry::artist), Codec.INT.fieldOf("versions").forGetter(Entry::versions)).apply(i, Entry::new));
    }

    /** 上传中、待审核、已通过、已退回。 */
    public enum Stage { UPLOADING, PENDING, APPROVED, REJECTED }

    /**
     * 一份稿子。
     *
     * @param by     投稿人的名字
     * @param reason 退回的原因
     * @param source 录音从哪个网址取来，由投稿的人填报。自己的录音为空
     */
    public record Paper(String id, String by, Stage stage, SongRef song, String artist, boolean wordsOnly, String reason, String source) {
        private static final Codec<Stage> STAGE = Codec.STRING.xmap(s -> Stage.valueOf(s.toUpperCase(Locale.ROOT)), s -> s.name().toLowerCase(Locale.ROOT));
        public static final Codec<Paper> CODEC = RecordCodecBuilder.create(i -> i.group(Codec.STRING.fieldOf("id").forGetter(Paper::id),
                Codec.STRING.fieldOf("by").forGetter(Paper::by), STAGE.fieldOf("stage").forGetter(Paper::stage),
                SongRef.CODEC.fieldOf("song").forGetter(Paper::song), Codec.STRING.fieldOf("artist").forGetter(Paper::artist),
                Codec.BOOL.fieldOf("words_only").forGetter(Paper::wordsOnly), Codec.STRING.fieldOf("reason").forGetter(Paper::reason),
                Codec.STRING.optionalFieldOf("source", "").forGetter(Paper::source)).apply(i, Paper::new));
    }

    public static final Codec<Catalog> CODEC = RecordCodecBuilder.create(i -> i.group(
            Entry.CODEC.listOf().fieldOf("tracks").forGetter(Catalog::tracks), Codec.INT.fieldOf("total").forGetter(Catalog::total),
            Paper.CODEC.listOf().fieldOf("pending").forGetter(Catalog::pending), Codec.STRING.listOf().fieldOf("inbox").forGetter(Catalog::inbox),
            Paper.CODEC.listOf().fieldOf("mine").forGetter(Catalog::mine),
            Codec.STRING.listOf().optionalFieldOf("sources", List.of()).forGetter(Catalog::sources)).apply(i, Catalog::new));
}
