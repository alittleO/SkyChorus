package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.Test;

public class PaletteTest {
    private static BufferedImage image(int size, Color... stripes) {
        var i = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) i.setRGB(x, y, stripes[y * stripes.length / size].getRGB());
        return i;
    }

    private static float hue(int rgb) { return Palette.hsl(rgb)[0] * 360; }

    private static void soft(int rgb) {
        float[] c = Palette.hsl(rgb);
        assertTrue("饱和度 " + c[1], c[1] > 0.7f * Palette.MIN_SATURATION && c[1] <= Palette.MAX_SATURATION + 0.03f);
        assertTrue("明度 " + c[2], c[2] >= 0.7f && c[2] < 0.93f);
    }

    @Test
    public void twoMainColorsAreFoundAndSoftened() throws IOException {
        // 大面积的艳红、少一些的深蓝，其余是黑白。
        var cover = image(500, Color.BLACK, new Color(255, 0, 40), new Color(230, 0, 30), Color.WHITE, new Color(10, 40, 190));
        for (String type : new String[] {"png", "jpg"}) {
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(cover, type, bytes);
            Palette p = Palette.of(bytes.toByteArray());
            assertTrue("主色偏红 " + hue(p.wing()), hue(p.wing()) > 335 || hue(p.wing()) < 15);
            assertTrue("辅色偏蓝 " + hue(p.other()), hue(p.other()) > 210 && hue(p.other()) < 250);
            for (int c : new int[] {p.wing(), p.other(), p.dust(), p.star()}) soft(c);
        }
    }

    @Test
    public void singleColorGetsANeighbour() {
        Palette p = Palette.of(image(64, new Color(40, 160, 90)));
        float apart = Math.abs(hue(p.wing()) - hue(p.other()));
        assertTrue("邻近色 " + apart, apart > 20 && apart < 50);
    }

    @Test
    public void quietCoversStayQuiet() {
        // 灰蓝和米灰，封面本来就没有多少颜色。
        Palette p = Palette.of(image(64, new Color(120, 132, 146), new Color(120, 132, 146), new Color(178, 162, 150)));
        for (int c : new int[] {p.wing(), p.other(), p.dust(), p.star()}) assertTrue("没有被提艳 " + Palette.hsl(c)[1], Palette.hsl(c)[1] < 0.25f);
        assertTrue(!p.equals(Palette.PLAIN));
    }

    @Test
    public void sungWordsKeepAVisibleColourEvenOnQuietCovers() {
        Palette p = Palette.of(image(64, new Color(120, 132, 146), new Color(120, 132, 146), new Color(178, 162, 150)));
        for (int c : new int[] {p.wing(), p.other(), p.beyond()}) {
            assertTrue("看得出颜色 " + Palette.hsl(Palette.awake(c))[1], Palette.hsl(Palette.awake(c))[1] > 0.28f);
            assertEquals("色相不变", hue(c), hue(Palette.awake(c)), 4);
        }
        assertEquals("本来就有颜色的不动", Palette.ROSE.wing(), Palette.awake(Palette.ROSE.wing()));
        assertEquals("近白的不动", 0xf4f2f0, Palette.awake(0xf4f2f0));
    }

    @Test
    public void blackAndWhiteCoversStayPlain() {
        var random = new Random(1);
        var i = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 200; y++) for (int x = 0; x < 200; x++) {
            int g = random.nextInt(250);
            i.setRGB(x, y, new Color(g, g + random.nextInt(5), g).getRGB());
        }
        assertEquals(Palette.PLAIN, Palette.of(i));
    }

    /** 底色上放一块边长为 side 的颜色，整张 200 见方。 */
    private static BufferedImage patch(Color ground, Color spot, int side) {
        var i = image(200, ground);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) i.setRGB(120 + x, 110 + y, spot.getRGB());
        return i;
    }

    @Test
    public void aSmallVividPatchIsPickedUp() {
        Color orange = new Color(240, 130, 50);
        Palette p = Palette.of(patch(new Color(225, 227, 228), orange, 26));
        assertTrue("黑白封面用上那点橙色 " + hue(p.wing()), Math.abs(hue(p.wing()) - 25) < 12);
        for (int c : new int[] {p.wing(), p.other(), p.dust(), p.star()}) soft(c);
        // 大片淡青里的一颗柠檬：主色仍是淡青，第二色是柠檬黄。
        p = Palette.of(patch(new Color(190, 225, 222), new Color(245, 200, 60), 28));
        assertTrue("主色不变 " + hue(p.wing()), Math.abs(hue(p.wing()) - 175) < 12);
        assertTrue("第二色是那颗柠檬 " + hue(p.other()), Math.abs(hue(p.other()) - 45) < 14);
        assertEquals("太小的不算，按黑白处理", Palette.PLAIN, Palette.of(patch(new Color(225, 227, 228), orange, 12)));
        assertEquals("不鲜艳的也不算", Palette.PLAIN, Palette.of(patch(new Color(225, 227, 228), new Color(170, 150, 140), 26)));
    }

    @Test
    public void vividSecondColoursAreNotReplaced() {
        // 深蓝底、三成青绿，再加一小块粉色。青绿自己就鲜艳，留着。
        var i = image(200, new Color(20, 30, 60), new Color(20, 30, 60), new Color(40, 180, 150));
        for (int y = 0; y < 30; y++) for (int x = 0; x < 30; x++) i.setRGB(x + 20, y + 20, new Color(240, 60, 130).getRGB());
        Palette p = Palette.of(i);
        assertTrue("仍有青绿 " + hue(p.wing()) + " " + hue(p.other()), Math.abs(hue(p.wing()) - 167) < 12 || Math.abs(hue(p.other()) - 167) < 12);
    }

    @Test
    public void damagedImagesAreIgnored() {
        assertNull(Palette.of(new byte[] {1, 2, 3}));
        assertNull(Palette.of(new byte[0]));
    }

    @Test
    public void daylightAndBlendAreContinuous() {
        Palette before = Palette.daylight(0);
        for (float a = 0; a <= 1; a += 0.001f) {
            Palette p = Palette.daylight(a);
            for (int shift = 0; shift < 24; shift += 8) {
                assertTrue(Math.abs((p.wing() >> shift & 255) - (before.wing() >> shift & 255)) < 6);
            }
            before = p;
        }
        assertEquals(Palette.NIGHT, Palette.daylight(0.5f));
        assertEquals("日出和日落一样", Palette.daylight(0.25f), Palette.daylight(0.75f));
        var blend = new SkyRenderer.Blend();
        assertEquals("第一帧直接就位", Palette.ROSE, blend.toward(Palette.ROSE, 1_000_000_000L));
        Palette middle = blend.toward(Palette.NIGHT, 1_300_000_000L);
        assertTrue(!middle.equals(Palette.ROSE) && !middle.equals(Palette.NIGHT));
        assertEquals(Palette.NIGHT, blend.toward(Palette.NIGHT, 9_000_000_000L));
        assertNotNull(before);
    }

    @Test
    public void sungWordsHaveColourAtNoonWhenThereIsNoCover() {
        assertEquals("两翼白天仍然素白", Palette.PLAIN, Palette.daylight(0));
        assertTrue("唱过的字有颜色", Palette.hsl(Palette.sung(0).wing())[1] > 0.4f && Palette.hsl(Palette.sung(0).other())[1] > 0.4f);
        for (float a = 0.24f; a <= 0.76f; a += 0.01f) assertEquals("日落以后和两翼一致", Palette.daylight(a), Palette.sung(a));
        int before = Palette.sung(0).wing();
        for (float a = 0; a <= 1; a += 0.001f) {
            int now = Palette.sung(a).wing();
            for (int s = 0; s < 24; s += 8) assertTrue("没有突变 " + a, Math.abs((now >> s & 255) - (before >> s & 255)) <= 8);
            before = now;
        }
    }

    /** 朝霞里的暖色和蓝天里的冷色要让开，别的颜色和天黑以后都不动。 */
    @Test
    public void coloursCloseToTheSkyStepAside() {
        var warm = new Palette(0xFFB26B, 0xFF9E7A, 0xFFC890, 0xFFFFFF);
        assertEquals("夜里原样", warm, warm.against(0, 0));
        Palette dawn = warm.against(1, 0);
        for (int[] pair : new int[][] {{warm.wing(), dawn.wing()}, {warm.other(), dawn.other()}}) {
            assertTrue("更亮", light(pair[1]) > light(pair[0]) + 0.1f);
            assertTrue("偏冷", (pair[1] & 255) - (pair[1] >> 16 & 255) > (pair[0] & 255) - (pair[0] >> 16 & 255) + 60);
        }
        assertEquals("暖色在蓝天里本来就分得清", warm.wing(), warm.against(0, 1).wing());
        int blue = 0x8FB8F0;
        assertTrue("蓝色在蓝天里变暖变亮", light(new Palette(blue, blue, blue, blue).against(0, 1).wing()) > light(blue) + 0.1f);
        assertEquals("蓝色在朝霞里不动", blue, new Palette(blue, blue, blue, blue).against(1, 0).wing());
        assertEquals("星星的颜色不归这里管", warm.star(), dawn.star());
    }

    private static float light(int rgb) { return (0.30f * (rgb >> 16 & 255) + 0.59f * (rgb >> 8 & 255) + 0.11f * (rgb & 255)) / 255; }

    @Test
    public void colorConversionRoundTrips() {
        for (int rgb : new int[] {0xE9B2C1, 0x9DB8F2, 0x336699, 0xFFFFFF, 0x808080}) {
            float[] c = Palette.hsl(rgb);
            int back = Palette.rgb(c[0], c[1], c[2]);
            for (int s = 0; s < 24; s += 8) assertEquals(rgb >> s & 255, back >> s & 255, 1);
        }
    }
}
