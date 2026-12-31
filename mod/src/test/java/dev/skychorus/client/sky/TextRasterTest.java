package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.config.Config.Font;
import dev.skychorus.client.config.Config.Latin;
import dev.skychorus.client.sky.TextRaster.Style;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.Test;

/** 每台电脑装的字体不同，这里只检查选字体的规则。 */
public class TextRasterTest {
    private static boolean inked(TextBlock b) {
        for (int i = 0; i < b.pixels().limit(); i++) if (i % 3 != 1 && (b.pixels().get(i) & 255) > 200) return true;
        return false;
    }

    @Test
    public void unknownFontsFallBackAndSayWhy() {
        for (String name : new String[] {"", "没有这种字体", "Z:/没有/这个.ttf"}) {
            var raster = new TextRaster(new Style(Font.CUSTOM, name));
            assertNotNull(raster.missing());
            assertTrue("照样画得出字", inked(raster.render("晚风 wind", 24)));
        }
        assertNull(new TextRaster(new Style(Font.ZHUQUE, "")).missing());
    }

    @Test
    public void bundledFontsLoadAndSwitch() {
        String[][] pairs = {{"ZHUQUE", "Instrument Serif", "Zhuque Fangsong"}};
        for (String[] pair : pairs) {
            var raster = new TextRaster(new Style(Font.valueOf(pair[0]), ""));
            assertNull(raster.missing());
            assertTrue("西文 " + raster.fontOf("Evening", 0), raster.fontOf("Evening", 0).startsWith(pair[1]));
            for (String word : new String[] {"晚", "臺", "焼", "の", "风…"}) {
                assertTrue(pair[0] + " " + word + " 走 " + raster.fontOf(word, word.length() - 1), raster.fontOf(word, word.length() - 1).startsWith(pair[2]));
            }
            assertTrue("极生僻的字交给系统字体", !raster.fontOf("𠮷", 0).startsWith(pair[2]) || inked(raster.render("𠮷野", 24)));
            for (String word : new String[] {"晚风把操场吹成了海", "Evening Bell", "夕焼けの校庭", "臺灣"}) assertTrue(word, inked(raster.render(word, 24)));
        }
        // 手写体用自己的字母，或配一款衬线西文。缺的标点、假名和繁体字由自带的字体补，不靠玩家电脑上装了什么。
        String[][] hands = {{"CHUNFENG", "Cormorant Garamond", "Slidechunfeng", "Zhuque Fangsong"}, {"LONGCANG", "Long Cang", "Long Cang", "Zhuque Fangsong"}, {"YOZAI", "Yozai", "Yozai", "Yozai"}};
        for (String[] hand : hands) {
            var raster = new TextRaster(new Style(Font.valueOf(hand[0]), ""));
            assertNull(raster.missing());
            assertTrue(hand[0] + " 西文走 " + raster.fontOf("Evening", 0), raster.fontOf("Evening", 0).startsWith(hand[1]));
            for (String word : new String[] {"晚", "回", "说"}) assertTrue(hand[0] + " 走 " + raster.fontOf(word, 0), raster.fontOf(word, 0).startsWith(hand[2]));
            assertTrue(hand[0] + " 补字走 " + raster.fontOf("风の", 1), raster.fontOf("风の", 1).startsWith(hand[3]));
            assertTrue(hand[0] + " 间隔号走 " + raster.fontOf("风·", 1), raster.fontOf("风·", 1).startsWith(hand[2]) || raster.fontOf("风·", 1).startsWith(hand[3]));
            for (String word : new String[] {"晚风把操场吹成了海", "“回头，”他说……", "Evening café", "夕焼けの校庭", "臺灣"}) assertTrue(word, inked(raster.render(word, 24)));
        }
        assertEquals("自带四款，系统三款，还有自选的", List.of("ZHUQUE", "CHUNFENG", "LONGCANG", "YOZAI", "KAI", "SYSTEM", "SANS", "CUSTOM"), Arrays.stream(Font.values()).map(Enum::name).toList());
        assertEquals(List.of("ZHUQUE", "CHUNFENG", "LONGCANG", "YOZAI"), Arrays.stream(Font.values()).filter(Font::bundled).map(Enum::name).toList());
        String system = new TextRaster(new Style(Font.SYSTEM, "")).mainFont();
        assertTrue("仍可换回系统字体 " + system, !system.contains("Instrument"));
    }

    /** 装了楷体就用楷体，没装时说一声，用默认的顶上。宋体同理，只是不用说。 */
    @Test
    public void systemFontsAreFoundByName() {
        var installed = new HashSet<>(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ENGLISH)));
        String kai = Stream.of("KaiTi", "STKaiti", "Kaiti SC", "Kaiti TC", "BiauKai", "BiauKaiTC", "DFKai-SB", "KaiTi_GB2312", "AR PL UKai CN").filter(installed::contains).findFirst().orElse(null);
        var raster = new TextRaster(new Style(Font.KAI, ""));
        assertEquals(kai == null, raster.missing() != null);
        assertEquals(kai == null ? "Zhuque Fangsong (technical preview)" : kai, raster.fontOf("晚", 0));
        assertTrue(raster.fontOf("Evening", 0), raster.fontOf("Evening", 0).startsWith(kai == null ? "Instrument Serif" : "Cormorant Garamond"));
        assertTrue("字母仍可另选", new TextRaster(new Style(Font.KAI, "", Latin.BODONI, "")).fontOf("Evening", 0).startsWith("Bodoni Moda"));
        assertTrue(inked(raster.render("晚风把操场吹成了海 Evening", 24)));
        Stream.of("SimSun", "Songti SC", "STSong").filter(installed::contains).findFirst().ifPresent(song -> assertEquals(song, new TextRaster(new Style(Font.SYSTEM, "")).fontOf("晚", 0)));
    }

    /** 字母单独换一款，汉字和中文标点不受影响。 */
    @Test
    public void lettersCanUseTheirOwnFont() {
        String[][] letters = {{"INSTRUMENT", "Instrument Serif"}, {"CORMORANT", "Cormorant Garamond"}, {"BODONI", "Bodoni Moda"}, {"DMSERIF", "DM Serif Display"}, {"YOZAI", "Yozai"}, {"LONGCANG", "Long Cang"}};
        for (String[] l : letters) for (Font han : new Font[] {Font.ZHUQUE, Font.YOZAI}) {
            var raster = new TextRaster(new Style(han, "", Latin.valueOf(l[0]), ""));
            String own = han == Font.YOZAI ? "Yozai" : "Zhuque Fangsong";
            assertNull(raster.missing());
            for (String word : new String[] {"Evening", "7", "晚风 evening"}) assertTrue(l[0] + " " + raster.fontOf(word, word.length() - 1), raster.fontOf(word, word.length() - 1).startsWith(l[1]));
            for (String word : new String[] {"晚", "风…", "evening 说", "“回"}) assertTrue(l[0] + " " + word + " " + raster.fontOf(word, word.length() - 1), raster.fontOf(word, word.length() - 1).startsWith(own));
            assertTrue(inked(raster.render("晚风 café 1998", 24)));
            assertEquals(l[0] + " 换字母不挪动汉字", new TextRaster(new Style(han, "")).render("晚风吹成海", 24).rowWidths()[0], raster.render("晚风吹成海", 24).rowWidths()[0], 0);
        }
        // 每一款的字母都和汉字大小相称。
        for (Latin latin : Latin.values()) if (latin.bundled()) {
            var b = new TextRaster(new Style(Font.ZHUQUE, "", latin, "")).render("x", 24);
            int low = b.height(), high = 0;
            for (int i = 0; i < b.pixels().limit(); i++) if (i % 3 != 1 && (b.pixels().get(i) & 255) > 128) {
                low = Math.min(low, i / 3 / b.width());
                high = Math.max(high, i / 3 / b.width());
            }
            float x = (high - low) / (float)TextBlock.FONT;
            assertTrue(latin + " 的 x 高 " + x, x > 0.42f && x < 0.72f);
        }
        assertEquals("本来就是同一款时，大小照原样", new TextRaster(new Style(Font.YOZAI, "")).render("Evening Bell", 24).rowWidths()[0],
                new TextRaster(new Style(Font.YOZAI, "", Latin.YOZAI, "")).render("Evening Bell", 24).rowWidths()[0], 0);
        for (Latin latin : new Latin[] {Latin.SANS, Latin.SYSTEM}) for (Font han : new Font[] {Font.CHUNFENG, Font.SANS, Font.SYSTEM}) {
            var raster = new TextRaster(new Style(han, "", latin, ""));
            assertNull(raster.missing());
            assertTrue(inked(raster.render("晚风 evening", 24)));
        }
    }

    @Test
    public void ownFontsWorkForLettersToo() throws Exception {
        var file = java.nio.file.Files.createTempFile("skychorus", ".ttf");
        file.toFile().deleteOnExit();
        try (var in = TextRaster.class.getResourceAsStream("/assets/skychorus/fonts/long_cang/LongCang-Regular.ttf")) {
            java.nio.file.Files.copy(in, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        for (Style style : new Style[] {new Style(Font.CHUNFENG, "", Latin.CUSTOM, file.toString()), new Style(Font.ZHUQUE, "", Latin.CUSTOM, file.toString())}) {
            var raster = new TextRaster(style);
            assertNull(raster.missing());
            assertTrue(raster.fontOf("Evening", 0).startsWith("Long Cang"));
            assertTrue("这款也有汉字，但只管字母", !raster.fontOf("晚", 0).startsWith("Long Cang"));
        }
        // 中文用自选的，字母用自带的。
        var both = new TextRaster(new Style(Font.CUSTOM, file.toString(), Latin.BODONI, ""));
        assertTrue(both.fontOf("Evening", 0).startsWith("Bodoni Moda") && both.fontOf("晚", 0).startsWith("Long Cang"));
        // 打不开时说明原因，退回原本的搭配。
        var lost = new TextRaster(new Style(Font.CHUNFENG, "", Latin.CUSTOM, "没有这种字体"));
        assertNotNull(lost.missing());
        assertTrue(lost.fontOf("Evening", 0).startsWith("Cormorant Garamond") && lost.fontOf("晚", 0).startsWith("Slidechunfeng"));
    }

    /** 画出来的笔画和字体文件里的轮廓逐点一致，没有描粗。 */
    @Test
    public void strokesKeepTheirDesignedWeight() throws Exception {
        String[][] files = {{"ZHUQUE", "zhuque_fangsong/ZhuqueFangsong-Regular.ttf"}, {"CHUNFENG", "slidefont/Slidechunfeng-Regular.ttf"}, {"LONGCANG", "long_cang/LongCang-Regular.ttf"}, {"YOZAI", "yozai/Yozai-Regular.ttf"}};
        for (String[] f : files) {
            java.awt.Font own;
            try (var in = TextRaster.class.getResourceAsStream("/assets/skychorus/fonts/" + f[1])) {
                own = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, in).deriveFont((float)TextBlock.FONT);
            }
            assertEquals(f[0], ink(own, "晚风把操场吹成了海"), ink(new TextRaster(new Style(Font.valueOf(f[0]), "")).render("晚风把操场吹成了海", 24)), 0.01);
        }
        // 自选的字体文件也照原样画。
        var file = java.nio.file.Files.createTempFile("skychorus", ".ttf");
        try (var in = TextRaster.class.getResourceAsStream("/assets/skychorus/fonts/instrument_serif/InstrumentSerif-Regular.ttf")) {
            java.nio.file.Files.copy(in, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        java.awt.Font custom = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, file.toFile()).deriveFont((float)TextBlock.FONT);
        var raster = new TextRaster(new Style(Font.CUSTOM, file.toString()));
        assertNull(raster.missing());
        assertEquals(ink(custom, "Evening Bell"), ink(raster.render("Evening Bell", 24)), 0.01);
        assertTrue("自选字体没有的汉字用朱雀仿宋补", raster.fontOf("晚", 0).startsWith("Zhuque Fangsong"));
        file.toFile().deleteOnExit();
    }

    /** 笔画总面积，单位为一个字的面积。 */
    private static double ink(TextBlock b) {
        long sum = 0;
        for (int i = 0; i < b.pixels().limit(); i++) if (i % 3 != 1) sum += b.pixels().get(i) & 255;
        return sum / 255.0 / TextBlock.FONT / TextBlock.FONT;
    }

    private static double ink(java.awt.Font font, String text) {
        var image = new java.awt.image.BufferedImage(1600, 256, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        var g = image.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.fill(font.createGlyphVector(new java.awt.font.FontRenderContext(null, true, true), text).getOutline(60, 180));
        g.dispose();
        long sum = 0;
        for (byte p : ((java.awt.image.DataBufferByte)image.getRaster().getDataBuffer()).getData()) sum += p & 255;
        return sum / 255.0 / TextBlock.FONT / TextBlock.FONT;
    }

    @Test
    public void licensesShipWithTheFonts() throws Exception {
        String whole = null;
        for (String folder : new String[] {"instrument_serif", "bodoni_moda", "dm_serif_display", "cormorant_garamond", "zhuque_fangsong", "slidefont", "long_cang", "yozai", "noto_sans_sc"}) {
            // 界面的字体归游戏的资源系统管，那里的路径只能用小写。
            try (var in = TextRaster.class.getResourceAsStream(folder.equals("noto_sans_sc") ? "/assets/skychorus/font/noto_sans_sc/ofl.txt" : "/assets/skychorus/fonts/" + folder + "/OFL.txt")) {
                assertNotNull(folder, in);
                String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(folder, text.contains("SIL OPEN FONT LICENSE") && text.startsWith("Copyright"));
                // 每份正文一字不差，只有版权声明各写各的。
                String body = text.substring(text.indexOf("SIL OPEN FONT LICENSE")).replaceAll("-{5,}", " ").replaceAll("\\s+", " ").strip();
                assertTrue(folder, body.endsWith("DEALINGS IN THE FONT SOFTWARE."));
                if (whole == null) whole = body;
                assertEquals(folder, whole, body);
                if (folder.equals("zhuque_fangsong")) assertTrue("和字体里写的版权声明一致", text.startsWith("Copyright 2023 JadeFoci"));
            }
        }
        // 悠哉和 DM Serif Display 保留了字体名，朱雀仿宋的作者希望只传播原件。四款中文字体都用官方原件，一个字节都不改。
        String[][] kept = {{"yozai/Yozai-Regular.ttf", "0efc843308810c04ec394d8af27d0871ada3a9cc4860a226abde88a1bc67b3bd"},
                {"dm_serif_display/DMSerifDisplay-Regular.ttf", "8cc3643535edf039aa5d95440a8542735e9197e4f4b8d9303e980fefbf5ab616"},
                {"zhuque_fangsong/ZhuqueFangsong-Regular.ttf", "558c62730844fe54ba220146ed62f859d4e2880188d92d985f8921c6e3743bc4"},
                {"slidefont/Slidechunfeng-Regular.ttf", "0c2c7998ca39dd2be38e302a457198ea6e573af2834ccd84015fe714f9569cca"},
                {"long_cang/LongCang-Regular.ttf", "e5bf2c3f24ef2327c6f136d8f73e2f9dfdf44896fdbeb35a9515f44777bb91bc"}};
        for (String[] k : kept) try (var in = TextRaster.class.getResourceAsStream("/assets/skychorus/fonts/" + k[0])) {
            assertEquals(k[0], k[1], java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())));
        }
        // 打包进 JAR 的许可清单，列的正好是实际带着的这几款。
        String listed = java.nio.file.Files.readString(java.nio.file.Path.of("../THIRD_PARTY_LICENSES.md"));
        List<String> rows = listed.substring(listed.indexOf("## Bundled Fonts")).lines().filter(l -> l.startsWith("| **")).toList();
        String[] names = {"Instrument Serif", "Cormorant Garamond", "Bodoni Moda", "DM Serif Display", "Noto Sans SC", "Zhuque Fangsong", "SlideChunFeng", "Long Cang", "Yozai"};
        for (String name : names) assertEquals(name, 1, rows.stream().filter(l -> l.startsWith("| **" + name)).count());
        assertEquals("没有多列", names.length, rows.size());
        for (String gone : new String[] {"playfair_display/PlayfairDisplay-Regular.ttf", "zhuque_fangsong/ZhuqueFangsong-CJKCommon.ttf", "noto_serif_sc/NotoSerifSC-Medium-CJKCommon.ttf", "lxgw_wenkai/LXGWWenKai-Regular.ttf",
                "smiley_sans/SmileySans-Oblique.ttf", "slidefont/Slideqiuhong-Regular.ttf", "slidefont/Slidefu-Regular.ttf", "zhi_mang_xing/ZhiMangXing-Regular.ttf", "ma_shan_zheng/MaShanZheng-Regular.ttf", "liu_jian_mao_cao/LiuJianMaoCao-Regular.ttf"}) {
            assertNull("旧字体不再打包", TextRaster.class.getResource("/assets/skychorus/fonts/" + gone));
        }
    }

    @Test
    public void installedFontCanBeChosenByName() {
        var raster = new TextRaster(new Style(Font.CUSTOM, "Dialog"));
        assertNull(raster.missing());
        assertTrue(raster.mainFont().toLowerCase().startsWith("dialog"));
    }

    @Test
    public void linesStayWholeWhenThereIsRoom() {
        var raster = new TextRaster(new Style(Font.ZHUQUE, ""));
        String line = "如果天真的亮了 我们就一起回去";
        assertEquals("放得下就只排一行", 1, raster.render(line, 24).rows());
        assertEquals(1, raster.render(line, 24).size(), 0);
        var tight = raster.render(line, 13);
        assertEquals("只超出一点时缩小，不折行", 1, tight.rows());
        assertTrue("缩得不多 " + tight.size(), tight.size() < 1 && tight.size() > 0.85f && tight.rowWidths()[0] <= 13.1f * TextBlock.FONT);
        var narrow = raster.render(line, 8);
        assertEquals("调窄以后折成两行", 2, narrow.rows());
        assertTrue(narrow.rowWidths()[0] <= 8.1f * TextBlock.FONT && narrow.rowWidths()[1] <= 8.1f * TextBlock.FONT);
        var longest = raster.render("一二三四五六七八九十".repeat(8), 40);
        assertTrue("最宽的纹理所有显卡都放得下 " + longest.width(), longest.width() < 8192);
    }

    /** 相邻两个字分在两个通道里，拼起来仍是完整的一行，每个字都只在自己那个通道里。 */
    @Test
    public void neighboursNeverShareAChannel() {
        for (Font font : Font.values()) {
            var raster = new TextRaster(new Style(font, ""));
            for (String line : new String[] {"晚风把操场，吹成了海", "Evening office wind, AVATAR"}) {
                var b = raster.render(line, 24);
                assertEquals(1, b.rows());
                for (int i = 0; i < line.length(); i++) {
                    assertEquals(font + " " + line, i, b.unit()[i]);
                    if (i > 0) assertEquals("首尾相接", b.rightEdge()[i - 1], b.x()[i], 1e-3);
                    // 这个字单独画出来有多少墨，它那个通道里就有多少，邻字的笔画不算进来。
                    int from = Math.round(b.x()[i] + b.rightEdge()[i]) / 2, own = i % 2 * 2;
                    if (line.charAt(i) == ' ') continue;
                    float reach = (b.rightEdge()[i] - b.x()[i]) / 2 + Math.min(line.charAt(i) > 0x2E80 ? 30 : 6, i == 0 || i == line.length() - 1 ? 30 : (b.rightEdge()[Math.min(i + 1, line.length() - 1)] - b.x()[i + 1]) / 2);
                    long here = 0;
                    for (int y = 0; y < b.height(); y++) for (int x = Math.max(0, (int)(from - reach)); x < Math.min(b.width(), from + reach); x++) here += b.pixels().get((y * b.width() + x) * 3 + own) & 255;
                    assertTrue(font + " 第 " + i + " 个字 " + line.charAt(i), here > 255 * 20);
                }
            }
        }
        var marks = new TextRaster(new Style(Font.ZHUQUE, "")).render("回头——星星…e\u0301a𠮷", 24);
        int[] unit = marks.unit();
        assertEquals("连着的破折号不拉开", unit[2], unit[3]);
        assertEquals("音标跟着字母", unit[marks.text().indexOf('e')], unit[marks.text().indexOf('e') + 1]);
        assertEquals("一个字占两个字符时不拆", unit[unit.length - 2], unit[unit.length - 1]);
        int[] whole = TextRaster.units("שלום עולם", new int[] {0}, new int[] {9});
        for (int u : whole) assertEquals("从右往左的整行不拆", 0, u);
    }

    @Test
    public void mixedLinesKeepTheirPositions() {
        var b = new TextRaster(new Style(Font.ZHUQUE, "")).render("晚风“Evening”…", 24);
        assertEquals(1, b.rows());
        for (int i = 0; i < b.text().length(); i++) assertTrue("第 " + i + " 个字有宽度", b.rightEdge()[i] > b.x()[i]);
        assertTrue(inked(b));
    }
}
