package dev.skychorus.client.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Show;
import dev.skychorus.common.timeline.SongTimeline;
import dev.skychorus.common.timeline.SongTimeline.Below;
import dev.skychorus.common.timeline.SongTimeline.Options;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.nio.file.Path;
import java.util.List;
import org.junit.Test;

public class TrackTest {
    private static Options options(int wings, Spread spread) { return new Options(true, Below.NEXT, false, wings, 0.9f, 1, dev.skychorus.common.timeline.SongTimeline.Sparkle.GLIMMER, spread, 24); }

    private static SongTimeline settle(Track track, Options options) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!track.timeline(options).options().equals(options)) {
            assertTrue("排不完", System.nanoTime() < end);
            Thread.sleep(2);
        }
        return track.timeline(options);
    }

    @Test
    public void changedOptionsAreArrangedInTheBackground() throws Exception {
        var lrc = new StringBuilder();
        for (int i = 0; i < 90; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 3 / 60, i * 3 % 60, i % 2 == 0 ? "晚风把操场吹成了海" : "树影沿着台阶游上来"));
        var silence = new PcmSource() {
            @Override public String codec() { return "静音"; }
            @Override public int channels() { return 1; }
            @Override public int sampleRate() { return 48_000; }
            @Override public long frames() { return 48_000; }
            @Override public int read(float[] out, int frames) { return 0; }
            @Override public void seek(long frame) {}
            @Override public void close() {}
        };
        var track = new Track(new Song("歌", Path.of("歌.wav"), null, null, null, null), silence, Tags.NONE, null, null, Lyrics.parse(lrc.toString()), "测试", Show.NONE, List.of());
        Options first = options(12, Spread.LAYERED), tight = options(12, Spread.TIGHT);
        var before = track.timeline(first);
        assertEquals("开播时当场排好", first, before.options());
        assertSame("没改就不重排", before, track.timeline(first));
        assertSame("重排时先用旧的", before, track.timeline(tight));
        var after = settle(track, tight);
        assertEquals("和当场排出来的一样", new SongTimeline(track.lyrics(), Show.NONE, tight).at(60_000), after.at(60_000));
        assertFalse(after.at(60_000).equals(before.at(60_000)));
        // 连着拖动时，停在哪里最后就是哪里。
        for (int wings = 1; wings <= 14; wings++) track.timeline(options(wings, Spread.TIGHT));
        assertEquals(5, settle(track, options(5, Spread.TIGHT)).options().wings());
        // 排到一半换了歌词，旧歌词排出来的不能再用。
        track.timeline(first);
        track.lyrics(Lyrics.parse("[00:01.00]钟声"), "另一份");
        assertEquals("钟声", settle(track, first).at(2_000).caption());
    }
}
