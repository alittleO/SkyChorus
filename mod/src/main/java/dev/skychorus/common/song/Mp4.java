package dev.skychorus.common.song;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/**
 * M4A 与 MP4 里的第一条声音轨道：编码、每个数据包在哪里，首尾有多少填充要剪掉。
 * 只看结构，不解码。专用服务端核对录音时也用它。分段的文件（DASH）同样认得。
 *
 * @param codec  aac 或 alac
 * @param config 解码器的参数。AAC 是 AudioSpecificConfig，ALAC 是 24 字节的参数表
 * @param sampleRate 基础层的采样率。HE-AAC 是写明的一半
 * @param at     每个包的文件位置
 * @param size   每个包的字节数
 * @param packet 每个包多少帧
 * @param lead   开头要剪掉多少帧
 * @param frames 剪掉以后一共多少帧
 */
public record Mp4(String codec, byte[] config, int channels, int sampleRate, long[] at, int[] size, int packet,
        long lead, long frames) {
    static final int MOOV = 0x6D6F6F76;
    private static final int LIMIT = 64 << 20, MOST = 4_000_000;
    private static final int[] RATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
    /** AAC 的声道编号对应几个声道。0 表示写在码流里。 */
    private static final int[] CHANNELS = {0, 1, 2, 3, 4, 5, 6, 8, 0, 0, 0, 7, 8, 0, 8, 0};

    /** @throws IOException 放不了，消息可以直接给玩家看 */
    public static Mp4 read(FileChannel in) throws IOException {
        try {
            return new Reader().read(in);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException | NegativeArraySizeException e) {
            throw new IOException("M4A 文件不完整");
        }
    }

    /** 整个索引区。没有时为 null。 */
    static ByteBuffer moov(FileChannel in) throws IOException {
        ByteBuffer[] found = {null};
        walk(in, (type, from, length) -> {
            if (type != MOOV) return true;
            found[0] = part(in, from, length);
            return false;
        });
        return found[0];
    }

    private interface Visitor { boolean see(int type, long from, long length) throws IOException; }

    private static void walk(FileChannel in, Visitor to) throws IOException {
        long at = 0, all = in.size();
        for (int n = 0; at + 8 <= all && n < 200_000; n++) {
            ByteBuffer h = part(in, at, Math.min(16, all - at));
            long size = Integer.toUnsignedLong(h.getInt(0));
            int head = size == 1 ? 16 : 8;
            if (size == 1) size = h.getLong(8);
            if (size == 0) size = all - at;
            if (size < head) return;
            if (!to.see(h.getInt(4), at + head, Math.min(size, all - at) - head)) return;
            at += size;
        }
    }

    private static ByteBuffer part(FileChannel in, long at, long size) throws IOException {
        if (size < 0 || size > LIMIT) throw new IOException("M4A 的索引过大");
        ByteBuffer b = ByteBuffer.allocate((int)size);
        while (b.hasRemaining() && in.read(b, at + b.position()) >= 0) { }
        return b.flip();
    }

    static int type(String name) { return name.charAt(0) << 24 | name.charAt(1) << 16 | name.charAt(2) << 8 | name.charAt(3); }

    /** 按路径往里找，每一层取第 nth 个以外的都取第一个。没有时为 null。 */
    static ByteBuffer box(ByteBuffer in, String path) {
        for (String name : path.split("/")) {
            in = in == null ? null : box(in, type(name), 0);
        }
        return in;
    }

    /** 第 nth 个这种盒子的内容。 */
    static ByteBuffer box(ByteBuffer in, int type, int nth) {
        for (int at = 0; at + 8 <= in.limit(); ) {
            int size = in.getInt(at);
            if (size == 0) size = in.limit() - at;
            if (size < 8 || size > in.limit() - at) return null;
            if (in.getInt(at + 4) == type && nth-- == 0) return in.slice(at + 8, size - 8);
            at += size;
        }
        return null;
    }

    private static final class Reader {
        private String codec;
        private byte[] config;
        private int track, channels, rate, scale, packet, defaultSize;
        private long[] at = new long[1024];
        private int[] size = new int[1024];
        private int count;
        private long lead = -1, frames = -1, ticks;

        Mp4 read(FileChannel in) throws IOException {
            walk(in, (type, from, length) -> {
                if (type == MOOV) header(part(in, from, length));
                else if (type == type("moof") && codec != null) fragment(part(in, from, length), from - 8);
                return true;
            });
            if (codec == null) throw new IOException("M4A 里没有声音");
            if (count == 0) throw new IOException("M4A 文件不完整");
            long all = (long)count * packet, long0 = Math.max(0, lead);
            // 时间表里最后一个包常常写得短一些，多出来的是填充。
            long told = scale > 0 && ticks > 0 ? Math.round(ticks * (double)rate / scale) : all;
            if (told < all - packet || told > all) told = all;
            long end = frames >= 0 ? Math.min(frames, all - long0) : told - long0;
            return new Mp4(codec, config, channels, rate, Arrays.copyOf(at, count), Arrays.copyOf(size, count), packet,
                    Math.min(long0, all), Math.max(0, end));
        }

        private void header(ByteBuffer moov) throws IOException {
            if (codec != null) return;
            ByteBuffer trak = null, mdia = null;
            String other = null;
            for (int i = 0; codec == null; i++) {
                trak = box(moov, type("trak"), i);
                if (trak == null) break;
                mdia = box(trak, "mdia");
                ByteBuffer hdlr = mdia == null ? null : box(mdia, "hdlr");
                if (hdlr == null || hdlr.getInt(8) != type("soun")) continue;
                String known = entry(box(mdia, "minf/stbl/stsd"));
                if (other == null) other = known;
            }
            if (codec == null) {
                throw new IOException(other == null ? "M4A 里没有声音" : "M4A 里的声音是 " + other + "，还放不了。目前支持 AAC 和 ALAC");
            }
            ByteBuffer tkhd = box(trak, "tkhd"), mdhd = box(mdia, "mdhd"), mvhd = box(moov, "mvhd");
            track = tkhd.getInt(tkhd.get(0) == 1 ? 20 : 12);
            scale = mdhd.getInt(mdhd.get(0) == 1 ? 20 : 12);
            int movie = mvhd == null ? 0 : mvhd.getInt(mvhd.get(0) == 1 ? 20 : 12);
            table(box(mdia, "minf/stbl"));
            edits(box(trak, "edts/elst"), movie);
            if (lead <= 0) gapless(moov);
            for (int i = 0; ; i++) {
                ByteBuffer trex = box(moov, "mvex") == null ? null : box(box(moov, "mvex"), type("trex"), i);
                if (trex == null) break;
                if (trex.getInt(4) == track) defaultSize = trex.getInt(16);
            }
        }

        /** 认出编码并取出参数。认不得时返回它的名字。 */
        private String entry(ByteBuffer stsd) throws IOException {
            if (stsd == null) return null;
            ByteBuffer e = stsd.slice(8, Math.min(stsd.limit() - 8, stsd.getInt(8)));
            int kind = e.getInt(4);
            String name = "" + (char)(kind >>> 24 & 127) + (char)(kind >>> 16 & 127) + (char)(kind >>> 8 & 127) + (char)(kind & 127);
            if (e.limit() < 36) return name;
            // 旧的 QuickTime 写法在固定字段后面还多一截。
            int version = e.getShort(16), from = 36 + (version == 1 ? 16 : version == 2 ? 36 : 0);
            ByteBuffer inner = e.slice(from, e.limit() - from), wave = box(inner, "wave");
            if (wave != null) inner = wave;
            if (kind == type("alac")) {
                ByteBuffer c = box(inner, "alac");
                if (c == null || c.limit() < 28) return name;
                config = new byte[24];
                c.get(4, config);
                packet = c.getInt(4);
                channels = c.get(13);
                rate = c.getInt(24);
                if (packet < 1 || packet > 1 << 16) throw new IOException("M4A 文件不完整");
                codec = "alac";
                return name;
            }
            ByteBuffer esds = kind == type("mp4a") ? box(inner, "esds") : null;
            if (esds == null) return name;
            byte[] c = specific(esds);
            if (c == null) return "MP4A";
            aac(c);
            return name;
        }

        /** 描述符一层套一层，长度每字节只用七位。 */
        private static byte[] specific(ByteBuffer esds) {
            int at = 4;
            while (at < esds.limit()) {
                int tag = esds.get(at++) & 255, length = 0, b;
                do {
                    b = esds.get(at++);
                    length = length << 7 | b & 127;
                } while (b < 0);
                switch (tag) {
                    case 3 -> {
                        int flags = esds.get(at + 2);
                        at += 3 + ((flags & 0x80) != 0 ? 2 : 0) + ((flags & 0x40) != 0 ? 1 + (esds.get(at + 3) & 255) : 0)
                                + ((flags & 0x20) != 0 ? 2 : 0);
                    }
                    case 4 -> {
                        int object = esds.get(at) & 255;
                        if (object != 0x40 && (object < 0x66 || object > 0x68)) return null;
                        at += 13;
                    }
                    case 5 -> {
                        byte[] out = new byte[length];
                        esds.get(at, out);
                        return out;
                    }
                    default -> at += length;
                }
            }
            return null;
        }

        private void aac(byte[] c) throws IOException {
            Aac found = Aac.of(c);
            config = c;
            packet = 1024;
            rate = found.sampleRate();
            channels = found.channels();
            codec = "aac";
        }

        private void add(long from, int bytes) {
            if (count == MOST) throw new IllegalArgumentException();
            if (count == at.length) {
                at = Arrays.copyOf(at, count * 2);
                size = Arrays.copyOf(size, count * 2);
            }
            at[count] = from;
            size[count++] = bytes;
        }

        private void table(ByteBuffer stbl) {
            ByteBuffer stsz = box(stbl, "stsz"), stz2 = box(stbl, "stz2"), stsc = box(stbl, "stsc");
            ByteBuffer stco = box(stbl, "stco"), co64 = box(stbl, "co64"), stts = box(stbl, "stts");
            ByteBuffer chunks = stco == null ? co64 : stco;
            int all = stsz != null ? stsz.getInt(8) : stz2 != null ? stz2.getInt(8) : 0;
            if (all == 0 || stsc == null || chunks == null) return;
            int same = stsz != null ? stsz.getInt(4) : 0, bits = stz2 != null ? stz2.get(7) : 0;
            int runs = stsc.getInt(4), run = 0;
            for (int c = 0; c < chunks.getInt(4) && count < all; c++) {
                while (run + 1 < runs && stsc.getInt(8 + 12 * (run + 1)) <= c + 1) run++;
                long from = stco != null ? Integer.toUnsignedLong(stco.getInt(8 + 4 * c)) : co64.getLong(8 + 8 * c);
                for (int k = stsc.getInt(12 + 12 * run); k > 0 && count < all; k--) {
                    int n = same != 0 ? same : stsz != null ? stsz.getInt(12 + 4 * count)
                            : bits == 16 ? stz2.getShort(12 + 2 * count) & 0xFFFF
                            : bits == 8 ? stz2.get(12 + count) & 255
                            : stz2.get(12 + count / 2) >> (count % 2 == 0 ? 4 : 0) & 15;
                    add(from, n);
                    from += n;
                }
            }
            if (stts != null) for (int i = 0; i < stts.getInt(4); i++) {
                ticks += Integer.toUnsignedLong(stts.getInt(8 + 8 * i)) * stts.getInt(12 + 8 * i);
            }
        }

        /** 剪辑表写明从哪里开始出声。只有一段时，也写明了到哪里为止。 */
        private void edits(ByteBuffer elst, int movie) {
            if (elst == null || scale <= 0) return;
            boolean wide = elst.get(0) == 1;
            int n = elst.getInt(4), row = wide ? 20 : 12, real = 0;
            long length = 0;
            for (int i = 0, p = 8; i < n && p + row <= elst.limit(); i++, p += row) {
                long from = wide ? elst.getLong(p + 8) : elst.getInt(p + 4);
                if (from < 0) continue;
                if (real++ > 0) continue;
                length = wide ? elst.getLong(p) : Integer.toUnsignedLong(elst.getInt(p));
                lead = Math.round(from * (double)rate / scale);
            }
            if (real != 1 || movie <= 0 || length <= 0 || ticks <= 0) return;
            // 这个长度的单位常常是毫秒，比时间表粗。只有明显更短时才听它的。
            double told = ticks * (double)rate / scale - lead, cut = length * (double)rate / movie, step = (double)rate / movie;
            if (cut < told - step - 1) frames = Math.round(cut);
        }

        /** iTunes 把首尾填充写在一条注释里。 */
        private void gapless(ByteBuffer moov) {
            String note = null;
            ByteBuffer list = list(moov);
            for (int i = 0; list != null; i++) {
                ByteBuffer item = box(list, type("----"), i);
                if (item == null) break;
                if ("iTunSMPB".equals(name(item))) note = text(box(item, "data"));
            }
            if (note == null) return;
            String[] part = note.strip().split("\\s+");
            if (part.length < 4) return;
            // 这几个数按写明的采样率算。基础层只有一半时跟着减半。
            int full = "aac".equals(codec) ? Aac.unchecked(config).fullRate() : rate;
            long front = Long.parseLong(part[1], 16), whole = Long.parseLong(part[3], 16);
            if (whole <= 0 || front > 1 << 20) return;
            lead = front * rate / full;
            frames = whole * rate / full;
        }

        /** 分段文件里，每一段各带一张小表。 */
        private void fragment(ByteBuffer moof, long start) {
            for (int i = 0; ; i++) {
                ByteBuffer traf = box(moof, type("traf"), i);
                if (traf == null) return;
                ByteBuffer tfhd = box(traf, "tfhd");
                if (tfhd.getInt(4) != track) continue;
                int flags = tfhd.getInt(0), p = 8, usual = defaultSize;
                long base = start;
                if ((flags & 1) != 0) {
                    base = tfhd.getLong(p);
                    p += 8;
                }
                if ((flags & 2) != 0) p += 4;
                if ((flags & 8) != 0) p += 4;
                if ((flags & 16) != 0) usual = tfhd.getInt(p);
                long from = base;
                for (int k = 0; ; k++) {
                    ByteBuffer trun = box(traf, type("trun"), k);
                    if (trun == null) break;
                    int f = trun.getInt(0), n = trun.getInt(4), q = 8;
                    if ((f & 1) != 0) {
                        from = base + trun.getInt(q);
                        q += 4;
                    }
                    if ((f & 4) != 0) q += 4;
                    for (int s = 0; s < n; s++) {
                        if ((f & 0x100) != 0) q += 4;
                        int bytes = usual;
                        if ((f & 0x200) != 0) {
                            bytes = trun.getInt(q);
                            q += 4;
                        }
                        if ((f & 0x400) != 0) q += 4;
                        if ((f & 0x800) != 0) q += 4;
                        add(from, bytes);
                        from += bytes;
                    }
                }
            }
        }
    }

    /** 歌名、歌手、封面这些条目所在的表。没有时为 null。 */
    static ByteBuffer list(ByteBuffer moov) {
        ByteBuffer meta = box(moov, "udta/meta");
        if (meta == null) meta = box(moov, "meta");
        if (meta == null || meta.limit() < 12) return null;
        // 有的写法在前面多四个字节的版本号。
        return box(meta.getInt(4) == type("hdlr") ? meta : meta.slice(4, meta.limit() - 4), "ilst");
    }

    /** 自由条目的名字。 */
    static String name(ByteBuffer item) {
        ByteBuffer name = box(item, "name");
        return name == null || name.limit() < 4 ? "" : new String(bytes(name, 4), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** data 盒子里的文字。 */
    static String text(ByteBuffer data) {
        if (data == null || data.limit() < 8) return null;
        return new String(bytes(data, 8), data.getInt(0) == 2 ? java.nio.charset.StandardCharsets.UTF_16BE
                : java.nio.charset.StandardCharsets.UTF_8);
    }

    static byte[] bytes(ByteBuffer b, int from) {
        byte[] out = new byte[b.limit() - from];
        b.get(from, out);
        return out;
    }

    /**
     * AAC 解码器的参数。
     *
     * @param sampleRate 基础层的采样率
     * @param fullRate   加上高频重建以后的采样率，没有时和基础层一样
     * @param setup      声道编号，0 表示见 elements
     * @param elements   写在码流里的声道表，没有时为 null
     */
    public record Aac(int object, int sampleRate, int fullRate, int setup, Elements elements) {
        public int channels() { return elements != null ? elements.layout.length() : CHANNELS[setup]; }

        /** 声道按解出的顺序排。L R 左右，C 中间，l r 环绕，b 正后，e 低音。 */
        public String layout() {
            if (elements != null) return elements.layout;
            return switch (setup) {
                case 1 -> "C";
                case 2 -> "LR";
                case 3 -> "CLR";
                case 4 -> "CLRb";
                case 5 -> "CLRlr";
                case 6 -> "CLRlre";
                // 标准里第二对是外侧的前方，实际的文件几乎都按 7.1 的侧面环绕来写。
                case 7 -> "CLRlrlre";
                case 11 -> "CLRlrbe";
                case 12, 14 -> "CLRlrlre";
                default -> "";
            };
        }

        static Aac unchecked(byte[] config) {
            try {
                return of(config);
            } catch (IOException e) {
                throw new IllegalArgumentException(e);
            }
        }

        /** @throws IOException 这种 AAC 放不了，消息可以直接给玩家看 */
        public static Aac of(byte[] config) throws IOException {
            Bits b = new Bits(config);
            int object = object(b), rate = rate(b), setup = b.read(4), full = rate;
            if (object == 5 || object == 29) {
                full = rate(b);
                object = object(b);
            }
            // 主流的是 LC。Main 和 LTP 只要没用到自己的预测工具，解法一样。
            if (object != 2 && object != 1 && object != 4) throw new IOException("这种 AAC 还放不了，目前支持 AAC-LC");
            if (b.flag()) throw new IOException("这种 AAC 还放不了，每个包是 960 帧的");
            if (b.flag()) b.skip(14);
            b.skip(1);
            Elements elements = setup == 0 ? Elements.read(b) : null;
            // 兼容老解码器的写法，把高频重建写在末尾。
            if (full == rate && b.left() >= 16 && b.read(11) == 0x2B7 && object(b) == 5 && b.flag()) full = rate(b);
            var out = new Aac(object, rate, full, setup, elements);
            if (rate <= 0 || out.channels() < 1) throw new IOException("AAC 的参数不对");
            return out;
        }

        private static int object(Bits b) {
            int v = b.read(5);
            return v == 31 ? 32 + b.read(6) : v;
        }

        private static int rate(Bits b) {
            int i = b.read(4);
            return i == 15 ? b.read(24) : i < RATES.length ? RATES[i] : 0;
        }

        /** ADTS 每一帧的七字节开头，换成同样的参数。 */
        public static Aac adts(int object, int rateIndex, int setup) throws IOException {
            if (object != 2 && object != 1 && object != 4) throw new IOException("这种 AAC 还放不了，目前支持 AAC-LC");
            if (rateIndex >= RATES.length) throw new IOException("AAC 的参数不对");
            return new Aac(object, RATES[rateIndex], RATES[rateIndex], setup, null);
        }
    }

    /**
     * 码流里写的声道表。
     *
     * @param slots 按种类乘 16 加编号查第一个声道，-1 表示没有
     */
    public record Elements(int[] slots, String layout) {
        public static Elements read(Bits b) {
            b.skip(4 + 2 + 4);
            int front = b.read(4), side = b.read(4), back = b.read(4), low = b.read(2), data = b.read(3), coupled = b.read(4);
            if (b.flag()) b.skip(4);
            if (b.flag()) b.skip(4);
            if (b.flag()) b.skip(3);
            int[] slots = new int[64];
            Arrays.fill(slots, -1);
            var layout = new StringBuilder();
            for (int i = 0; i < front + side + back; i++) {
                boolean pair = b.flag();
                slots[(pair ? 16 : 0) + b.read(4)] = layout.length();
                layout.append(i < front ? pair ? "LR" : "C" : pair ? "lr" : "b");
            }
            for (int i = 0; i < low; i++) {
                slots[48 + b.read(4)] = layout.length();
                layout.append('e');
            }
            b.skip(data * 4 + coupled * 5);
            b.align();
            b.skip(8L * b.read(8));
            return new Elements(slots, layout.toString());
        }
    }
}
