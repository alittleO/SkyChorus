package dev.skychorus.client.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 用假的系统接口走完整条路：后台读、主线程收、换歌、换封面、关掉。 */
public class DesktopTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final AtomicInteger opened = new AtomicInteger(), closed = new AtomicInteger(), reads = new AtomicInteger();
    private final List<Track> started = new ArrayList<>();
    private volatile List<MediaState> all = List.of();
    private volatile byte[] picture;
    private volatile String broken;
    private Config config;
    private Desktop desktop;

    @Before
    public void open() {
        config = new Config(folder.getRoot().toPath());
        desktop = new Desktop(config, () -> {
            opened.incrementAndGet();
            if (broken != null) throw new IOException(broken);
            return new MediaSource() {
                @Override public List<MediaState> read() { reads.incrementAndGet(); return all; }
                @Override public byte[] picture(String app) { return picture; }
                @Override public void close() { closed.incrementAndGet(); }
            };
        });
        desktop.testing = true;
        desktop.onSong(started::add);
    }

    @After public void stop() { desktop.stop(); }

    private void until(String what, BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 800; i++) {
            desktop.tick(true);
            if (done.getAsBoolean()) return;
            Thread.sleep(10);
        }
        throw new AssertionError("等不到：" + what);
    }

    private static MediaState state(String app, String title, double at) {
        return new MediaState(app, true, true, title, "甲", "海边", at, 200_000, System.currentTimeMillis(), 1);
    }

    private static byte[] image(int color) throws IOException {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 1024; i++) image.setRGB(i % 32, i / 32, color);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    public void nothingIsReadUntilItIsTurnedOn() throws Exception {
        for (int i = 0; i < 20; i++) desktop.tick(true);
        Thread.sleep(300);
        assertEquals("默认关着，什么也不碰", 0, opened.get());
        assertFalse(desktop.on());
        desktop.enable(true);
        for (int i = 0; i < 5; i++) desktop.tick(false);
        assertEquals("不在世界里也不读", 0, opened.get());
        until("开始读", desktop::ready);
        assertNull(desktop.track());
        desktop.enable(false);
        for (int i = 0; i < 200 && closed.get() == 0; i++) Thread.sleep(10);
        assertEquals("关掉以后系统接口要还回去", 1, closed.get());
        int before = reads.get();
        Thread.sleep(600);
        assertEquals("也不再读", before, reads.get());
    }

    @Test
    public void followsSongsAndCovers() throws Exception {
        desktop.enable(true);
        picture = image(0xF08020);
        all = List.of(state("cloudmusic.exe", "晚风", 30_000));
        until("跟上第一首", () -> desktop.track() != null);
        Track first = desktop.track();
        assertEquals("晚风 - 甲", first.name());
        assertEquals("网易云音乐", desktop.player());
        assertTrue(first.isOutside());
        assertEquals(200_000, first.durationMs());
        assertEquals(30_000, desktop.positionMs(), 2_000);
        assertNull("听不到声音，没有低音可跟", desktop.beat());
        until("封面", () -> first.palette() != null && first.cover() != null);
        desktop.offset(500);
        double with = desktop.positionMs();
        desktop.offset(0);
        assertEquals("正数让歌词提前", 500, with - desktop.positionMs(), 100);
        config.bluetooth.set(300);
        assertEquals("蓝牙补偿照样算", with - 800, desktop.positionMs(), 100);

        // 同一张封面、换了专辑：可能是播放器还没换好，先不用旧的。
        all = List.of(new MediaState("cloudmusic.exe", true, true, "晨光", "乙", "山里", 0, 180_000, System.currentTimeMillis(), 1));
        until("换歌", () -> desktop.track() != first);
        Track second = desktop.track();
        Thread.sleep(300);
        desktop.tick(true);
        assertNull("上一首的封面不会安到这一首上", second.palette());
        picture = image(0x2040E0);
        until("新封面", () -> second.palette() != null);
        assertEquals(List.of(first, second), started);

        all = List.of();
        until("消失一会儿", () -> desktop.track() == null);
        all = List.of(new MediaState("cloudmusic.exe", true, false, "晨光", "乙", "山里", 9_000, 180_000, System.currentTimeMillis(), 1));
        until("回来时封面还在", () -> desktop.track() != null && desktop.track().palette() != null);
        assertTrue(desktop.paused());
        assertEquals("晨光 - 乙", desktop.track().name());
        all = List.of();
        until("关掉播放器", () -> desktop.track() == null);
        assertNull(desktop.player());
        assertEquals(0, desktop.positionMs(), 0);
    }

    @Test
    public void unknownLengthIsLearntLater() throws Exception {
        desktop.enable(true);
        all = List.of(new MediaState("QQMusic.exe", true, true, "晚风", "甲", "", 0, 0, 0, 1));
        until("跟上", () -> desktop.track() != null);
        assertTrue(desktop.lost());
        desktop.at(60_000);
        assertEquals(60_000, desktop.positionMs(), 200);
        assertFalse(desktop.lost());
        desktop.length(desktop.track(), 200_000);
        assertEquals(200_000, desktop.track().durationMs());
        for (int i = 0; i < 60; i++) { desktop.tick(true); Thread.sleep(10); }
        assertEquals("读下一次时不会又忘掉", 200_000, desktop.track().durationMs());
        assertTrue("听歌的软件可以自动找词", desktop.searchable());
        all = List.of(new MediaState("chrome.exe", true, true, "某个视频", "频道", "", 1, 9, 1, 1));
        until("换成浏览器", desktop::browser);
        assertFalse("网页标题不会自动发出去", desktop.searchable());
        config.desktopWeb.set(true);
        assertTrue(desktop.searchable());
    }

    @Test
    public void failuresAreToldAndRetried() throws Exception {
        broken = "打不开";
        desktop.enable(true);
        until("说出原因", () -> desktop.trouble() != null);
        assertEquals("打不开", desktop.trouble());
        assertNull(desktop.track());
        assertTrue(desktop.describe().getFirst().contains("打不开"));
        Desktop again = desktop;
        again.stop();
        broken = null;
        until("重新打开", () -> desktop.ready() && desktop.trouble() == null);
        assertNotNull(desktop.describe());
        assertNotSame(0, opened.get());
    }
}
