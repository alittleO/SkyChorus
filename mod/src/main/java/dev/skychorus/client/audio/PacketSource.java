package dev.skychorus.client.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * 由一个个数据包组成的声音。打开时就知道每个包在哪里、能解出多少帧，所以能落到准确的样本。
 * 子类只管把一个包解成交错样本。坏包以静音补齐，不影响后面的时间轴。
 */
abstract class PacketSource implements PcmSource {
    /** 这个包解不开。 */
    static final class Damaged extends RuntimeException {
        Damaged() { super(null, null, false, false); }
    }

    private ByteBuffer file;
    private final Runnable release;
    /** 每个包之前一共有多少帧，最后多一项是总数。 */
    private long[] starts;
    private long lead, total;
    private int count, warm;
    private float[] block;
    private byte[] packet = new byte[4096];
    private int next, blockAt, blockEnd;
    private long position;

    /** @param release 关闭时调用一次，用来归还 file。打开失败时由调用者归还 */
    PacketSource(ByteBuffer file, Runnable release) {
        this.file = file.order(ByteOrder.BIG_ENDIAN);
        this.release = release;
    }

    /**
     * 子类认清结构以后调用。
     *
     * @param lead  开头要剪掉的帧数
     * @param total 剪掉以后的总帧数
     * @param warm  定位时从落点之前多少帧开始解，解码器才能恢复到连续播放时的样子
     */
    final void ready(long[] starts, long lead, long total, int warm) {
        this.starts = starts;
        this.lead = lead;
        this.warm = warm;
        count = starts.length - 1;
        this.total = Math.clamp(total, 0, Math.max(0, starts[count] - lead));
        int most = 0;
        for (int i = 0; i < count; i++) most = Math.max(most, (int)(starts[i + 1] - starts[i]));
        block = new float[most * channels()];
        seek(0);
    }

    /** 每个包帧数相同时的 starts。 */
    static long[] even(int count, int frames) {
        long[] out = new long[count + 1];
        for (int i = 0; i <= count; i++) out[i] = (long)i * frames;
        return out;
    }

    /** 解第 i 个包，写入交错样本。解不开时抛出任何运行时异常。 */
    abstract void decode(int i, float[] out);
    /** 忘掉之前的包。 */
    abstract void restart();

    final ByteBuffer file() { return file; }

    /** 从文件里取一段到重复使用的数组开头。 */
    final byte[] bytes(long at, int size) {
        if (size < 0 || at < 0 || at + size > file.capacity()) throw new Damaged();
        if (packet.length < size) packet = new byte[size * 2];
        file.get((int)at, packet, 0, size);
        return packet;
    }

    @Override public final long frames() { return total; }

    @Override
    public final int read(float[] out, int wanted) {
        int frames = (int)Math.min(wanted, total - position), done = 0, channels = channels();
        while (done < frames) {
            if (blockAt == blockEnd && !advance()) break;
            int n = Math.min(frames - done, blockEnd - blockAt);
            System.arraycopy(block, blockAt * channels, out, done * channels, n * channels);
            blockAt += n;
            done += n;
        }
        position += done;
        return done;
    }

    @Override
    public final void seek(long frame) {
        position = Math.clamp(frame, 0, total);
        long sample = position + lead;
        int target = find(sample), from = find(Math.max(0, sample - warm));
        restart();
        next = Math.min(from, target);
        while (next < target && advance()) { }
        blockAt = blockEnd = 0;
        if (target < count && advance()) blockAt = (int)(sample - starts[target]);
    }

    /** 哪个包里有这一帧。 */
    private int find(long sample) {
        int at = Arrays.binarySearch(starts, sample);
        if (at < 0) return -at - 2;
        // 有的包没有声音，和后一个包从同一帧开始。
        while (at < count && starts[at + 1] == sample) at++;
        return at;
    }

    private boolean advance() {
        while (next < count) {
            int i = next++, n = (int)(starts[i + 1] - starts[i]);
            try {
                decode(i, block);
            } catch (RuntimeException e) {
                Arrays.fill(block, 0, n * channels(), 0);
            }
            blockAt = 0;
            blockEnd = n;
            if (n > 0) return true;
        }
        return false;
    }

    @Override
    public void close() {
        if (file != null) release.run();
        file = null;
    }
}
