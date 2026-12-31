package dev.skychorus.common.protocol;

import dev.skychorus.SkyChorus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 对时的一问一答。两端都在网络线程上处理，游戏卡顿不影响读数。 */
public final class Clock {
    private Clock() {}

    /** @param sent 发问一方的单调时钟，原样带回 */
    public record Ping(long sent) implements CustomPacketPayload {
        public static final Type<Ping> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, "ping"));
        public static final StreamCodec<ByteBuf, Ping> CODEC = ByteBufCodecs.VAR_LONG.map(Ping::new, Ping::sent);

        @Override
        public Type<Ping> type() { return TYPE; }
    }

    /** @param station 回答时的世界时钟，毫秒 */
    public record Pong(long sent, double station) implements CustomPacketPayload {
        public static final Type<Pong> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, "pong"));
        public static final StreamCodec<ByteBuf, Pong> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, Pong::sent,
                ByteBufCodecs.DOUBLE, Pong::station, Pong::new);

        @Override
        public Type<Pong> type() { return TYPE; }
    }
}
