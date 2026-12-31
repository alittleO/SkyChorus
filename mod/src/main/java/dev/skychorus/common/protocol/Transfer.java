package dev.skychorus.common.protocol;

import dev.skychorus.SkyChorus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 传内容用的几种消息，两个方向通用。谁要谁开口，对面只发得到允许的内容。id 由要的一方编号。 */
public sealed interface Transfer extends CustomPacketPayload {
    int id();

    /** 要这份内容，从第 from 个字节开始。 */
    record Fetch(int id, String hash, long from) implements Transfer {
        public static final Type<Fetch> TYPE = name("fetch");
        public static final StreamCodec<ByteBuf, Fetch> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Fetch::id,
                ByteBufCodecs.stringUtf8(64), Fetch::hash, ByteBufCodecs.VAR_LONG, Fetch::from, Fetch::new);

        @Override
        public Type<Fetch> type() { return TYPE; }
    }

    record Chunk(int id, long offset, byte[] data) implements Transfer {
        public static final Type<Chunk> TYPE = name("chunk");
        public static final StreamCodec<ByteBuf, Chunk> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Chunk::id,
                ByteBufCodecs.VAR_LONG, Chunk::offset, ByteBufCodecs.byteArray(ChunkSender.CHUNK), Chunk::data, Chunk::new);

        @Override
        public Type<Chunk> type() { return TYPE; }
    }

    /** 已经收到第几个字节。 */
    record Ack(int id, long upTo) implements Transfer {
        public static final Type<Ack> TYPE = name("ack");
        public static final StreamCodec<ByteBuf, Ack> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Ack::id,
                ByteBufCodecs.VAR_LONG, Ack::upTo, Ack::new);

        @Override
        public Type<Ack> type() { return TYPE; }
    }

    /**
     * 到此为止。
     *
     * @param refused 发的一方给不了，否则是要的一方不要了
     */
    record Stop(int id, boolean refused) implements Transfer {
        public static final Type<Stop> TYPE = name("stop");
        public static final StreamCodec<ByteBuf, Stop> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Stop::id,
                ByteBufCodecs.BOOL, Stop::refused, Stop::new);

        @Override
        public Type<Stop> type() { return TYPE; }
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> name(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, name));
    }
}
