package dev.skychorus.client.play;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.desktop.DesktopFake;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProgramTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** 别处在放的一首。 */
    private static final class Fake implements Playing {
        Track track;
        boolean paused;

        void play(String title) { track = Track.outside(new Song(title, null, null, null, null, null), new Tags(title, "甲", "", null, null), Lyrics.NONE, "", 1_000); }

        @Override public Track track() { return track; }
        @Override public double positionMs() { return 0; }
        @Override public boolean paused() { return paused; }
        @Override public Beat.Level beat() { return null; }
    }

    private SongPlayer songs() { return new SongPlayer(new Config(folder.getRoot().toPath())); }

    @Test
    public void theBroadcastGoesFirst() throws Exception {
        var config = new Config(folder.getRoot().toPath());
        var desktop = DesktopFake.playing(config, "晚风");
        var program = new Program(new SongPlayer(config), desktop, new Fake());
        assertTrue(program.outside());
        assertTrue(program.onDesktop());
        assertTrue(program.track().isOutside());
        assertFalse(program.paused());
        program.air(true);
        assertFalse("听着世界广播时，电脑播放器让开", program.outside());
        assertNull("歌还没取好也不插进来", program.track());
        program.air(false);
        assertTrue("广播结束就回来", program.outside());
        desktop.enable(false);
        assertFalse(program.outside());
        assertNull(program.track());
    }

    @Test
    public void aDiscPlaysWhenNothingElseDoes() {
        Fake desktop = new Fake(), discs = new Fake();
        var program = new Program(songs(), desktop, discs);
        assertTrue("空着时，唱片机一响就能上", program.vacant());
        assertFalse(program.onDisc());
        discs.play("晨光");
        assertSame(discs.track, program.track());
        assertTrue(program.onDisc());
        assertTrue(program.outside());
        assertFalse(program.onDesktop());

        desktop.play("晚风");
        assertSame("电脑播放器在响时归它", desktop.track, program.track());
        assertFalse(program.vacant());
        assertFalse(program.onDisc());
        desktop.paused = true;
        assertSame("停着就让给唱片机", discs.track, program.track());
        discs.track = null;
        assertSame("唱片机停了又回来", desktop.track, program.track());
        assertTrue(program.onDesktop());

        discs.play("晨光");
        program.air(true);
        assertFalse(program.vacant());
        assertNull("世界广播在最前面", program.track());
    }
}
