package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.Test;

public class CoverTest {
    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    /** 左红右蓝，上半亮下半暗。 */
    private static BufferedImage quarters(int width, int height) {
        var i = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) i.setRGB(x, y, (y < height / 2 ? 200 : 100) << (x < width / 2 ? 16 : 0));
        return i;
    }

    @Test
    public void picturesKeepTheirOrientationAtEverySize() throws IOException {
        for (int source : new int[] {40, 192, 500, 3_000}) {
            Cover cover = Cover.of(png(quarters(source, source)));
            for (int side : new int[] {24, 72, 96, 192, 240}) {
                int[] at = cover.at(side);
                assertEquals(side * side, at.length);
                int low = side / 5, high = side - 1 - low;
                assertEquals("左上亮红", 200 << 16, at[low * side + low]);
                assertEquals("右上亮蓝", 200, at[low * side + high]);
                assertEquals("左下暗红", 100 << 16, at[high * side + low]);
                assertEquals("右下暗蓝", 100, at[high * side + high]);
            }
        }
    }

    @Test
    public void wideAndTallPicturesAreCroppedToTheMiddle() throws IOException {
        for (boolean wide : new boolean[] {true, false}) {
            var i = new BufferedImage(wide ? 900 : 300, wide ? 300 : 900, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = i.createGraphics();
            g.setColor(Color.GREEN);
            g.fillRect(wide ? 300 : 0, wide ? 0 : 300, 300, 300);
            g.dispose();
            for (int c : Cover.of(png(i)).at(60)) assertEquals("两边裁掉，不压扁", 0x00FF00, c);
        }
    }

    @Test
    public void shrinkingAveragesInsteadOfSkipping() throws IOException {
        var i = new BufferedImage(192, 192, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 192; y++) for (int x = 0; x < 192; x++) i.setRGB(x, y, (x + y) % 2 == 0 ? 0xFFFFFF : 0);
        for (int c : Cover.of(png(i)).at(48)) assertTrue("细格子缩小后是一片灰", Math.abs((c & 255) - 128) <= 1);
    }

    @Test
    public void transparencyShowsThePanelAndDamageIsIgnored() throws IOException {
        assertEquals(0x15182A, Cover.of(png(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB))).at(24)[0]);
        assertNull(Cover.of(new byte[] {1, 2, 3}));
        assertNull(Cover.of(new byte[0]));
    }
}
