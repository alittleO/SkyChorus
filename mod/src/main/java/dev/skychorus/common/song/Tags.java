package dev.skychorus.common.song;

import dev.skychorus.common.Told;
import dev.skychorus.common.timeline.Lyrics;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * 录音里自带的歌名、歌手、专辑、歌词、封面和响度。支持 FLAC 与 Ogg 的注释、MP3、AAC 与 WAV 的 ID3v2、
 * 写在末尾的 APEv2，以及 M4A 的条目表。
 * 只读文件里存放标签的那一段。没有的项目为 null。
 */
public record Tags(String title, String artist, String album, String lyrics, byte[] cover, Loudness loudness) {
    public static final Tags NONE = new Tags(null, null, null, null, null);
    /** 封面和标签加起来的上限。 */
    private static final int LIMIT = 32 << 20;

    public Tags(String title, String artist, String album, String lyrics, byte[] cover) {
        this(title, artist, album, lyrics, cover, Loudness.NONE);
    }

    /** 标签损坏时返回已经读到的部分，不影响播放。 */
    public static Tags read(Path file) throws IOException {
        var found = new Collector();
        try (FileChannel in = FileChannel.open(file)) {
            ByteBuffer head = part(in, 0, 12);
            int kind = head.getInt(0);
            if (kind == 0x4F676753) ogg(in, found);
            else if (kind == 0x52494646) wav(in, found);
            else if (head.getInt(4) == 0x66747970) m4a(in, found);
            else {
                long at = 0;
                if (kind >>> 8 == 0x494433) {
                    int size = 10 + sync(head.getInt(6));
                    id3(part(in, 0, size), found);
                    at = size;
                }
                if (in.size() > at + 4 && part(in, at, 4).getInt(0) == 0x664C6143) flac(in, at + 4, found);
                else ape(in, found);
            }
        } catch (IndexOutOfBoundsException | java.nio.BufferUnderflowException | IllegalArgumentException e) {
            // 半截的标签，用读到的那些。
        }
        return found.done();
    }

    private static final class Collector {
        String title, artist, album, lyrics;
        byte[] cover;
        Loudness loudness = Loudness.NONE;
        private boolean front;

        void cover(int type, byte[] data) {
            // 类型 3 是正面封面，其余可能是歌手照片或图标。
            if (data.length == 0 || cover != null && (front || type != 3)) return;
            cover = data;
            front = type == 3;
        }

        void comment(String line) {
            int eq = line.indexOf('=');
            if (eq < 0) return;
            String key = line.substring(0, eq).toUpperCase(Locale.ROOT), value = line.substring(eq + 1);
            switch (key) {
                case "TITLE" -> title = first(title, value);
                case "ARTIST" -> artist = first(artist, value);
                case "ALBUM" -> album = first(album, value);
                case "LYRICS", "SYNCEDLYRICS", "UNSYNCEDLYRICS" -> {
                    if (lyrics == null || !timed(lyrics)) lyrics = value;
                }
                case "METADATA_BLOCK_PICTURE" -> picture(ByteBuffer.wrap(Base64.getMimeDecoder().decode(value)));
                case "COVERART" -> cover(0, Base64.getMimeDecoder().decode(value));
                default -> loudness = loudness.with(key, value);
            }
        }

        /** FLAC 的图片块，Ogg 里存的是同样内容的 Base64。 */
        void picture(ByteBuffer b) {
            int type = b.getInt();
            skip(b, b.getInt());
            skip(b, b.getInt());
            skip(b, 16);
            byte[] data = new byte[Math.clamp(b.getInt(), 0, b.remaining())];
            b.get(data);
            cover(type, data);
        }

        Tags done() { return new Tags(repair(title), repair(artist), repair(album), repair(lyrics), cover, loudness); }
    }

    private static String first(String old, String value) { return old != null || value.isBlank() ? old : value.strip(); }

    /** 至少有一个行时间戳。 */
    public static boolean timed(String lyrics) { return lyrics.contains("<tt") || lyrics.matches("(?s).*\\[\\d+:\\d+.*"); }

    /** 有些软件把 UTF-8 当国标读了一遍再存，“纪念”就成了“璁板康”。反着做一遍，能还原就还原。 */
    static String repair(String s) {
        if (s == null || s.chars().allMatch(c -> c < 0x80) || !Charset.isSupported("GB18030")) return s;
        try {
            ByteBuffer bytes = Charset.forName("GB18030").newEncoder().encode(CharBuffer.wrap(s));
            String fixed = StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
            return fixed.length() < s.length() ? fixed : s;
        } catch (CharacterCodingException e) {
            return s;
        }
    }

    private static ByteBuffer part(FileChannel in, long at, long size) throws IOException {
        if (size < 0 || size > LIMIT) throw Told.bad("audio.tag.big");
        ByteBuffer b = ByteBuffer.allocate((int)size);
        while (b.hasRemaining()) {
            int n = in.read(b, at + b.position());
            if (n < 0) break;
        }
        return b.flip();
    }

    private static void skip(ByteBuffer b, int n) { b.position(Math.addExact(b.position(), Math.max(0, n))); }

    // FLAC 与 Ogg

    private static void flac(FileChannel in, long at, Collector out) throws IOException {
        for (boolean last = false; !last; ) {
            int head = part(in, at, 4).getInt(0), type = head >>> 24 & 127, size = head & 0xFFFFFF;
            last = head < 0;
            if (type == 4) comments(part(in, at + 4, size), out);
            else if (type == 6) out.picture(part(in, at + 4, size));
            at += 4 + size;
        }
    }

    private static void comments(ByteBuffer b, Collector out) {
        b.order(ByteOrder.LITTLE_ENDIAN);
        skip(b, b.getInt());
        for (int n = b.getInt(); n > 0; n--) {
            byte[] line = new byte[Math.clamp(b.getInt(), 0, b.remaining())];
            b.get(line);
            out.comment(new String(line, StandardCharsets.UTF_8));
        }
    }

    /** 注释是第二个数据包。带封面时会跨很多页，先拼起来。 */
    private static void ogg(FileChannel in, Collector out) throws IOException {
        var packet = new ByteArrayOutputStream();
        int packets = 0;
        long at = 0;
        while (packets < 2 && packet.size() < LIMIT) {
            ByteBuffer head = part(in, at, 27);
            if (head.getInt(0) != 0x4F676753) return;
            int count = head.get(26) & 255;
            ByteBuffer lacing = part(in, at + 27, count);
            at += 27 + count;
            for (int i = 0; i < count && packets < 2; i++) {
                int size = lacing.get(i) & 255;
                if (packets == 1) packet.write(part(in, at, size).array(), 0, size);
                at += size;
                if (size < 255) packets++;
            }
        }
        byte[] all = packet.toByteArray();
        if (all.length > 7 && all[0] == 3) comments(ByteBuffer.wrap(all, 7, all.length - 7).slice(), out);
        else if (all.length > 8 && new String(all, 0, 8, StandardCharsets.ISO_8859_1).equals("OpusTags")) {
            comments(ByteBuffer.wrap(all, 8, all.length - 8).slice(), out);
        }
    }

    // M4A

    private static void m4a(FileChannel in, Collector out) throws IOException {
        ByteBuffer moov = Mp4.moov(in), list = moov == null ? null : Mp4.list(moov);
        if (list == null) return;
        out.title = plain(list, "\u00A9nam");
        out.artist = plain(list, "\u00A9ART");
        out.album = plain(list, "\u00A9alb");
        out.lyrics = plain(list, "\u00A9lyr");
        ByteBuffer cover = Mp4.box(list, "covr/data");
        if (cover != null && cover.limit() > 8) out.cover(3, Mp4.bytes(cover, 8));
        for (int i = 0; ; i++) {
            ByteBuffer item = Mp4.box(list, Mp4.type("----"), i);
            if (item == null) return;
            String value = Mp4.text(Mp4.box(item, "data"));
            if (value != null) out.comment(Mp4.name(item) + "=" + value);
        }
    }

    private static String plain(ByteBuffer list, String name) {
        String s = Mp4.text(Mp4.box(list, name + "/data"));
        return s == null || s.isBlank() ? null : s.strip();
    }

    // APEv2

    /** 写在文件末尾，后面可能还跟着 128 字节的 ID3v1。mp3gain 把响度写在这里。 */
    private static void ape(FileChannel in, Collector out) throws IOException {
        for (long end : new long[] {in.size(), in.size() - 128}) {
            if (end < 64) return;
            ByteBuffer foot = part(in, end - 32, 32).order(ByteOrder.LITTLE_ENDIAN);
            if (foot.getLong(0) != 0x5845474154455041L) continue;
            int size = foot.getInt(12), items = foot.getInt(16);
            if (size < 32 || size > end) return;
            ByteBuffer b = part(in, end - size, size - 32).order(ByteOrder.LITTLE_ENDIAN);
            for (; items > 0 && b.remaining() > 8; items--) {
                int length = b.getInt(), flags = b.getInt(), at = b.position();
                while (b.get() != 0) { }
                String key = new String(b.array(), at, b.position() - 1 - at, StandardCharsets.ISO_8859_1);
                byte[] value = new byte[Math.clamp(length, 0, b.remaining())];
                b.get(value);
                if ((flags & 6) == 0) out.comment(key + "=" + new String(value, StandardCharsets.UTF_8));
            }
            return;
        }
    }

    // ID3v2

    private static void wav(FileChannel in, Collector out) throws IOException {
        for (long at = 12; at + 8 <= in.size(); ) {
            ByteBuffer head = part(in, at, 8);
            long size = Integer.toUnsignedLong(Integer.reverseBytes(head.getInt(4)));
            int id = head.getInt(0);
            if (id == 0x69643320 || id == 0x49443320) id3(part(in, at + 8, Math.min(size, in.size() - at - 8)), out);
            at += 8 + size + (size & 1);
        }
    }

    /** 每字节只用低七位的长度。 */
    private static int sync(int v) { return (v >>> 24 & 127) << 21 | (v >>> 16 & 127) << 14 | (v >>> 8 & 127) << 7 | v & 127; }

    private static void id3(ByteBuffer tag, Collector out) {
        if (tag.remaining() < 10 || tag.getInt(0) >>> 8 != 0x494433) return;
        int version = tag.get(3), flags = tag.get(5) & 255, end = Math.min(tag.limit(), 10 + sync(tag.getInt(6)));
        byte[] body = Arrays.copyOfRange(tag.array(), 10, end);
        if ((flags & 0x80) != 0 && version < 4) body = resync(body);
        ByteBuffer b = ByteBuffer.wrap(body);
        if ((flags & 0x40) != 0 && version > 2) {
            int size = b.getInt(0);
            b.position(version == 4 ? sync(size) : size + 4);
        }
        int idBytes = version == 2 ? 3 : 4;
        while (b.remaining() > idBytes * 2 + (version == 2 ? 0 : 2) && b.get(b.position()) != 0) {
            byte[] name = new byte[idBytes];
            b.get(name);
            int size = version == 2 ? (b.get() & 255) << 16 | b.getShort() & 0xFFFF : version == 4 ? sync(b.getInt()) : b.getInt();
            int frameFlags = version == 2 ? 0 : b.getShort();
            if (size < 0 || size > b.remaining()) return;
            byte[] data = new byte[size];
            b.get(data);
            // 压缩或加密过的帧跳过。
            if ((frameFlags & (version == 4 ? 0x0C : 0xC0)) != 0 || size < 2) continue;
            if (version == 4 && (frameFlags & 1) != 0) data = Arrays.copyOfRange(data, 4, data.length);
            if (version == 4 && (frameFlags & 2) != 0) data = resync(data);
            frame(new String(name, StandardCharsets.ISO_8859_1), data, out);
        }
    }

    private static byte[] resync(byte[] in) {
        var out = new ByteArrayOutputStream(in.length);
        for (int i = 0; i < in.length; i++) {
            out.write(in[i]);
            if (in[i] == -1 && i + 1 < in.length && in[i + 1] == 0) i++;
        }
        return out.toByteArray();
    }

    private static void frame(String name, byte[] d, Collector out) {
        int encoding = d[0];
        switch (name) {
            case "TIT2", "TT2" -> out.title = first(out.title, text(d, 1, d.length, encoding));
            case "TPE1", "TP1" -> out.artist = first(out.artist, text(d, 1, d.length, encoding).replace('\0', '/'));
            case "TALB", "TAL" -> out.album = first(out.album, text(d, 1, d.length, encoding));
            case "USLT", "ULT" -> {
                int at = after(d, 4, encoding);
                if (out.lyrics == null) out.lyrics = text(d, at, d.length, encoding);
            }
            case "SYLT", "SLT" -> synced(d, encoding, out);
            case "TXXX", "TXX" -> {
                int at = after(d, 1, encoding);
                out.loudness = out.loudness.with(text(d, 1, at, encoding), text(d, at, d.length, encoding));
            }
            case "APIC" -> {
                int type = after(d, 1, 0);
                out.cover(d[type], Arrays.copyOfRange(d, after(d, type + 1, encoding), d.length));
            }
            case "PIC" -> out.cover(d[4], Arrays.copyOfRange(d, after(d, 5, encoding), d.length));
            default -> { }
        }
    }

    /** 同步歌词。每段文字后面跟四字节毫秒，换成 LRC 交给同一个解析器。 */
    private static void synced(byte[] d, int encoding, Collector out) {
        // 时间单位 2 是毫秒，内容类型 1 是歌词。
        if (d.length < 7 || d[4] != 2 || d[5] > 2) return;
        var lrc = new StringBuilder();
        for (int at = after(d, 6, encoding); at < d.length; ) {
            int next = after(d, at, encoding);
            if (next + 4 > d.length) break;
            String s = text(d, at, next, encoding);
            long ms = Integer.toUnsignedLong(ByteBuffer.wrap(d).getInt(next));
            String stamp = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60_000, ms / 1000 % 60, ms % 1000);
            // 逐字的写法只在换行时才算新的一句。
            boolean fresh = lrc.isEmpty() || s.startsWith("\n") || s.startsWith("\r");
            s = s.replaceAll("[\\r\\n]+", "");
            lrc.append(fresh ? "\n[" + stamp + "]<" + stamp + ">" : "<" + stamp + ">").append(s);
            at = next + 4;
        }
        // 每段都自成一句时没有换行符，按整句处理。
        String text = lrc.toString();
        if (!text.isEmpty()) out.lyrics = new String(d, StandardCharsets.ISO_8859_1).indexOf('\n') >= 0 ? text
                : text.replaceAll("<([^>]*)>", "\n[$1]").strip().replaceAll("(?m)^\\[[^\\]]*\\]\\s*$\\n?", "");
    }

    /** 从 at 起跳过一段以零结尾的文字。 */
    private static int after(byte[] d, int at, int encoding) {
        boolean wide = encoding == 1 || encoding == 2;
        for (int i = at; i < d.length; i += wide ? 2 : 1) {
            if (d[i] == 0 && (!wide || i + 1 < d.length && d[i + 1] == 0)) return i + (wide ? 2 : 1);
        }
        return d.length;
    }

    private static String text(byte[] d, int from, int to, int encoding) {
        byte[] bytes = Arrays.copyOfRange(d, Math.min(from, to), to);
        String s = switch (encoding) {
            // 标着 Latin-1 的旧标签，里面常常其实是国标编码。
            case 0 -> Lyrics.decode(bytes);
            case 1 -> bytes.length >= 2 && (bytes[0] == -1 && bytes[1] == -2 || bytes[0] == -2 && bytes[1] == -1)
                    ? Lyrics.decode(bytes) : new String(bytes, StandardCharsets.UTF_16LE);
            case 2 -> new String(bytes, StandardCharsets.UTF_16BE);
            default -> new String(bytes, StandardCharsets.UTF_8);
        };
        while (s.endsWith("\0")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
