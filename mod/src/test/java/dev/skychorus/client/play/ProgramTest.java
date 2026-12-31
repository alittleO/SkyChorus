package dev.skychorus.client.play;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.desktop.DesktopFake;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProgramTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void theBroadcastGoesFirst() throws Exception {
        var config = new Config(folder.getRoot().toPath());
        var desktop = DesktopFake.playing(config, "晚风");
        var program = new Program(new SongPlayer(config), desktop);
        assertTrue(program.outside());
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
}
