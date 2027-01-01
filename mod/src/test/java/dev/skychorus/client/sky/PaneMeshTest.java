package dev.skychorus.client.sky;

import static org.junit.Assert.*;

import dev.skychorus.client.sky.PaneMesh.Patch;
import net.minecraft.core.SectionPos;
import org.junit.Test;

public class PaneMeshTest {
    /** 游戏的顶点是 8 个整数：位置 3，颜色 1，贴图 2，光照 1，法线 1。 */
    private static int[] quad() {
        float[][] corners = {{0, 0, 0.25f, 0.75f}, {1, 0, 0.5f, 0.75f}, {1, 1, 0.5f, 0.5f}, {0, 1, 0.25f, 0.5f}};
        int[] v = new int[32];
        for (int i = 0; i < 4; i++) {
            v[i * 8] = Float.floatToRawIntBits(corners[i][0]);
            v[i * 8 + 1] = Float.floatToRawIntBits(corners[i][1]);
            v[i * 8 + 2] = Float.floatToRawIntBits(1);
            v[i * 8 + 4] = Float.floatToRawIntBits(corners[i][2]);
            v[i * 8 + 5] = Float.floatToRawIntBits(corners[i][3]);
        }
        return v;
    }

    private static Patch patch(long mark, int quads) {
        var patch = new Patch(mark);
        for (int i = 0; i < quads; i++) patch.add(quad(), 8, 0, 4, 2, 3, 4);
        return patch;
    }

    @Test
    public void quadsBecomeTrianglesAroundTheChosenOrigin() {
        var mesh = new PaneMesh();
        mesh.put(SectionPos.asLong(-2, 5, 1), patch(7, 1));
        mesh.join(SectionPos.asLong(-1, 4, 1));
        assertEquals(6 * PaneMesh.STRIDE, mesh.size());
        float[] first = java.util.Arrays.copyOf(mesh.data(), 5), third = java.util.Arrays.copyOfRange(mesh.data(), 10, 15);
        assertArrayEquals(new float[] {2 - 16, 3 + 16, 5, 0.25f, 0.75f}, first, 0);
        assertArrayEquals(new float[] {3 - 16, 4 + 16, 5, 0.5f, 0.5f}, third, 0);
        assertEquals(SectionPos.asLong(-1, 4, 1), mesh.origin());
    }

    @Test
    public void onlyChangesAreJoinedAgain() {
        var mesh = new PaneMesh();
        long here = SectionPos.asLong(0, 4, 0), far = SectionPos.asLong(9, 4, 0);
        mesh.put(here, null);
        mesh.join(here);
        assertEquals("没有玻璃就什么都不做", 0, mesh.version());
        mesh.put(here, patch(1, 40));
        mesh.put(far, patch(2, 3));
        mesh.join(here);
        assertEquals(43 * 6 * PaneMesh.STRIDE, mesh.size());
        int version = mesh.version();
        mesh.join(far);
        assertEquals("没变过就不重接，原点也不动", version, mesh.version());
        assertEquals(here, mesh.origin());
        assertTrue(mesh.same(here, 1) && !mesh.same(here, 2));
        mesh.keep(at -> at == here);
        mesh.join(here);
        assertEquals("走远的忘掉", 40 * 6 * PaneMesh.STRIDE, mesh.size());
        mesh.put(here, null);
        mesh.join(here);
        assertEquals("敲掉以后不再挡", 0, mesh.size());
    }
}
