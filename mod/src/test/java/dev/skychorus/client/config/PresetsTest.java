package dev.skychorus.client.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PresetsTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Path game, file;
    private Config c;

    @Before
    public void open() {
        game = folder.getRoot().toPath();
        file = game.resolve("skychorus/client/presets.json");
        c = new Config(game);
    }

    @Test
    public void aLookComesBackAfterARestart() {
        assertTrue(c.presets.names().isEmpty() && c.presets.now().isEmpty() && !c.presets.changed());
        assertFalse("没存过就没有文件", Files.exists(file));
        c.font.set(Config.Font.CHUNFENG);
        c.latin.set(Config.Latin.INSTRUMENT);
        c.theme.set(Config.Theme.SUNSET);
        c.height.set(30);
        c.wings.set(false);
        assertEquals("片场 夜", c.presets.save("  片场 夜\n"));
        c.font.set(Config.Font.ZHUQUE);
        c.theme.set(Config.Theme.COVER);
        c.height.set(14);
        c.wings.set(true);
        c.spread.set(Spread.FAINT);
        assertTrue(c.presets.changed());
        c.presets.save("平常");
        assertFalse(c.presets.changed());

        Config again = new Config(game);
        assertEquals("按存下的先后", List.of("片场 夜", "平常"), again.presets.names());
        assertEquals("平常", again.presets.now());
        again.volume.set(33);
        again.size.set(120);
        assertTrue("字体换了，要重新准备字形", again.presets.use("片场 夜"));
        assertEquals(Config.Font.CHUNFENG, again.font.get());
        assertEquals(Config.Latin.INSTRUMENT, again.latin.get());
        assertEquals(Config.Theme.SUNSET, again.theme.get());
        assertEquals(30, (int)again.height.get());
        assertFalse(again.wings.get());
        assertEquals("音量和字号不归预设管", 33 * 1000 + 120, again.volume.get() * 1000 + again.size.get());
        assertFalse("换上的就是存下的", again.presets.changed());
        Config last = new Config(game);
        assertEquals("换上以后写进了设置文件", 30, (int)last.height.get());
        assertEquals("片场 夜", last.presets.now());
        last.height.set(31);
        assertTrue(last.presets.changed());
        assertFalse("字体没变就不用重新准备", last.presets.use("片场 夜"));
        assertNull(last.presets.problem());
    }

    @Test
    public void savingAgainReplacesInPlace() {
        c.presets.save("甲");
        c.presets.save("乙");
        c.height.set(33);
        c.presets.save("甲");
        assertEquals(List.of("甲", "乙"), c.presets.names());
        c.height.set(20);
        c.presets.use("甲");
        assertEquals(33, (int)c.height.get());
        c.presets.remove("甲");
        assertEquals(List.of("乙"), new Config(game).presets.names());
        assertEquals("删掉正用着的那套，样子不变", "", c.presets.now());
        assertEquals(33, (int)c.height.get());
        assertThrows(IllegalArgumentException.class, () -> c.presets.use("甲"));
        assertThrows(IllegalArgumentException.class, () -> c.presets.remove("甲"));
        assertThrows(IllegalArgumentException.class, () -> c.presets.save(" \u00a7 \n"));
        assertEquals("名字太长就截断", Presets.LONGEST, c.presets.save("长".repeat(60)).length());
    }

    /** 自选字体的路径只在用着自选字体时才算这套样子的一部分。 */
    @Test
    public void aFontPathCountsOnlyWhileItIsUsed() throws IOException {
        c.presets.save("甲");
        assertFalse(Files.readString(file).contains("font.custom"));
        c.fontCustom.set("霞鹜文楷");
        assertFalse("没用上的路径变了，样子没变", c.presets.changed());
        c.font.set(Config.Font.CUSTOM);
        c.presets.save("乙");
        c.fontCustom.set("别的字体");
        assertTrue(c.presets.changed());
        assertTrue(c.presets.use("乙"));
        assertEquals("霞鹜文楷", c.fontCustom.get());
    }

    @Test
    public void damagedFilesAreKeptAside() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"presets\": {");
        assertTrue(c.presets.names().isEmpty());
        assertNotNull(c.presets.problem());
        c.presets.save("新的");
        assertEquals("{\"presets\": {", Files.readString(file.resolveSibling("presets.damaged.json")));
        Files.writeString(file, "{\"now\":\"没有的\",\"presets\":{\"手写\":{\"height\":\"高\",\"theme\":\"night\",\"volume\":5},\"坏的\":3}}");
        c.presets.reload();
        assertEquals(List.of("手写"), c.presets.names());
        assertEquals("", c.presets.now());
        int height = c.height.get(), volume = c.volume.get();
        c.presets.use("手写");
        assertEquals("认得出的照样换上", Config.Theme.NIGHT, c.theme.get());
        assertEquals("认不出的那一项不动", height, (int)c.height.get());
        assertEquals("预设里混进别的设置也不理", volume, (int)c.volume.get());
        assertTrue(c.presets.problem().contains("height"));
    }
}
