package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.config.Config.Font;
import dev.skychorus.client.config.Config.Latin;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class FontFinderTest {
    @Test
    public void namesMatchHoweverTheyAreTyped() {
        for (String wanted : new String[] {"", " ", "马善", "楷书", "Ma Shan", "mashan", "MASHAN", "shan 楷", "ma-shan"}) assertTrue(wanted, FontFinder.matches(wanted, "马善政楷书 Ma Shan", "mashanzheng kaishu"));
        assertTrue("拼音", FontFinder.matches("kaishu", "马善政楷书", "mashanzheng kaishu"));
        for (String wanted : new String[] {"宋", "mashan 宋", "*", "[", "\\"}) assertFalse(wanted, FontFinder.matches(wanted, "马善政楷书 Ma Shan", "mashanzheng kaishu"));
    }

    /** 每台电脑装的字体不同，这里只查找到的都真能用。 */
    @Test
    public void everyInstalledFontCanBeChosen() throws Exception {
        var all = FontFinder.installed().get(60, TimeUnit.SECONDS);
        assertEquals("不重复", all.size(), all.stream().map(FontFinder.Family::english).distinct().count());
        assertTrue(all.stream().noneMatch(f -> f.english().equals("Dialog") || f.name().isBlank()));
        for (var f : all.stream().filter(FontFinder.Family::han).limit(4).toList()) {
            var raster = new TextRaster(new TextRaster.Style(Font.CUSTOM, f.name()));
            assertEquals(f.name(), null, raster.missing());
            assertEquals(f.english(), raster.fontOf("的", 0));
        }
        for (var f : all.stream().filter(FontFinder.Family::latin).limit(4).toList()) {
            var raster = new TextRaster(new TextRaster.Style(Font.ZHUQUE, "", Latin.CUSTOM, f.name()));
            assertEquals(f.name(), null, raster.missing());
            assertEquals(f.english(), raster.fontOf("a", 0));
        }
    }
}
