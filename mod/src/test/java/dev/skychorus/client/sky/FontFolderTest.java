package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.config.Config.Font;
import dev.skychorus.client.sky.TextRaster.Style;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FontFolderTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Path outside, home;
    private FontFolder fonts;

    @Before
    public void open() throws IOException {
        outside = folder.newFolder("下载").toPath();
        home = folder.getRoot().toPath().resolve("client/fonts");
        fonts = new FontFolder(home);
    }

    private Path font(String as, String bundled) throws IOException {
        try (var in = FontFolder.class.getResourceAsStream("/assets/skychorus/fonts/" + bundled)) {
            Files.write(outside.resolve(as), in.readAllBytes());
        }
        return outside.resolve(as);
    }

    @Test
    public void importedFontsAreCopiedOnceAndNeverOverwritten() throws IOException {
        assertEquals("还没有这个文件夹", List.of(), fonts.names());
        Path mine = font("我的 字体.ttf", "instrument_serif/InstrumentSerif-Regular.ttf");
        assertEquals("我的 字体.ttf", fonts.add(mine));
        assertEquals("再导入一次还是同一份", "我的 字体.ttf", fonts.add(mine));
        assertEquals("从文件夹里选自己也没事", "我的 字体.ttf", fonts.add(home.resolve("我的 字体.ttf")));
        Path other = font("我的 字体.ttf", "cormorant_garamond/CormorantGaramond-Medium.ttf");
        assertEquals("重名但不是同一款", "我的 字体 2.ttf", fonts.add(other));
        assertEquals(List.of("我的 字体 2.ttf", "我的 字体.ttf"), fonts.names());
        assertEquals("原文件没有动", -1, Files.mismatch(other, home.resolve("我的 字体 2.ttf")));
        assertEquals("我的 字体", FontFolder.title("我的 字体.ttf"));
    }

    @Test
    public void whatIsNotAFontIsRefusedWithAReason() throws IOException {
        Path text = Files.writeString(outside.resolve("说明.txt"), "不是字体"), broken = Files.writeString(outside.resolve("坏的.TTF"), "也不是字体");
        assertTrue(assertThrows(IOException.class, () -> fonts.add(text)).getMessage().contains("说明.txt"));
        assertTrue(assertThrows(IOException.class, () -> fonts.add(broken)).getMessage().contains("坏的.TTF"));
        assertEquals("没有留下东西", List.of(), fonts.names());
    }

    @Test
    public void onlyPlainNamesAreLookedUpInTheFolder() throws IOException {
        fonts.add(font("a.ttf", "instrument_serif/InstrumentSerif-Regular.ttf"));
        assertEquals(home.resolve("a.ttf").toString(), fonts.locate("a.ttf"));
        for (String same : new String[] {"b.ttf", "Georgia", "../a.ttf", "C:/Windows/Fonts/a.ttf", "..\\a.ttf", ""}) assertEquals(same, fonts.locate(same));
    }

    @Test
    public void fontsWithoutChineseAreRecognised() throws IOException {
        assertTrue(fonts.han(fonts.add(font("a.ttf", "long_cang/LongCang-Regular.ttf"))));
        assertTrue("只有字母，当英文字体用", !fonts.han(fonts.add(font("b.ttf", "instrument_serif/InstrumentSerif-Regular.ttf"))));
        assertTrue("裁剪过，没有“的”", FontFolder.han(having("天际回响晚风星河轻声唱abc")));
        assertTrue("英文字体里偶尔有几个汉字", !FontFolder.han(having("abcXYZ一二三")));
    }

    /** 只有这几个字的字体。 */
    private static java.awt.Font having(String letters) {
        return new java.awt.Font("Dialog", java.awt.Font.PLAIN, 12) {
            @Override public boolean canDisplay(char c) { return letters.indexOf(c) >= 0; }
        };
    }

    @Test
    public void theInterfaceWritesWithAnImportedFont() throws Exception {
        fonts.add(font("a.ttf", "instrument_serif/InstrumentSerif-Regular.ttf"));
        String file = fonts.locate("a.ttf");
        var raster = new TextRaster(new Style(Font.CUSTOM, file));
        assertNull(raster.missing());
        assertTrue(raster.fontOf("Evening", 0).startsWith("Instrument Serif"));
        Pen.Line line = Pen.write(new Pen.Look(Font.CUSTOM, file), "Evening 晚风", 20).get(30, TimeUnit.SECONDS);
        assertTrue(line.width() > 60 && line.width() < 200);
        assertTrue(line.image().getWidth() >= line.width() + 2 * line.pad() - 1 && line.baseline() > line.pad());
        int ink = 0;
        for (int y = 0; y < line.image().getHeight(); y++) for (int x = 0; x < line.image().getWidth(); x++) if ((line.image().getRGB(x, y) & 255) > 200) ink++;
        assertTrue("写出了字", ink > 50);
    }
}
