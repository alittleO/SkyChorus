package dev.skychorus.common.song;

/** 从高位往低位逐位读一段字节。越过末尾读到零，由调用者查 over。 */
public final class Bits {
    private byte[] data = {};
    private int end;
    /** 下一位的位置，从数组开头按位数起。 */
    private long at;

    public Bits() {}
    public Bits(byte[] data) { set(data, 0, data.length); }

    public void set(byte[] data, int from, int to) {
        this.data = data;
        at = from * 8L;
        end = to;
    }

    /** 不移动位置，看接下来的 32 位。 */
    public int peek() {
        int p = (int)(at >>> 3), shift = (int)at & 7;
        long v = 0;
        for (int i = 0; i < 5; i++) v = v << 8 | (p + i < end ? data[p + i] & 255 : 0);
        return (int)(v >>> 8 - shift);
    }

    /** @param n 0 到 32 */
    public int read(int n) {
        if (n == 0) return 0;
        int v = peek() >>> 32 - n;
        at += n;
        return v;
    }

    /** 读一个补码数。 */
    public int signed(int n) { return n == 0 ? 0 : read(n) << 32 - n >> 32 - n; }
    public boolean flag() { return read(1) != 0; }
    public void skip(long n) { at += n; }
    public void align() { at = at + 7 & ~7L; }
    public long at() { return at; }
    public void at(long bit) { at = bit; }
    public long left() { return end * 8L - at; }
    /** 读过了头，数据不完整。 */
    public boolean over() { return at > end * 8L; }
}
