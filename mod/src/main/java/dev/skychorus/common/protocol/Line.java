package dev.skychorus.common.protocol;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 通向对面的一条连接。可以在任何线程调用。 */
public interface Line {
    boolean open();
    /** 连接的发送缓冲还有空。区块正在大量同步时为 false，这时歌先让路。 */
    boolean writable();
    void send(CustomPacketPayload payload);
}
