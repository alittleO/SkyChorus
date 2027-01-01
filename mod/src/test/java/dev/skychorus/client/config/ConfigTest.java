package dev.skychorus.client.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.skychorus.Fixtures;
import dev.skychorus.client.play.PlayMode;
import dev.skychorus.common.timeline.SongTimeline.Below;
import dev.skychorus.common.timeline.SongTimeline.Sparkle;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ConfigTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Path game, file;

    @Before
    public void open() {
        game = folder.getRoot().toPath();
        file = game.resolve("skychorus/client/config.json");
    }

    @Test
    public void everySettingSurvivesARestart() throws IOException {
        Config c = new Config(game);
        assertFalse("没改过就不写文件", Files.exists(file));
        assertFalse("联网默认关闭", c.online.get());
        assertFalse("默认不读电脑上的播放器", c.desktop.get());
        assertFalse("网页标题默认不发出去", c.desktopWeb.get());
        for (Setting<?> s : c.all()) {
            if (s instanceof Setting.Toggle t) t.set(!t.get());
            else if (s instanceof Setting.Range r) r.set(r.get() == r.max ? r.min : r.max);
            else if (s instanceof Setting.Text t) t.parse("\"C:\\字体\\霞鹜文楷.ttf\"");
            else s.parse(s.options().stream().filter(o -> !o.equals(s.show())).findFirst().orElseThrow());
        }
        Config again = new Config(game);
        for (int i = 0; i < c.all().size(); i++) {
            assertEquals(c.all().get(i).key, c.all().get(i).get(), again.all().get(i).get());
            assertFalse(c.all().get(i).key, again.all().get(i).get().equals(new Config(folder.getRoot().toPath().resolve("空")).all().get(i).get()));
        }
        assertEquals("去掉路径两端的引号", "C:\\字体\\霞鹜文楷.ttf", again.fontCustom.get());
        assertNull(again.problem());
        again.resetAll();
        assertEquals(80, (int)new Config(game).volume.get());
        assertFalse(Files.exists(file.resolveSibling("config.json.tmp")));
    }

    @Test
    public void handEditsAreForgiven() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"volume\": 500, \"stars\": \"REACTIVE\", \"theme\": \"金色\", \"以后才有的\": [1, 2], \"dust\": false}");
        Config c = new Config(game);
        assertEquals("超出范围收到边界", 100, (int)c.volume.get());
        assertEquals(Config.Stars.REACTIVE, c.stars.get());
        assertEquals(Config.Theme.COVER, c.theme.get());
        assertEquals("以前的关就是 0", 0, (int)c.dust.get());
        assertTrue(c.problem().contains("theme"));
        c.volume.set(30);
        assertEquals("不认识的设置原样留着", "[1,2]", JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("以后才有的").toString());
    }

    @Test
    public void oldDefaultsMoveToTheNewOnes() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"font\": \"serif\", \"wings.count\": 6, \"volume\": 30}");
        Config c = new Config(game);
        assertNull(c.problem());
        assertEquals(Config.Font.ZHUQUE, c.font.get());
        assertEquals("默认更密", 12, (int)c.wingCount.get());
        assertEquals("默认贴着天盖", 100, (int)c.curve.get());
        assertEquals("默认 32 格远", 32, (int)c.distance.get());
        assertEquals("默认尽量排成一行", 24, (int)c.widest.get());
        assertEquals(30, (int)c.volume.get());
        c.wingCount.set(6);
        assertEquals("新文件里写的 6 就是玩家要的 6", 6, (int)new Config(game).wingCount.get());
        Files.writeString(file, "{\"font\": \"sans\", \"wings.count\": 4}");
        assertEquals("改过的照旧", Config.Font.SANS, new Config(game).font.get());
        assertEquals(4, (int)new Config(game).wingCount.get());
        Files.writeString(file, "{\"version\": 2, \"wings.count\": 8, \"dust\": true, \"translation\": true}");
        c = new Config(game);
        assertNull(c.problem());
        assertEquals("上一版的默认也跟着换", 12, (int)c.wingCount.get());
        assertEquals("以前的开就是平常的多少", 100, (int)c.dust.get());
        assertEquals("默认显示下一句", Below.NEXT, c.below.get());
        assertEquals("译文默认是主句的一半，和以前一样大", 50, (int)c.gloss.get());
        assertEquals("默认自然叠影", Spread.LAYERED, c.spread.get());
        c.wingCount.set(8);
        c.curve.parse("900");
        c.distance.parse("900");
        c.spread.parse("tight");
        c.below.set(Below.TRANSLATION);
        c.gloss.parse("900");
        c = new Config(game);
        assertEquals("译文最大和主句一样", 100, (int)c.gloss.get());
        assertEquals("新文件里写的 8 就是玩家要的 8", 8, (int)c.wingCount.get());
        assertEquals("最弯到 150", 150, (int)c.curve.get());
        assertEquals("最远 96 格", 96, (int)c.distance.get());
        assertEquals(Spread.TIGHT, c.spread.get());
        assertEquals(Below.TRANSLATION, c.below.get());
        Files.writeString(file, "{\"version\": 3, \"distance\": 24, \"font.size\": 130, \"curve\": 60}");
        Config old = new Config(game);
        assertEquals("大小换了基准，旧数字不再套用", 100, (int)old.size.get());
        assertEquals(32, (int)old.distance.get());
        assertEquals("别的照旧", 60, (int)old.curve.get());
        old.size.set(130);
        old.distance.set(48);
        old = new Config(game);
        assertEquals("新文件里写的就是玩家要的", 130, (int)old.size.get());
        assertEquals(48, (int)old.distance.get());
        Files.writeString(file, "{\"version\": 4, \"distance\": 48, \"font.size\": 90}");
        old = new Config(game);
        assertEquals("以前的默认换成新的默认", 32, (int)old.distance.get());
        assertEquals("大小照旧", 90, (int)old.size.get());
        Files.writeString(file, "{\"version\": 4, \"distance\": 40}");
        assertEquals("自己调过的照旧", 40, (int)new Config(game).distance.get());
        for (int version : new int[] {4, 5, 6}) {
            Files.writeString(file, "{\"version\": " + version + ", \"distance\": 24}");
            old = new Config(game);
            assertEquals("24 也是以前的默认", 32, (int)old.distance.get());
        }
        old.distance.set(24);
        assertEquals("之后自己调回 24 就留着", 24, (int)new Config(game).distance.get());
        Files.writeString(file, "{\"version\": 5, \"wings.fonts\": true, \"distance\": 48}");
        old = new Config(game);
        assertFalse("两翼默认和主句同一款字", old.wingFonts.get());
        assertEquals("这一版里写的 48 就是玩家要的", 48, (int)old.distance.get());
        old.wingFonts.set(true);
        assertTrue("自己打开的照旧", new Config(game).wingFonts.get());
        c.below.set(Below.TRANSLATION);
        assertFalse("旧的设置不再留着", Files.readString(file).contains("\"translation\":"));
    }

    /** 0.7.0 拿掉了八款自带字体，旧设置里写着它们时不报错，换回默认的。 */
    @Test
    public void retiredFontsQuietlyFallBack() throws IOException {
        Files.createDirectories(file.getParent());
        for (String gone : new String[] {"cinema", "wenkai", "smiley", "qiuhong", "foxi", "zhimang", "mashan", "LIUJIAN"}) {
            Files.writeString(file, "{\"version\": 7, \"font\": \"" + gone + "\", \"font.latin\": \"" + gone + "\", \"volume\": 6}");
            Config c = new Config(game);
            assertNull(gone, c.problem());
            assertEquals(Config.Font.ZHUQUE, c.font.get());
            assertEquals(Config.Latin.AUTO, c.latin.get());
            assertEquals("别的照旧", 6, (int)c.volume.get());
        }
        for (String kept : new String[] {"chunfeng", "longcang", "yozai", "system", "sans"}) {
            Files.writeString(file, "{\"version\": 7, \"font\": \"" + kept + "\", \"font.latin\": \"bodoni\"}");
            Config c = new Config(game);
            assertEquals(kept, c.font.show());
            assertEquals(Config.Latin.BODONI, c.latin.get());
        }
    }

    @Test
    public void damagedFileIsKeptAside() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"volume\": 30,,");
        Config c = new Config(game);
        assertEquals(80, (int)c.volume.get());
        assertNotNull(c.problem());
        c.volume.set(55);
        assertEquals("{\"volume\": 30,,", Files.readString(file.resolveSibling("config.damaged.json")));
        assertEquals(55, (int)new Config(game).volume.get());
    }

    @Test
    public void wrongInputIsExplained() {
        Config c = new Config(game);
        for (var s : new Setting<?>[] {c.volume, c.stars, c.dust}) {
            assertNotNull(assertThrows(IllegalArgumentException.class, () -> s.parse("随便")).getMessage());
        }
        assertEquals(80, (int)c.volume.get());
    }

    /** 字顶光效默认换成了星尘。以前的 bars 就是微芒，只有写在旧文件里时才换掉。 */
    @Test
    public void oldBarsBecomeStardust() throws IOException {
        assertEquals(Sparkle.DUST, new Config(game).sparkle.get());
        assertEquals(PlayMode.LOOP, new Config(game).playMode.get());
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"version\": 7, \"dust.style\": \"bars\", \"volume\": 6}");
        Config c = new Config(game);
        assertNull(c.problem());
        assertEquals(Sparkle.DUST, c.sparkle.get());
        assertEquals("别的照旧", 6, (int)c.volume.get());
        c.sparkle.set(Sparkle.GLIMMER);
        c.playMode.set(PlayMode.SHUFFLE);
        c = new Config(game);
        assertEquals("之后自己选的留着", Sparkle.GLIMMER, c.sparkle.get());
        assertEquals(PlayMode.SHUFFLE, c.playMode.get());
    }
}
