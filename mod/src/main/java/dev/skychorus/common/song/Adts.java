package dev.skychorus.common.song;

import java.nio.ByteBuffer;

/** 裸 AAC 流每一帧的开头。 */
public final class Adts {
    private Adts() {}

    /** 整帧的字节数。at 处不是帧头时为 0。b 必须是大端。 */
    public static int length(ByteBuffer b, int at) {
        if (at + 7 > b.limit()) return 0;
        int h = b.getInt(at);
        // 同步字，层必须是 0，MP3 不会是 0。采样率编号到 12 为止。
        if (h >>> 20 != 0xFFF || (h >>> 17 & 3) != 0 || (h >>> 10 & 15) > 12) return 0;
        int length = (h & 3) << 11 | b.getShort(at + 4) >>> 5 & 0x7FF;
        // 一帧里装几个包的写法没有人用。
        return length <= ((h >>> 16 & 1) == 0 ? 9 : 7) || (b.get(at + 6) & 3) != 0 ? 0 : length;
    }
}
