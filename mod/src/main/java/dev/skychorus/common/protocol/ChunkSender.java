package dev.skychorus.common.protocol;

import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/** 把一份内容切成小块按序发出。没有得到确认的部分不超过一个窗口，对面慢下来，这边就跟着停。 */
final class ChunkSender implements AutoCloseable {
    /** 服务端收的一包不能超过 32 KiB，两个方向用同样的大小。 */
    static final int CHUNK = 24 << 10, WINDOW = 10 * CHUNK;

    record Chunk(long offset, byte[] data) {}

    private final SeekableByteChannel in;
    private final long size;
    private long sent, confirmed;

    /** @param from 对面已经有多少，从那里接着发 */
    ChunkSender(SeekableByteChannel in, long from) throws IOException {
        this.in = in;
        size = in.size();
        if (from < 0 || from > size) throw Told.io("send.start");
        sent = confirmed = from;
        in.position(from);
    }

    /** 下一块。已经发完，或者窗口满了要等确认时为 null。 */
    Chunk next() throws IOException {
        int room = (int)Math.min(Math.min(CHUNK, size - sent), confirmed + WINDOW - sent);
        // 窗口只剩一点零头时先等着，不发碎块。
        if (room <= 0 || room < CHUNK && sent + room < size) return null;
        ByteBuffer data = ByteBuffer.allocate(room);
        while (data.hasRemaining()) if (in.read(data) < 0) throw Told.io("send.short");
        var chunk = new Chunk(sent, data.array());
        sent += room;
        return chunk;
    }

    /** 对面说已经收到第几个字节。旧的确认和没发过的都不算。 */
    void confirm(long upTo) { if (upTo > confirmed && upTo <= sent) confirmed = upTo; }

    boolean done() { return confirmed >= size; }

    @Override
    public void close() throws IOException { in.close(); }
}
