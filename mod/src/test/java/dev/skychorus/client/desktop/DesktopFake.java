package dev.skychorus.client.desktop;

import dev.skychorus.client.config.Config;
import java.util.List;

/** 别的包里的测试也要一个正在放歌的假播放器。 */
public final class DesktopFake {
    private DesktopFake() {}

    public static Desktop playing(Config config, String title) throws InterruptedException {
        var now = List.of(new MediaState("cloudmusic.exe", true, true, title, "甲", "", 1_000, 200_000, System.currentTimeMillis(), 1));
        var desktop = new Desktop(config, () -> new MediaSource() {
            @Override public List<MediaState> read() { return now; }
            @Override public byte[] picture(String app) { return null; }
            @Override public void close() {}
        });
        desktop.testing = true;
        desktop.enable(true);
        for (int i = 0; i < 800 && desktop.track() == null; i++) {
            desktop.tick(true);
            Thread.sleep(10);
        }
        return desktop;
    }
}
