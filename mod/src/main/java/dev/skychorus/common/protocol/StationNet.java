package dev.skychorus.common.protocol;

import dev.skychorus.server.disc.DiscBurner;
import dev.skychorus.server.library.LibraryServer;
import dev.skychorus.server.station.StationServer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;

/**
 * 两端之间的约定。单人世界里也走这条路，经由本地连接到达集成服务端。
 * 对时和传歌在网络线程上处理，不等游戏的刻，也不占主线程。对面没装这个模组时，其余功能照常。
 */
public final class StationNet {
    private static final String VERSION = "2";

    /** 客户端怎样处理收到的消息。只由客户端入口设置，专用服务端永远用不到。 */
    public interface Client {
        void welcome(Payloads.Welcome welcome);
        void state(Payloads.State state);
        void shelf(Payloads.Shelf shelf);
        void purge(Payloads.Purge purge);
        void note(Payloads.Note note);
        /** 以下两个在网络线程上调用。 */
        void pong(Clock.Pong pong, long received);
        void transfer(Transfer message);
        void upload(Payloads.Upload receipt);
    }

    private static Client client;

    private StationNet() {}

    public static void client(Client next) { client = next; }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION).optional()
                .playToClient(Payloads.Welcome.TYPE, Payloads.Welcome.CODEC, (p, c) -> client.welcome(p))
                .playToClient(Payloads.State.TYPE, Payloads.State.CODEC, (p, c) -> client.state(p))
                .playToClient(Payloads.Shelf.TYPE, Payloads.Shelf.CODEC, (p, c) -> client.shelf(p))
                .playToClient(Payloads.Purge.TYPE, Payloads.Purge.CODEC, (p, c) -> client.purge(p))
                .playToClient(Payloads.Note.TYPE, Payloads.Note.CODEC, (p, c) -> client.note(p))
                .playToServer(Payloads.Act.TYPE, Payloads.Act.CODEC, (p, c) -> { if (c.player() instanceof ServerPlayer player) StationServer.act(player, p.action()); })
                .playToServer(Payloads.Ask.TYPE, Payloads.Ask.CODEC, (p, c) -> { if (c.player() instanceof ServerPlayer player) LibraryServer.ask(player, p.action()); })
                .playToServer(Payloads.Burn.TYPE, Payloads.Burn.CODEC, (p, c) -> { if (c.player() instanceof ServerPlayer player) DiscBurner.burn(player, p); });
        event.registrar(VERSION).optional().executesOn(HandlerThread.NETWORK)
                .playToClient(Payloads.Upload.TYPE, Payloads.Upload.CODEC, (p, c) -> client.upload(p))
                .playToServer(Clock.Ping.TYPE, Clock.Ping.CODEC, (p, c) -> c.reply(new Clock.Pong(p.sent(), StationServer.clock().at(System.nanoTime()))))
                .playToClient(Clock.Pong.TYPE, Clock.Pong.CODEC, (p, c) -> client.pong(p, System.nanoTime()))
                .playBidirectional(Transfer.Fetch.TYPE, Transfer.Fetch.CODEC, StationNet::transfer)
                .playBidirectional(Transfer.Chunk.TYPE, Transfer.Chunk.CODEC, StationNet::transfer)
                .playBidirectional(Transfer.Ack.TYPE, Transfer.Ack.CODEC, StationNet::transfer)
                .playBidirectional(Transfer.Stop.TYPE, Transfer.Stop.CODEC, StationNet::transfer);
    }

    private static void transfer(Transfer message, IPayloadContext context) {
        if (context.flow().isClientbound()) client.transfer(message);
        else if (context.player() instanceof ServerPlayer player) LibraryServer.transfer(player, message);
    }

    /** 对面认不认得这个模组。 */
    public static boolean known(ServerPlayer player) { return player.connection.hasChannel(Payloads.State.TYPE); }

    /** 发给一个玩家。对面没装这个模组时不发。 */
    public static void send(ServerPlayer player, CustomPacketPayload payload) { if (known(player)) player.connection.send(payload); }
}
