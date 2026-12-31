package dev.skychorus.common.song;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TagsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private static final byte[] ART = {9, 8, 7, 6, 5};

    private Tags read(byte[]... parts) throws IOException {
        var file = folder.newFile().toPath();
        Files.write(file, join(parts));
        return Tags.read(file);
    }

    private static byte[] join(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
    private static byte[] big(int v) { return ByteBuffer.allocate(4).putInt(v).array(); }
    private static byte[] little(int v) { return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array(); }
    private static byte[] sync(int v) { return new byte[] {(byte)(v >> 21 & 127), (byte)(v >> 14 & 127), (byte)(v >> 7 & 127), (byte)(v & 127)}; }

    private static byte[] comments(String... lines) {
        byte[] out = join(little(4), ascii("test"), little(lines.length));
        for (String l : lines) {
            byte[] b = l.getBytes(StandardCharsets.UTF_8);
            out = join(out, little(b.length), b);
        }
        return out;
    }

    private static byte[] picture(int type) {
        return join(big(type), big(9), ascii("image/png"), big(0), new byte[16], big(ART.length), ART);
    }

    private static byte[] block(int type, boolean last, byte[] data) {
        return join(big((last ? 0x80 : 0) << 24 | type << 24 | data.length), data);
    }

    @Test
    public void flacCommentsAndPicture() throws IOException {
        Tags t = read(ascii("fLaC"), block(0, false, new byte[34]), block(4, false, comments("title=晚风", "ARTIST=谁", "Lyrics=[00:01.00]啊")),
                block(6, false, picture(4)), block(6, true, picture(3)), new byte[50]);
        assertEquals("晚风", t.title());
        assertEquals("谁", t.artist());
        assertEquals("[00:01.00]啊", t.lyrics());
        assertArrayEquals(ART, t.cover());
        assertNull(t.album());
    }

    @Test
    public void oggCommentsSpanningPages() throws IOException {
        String art = Base64.getEncoder().encodeToString(join(picture(3), new byte[70_000]));
        byte[] packet = join(new byte[] {3}, ascii("vorbis"), comments("TITLE=夜航", "METADATA_BLOCK_PICTURE=" + art));
        var file = new ByteArrayOutputStream();
        file.writeBytes(page(new byte[30], true));
        for (int at = 0; at < packet.length; at += 255 * 255) {
            int n = Math.min(255 * 255, packet.length - at);
            file.writeBytes(page(java.util.Arrays.copyOfRange(packet, at, at + n), n < 255 * 255));
        }
        Tags t = read(file.toByteArray());
        assertEquals("夜航", t.title());
        assertArrayEquals(ART, t.cover());
    }

    private static byte[] page(byte[] data, boolean ends) {
        int full = data.length / 255, count = full + (ends ? 1 : 0);
        byte[] lacing = new byte[count];
        java.util.Arrays.fill(lacing, 0, full, (byte)255);
        if (ends) lacing[full] = (byte)(data.length % 255);
        return join(ascii("OggS"), new byte[22], new byte[] {(byte)count}, lacing, data);
    }

    private static byte[] frame(int version, String id, byte[] data) {
        return version == 2 ? join(ascii(id), new byte[] {(byte)(data.length >> 16), (byte)(data.length >> 8), (byte)data.length}, data)
                : join(ascii(id), version == 4 ? sync(data.length) : big(data.length), new byte[2], data);
    }

    private static byte[] id3(int version, byte[]... frames) {
        byte[] body = join(join(frames), new byte[20]);
        return join(ascii("ID3"), new byte[] {(byte)version, 0, 0}, sync(body.length), body);
    }

    @Test
    public void id3OfEveryVersion() throws IOException {
        byte[] utf16 = join(new byte[] {1, -1, -2}, "晚风".getBytes(StandardCharsets.UTF_16LE), new byte[2]);
        for (int v = 2; v <= 4; v++) {
            boolean old = v == 2;
            byte[] art = old ? join(new byte[] {0}, ascii("PNG"), new byte[] {3, 0}, ART)
                    : join(new byte[] {0}, ascii("image/png"), new byte[] {0, 3}, ascii("front"), new byte[] {0}, ART);
            Tags t = read(id3(v, frame(v, old ? "TT2" : "TIT2", utf16),
                    frame(v, old ? "TP1" : "TPE1", join(new byte[] {0}, "周某某".getBytes(Charset.forName("GB18030")))),
                    frame(v, old ? "PIC" : "APIC", art)), new byte[100]);
            assertEquals("版本 " + v, "晚风", t.title());
            assertEquals("标着 Latin-1 的国标编码", "周某某", t.artist());
            assertArrayEquals(ART, t.cover());
        }
    }

    @Test
    public void synchronizedLyricsBecomeLrc() throws IOException {
        byte[] head = join(new byte[] {3}, ascii("chi"), new byte[] {2, 1, 0});
        Tags lines = read(id3(3, frame(3, "SYLT", join(head, utf("晚风"), new byte[1], big(1_000), utf("操场"), new byte[1], big(4_500)))), new byte[20]);
        var l = dev.skychorus.common.timeline.Lyrics.read(lines.lyrics()).lines();
        assertEquals(2, l.size());
        assertEquals("操场", l.get(1).text());
        assertEquals(4_500, l.get(1).startMs());
        Tags words = read(id3(3, frame(3, "SYLT", join(head, utf("晚"), new byte[1], big(1_000), utf("风"), new byte[1], big(1_400),
                utf("\n海"), new byte[1], big(5_000), utf("边"), new byte[1], big(5_300)))), new byte[20]);
        l = dev.skychorus.common.timeline.Lyrics.read(words.lyrics()).lines();
        assertEquals("晚风", l.get(0).text());
        assertEquals(2, l.get(1).words().size());
    }

    private static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test
    public void waveFilesCanCarryId3() throws IOException {
        byte[] tag = id3(3, frame(3, "TIT2", join(new byte[] {3}, utf("胜利"))));
        assertEquals("胜利", read(ascii("RIFF"), little(0), ascii("WAVE"), ascii("data"), little(6), new byte[6],
                ascii("id3 "), little(tag.length), tag).title());
    }

    private static void loud(float track, float trackPeak, float album, float albumPeak, Tags t) {
        assertEquals(new Loudness(track, trackPeak, album, albumPeak), t.loudness());
    }

    private static byte[] ape(String... pairs) {
        byte[] items = {};
        for (String p : pairs) {
            String[] kv = p.split("=");
            items = join(items, little(kv[1].length()), new byte[4], ascii(kv[0]), new byte[1], ascii(kv[1]));
        }
        return join(items, ascii("APETAGEX"), little(2000), little(items.length + 32), little(pairs.length), new byte[12]);
    }

    private static byte[] box(String type, byte[]... inside) {
        byte[] body = join(inside);
        return join(big(body.length + 8), ascii(type), body);
    }

    private static byte[] value(int kind, byte[] data) { return box("data", big(kind), big(0), data); }

    private static byte[] free(String name, String value) {
        return box("----", box("mean", big(0), ascii("com.apple.iTunes")), box("name", big(0), ascii(name)), value(1, utf(value)));
    }

    @Test
    public void loudnessIsReadFromEveryContainer() throws IOException {
        String[] four = {"REPLAYGAIN_TRACK_GAIN=-7.30 dB", "replaygain_track_peak=0.988", "REPLAYGAIN_ALBUM_GAIN=+1,50 dB", "REPLAYGAIN_ALBUM_PEAK=1.02"};
        loud(-7.3f, 0.988f, 1.5f, 1.02f, read(ascii("fLaC"), block(0, false, new byte[34]), block(4, true, comments(four)), new byte[50]));
        loud(-7.3f, 0.988f, 1.5f, 1.02f, read(page(new byte[30], true), page(join(new byte[] {3}, ascii("vorbis"), comments(four)), true)));
        // Opus 只写整数，而且以 -23 LUFS 为准，差 5 分贝。
        loud(3, Float.NaN, -5, Float.NaN, read(page(new byte[30], true), page(join(ascii("OpusTags"), comments("R128_TRACK_GAIN=-512", "R128_ALBUM_GAIN=-2560")), true)));
        byte[][] frames = new byte[4][];
        for (int i = 0; i < 4; i++) frames[i] = frame(3, "TXXX", join(new byte[1], ascii(four[i].replace('=', '\0'))));
        loud(-7.3f, 0.988f, 1.5f, 1.02f, read(id3(3, frames), new byte[200]));
        // 有的 MP3 写在末尾，后面还跟着旧式标签。
        loud(-7.3f, 0.988f, 1.5f, 1.02f, read(new byte[500], ape(four)));
        loud(-7.3f, 0.988f, 1.5f, 1.02f, read(new byte[500], ape(four), ascii("TAG"), new byte[125]));
        byte[][] items = new byte[5][];
        for (int i = 0; i < 4; i++) items[i] = free(four[i].split("=")[0], four[i].split("=")[1]);
        items[4] = box("\u00A9nam", value(1, utf("夜航")));
        Tags t = read(box("ftyp", ascii("M4A "), big(0)), box("moov", box("udta", box("meta", big(0), box("hdlr", new byte[25]), box("ilst", items)))));
        loud(-7.3f, 0.988f, 1.5f, 1.02f, t);
        assertEquals("夜航", t.title());
        assertEquals(Loudness.NONE, read(ascii("fLaC"), block(0, false, new byte[34]), block(4, true, comments("TITLE=a", "REPLAYGAIN_TRACK_GAIN=没有")), new byte[50]).loudness());
    }

    @Test
    public void loudnessNeverPushesPastFullScale() {
        var both = new Loudness(-6, 0.5f, 6, 0.8f);
        assertEquals(1, both.scale(Loudness.Mode.OFF), 0);
        assertEquals(Math.pow(10, -0.3), both.scale(Loudness.Mode.TRACK), 1e-6);
        assertEquals("要提高 6 分贝，但峰值只留了 1.25 倍的余地", 1.25, both.scale(Loudness.Mode.ALBUM), 1e-6);
        assertEquals("没写专辑的用单曲的", Math.pow(10, -0.3), new Loudness(-6, 0.5f, Float.NaN, Float.NaN).scale(Loudness.Mode.ALBUM), 1e-6);
        assertEquals("峰值已经超了，原样放也要降一点", 0.8, new Loudness(0, 1.25f, Float.NaN, Float.NaN).scale(Loudness.Mode.TRACK), 1e-6);
        assertEquals("离谱的数字有个限度", 10, new Loudness(500, Float.NaN, Float.NaN, Float.NaN).scale(Loudness.Mode.TRACK), 1e-4);
        assertEquals("没有标签就不动", 1, Loudness.NONE.scale(Loudness.Mode.TRACK), 0);
    }

    @Test
    public void mojibakeIsRepaired() {
        String broken = new String("记念".getBytes(StandardCharsets.UTF_8), Charset.forName("GB18030"));
        assertEquals("记念", Tags.repair(broken));
        for (String fine : new String[] {"记念", "晚风 - 谁", "夕焼け", "Ça va", "plain", "运动场"}) assertEquals(fine, Tags.repair(fine));
        assertNull(Tags.repair(null));
    }

    @Test
    public void damagedTagsDoNotThrow() throws IOException {
        assertEquals(Tags.NONE, read(new byte[0]));
        assertNull(read(ascii("fLaC"), big(4 << 24 | 0xFFFFFF)).title());
        assertNull(read(join(ascii("ID3"), new byte[] {3, 0, 0, 0, 0, 1, 0}, ascii("TIT2"), big(0x7FFFFFFF), new byte[200])).title());
        assertTrue(Tags.timed("[00:01.00]a") && !Tags.timed("只有文字"));
    }
}
