package dev.skychorus.common.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.SpeakerBook;
import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 在主线程上处理的几种消息。内容都用各自的 Codec 描述。 */
public final class Payloads {
    private Payloads() {}

    /**
     * 刚进服时说明这台服务器的情况。
     *
     * @param server 服务器编号，客户端据此把缓存分开放
     * @param mirror 服主另外放歌的网址，没有时为空
     * @param purge  已经下架、该从缓存里删掉的内容
     */
    public record Welcome(String server, String mirror, Limits limits, List<String> purge) implements CustomPacketPayload {
        public static final Type<Welcome> TYPE = name("welcome");
        public static final StreamCodec<ByteBuf, Welcome> CODEC = ByteBufCodecs.fromCodec(RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("server").forGetter(Welcome::server),
                Codec.STRING.optionalFieldOf("mirror", "").forGetter(Welcome::mirror),
                Limits.CODEC.fieldOf("limits").forGetter(Welcome::limits),
                Codec.STRING.listOf().optionalFieldOf("purge", List.of()).forGetter(Welcome::purge)).apply(i, Welcome::new)));

        @Override
        public Type<Welcome> type() { return TYPE; }
    }

    /** 投稿的上限。 */
    public record Limits(int songMiB, int minutes, int textKiB) {
        /** 单曲上限能设成多少 MiB。 */
        public static final int MIN_SONG = 1, MAX_SONG = 512;
        static final Codec<Limits> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("song").forGetter(Limits::songMiB), Codec.INT.fieldOf("minutes").forGetter(Limits::minutes),
                Codec.INT.fieldOf("text").forGetter(Limits::textKiB)).apply(i, Limits::new));
    }

    /**
     * 世界上有哪些音响，正在广播什么。进入世界时发一次，之后有变化才发。
     *
     * @param control 收到的人能不能操作世界广播和审核曲目
     * @param submit  收到的人能不能投稿
     * @param admin   收到的人是不是管理员，能改投稿的上限
     * @param limits  投稿的上限。0.7.2 和更早的服务端不在这里说，没有这一项
     */
    public record State(SpeakerBook.Snapshot book, List<Broadcast> air, boolean control, boolean submit, boolean admin, Optional<Limits> limits) implements CustomPacketPayload {
        public static final Type<State> TYPE = name("station");
        public static final StreamCodec<ByteBuf, State> CODEC = ByteBufCodecs.fromCodec(RecordCodecBuilder.create(i -> i.group(
                SpeakerBook.Snapshot.CODEC.fieldOf("book").forGetter(State::book),
                Broadcast.CODEC.listOf().fieldOf("air").forGetter(State::air),
                Codec.BOOL.fieldOf("control").forGetter(State::control),
                Codec.BOOL.fieldOf("submit").forGetter(State::submit),
                Codec.BOOL.optionalFieldOf("admin", false).forGetter(State::admin),
                Limits.CODEC.optionalFieldOf("limits").forGetter(State::limits)).apply(i, State::new)));

        @Override
        public Type<State> type() { return TYPE; }
    }

    /** 客户端请求服务端执行一个动作。权限由服务端检查。 */
    public record Act(Action action) implements CustomPacketPayload {
        public static final Type<Act> TYPE = name("action");
        public static final StreamCodec<ByteBuf, Act> CODEC = ByteBufCodecs.fromCodec(Action.CODEC).map(Act::new, Act::action);

        @Override
        public Type<Act> type() { return TYPE; }
    }

    /** 客户端查看曲库、投稿或审核。权限由服务端检查。 */
    public record Ask(LibraryAction action) implements CustomPacketPayload {
        public static final Type<Ask> TYPE = name("library");
        public static final StreamCodec<ByteBuf, Ask> CODEC = ByteBufCodecs.fromCodec(LibraryAction.CODEC).map(Ask::new, Ask::action);

        @Override
        public Type<Ask> type() { return TYPE; }
    }

    /**
     * 把一首在线歌刻进身上的空白 NetMusic 唱片。能不能刻由服务端决定。0.7.4 起才有，旧服务端收不到。
     *
     * @param url     别人的电脑也取得到的网址
     * @param seconds 有多长
     */
    public record Burn(String url, String name, List<String> artists, int seconds) implements CustomPacketPayload {
        /** 各样最长写多少，客户端发之前先截短。 */
        public static final int URL = 1000, NAME = 200, ARTIST = 100, ARTISTS = 16;
        public static final Type<Burn> TYPE = Payloads.name("burn");
        public static final StreamCodec<ByteBuf, Burn> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(URL), Burn::url, ByteBufCodecs.stringUtf8(NAME), Burn::name,
                ByteBufCodecs.stringUtf8(ARTIST).apply(ByteBufCodecs.list(ARTISTS)), Burn::artists, ByteBufCodecs.VAR_INT, Burn::seconds, Burn::new);

        @Override
        public Type<Burn> type() { return TYPE; }
    }

    /** 投稿回执。受理时带稿件编号，结束或拒绝时编号为空。和取件请求在同一网络线程顺序处理。 */
    public record Upload(int ticket, String submission, boolean wordsOnly) implements CustomPacketPayload {
        public static final Type<Upload> TYPE = name("upload");
        public static final StreamCodec<ByteBuf, Upload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Upload::ticket, ByteBufCodecs.stringUtf8(8), Upload::submission,
                ByteBufCodecs.BOOL, Upload::wordsOnly, Upload::new);

        @Override
        public Type<Upload> type() { return TYPE; }
    }

    /** 对方看得到的那部分曲库。 */
    public record Shelf(Catalog catalog) implements CustomPacketPayload {
        public static final Type<Shelf> TYPE = name("catalog");
        public static final StreamCodec<ByteBuf, Shelf> CODEC = ByteBufCodecs.fromCodec(Catalog.CODEC).map(Shelf::new, Shelf::catalog);

        @Override
        public Type<Shelf> type() { return TYPE; }
    }

    /** 这些内容下架了，从这台服务器的缓存里删掉。 */
    public record Purge(List<String> hashes) implements CustomPacketPayload {
        public static final Type<Purge> TYPE = name("purge");
        public static final StreamCodec<ByteBuf, Purge> CODEC = ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list()).map(Purge::new, Purge::hashes);

        @Override
        public Type<Purge> type() { return TYPE; }
    }

    /**
     * 请求有了结果，或者被拒绝，用一句话告诉玩家。
     *
     * @param keep 值得留在聊天栏里，以后还能翻到
     */
    public record Note(Component text, boolean keep) implements CustomPacketPayload {
        public static final Type<Note> TYPE = name("note");
        public static final StreamCodec<ByteBuf, Note> CODEC = StreamCodec.composite(
                ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC, Note::text, ByteBufCodecs.BOOL, Note::keep, Note::new);

        @Override
        public Type<Note> type() { return TYPE; }
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> name(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, name));
    }
}
