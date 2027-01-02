package dev.skychorus.common.library;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.station.SongRef;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** 玩家对公共曲库的一个请求。由客户端发出，在服务端检查权限后生效。 */
public sealed interface LibraryAction {
    /** 看看曲库里有什么。之后有变化，服务端会主动再发。 */
    record Browse(String search) implements LibraryAction {}
    /**
     * @param wordsOnly 只投歌词，绑定到曲库里已有的同一份录音
     * @param source    录音是从哪个网址取来的，自己的录音为空。服务端只拿它对照名单、给审核的人看，从不去打开
     */
    record Submit(SongRef song, String artist, boolean wordsOnly, int ticket, String source) implements LibraryAction {
        // 旧客户端没有回执编号。
        public Submit(SongRef song, String artist, boolean wordsOnly) { this(song, artist, wordsOnly, 0, ""); }
    }
    /** 投稿的人自己撤回。 */
    record Withdraw(String submission) implements LibraryAction {}
    record Approve(String submission) implements LibraryAction {}
    record Reject(String submission, String reason) implements LibraryAction {}
    /** 把 server/inbox 里的一首发布到公共曲库。 */
    record Publish(String file) implements LibraryAction {}
    record Retire(String track) implements LibraryAction {}
    /** 改投稿的单曲上限，只有管理员可以。0.7.2 和更早的服务端不认识它，先看清对面会不会再发。 */
    record Limit(int songMiB) implements LibraryAction {}

    Codec<LibraryAction> CODEC = Codecs.ALL;

    final class Codecs {
        private static final Map<String, MapCodec<? extends LibraryAction>> BY_NAME = new LinkedHashMap<>();
        private static final Map<Class<?>, String> NAMES = new LinkedHashMap<>();

        private static <A extends LibraryAction> void add(String name, Class<A> type, MapCodec<A> codec) {
            BY_NAME.put(name, codec);
            NAMES.put(type, name);
        }

        private static <A extends LibraryAction> MapCodec<A> one(String field, Function<A, String> get, Function<String, A> make) {
            return RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf(field).forGetter(get)).apply(i, make));
        }

        static {
            add("browse", Browse.class, one("search", Browse::search, Browse::new));
            add("submit", Submit.class, RecordCodecBuilder.mapCodec(i -> i.group(SongRef.CODEC.fieldOf("song").forGetter(Submit::song),
                    Codec.STRING.optionalFieldOf("artist", "").forGetter(Submit::artist),
                    Codec.BOOL.optionalFieldOf("words_only", false).forGetter(Submit::wordsOnly),
                    Codec.INT.optionalFieldOf("ticket", 0).forGetter(Submit::ticket),
                    Codec.STRING.optionalFieldOf("source", "").forGetter(Submit::source)).apply(i, Submit::new)));
            add("withdraw", Withdraw.class, one("submission", Withdraw::submission, Withdraw::new));
            add("approve", Approve.class, one("submission", Approve::submission, Approve::new));
            add("reject", Reject.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf("submission").forGetter(Reject::submission),
                    Codec.STRING.optionalFieldOf("reason", "").forGetter(Reject::reason)).apply(i, Reject::new)));
            add("publish", Publish.class, one("file", Publish::file, Publish::new));
            add("retire", Retire.class, one("track", Retire::track, Retire::new));
            add("limit", Limit.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.INT.fieldOf("song_mib").forGetter(Limit::songMiB)).apply(i, Limit::new)));
        }

        private static final Codec<LibraryAction> ALL = Codec.STRING.<String>comapFlatMap(
                name -> BY_NAME.containsKey(name) ? DataResult.success(name) : DataResult.error(() -> "unknown request " + name), name -> name)
                .dispatch("do", a -> NAMES.get(a.getClass()), BY_NAME::get);

        private Codecs() {}
    }
}
