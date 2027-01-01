package dev.skychorus.client.sky;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.sky.GlyphCache.Glyphs;
import dev.skychorus.client.sky.SkyLayout.Direction;
import dev.skychorus.client.sky.SkyLayout.Plane;
import dev.skychorus.common.timeline.DemoTimeline;
import dev.skychorus.common.timeline.DemoTimeline.Demo;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Scene;
import dev.skychorus.common.timeline.Scene.Cue;
import dev.skychorus.common.timeline.Show;
import dev.skychorus.common.timeline.SongTimeline;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class SkyMeshTest {
    private static final float YAW = 137, ELEVATION = 12, EM = TextBlock.FONT, RADIUS = 8, FOCAL = 771;

    /** 一块面片在远幕上的范围。kind 0 为文字，1 为星点。 */
    private record Quad(float kind, float x0, float y0, float x1, float y1, float alpha, float warm, float lit, int texture) {
        float centerX() { return (x0 + x1) / 2; }
        float centerY() { return (y0 + y1) / 2; }
        float width() { return x1 - x0; }
        float height() { return y1 - y0; }
    }

    /** 等宽的假字形，每字一个 em。竖线处换行，星号开头表示字号减半。 */
    private static Glyphs glyphs(String marked) {
        float size = marked.startsWith("*") ? 0.5f : 1;
        marked = marked.replace("*", "");
        String text = marked.replace("|", "");
        int cut = marked.indexOf('|'), n = text.length();
        int[] starts = cut < 0 ? new int[] {0} : new int[] {0, cut};
        float[] widths = cut < 0 ? new float[] {n * EM} : new float[] {cut * EM, (n - cut) * EM};
        int width = (int)(Math.max(widths[0], widths[widths.length - 1]) + 2 * TextBlock.MARGIN);
        float[] left = new float[n + 1], right = new float[n + 1];
        int[] unit = new int[n];
        for (int i = 0; i < n; i++) {
            int row = cut >= 0 && i >= cut ? 1 : 0;
            unit[i] = i - starts[row];
            left[i] = (width - widths[row]) / 2 + (i - starts[row]) * EM;
            right[i] = left[i] + EM;
        }
        return new Glyphs(new TextBlock(text, width, TextBlock.ROW * starts.length, size, starts, widths, left, right, unit, null),
                text.hashCode(), 1);
    }

    private static Glyphs glyphs(String marked, int face) { return glyphs(marked); }

    private static List<Quad> build(Scene scene, boolean words, float elevation, float starLevel) {
        var plane = SkyLayout.plane(YAW, elevation);
        var mesh = new SkyMesh();
        mesh.build(scene, SkyMeshTest::glyphs, view(words, plane, elevation, 1, starLevel, SkyLayout.STARS));
        List<Quad> quads = new ArrayList<>();
        float[] d = mesh.data();
        int covered = 0;
        for (var batch : mesh.batches()) {
            assertEquals("批次首尾相接", covered, batch.first());
            covered += batch.count();
            // 每块两个三角形，第一个三角形的首尾两点就是对角。
            for (int v = batch.first(); v < covered; v += 6) {
                int i = v * SkyMesh.STRIDE, j = i + SkyMesh.STRIDE * 2;
                float[] a = plane.locate(new Direction(d[i], d[i + 1], d[i + 2]));
                float[] c = plane.locate(new Direction(d[j], d[j + 1], d[j + 2]));
                if (a == null) a = c = new float[] {Float.NaN, Float.NaN};
                quads.add(new Quad(d[i + 7], a[0], a[1], c[0], c[1], d[i + 8], d[i + 9], d[i + 10], batch.texture()));
            }
        }
        assertEquals(covered * SkyMesh.STRIDE, mesh.size());
        return quads;
    }

    private static SkyMesh.View view(boolean words, SkyLayout.Plane plane, float elevation, float size, float starLevel, int stars) {
        return new SkyMesh.View(words, plane, plane, 0, RADIUS, 0, YAW, size, starLevel, stars, 0, Palette.ROSE, 1.5, 1080, 11, FOCAL, 1);
    }

    /** 每行字一块，取自垫在下面、首尾相接铺满整行的护字晕。 */
    private static List<Quad> text(Cue... cues) {
        List<Quad> rows = new ArrayList<>();
        for (Quad q : build(new Scene(List.of(cues), 0, 0), true, ELEVATION, 0.5f)) {
            if (q.kind() != SkyMesh.HALO) continue;
            Quad last = rows.isEmpty() ? null : rows.getLast();
            if (last == null || last.texture() != q.texture() || Math.abs(last.y0() - q.y0()) > 1e-4) rows.add(q);
            else {
                assertEquals("护字晕中间没有缝", last.x1(), q.x0(), 1e-5);
                rows.set(rows.size() - 1, new Quad(q.kind(), last.x0(), last.y0(), q.x1(), q.y1(), q.alpha(), q.warm(), q.lit(), q.texture()));
            }
        }
        return rows;
    }

    /** 一个一个的字，从左到右。 */
    private static List<Quad> letters(Cue cue) {
        return build(new Scene(List.of(cue), 0, 0), true, ELEVATION, 0.5f).stream().filter(q -> q.kind() == SkyMesh.TEXT || q.kind() == SkyMesh.ODD).toList();
    }

    @Test
    public void onlyTheSpacingGrowsWhileALineIsSung() {
        for (String line : new String[] {"晚风把操场吹成了海", "晚风把整个|操场吹成了海", "一二"}) {
            var before = letters(new Cue(line, 1, 0, 1, 0, 0));
            assertEquals("一个字一块", line.replace("|", "").length(), before.size());
            for (float phase : new float[] {0.25f, 0.5f, 1}) {
                var now = letters(new Cue(line, 1, 0, 1, phase, 0));
                float moved = 0;
                for (int i = 0; i < now.size(); i++) {
                    Quad a = before.get(i), b = now.get(i);
                    assertEquals("字宽不变", a.width(), b.width(), 1e-5);
                    assertEquals("字高不变", a.height(), b.height(), 1e-5);
                    assertEquals("相邻两个字分在两个通道", i == 0 || Math.abs(a.y0() - before.get(i - 1).y0()) > 1e-4 ? SkyMesh.TEXT : before.get(i - 1).kind() == SkyMesh.TEXT ? SkyMesh.ODD : SkyMesh.TEXT, b.kind(), 0);
                    moved += b.centerX() - a.centerX();
                    if (i == 0 || Math.abs(b.y0() - now.get(i - 1).y0()) > 1e-4) continue;
                    float gap = b.centerX() - now.get(i - 1).centerX() - (a.centerX() - before.get(i - 1).centerX());
                    assertEquals("每两个字之间张开得一样多", TextBlock.SPACING * phase * SkyMesh.GLYPH, gap, 1e-5);
                }
                assertEquals("整行仍然居中", 0, moved, 1e-4);
            }
        }
        // 字母很多的一行张开得少一些，不排到画面外面去。
        String wide = "一二三四五六七八九十百千万";
        var end = letters(new Cue(wide, 1, 0, 1, 1, 0));
        assertTrue(end.getLast().centerX() - end.getFirst().centerX() < 11 * SkyMesh.GLYPH * (1 + TextBlock.SPACING) || wide.length() * EM > 11 * EM * (1 + TextBlock.SPACING));
        assertEquals("已经比画面宽时不再张开", letters(new Cue(wide, 1, 0, 1, 0, 0)).getLast().centerX(), end.getLast().centerX(), 1e-5);
    }

    private static Cue main(String text, float sung) { return new Cue(text, 1, 0, 1, 0, sung); }
    private static Cue next(String text, float rise) { return new Cue(text, rise, 0, 1, 0, -1); }

    @Test
    public void yawAndElevationFollowMinecraft() {
        assertDirection(0, 0, 1, SkyLayout.direction(0, 0));
        assertDirection(-1, 0, 0, SkyLayout.direction(90, 0));
        assertDirection(0, 1, 0, SkyLayout.direction(33, 90));
        // 朝南时右手边是西，文字按这个方向从左往右排。
        assertDirection(-1, 0, 0, SkyLayout.plane(0, ELEVATION).right());
    }

    @Test
    public void planeIsSquareToTheAnchorAndLevel() {
        for (float yaw = -180; yaw < 180; yaw += 45) {
            var p = SkyLayout.plane(yaw, 35);
            assertEquals(0, p.forward().dot(p.right()), 1e-6);
            assertEquals(0, p.forward().dot(p.up()), 1e-6);
            assertEquals("基线必须水平", 0, p.right().y(), 1e-6);
            assertTrue(p.up().y() > 0);
            var expected = SkyLayout.direction(20 + yaw, 30);
            assertDirection(expected.x(), expected.y(), expected.z(), SkyLayout.turn(SkyLayout.direction(20, 30), yaw));
        }
    }

    @Test
    public void lineAndPreviewFrameTheAnchor() {
        var group = text(main("晚风把操场吹成了海", -1), next("树影沿着台阶游上来", 0));
        var q = group.get(0);
        assertEquals(0, q.centerX(), 1e-5);
        assertTrue("主句在锚点上方，预告在下方", inkBottom(q, 1) > -0.02f && inkTop(group.get(1), 0.5f) < 0);
        assertEquals("合起来居中", 0, (inkTop(q, 1) + inkBottom(group.get(1), 0.5f)) / 2, 0.02);
        // 占 16:9、70 度视野画面宽度的四成到一半。
        double share = q.width() / (2 * Math.tan(Math.toRadians(35)) * 16 / 9);
        assertTrue("实际占比 " + share, share > 0.4 && share < 0.55);
    }

    @Test
    public void extraRowsGrowUpward() {
        var rows = text(main("晚风把整个|操场吹成了海", -1));
        assertEquals(2, rows.size());
        float base = text(main("短句", -1)).get(0).centerY();
        assertEquals("最后一行停在单行句子的位置", base, rows.get(1).centerY(), 1e-5);
        float pitch = SkyMesh.GLYPH * SkyMesh.ROW_PITCH;
        assertEquals("行距", pitch, rows.get(0).centerY() - rows.get(1).centerY(), 1e-5);
        var small = text(main("*晚风把整个|操场吹成了海", -1));
        assertEquals("字缩小时行距跟着收紧", pitch / 2, small.get(0).centerY() - small.get(1).centerY(), 1e-5);
        assertEquals(base, small.get(1).centerY(), 1e-5);
        assertEquals("同一句只占一张纹理", rows.get(0).texture(), rows.get(1).texture());
    }

    @Test
    public void previewWaitsAtOneSpotAboveTheHorizon() {
        double horizon = -Math.tan(Math.toRadians(SkyLayout.DEFAULT_ELEVATION));
        for (String above : new String[] {"一二三", "一二三|四五六"}) {
            for (String below : new String[] {"七八九", "七八九|十百千", "*七八九|十百千"}) {
                var q = text(main(above, -1), next(below, 0));
                int rows = above.contains("|") ? 2 : 1;
                float size = below.startsWith("*") ? 0.25f : 0.5f;
                assertEquals("两句字面之间的空隙固定", SkyMesh.PREVIEW_GAP,
                        inkBottom(q.get(rows - 1), 1) - inkTop(q.get(rows), size), 1e-4);
                float lowest = inkBottom(q.get(q.size() - 1), size);
                assertTrue("初始仰角下不沉到地平线以下，最低 " + lowest, lowest > horizon + 0.01);
            }
        }
    }

    /** 一段小字在这个译文大小下最上面和最下面的笔画在哪里。 */
    private static float[] reach(Cue cue, float gloss, float elevation, float size, float curve) {
        var plane = SkyLayout.plane(YAW, elevation);
        var mesh = new SkyMesh();
        mesh.build(new Scene(List.of(cue), 0, 0), SkyMeshTest::glyphs,
                new SkyMesh.View(true, plane, plane, curve, RADIUS, 0, YAW, size, 0, 0, 0, Palette.ROSE, Palette.ROSE, 0, 1080, 11, FOCAL, 1, gloss));
        float top = -9, bottom = 9, ground = 90, tall = TextBlock.ROW - 2 * SkyMesh.TRIM, blank = (tall - TextBlock.FONT) / 2 / tall;
        float[] d = mesh.data();
        for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE * 6) for (int side : new int[] {0, 1}) {
            // 第一个三角形是左下、右下、右上，第二个的末尾是左上。
            int low = i + side * SkyMesh.STRIDE, high = i + (side == 0 ? 5 : 2) * SkyMesh.STRIDE;
            float[] at = new float[3];
            for (int k = 0; k < 3; k++) at[k] = d[low + k] + (d[high + k] - d[low + k]) * blank;
            var foot = new Direction(at[0], at[1], at[2]);
            ground = Math.min(ground, (float)elevation(foot));
            bottom = Math.min(bottom, plane.locate(foot)[1]);
            for (int k = 0; k < 3; k++) at[k] = d[high + k] - (d[high + k] - d[low + k]) * blank;
            top = Math.max(top, plane.locate(new Direction(at[0], at[1], at[2]))[1]);
        }
        return new float[] {top, bottom, ground};
    }

    @Test
    public void onlyTheTranslationFollowsItsSize() {
        Cue translation = next("树影沿着台阶", 0), coming = new Cue("树影沿着台阶", 0, 0, 1, 0, 0), sung = main("晚风把操场", 2);
        float[] usual = reach(translation, 0.5f, 30, 1, 0);
        for (float gloss : new float[] {0.4f, 0.6f, 0.75f, 1}) {
            float[] now = reach(translation, gloss, 30, 1, 0);
            assertEquals("上沿不动，和主句的空隙不变", usual[0], now[0], 2e-3);
            assertEquals("只往下长", gloss / 0.5f, (now[0] - now[1]) / (usual[0] - usual[1]), 0.03);
            assertArrayEquals("预告照旧", reach(coming, 0.5f, 30, 1, 0), reach(coming, gloss, 30, 1, 0), 0);
            assertArrayEquals("主句照旧", reach(sung, 0.5f, 30, 1, 0), reach(sung, gloss, 30, 1, 0), 0);
        }
        float[] two = reach(next("树影沿着台阶|游上来了", 0), 1, 30, 1, 0), half = reach(next("树影沿着台阶|游上来了", 0), 0.5f, 30, 1, 0);
        assertEquals("锚点够高，两行也照样放大", 2, (two[0] - two[1]) / (half[0] - half[1]), 0.03);
    }

    @Test
    public void largeTranslationsStayAboveTheGround() {
        for (float curve : new float[] {0, 1, 1.5f}) for (float size : new float[] {0.55f, 0.825f, 0.9f}) for (float elevation : new float[] {12, 15, 20, 40}) {
            for (String text : new String[] {"树影沿着台阶游上来", "树影沿着台阶游上来|树影沿着台阶游"}) for (float gloss = 0.5f; gloss <= 1; gloss += 0.1f) {
                float[] at = reach(next(text, 0), gloss, elevation, size, curve);
                assertTrue("曲率 " + curve + "、大小 " + size + "、仰角 " + elevation + "、译文 " + gloss + "，" + text + " 最低 " + at[2], at[2] > 0);
            }
        }
        // 锚点再低，也不会比平常小。
        for (float elevation : new float[] {0, 3, 8}) {
            float[] low = reach(next("树影沿着台阶|游上来了", 0), 1, elevation, 1, 0), usual = reach(next("树影沿着台阶|游上来了", 0), 0.5f, elevation, 1, 0);
            assertTrue("仰角 " + elevation, low[0] - low[1] > usual[0] - usual[1] - 1e-4);
        }
    }

    @Test
    public void starsMakeRoomForALargeTranslation() {
        var plane = SkyLayout.plane(YAW, 40);
        for (float gloss : new float[] {0.5f, 1}) {
            var mesh = new SkyMesh();
            mesh.build(Scene.EMPTY, SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 0, RADIUS, 0, YAW, 1, 0.5f, 2 * SkyLayout.STARS, 0, Palette.ROSE, Palette.ROSE, 1.5, 1080, 11, FOCAL, 1, gloss));
            float low = gloss == 1 ? reach(next("树影沿着台阶|游上来了", 0), 1, 40, 1, 0)[1] : -0.2f;
            for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE) {
                float[] at = plane.locate(new Direction(mesh.data()[i], mesh.data()[i + 1], mesh.data()[i + 2]));
                assertTrue("译文 " + gloss, at == null || Math.abs(at[0]) > 0.69f || at[1] < low || at[1] > 0.257f);
            }
        }
    }

    private static float inkTop(Quad row, float scale) { return row.centerY() + SkyMesh.GLYPH / 2 * scale; }
    private static float inkBottom(Quad row, float scale) { return row.centerY() - SkyMesh.GLYPH / 2 * scale; }

    @Test
    public void previewArrivesExactlyWhereTheNextLineStarts() {
        var end = text(next("二二|二二", 1)).get(0);
        var start = text(main("二二|二二", -1)).get(0);
        assertEquals(start.centerY(), end.centerY(), 1e-5);
        assertEquals(start.width(), end.width(), 1e-5);
        assertEquals(start.alpha(), end.alpha(), 1e-5);
        assertEquals(start.warm(), end.warm(), 1e-5);
        assertEquals("预告为主句一半", 0.5, text(next("二二二", 0)).get(0).height() / start.height(), 1e-5);
    }

    @Test
    public void highlightStopsAtTheSungCharacterAcrossRows() {
        String s = "一二三|四五";
        var block = glyphs(s).block();
        float w = block.width();
        var q = text(main(s, 1.5f));
        assertEquals("停在第二个字中间", (block.x()[1] + EM / 2) / w, q.get(0).lit(), 1e-5);
        assertTrue("第二行还没亮", q.get(1).lit() < 0);
        q = text(main(s, 3.25f));
        assertTrue("第一行全亮", q.get(0).lit() > 1);
        assertEquals((block.x()[3] + EM / 4) / w, q.get(1).lit(), 1e-5);
        assertTrue("唱完整句都亮", text(main(s, 5)).stream().allMatch(r -> r.lit() > 1));
        assertTrue("开口前都不亮", text(main(s, 0)).stream().allMatch(r -> r.lit() < 0));
        assertTrue("没有逐字时间就整句一起亮", text(main(s, -1)).stream().allMatch(r -> r.lit() > 1));
    }

    /** 一块面片露出的部分：下沿、上沿各在哪里，各露出多少，是什么颜色。 */
    private record Shown(float low, float high, float veilLow, float veilHigh, float alpha, float red, float green, float blue) {
        /** 笔画从哪里往上才看得见。面片比字高一圈，刚过零的一线露出不到百分之三，都不算。 */
        float from() {
            float ink = (low + high - SkyMesh.GLYPH) / 2;
            return veilHigh <= 0.1f ? Float.POSITIVE_INFINITY : Math.max(ink, low + (high - low) * (0.1f - veilLow) / (veilHigh - veilLow));
        }
        float apart(Shown o) { return Math.abs(red - o.red) + Math.abs(green - o.green) + Math.abs(blue - o.blue); }
    }

    private static List<Shown> shown(Cue cue, Palette palette) {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        var mesh = new SkyMesh();
        mesh.build(new Scene(List.of(cue), 0, 0), SkyMeshTest::glyphs,
                new SkyMesh.View(true, plane, plane, 0, RADIUS, 0, YAW, 1, 0, 0, 0, palette, 1.5, 1080, 11, FOCAL, 1));
        List<Shown> out = new ArrayList<>();
        float[] d = mesh.data();
        for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE * 6) {
            int j = i + SkyMesh.STRIDE * 2;
            if (d[i + 7] != SkyMesh.TEXT && d[i + 7] != SkyMesh.ODD) continue;
            out.add(new Shown(plane.locate(new Direction(d[i], d[i + 1], d[i + 2]))[1], plane.locate(new Direction(d[j], d[j + 1], d[j + 2]))[1],
                    d[i + 14], d[j + 14], d[i + 8], d[i + 11], d[i + 12], d[i + 13]));
        }
        return out;
    }

    @Test
    public void theOldLineDissolvesUpwardAheadOfTheNewOne() {
        for (String old : new String[] {"一二三", "一二三|四五"}) {
            for (Shown q : shown(main(old, -1), Palette.ROSE)) assertTrue("平时完整", q.veilLow() == 1 && q.veilHigh() == 1);
            for (String text : new String[] {"六七", "六七|八九"}) for (float part = 0.02f; part < 1; part += 0.02f) {
                var leaving = shown(new Cue(old, 1, part, 1, 1, 3), Palette.ROSE);
                for (Shown q : leaving) assertTrue("下面先化掉", q.veilLow() < q.veilHigh());
                float from = (float)leaving.stream().mapToDouble(Shown::from).min().orElse(Float.POSITIVE_INFINITY);
                float top = inkTop(text(new Cue(text, part, 0, 1, 0, -1)).get(0), SkyMesh.PREVIEW_SCALE + (1 - SkyMesh.PREVIEW_SCALE) * part);
                assertTrue(old + " 换 " + text + "，到 " + part + " 时叠在一起 " + (top - from), from > top);
            }
        }
    }

    @Test
    public void sungColoursFlowAlongTheLineAndDifferBetweenLines() {
        String s = "一二三四五六七八九十";
        for (Palette p : new Palette[] {Palette.ROSE, Palette.NIGHT}) {
            var first = shown(new Cue(s, 1, 0, 1, 0, 5, 0, true), p);
            var second = shown(new Cue(s, 1, 0, 1, 0, 5, 0.38f, true), p);
            assertTrue("一句里的颜色在变 " + first.getFirst().apart(first.getLast()), first.getFirst().apart(first.getLast()) > 0.06f);
            for (int i = 1; i < s.length(); i++) assertTrue("相邻两个字慢慢过渡", first.get(i).apart(first.get(i - 1)) < 0.12f);
            float most = 0;
            for (int i = 0; i < s.length(); i++) most = Math.max(most, first.get(i).apart(second.get(i)));
            assertTrue("下一句换了颜色 " + most, most > 0.1f);
        }
        for (Shown q : shown(new Cue(s, 1, 0, 1, 0, 5, 0.38f, true), Palette.PLAIN))
            assertTrue("素白色盘还是素白", Math.max(q.red(), Math.max(q.green(), q.blue())) - Math.min(q.red(), Math.min(q.green(), q.blue())) < 0.12f);
    }

    @Test
    public void theEstimatedFrontIsSoftButCoversTheWholeLine() {
        for (String s : new String[] {"一二三", "一二三|四五"}) {
            int n = s.replace("|", "").length();
            float w = glyphs(s).block().width();
            var block = glyphs(s).block();
            var start = text(new Cue(s, 1, 0, 1, 0, 0, 0, true));
            var end = text(new Cue(s, 1, 0, 1, 1, n, 0, true));
            for (int row = 0; row < start.size(); row++) {
                assertEquals("前沿要放柔", 3, start.get(row).warm(), 1e-5);
                assertTrue("开头还没亮", start.get(row).lit() < block.x()[block.rowStarts()[row]] / w);
                assertTrue("末尾都亮了", end.get(row).lit() > block.rightEdge()[block.end(row) - 1] / w);
            }
        }
        assertEquals("有逐字时间时前沿清楚", 1, text(main("一二三", 1)).get(0).warm(), 1e-5);
    }

    @Test
    public void starsKeepClearOfTheWordsAtAnyElevation() {
        for (float elevation : new float[] {0, 12, 25, 40, 70}) {
            Scene scene = DemoTimeline.scene(Demo.STATIC, 0, true);
            for (Quad star : build(scene, true, elevation, 0.5f)) {
                if (star.kind() <= 0 || Float.isNaN(star.centerX())) continue;
                boolean inside = Math.abs(star.centerX()) < 0.69f && star.centerY() > -0.2f && star.centerY() < 0.257f;
                assertTrue("仰角 " + elevation + " 时有星点压在字上", !inside);
            }
            int quiet = build(Scene.EMPTY, true, elevation, 0.5f).size(), free = build(Scene.EMPTY, false, elevation, 0.5f).size();
            assertTrue("没有歌词的歌用整片天空", free >= quiet);
            assertEquals(SkyLayout.STARS, free);
        }
    }

    @Test
    public void starsAnswerDimAndBloom() {
        float idle = level(new Scene(List.of(), 0, 0)), dim = level(new Scene(List.of(), 0.5f, 0));
        assertEquals("收暗按比例压低", idle * 0.5f, dim, 1e-5);
        for (Quad q : build(new Scene(List.of(), 0, 1), false, ELEVATION, 0.12f)) assertEquals("同刻齐亮", 0.92f, q.alpha(), 1e-4);
        assertTrue("背后也要有星", build(Scene.EMPTY, false, ELEVATION, 0.5f).stream().anyMatch(q -> Float.isNaN(q.centerX())));
        float part = level(new Scene(List.of(), 0, 0.55f));
        assertTrue("强度决定亮到几成", part > idle && part < 0.92f);
    }

    private static float level(Scene scene) { return build(scene, false, ELEVATION, 0.4f).get(0).alpha(); }

    private static void assertDirection(double x, double y, double z, Direction d) {
        assertEquals(x, d.x(), 1e-6);
        assertEquals(y, d.y(), 1e-6);
        assertEquals(z, d.z(), 1e-6);
    }

    private static float[] build(Scene scene, float size, int stars) {
        var mesh = new SkyMesh();
        mesh.build(scene, SkyMeshTest::glyphs, view(false, SkyLayout.plane(YAW, ELEVATION), ELEVATION, size, 0.5f, stars));
        return java.util.Arrays.copyOf(mesh.data(), mesh.size());
    }

    @Test
    public void sizeShrinksWordsAroundTheAnchor() {
        Scene one = new Scene(List.of(main("晚风把操场", -1)), 0, 0);
        var plane = SkyLayout.plane(YAW, ELEVATION);
        float[] big = build(one, 1, 0), small = build(one, 0.5f, 0);
        for (int i = 0; i < big.length; i += SkyMesh.STRIDE) {
            float[] a = plane.locate(new Direction(big[i], big[i + 1], big[i + 2]));
            float[] b = plane.locate(new Direction(small[i], small[i + 1], small[i + 2]));
            assertEquals(a[0] / 2, b[0], 1e-5);
            assertEquals(a[1] / 2, b[1], 1e-5);
        }
    }

    @Test
    public void echoesSitOnTheirOwnPartOfTheSky() {
        var echo = new Scene.Echo("操场", 90, 40, 1, 0.5f, 1, 0);
        float[] d = build(new Scene(List.of(), List.of(echo), List.of(), 0, 0), 1, 0);
        assertEquals("一个词一块面片", SkyMesh.STRIDE * 6, d.length);
        assertEquals(SkyMesh.SOFT, d[7], 0);
        assertTrue("虚化半径在留白以内，边缘不会切平", d[10] > 1 && d[10] < TextBlock.MARGIN);
        float[] center = SkyLayout.plane(YAW, ELEVATION).locate(new Direction(
                (d[0] + d[2 * SkyMesh.STRIDE]) / 2, (d[1] + d[2 * SkyMesh.STRIDE + 1]) / 2, (d[2] + d[2 * SkyMesh.STRIDE + 2]) / 2));
        assertEquals("在右侧 40 度", Math.tan(Math.toRadians(40)), center[0], 1e-3);
        assertEquals(0, center[1], 1e-3);
        int wing = Palette.ROSE.wing();
        assertEquals("染上主题色", (wing >> 16 & 255) / 255f, d[11], 1e-5);
        assertEquals((wing & 255) / 255f, d[13], 1e-5);
    }

    /** 一个词的四角在眼睛看到的画面里的位置。顺序为左下、右下、右上、左上，在身后时为 null。 */
    private static float[][] seen(Scene.Echo echo, Plane eye) {
        var mesh = new SkyMesh();
        mesh.build(new Scene(List.of(), List.of(echo), List.of(), 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(false,
                SkyLayout.plane(YAW, ELEVATION), eye, 1, RADIUS, 0, YAW, 1, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
        float[][] out = new float[4][];
        int[] corners = {0, 1, 2, 5};
        for (int i = 0; i < 4; i++) {
            int at = corners[i] * SkyMesh.STRIDE;
            out[i] = eye.locate(new Direction(mesh.data()[at], mesh.data()[at + 1], mesh.data()[at + 2]));
            if (out[i] == null) return null;
        }
        return out;
    }

    @Test
    public void echoesAreLevelOnTheDomeWhereverYouLook() {
        var main = SkyLayout.plane(YAW, ELEVATION);
        for (int bearing = -88; bearing <= 88; bearing += 8) {
            for (int distance = 20; distance <= 146; distance += 6) {
                Direction at = main.away(bearing, distance);
                assertEquals("离歌词中心的角度", Math.cos(Math.toRadians(distance)), at.dot(main.forward()), 1e-4);
                var echo = new Scene.Echo("操场", bearing, distance, 1, 0, 1, 0);
                // 正对着它看。横边沿着当地的水平切向，竖边朝天顶。
                float yaw = (float)Math.toDegrees(Math.atan2(-at.x(), at.z())), up = (float)Math.toDegrees(Math.asin(at.y()));
                Plane eye = SkyLayout.plane(yaw, up);
                Plane sheet = Plane.facing(at, eye);
                assertEquals("横边水平", 0, sheet.right().y(), 1e-6);
                assertEquals("横边是切向", 0, sheet.right().dot(at), 1e-5);
                assertEquals("竖边也是切向", 0, sheet.up().dot(at), 1e-5);
                assertTrue("没有倒过来", sheet.up().y() >= 0);
                assertLevel(echo, eye);
                // 往斜上方看，词落在画面边上时也不歪。
                for (float[] aside : new float[][] {{30, 10}, {-35, -15}, {20, -25}}) {
                    assertLevel(echo, SkyLayout.plane(yaw + aside[0], Math.clamp(up + aside[1], -80, 89)));
                }
            }
        }
    }

    private static void assertLevel(Scene.Echo echo, Plane eye) {
        float[][] q = seen(echo, eye);
        if (q == null) return;
        assertEquals("底边水平 " + echo, q[0][1], q[1][1], 1e-4);
        assertEquals("顶边水平", q[2][1], q[3][1], 1e-4);
        assertEquals("左边竖直", q[0][0], q[3][0], 1e-4);
        assertEquals("右边竖直", q[1][0], q[2][0], 1e-4);
        assertTrue("没有镜像，也没有倒置", q[1][0] > q[0][0] && q[3][1] > q[0][1]);
    }

    @Test
    public void smallWordsGetFirmerInDaylight() {
        float[] alpha = new float[2];
        for (int day = 0; day < 2; day++) {
            var mesh = new SkyMesh();
            var plane = SkyLayout.plane(YAW, ELEVATION);
            mesh.build(new Scene(List.of(next("树影沿着台阶", 0)), 0, 0), SkyMeshTest::glyphs,
                    new SkyMesh.View(true, plane, plane, 0, RADIUS, day, YAW, 1, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
            alpha[day] = mesh.data()[8];
        }
        assertEquals(SkyMesh.PREVIEW_ALPHA, alpha[0], 1e-5);
        assertTrue("正午更实", alpha[1] > 0.9f);
        // 下一句的预告不能比主句里还没唱到的字更亮，不然看着像是先唱下面那行。
        assertEquals(SkyMesh.NEXT_ALPHA, build(new Scene(List.of(new Cue("树影沿着台阶", 0, 0, 1, 0, 0)), 0, 0), 1, 0)[8], 1e-5);
    }

    /** 正在唱的字在哪里、有多亮，写在主句的每个面片上。换行以后上一行末尾的亮光往外走，不在原处熄掉，也不照到还没唱的那行。 */
    @Test
    public void theBrightSpotFollowsTheVoiceAcrossRows() {
        String s = "晚风把整个|操场吹成了海";
        var block = glyphs(s, -1).block();
        for (float sung : new float[] {1.5f, 4.9f, 6.5f}) {
            float[] d = build(new Scene(List.of(new Cue(s, 1, 0, 1, 0, sung, 0, false, 0.8f)), 0, 0), 1, 0);
            int now = (int)sung, on = block.rowOf(now);
            float front = (block.x()[now] + (block.rightEdge()[now] - block.x()[now]) * (sung - now)) / block.width();
            boolean first = false, second = false;
            for (int i = 0; i < d.length; i += SkyMesh.STRIDE) {
                // 按纹理的纵坐标分得出是哪一行。
                int row = d[i + 6] <= 0.5f ? 0 : 1;
                if (d[i + 15] == 0) {
                    assertEquals("只有还没唱到的那行不亮", 1, row);
                    assertEquals(0, on);
                    continue;
                }
                assertEquals(0.8f, d[i + 15], 1e-5);
                if (row == on) assertEquals(front, d[i + 16], 1e-4);
                else assertTrue("上一行的亮光走到了外面", d[i + 16] > block.rightEdge()[4] / block.width());
                first |= row == 0;
                second |= row == 1;
            }
            assertTrue(first && second == (on == 1));
        }
        for (float v : heats(new Cue(s, 1, 0, 1, 0, -1, 0, false, 0.8f))) assertEquals("译文没有正在唱的字", 0, v, 0);
        for (float v : heats(new Cue(s, 1, 0, 1, 0, 2, 0, false))) assertEquals("没在唱时稳稳的", 0, v, 0);
    }

    private static float[] heats(Cue cue) {
        float[] d = build(new Scene(List.of(cue), 0, 0), 1, 0), out = new float[d.length / SkyMesh.STRIDE];
        for (int i = 0; i < out.length; i++) out[i] = d[i * SkyMesh.STRIDE + 15];
        return out;
    }

    @Test
    public void dawnIsOnlyWhenTheSunIsLow() {
        for (float t : new float[] {0.25f, 0.75f}) assertTrue("日落日出 " + t, SkyLayout.dawn(t) > 0.9f);
        assertEquals("正午", 0, SkyLayout.dawn(0), 1e-6);
        assertEquals("午夜", 0, SkyLayout.dawn(0.5f), 1e-6);
        for (float t = 0; t < 1; t += 0.001f) assertTrue("没有突变 " + t, Math.abs(SkyLayout.dawn(t) - SkyLayout.dawn(t + 0.001f)) < 0.09f);
    }

    @Test
    public void daylightIsGoneBeforeDusk() {
        assertEquals("正午", 1, SkyLayout.daylight(0), 1e-6);
        assertEquals("日落", 0, SkyLayout.daylight(0.25f), 1e-6);
        assertEquals("午夜", 0, SkyLayout.daylight(0.5f), 1e-6);
        assertEquals("清晨", 0, SkyLayout.daylight(0.77f), 0.02);
        for (float t = 0; t < 0.5f; t += 0.01f) assertTrue(SkyLayout.daylight(t) >= SkyLayout.daylight(t + 0.01f));
    }

    /** 一根微芒的中线、底、顶，平面坐标，以及底部的半宽。 */
    private static float[] bar(Plane plane, float[] d, int from) {
        int c = from + 2 * SkyMesh.STRIDE;
        float[] low = plane.locate(new Direction(d[from], d[from + 1], d[from + 2])), high = plane.locate(new Direction(d[c], d[c + 1], d[c + 2]));
        float wide = (high[0] - low[0]) / (2 * SkyMesh.REACH);
        return new float[] {(low[0] + high[0]) / 2, low[1] + SkyMesh.REACH * wide, high[1] - SkyMesh.REACH * wide, wide};
    }

    @Test
    public void barsRiseStraightUpFromTheSungCharacter() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        for (float seed : new float[] {0.02f, 0.5f, 0.98f}) {
            for (float at : new float[] {0.5f, 2.5f, 3.5f}) {
                float before = 0;
                for (float age : new float[] {0.05f, 0.3f, 0.6f, 0.8f}) {
                    var scene = new Scene(List.of(), List.of(), List.of(new Scene.Mote("一二三四五", at, 0, age, 0, seed, 1, true)), 0, 0);
                    float[] d = build(scene, 1, 0), bar = bar(plane, d, 0);
                    assertEquals(SkyMesh.BAR, d[7], 0);
                    assertEquals("就在那个字上方，不横着飘", (at - 2.5f) * SkyMesh.GLYPH, bar[0], 1e-4);
                    assertTrue("从字顶开始", bar[1] > SkyMesh.BASE + SkyMesh.GLYPH * 0.5f);
                    assertTrue("一路往上升", bar[1] > before);
                    before = bar[1];
                    assertTrue("顶端也不离开字太远", bar[2] < SkyMesh.BASE + SkyMesh.GLYPH * 1.8f);
                    assertTrue("细细的一根", bar[3] * FOCAL >= 0.9f && bar[3] < 0.045f * SkyMesh.GLYPH);
                    assertEquals("着色器拿到的高度和画出来的一致", (bar[2] - bar[1]) / bar[3], d[9], 0.02 * d[9]);
                    // 贴着天盖时跟着字一起弯。
                    var bent = SkyLayout.Dome.of(plane, 1, RADIUS, 1, 11);
                    float[] p = plane.locate(new Direction(d[0], d[1], d[2])), q = bent.locate(curved(scene, 1, ELEVATION, plane).get(0));
                    assertEquals(p[0], q[0], 0.02);
                    assertEquals(p[1], q[1], 0.004);
                }
            }
        }
    }

    /** 尾巴是断开的一到四粒碎点，有大有小，隔得有远有近，连亮的一截一起不到字高的四成多，也不怎么横着散开。 */
    @Test
    public void barsEndInAFewGlitteringSpecks() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        float longest = 0, flash = 0, calm = 9, near = 9, far = 0;
        var amounts = new java.util.TreeSet<Integer>();
        for (int i = 0; i < 40; i++) for (float age : new float[] {0.3f, 0.45f, 0.6f}) {
            var mesh = new SkyMesh();
            mesh.build(new Scene(List.of(), List.of(), List.of(new Scene.Mote("一二三四五", 2.5f, 0, age, 0, (i * 0.618f) % 1, 1, true)), 0, 0), SkyMeshTest::glyphs,
                    new SkyMesh.View(true, plane, plane, 0, RADIUS, 0, YAW, 1, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
            float[] d = mesh.data(), bar = bar(plane, d, 0);
            int specks = mesh.size() / (6 * SkyMesh.STRIDE) - 1;
            amounts.add(specks);
            float below = bar[2] + bar[3], size = bar[3] * FOCAL;
            for (int k = 1; k <= specks; k++) {
                int at = k * 6 * SkyMesh.STRIDE;
                assertEquals(SkyMesh.MOTE, d[at + 7], 0);
                float core = d[at + SkyMesh.STRIDE + 3] / d[at + 9];
                float[] p = plane.locate(new Direction(d[at], d[at + 1], d[at + 2]));
                assertTrue("和下面的断开 " + k, p[1] - core / FOCAL > below - 0.004f * SkyMesh.GLYPH);
                assertTrue("比微芒细", core < size);
                assertEquals("就在微芒上方", bar[0], p[0], 0.06f * SkyMesh.GLYPH);
                near = Math.min(near, p[1] - core / FOCAL - below);
                far = Math.max(far, p[1] - core / FOCAL - below);
                below = p[1] + core / FOCAL;
                flash = Math.max(flash, d[at + 10] - 2);
                calm = Math.min(calm, d[at + 10] - 2);
            }
            longest = Math.max(longest, below - bar[1]);
        }
        assertTrue("不能太长 " + longest / SkyMesh.GLYPH, longest < 0.42f * SkyMesh.GLYPH);
        assertEquals("粒数各不相同", java.util.Set.of(1, 2, 3, 4), amounts);
        assertTrue("隔得有远有近 " + near / SkyMesh.GLYPH + " " + far / SkyMesh.GLYPH, near < 0.02f * SkyMesh.GLYPH && far > 0.04f * SkyMesh.GLYPH);
        assertTrue("各闪各的 " + calm + " " + flash, calm < 0.05f && flash > 0.95f);
    }

    /** 同一刻冒出的一排微芒，高矮、粗细、快慢都不同，不像一把梳子。 */
    @Test
    public void noTwoGlimmersAreAlike() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        var tall = new ArrayList<Float>();
        var wide = new ArrayList<Float>();
        var high = new ArrayList<Float>();
        for (int i = 0; i < 300; i++) {
            float[] bar = bar(plane, build(new Scene(List.of(), List.of(), List.of(new Scene.Mote("一二三四五", 2.5f, 0, 0.5f, 0, (i + 0.5f) / 300, 1, true)), 0, 0), 1, 0), 0);
            tall.add((bar[2] - bar[1]) / SkyMesh.GLYPH);
            wide.add(bar[3] / SkyMesh.GLYPH);
            high.add((bar[1] - SkyMesh.BASE) / SkyMesh.GLYPH);
        }
        for (var all : List.of(tall, wide, high)) all.sort(null);
        assertTrue("多数很短 " + tall.get(150), tall.get(150) < 0.06f);
        assertTrue("少数高挑，但不过分 " + tall.getLast(), tall.getLast() > 0.12f && tall.getLast() < 0.2f);
        assertTrue("高的比矮的长好几倍 " + tall.get(30) + " " + tall.get(270), tall.get(270) > 4 * tall.get(30));
        assertTrue("有粗有细 " + wide.get(30) + " " + wide.get(270), wide.get(270) > 1.5f * wide.get(30));
        assertTrue("升得有高有低 " + high.get(30) + " " + high.get(270), high.get(270) - high.get(30) > 0.25f);
    }

    /** 唱到第二行时，字顶的光夹在两行中间，不碰上一行里 g、y 这些字母的尾巴。 */
    @Test
    public void lightOnLowerRowsStaysBelowTheRowAbove() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        float under = SkyMesh.BASE + SkyMesh.GLYPH * (SkyMesh.ROW_PITCH - 0.6f), tallest = 0;
        for (int i = 0; i < 40; i++) for (float age : new float[] {0.1f, 0.4f, 0.8f}) for (float hold : new float[] {0, 1}) {
            float seed = (i * 0.618f) % 1;
            float[] whole = build(new Scene(List.of(), List.of(), List.of(new Scene.Mote("晚风把整个|操场吹成了海", 8, 0, age, hold, seed, 1, true)), 0, 0), 1, 0), bar = bar(plane, whole, 0);
            for (int k = 6 * SkyMesh.STRIDE; k < whole.length; k += 6 * SkyMesh.STRIDE)
                if (whole[k + 7] == SkyMesh.MOTE) assertTrue("碎点也不顶进去", plane.locate(new Direction(whole[k], whole[k + 1], whole[k + 2]))[1] < under);
            assertTrue("在第二行的字顶上", bar[1] > SkyMesh.BASE + SkyMesh.GLYPH * 0.48f);
            assertTrue("微芒不顶进上一行 " + bar[2], bar[2] < under);
            tallest = Math.max(tallest, bar[2] - bar[1]);
            float[] d = build(new Scene(List.of(), List.of(), List.of(new Scene.Mote("晚风把整个|操场吹成了海", 8, 0, age, hold, seed, 1, false)), 0, 0), 1, 0);
            assertTrue("星尘也不顶进去", plane.locate(new Direction(d[0], d[1], d[2]))[1] < under);
        }
        assertTrue("仍然看得出是一根 " + tallest, tallest > 0.07f * SkyMesh.GLYPH);
    }

    /** 第二行的星尘压在自己这一行的字顶附近，高低还有参差，往两旁散得比第一行开，也不带星芒。 */
    @Test
    public void dustOnLowerRowsKeepsLowAndSpreadsSideways() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        String s = "晚风把整个|操场吹成了海";
        float[][] low = new float[2][], wide = new float[2][];
        for (int row = 0; row < 2; row++) {
            low[row] = new float[] {9, -9};
            wide[row] = new float[] {9, -9};
            for (int i = 0; i < 60; i++) {
                float[] d = build(new Scene(List.of(), List.of(), List.of(new Scene.Mote(s, row == 0 ? 2.5f : 8.5f, 0, 0.7f, 0, (i * 0.618f) % 1, 1, false)), 0, 0), 1, 0);
                float[] p = plane.locate(new Direction(d[0], d[1], d[2]));
                float y = (p[1] - SkyMesh.BASE) / SkyMesh.GLYPH - (row == 0 ? SkyMesh.ROW_PITCH : 0) - 0.5f, x = p[0] / SkyMesh.GLYPH;
                low[row] = new float[] {Math.min(low[row][0], y), Math.max(low[row][1], y)};
                wide[row] = new float[] {Math.min(wide[row][0], x), Math.max(wide[row][1], x)};
                if (row == 1) assertEquals("没有长长的星芒", 5, d[9], 0);
            }
        }
        assertTrue("升得很低 " + low[1][1], low[1][1] <= SkyMesh.LOW + 1e-3f && low[0][1] > 2 * low[1][1]);
        assertTrue("高低不齐，不排成一条直线 " + (low[1][1] - low[1][0]), low[1][1] - low[1][0] > 0.1f);
        assertTrue("散得更开", wide[1][1] - wide[1][0] > 1.2f * (wide[0][1] - wide[0][0]));
    }

    @Test
    public void barsShrinkWithTheWords() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        for (float size : new float[] {0.25f, 0.55f, 1.3f}) for (float day : new float[] {0, 1}) {
            var motes = new ArrayList<Scene.Mote>();
            for (int i = 0; i < 9; i++) motes.add(new Scene.Mote("一二三四五", 0.5f + i / 3f, 0, i / 9f, 0, (i * 0.618f) % 1, 1, true));
            var mesh = new SkyMesh();
            mesh.build(new Scene(List.of(), List.of(), motes, 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 0, RADIUS, day, YAW, size, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
            for (int i = 0; i < mesh.size(); i += 6 * SkyMesh.STRIDE) {
                if (mesh.data()[i + 7] != SkyMesh.BAR) continue;
                float[] bar = bar(plane, mesh.data(), i);
                // 相邻两根至少隔着六分之一个字，中间露得出天空。
                assertTrue("字再小也分得出一根一根 " + size, bar[3] < SkyMesh.GLYPH * size / 12 || bar[3] * FOCAL < 1.1f);
            }
        }
    }

    @Test
    public void dustRisesAboveTheSungCharacter() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        for (float seed : new float[] {0.02f, 0.5f, 0.98f}) {
            for (float at : new float[] {0.5f, 2.5f, 3.5f}) {
                var mote = new Scene.Mote("一二三四五", at, 0, 0.2f, 0, seed, 1, false);
                float[] d = build(new Scene(List.of(), List.of(), List.of(mote), 0, 0), 1, 0);
                assertEquals(SkyMesh.MOTE, d[7], 0);
                float core = d[SkyMesh.STRIDE + 3] / d[9];
                assertTrue("芯子只有字的几十分之一，细小而不成团 " + core, core >= 0.9f && core < 0.09f * SkyMesh.GLYPH * FOCAL);
                float[] p = plane.locate(new Direction(d[0], d[1], d[2]));
                assertTrue("离正在唱的字不超过一个字宽", Math.abs(p[0] - (at - 2.5f) * SkyMesh.GLYPH) < SkyMesh.GLYPH);
                assertTrue("在字顶以上，又不离开字太远", p[1] > SkyMesh.BASE + SkyMesh.GLYPH * 0.45f && p[1] < SkyMesh.BASE + SkyMesh.GLYPH * 1.8f);
            }
        }
    }

    @Test
    public void dustShrinksWithTheWords() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        for (float size : new float[] {0.25f, 0.55f, 1.3f}) for (float day : new float[] {0, 1}) {
            float covered = 0;
            var motes = new ArrayList<Scene.Mote>();
            for (int i = 0; i < 30; i++) motes.add(new Scene.Mote("一二三四五", 0.5f + i / 10f, 0, i / 30f, 0, (i * 0.618f) % 1, 1, false));
            var mesh = new SkyMesh();
            mesh.build(new Scene(List.of(), List.of(), motes, 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 1, RADIUS, day, YAW, size, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
            for (int i = 0; i < mesh.size(); i += 6 * SkyMesh.STRIDE) {
                float core = mesh.data()[i + SkyMesh.STRIDE + 3] / mesh.data()[i + 9];
                covered += (float)(Math.PI * core * core);
            }
            float em = SkyMesh.GLYPH * size * FOCAL;
            // 三十粒散在三个字宽、大半个字高的一片里。
            assertTrue("粒与粒之间大多是空的 " + size + " " + covered / (3 * em * 0.7f * em), covered < 0.2f * 3 * em * 0.7f * em);
        }
    }

    @Test
    public void ghostsStayReadable() {
        float[] d = build(new Scene(List.of(), List.of(new Scene.Echo("操场", 90, 40, 2, 1, 0.3f, 0)), List.of(), 0, 0), 1, 0);
        assertTrue("最虚的词也认得出笔画", d[10] < 0.06f * EM);
    }

    @Test
    public void glowSitsOnTopOfTheSungCharacter() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        var scene = new Scene(List.of(main("一二三四五", -1)), List.of(), List.of(), new Scene.Glow("一二三四五", 2.5f, 0, 1), 0, 0);
        float[] d = build(scene, 1, 0);
        assertEquals("先画微光，字压在上面", SkyMesh.GLOW, d[7], 0);
        assertEquals(SkyMesh.HALO, d[6 * SkyMesh.STRIDE + 7], 0);
        assertTrue(d[d.length - SkyMesh.STRIDE + 7] == SkyMesh.TEXT);
        float[] low = plane.locate(new Direction(d[0], d[1], d[2])), high = plane.locate(new Direction(d[2 * SkyMesh.STRIDE], d[2 * SkyMesh.STRIDE + 1], d[2 * SkyMesh.STRIDE + 2]));
        assertEquals("正对着唱到的字", 0, (low[0] + high[0]) / 2, 0.005);
        assertEquals("中心在字顶", SkyMesh.BASE + SkyMesh.GLYPH / 2, (low[1] + high[1]) / 2, 0.005);
        assertTrue("只有窄窄一抹，不成一团雾", high[0] - low[0] < 2.5f * SkyMesh.GLYPH && high[1] - low[1] < SkyMesh.GLYPH && d[8] <= 0.1f);
    }

    /** 按曲率画一幕，取出全部顶点的方向。文字只取铺满整行的那一层。 */
    private static List<Direction> curved(Scene scene, float curve, float elevation, Plane eye) {
        var mesh = new SkyMesh();
        mesh.build(scene, SkyMeshTest::glyphs, new SkyMesh.View(true, SkyLayout.plane(YAW, elevation), eye, curve, RADIUS, 0, YAW, 1, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
        List<Direction> out = new ArrayList<>();
        for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE) {
            float kind = mesh.data()[i + 7];
            if (kind != SkyMesh.TEXT && kind != SkyMesh.ODD) out.add(new Direction(mesh.data()[i], mesh.data()[i + 1], mesh.data()[i + 2]));
        }
        return out;
    }

    private static double elevation(Direction d) { return Math.toDegrees(Math.atan2(d.y(), Math.hypot(d.x(), d.z()))); }
    private static double angle(Direction a, Direction b) {
        return Math.toDegrees(Math.acos(Math.min(1, a.dot(b) / Math.sqrt(a.dot(a) * b.dot(b)))));
    }

    /** 眼睛正对着这条边的中点看时，它和水平线差多少度。 */
    private static double tilt(Direction a, Direction b) {
        double yaw = Math.toDegrees(Math.atan2(-a.x() - b.x(), a.z() + b.z()));
        Plane eye = SkyLayout.plane(yaw, (elevation(a) + elevation(b)) / 2);
        float[] p = eye.locate(a), q = eye.locate(b);
        return Math.toDegrees(Math.atan2(q[1] - p[1], q[0] - p[0]));
    }

    /** 主句底边从左到右各点在画面里的位置。eye 为视线。 */
    private static List<float[]> baseline(float curve, float elevation, Plane eye) {
        var points = curved(new Scene(List.of(main("晚风把操场吹成了大海", -1)), 0, 0), curve, elevation, eye);
        List<float[]> out = new ArrayList<>();
        for (int i = 0; i < points.size(); i += 6) {
            if (i > 0) assertEquals("段与段之间没有缝", 0, angle(points.get(i), points.get(i - 5)), 0.02);
            out.add(eye.locate(points.get(i)));
        }
        out.add(eye.locate(points.get(points.size() - 5)));
        return out;
    }

    /** 每一段比前一段更往下折，也就是中间高、两头低的一道拱。 */
    private static void assertArched(List<float[]> line) {
        for (int i = 2; i < line.size(); i++) {
            float[] a = line.get(i - 2), b = line.get(i - 1), c = line.get(i);
            float turn = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]);
            assertTrue("第 " + i + " 段没有往下弯", turn < 0);
        }
    }

    /** 天盖上的位置。圆心在脚下，眼睛高 1.62 格，视线与球面的交点就是字所在的地方。以半径为 1。 */
    private static double[] onDome(Direction d) {
        double n = Math.sqrt(d.dot(d)), x = d.x() / n, y = d.y() / n, z = d.z() / n, h = 1.62 / RADIUS;
        double t = -h * y + Math.sqrt(h * h * y * y + 1 - h * h);
        return new double[] {t * x, h + t * y, t * z};
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static double[] unit(double... a) {
        double n = Math.sqrt(dot(a, a));
        return new double[] {a[0] / n, a[1] / n, a[2] / n};
    }

    /** 一条字带的中线，从左到右。 */
    private static List<double[]> spine(List<Direction> points) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < points.size(); i += 6) {
            double[] low = onDome(points.get(i)), high = onDome(points.get(i + 5));
            out.add(unit(low[0] + high[0], low[1] + high[1], low[2] + high[2]));
        }
        return out;
    }

    @Test
    public void everyRowStandsOnARingParallelToTheOneThroughTheCentre() {
        for (float elevation : new float[] {12, 30, 60}) {
            var plane = SkyLayout.plane(YAW, elevation);
            var line = spine(curved(new Scene(List.of(main("晚风把操场吹成了大海", -1)), 0, 0), 1, elevation, plane));
            double[] a = line.getFirst(), b = line.getLast(), axis = unit(a[2] * b[1] - a[1] * b[2], a[0] * b[2] - a[2] * b[0], a[1] * b[0] - a[0] * b[1]);
            if (axis[1] < 0) axis = new double[] {-axis[0], -axis[1], -axis[2]};
            for (double[] p : line) assertEquals("主句在过圆心的平面切出的大圆上", 0, dot(p, axis), 1e-4);

            var small = spine(curved(new Scene(List.of(next("树影沿着台阶游上来", 0)), 0, 0), 1, elevation, plane));
            double level = dot(small.getFirst(), axis);
            assertTrue("小字的切面在圆心以下 " + level, level < -0.05 && level > -0.2);
            for (double[] p : small) assertEquals("小字的圆环与主句平行", level, dot(p, axis), 1e-4);
        }
    }

    @Test
    public void lineBendsSlightlyTowardsTheHorizon() {
        float glyph = SkyMesh.GLYPH;
        for (float elevation : new float[] {12, 25, 45, 80}) {
            var plane = SkyLayout.plane(YAW, elevation);
            var flat = baseline(0, elevation, plane);
            for (float[] p : flat) assertEquals("0 是一块平面", flat.getFirst()[1], p[1], 1e-5);
            float last = 0;
            for (float curve : new float[] {0.5f, 1, 1.5f}) {
                var line = baseline(curve, elevation, plane);
                int parts = line.size() - 1;
                assertArched(line);
                float[] left = line.get(0), top = line.get(parts / 2), right = line.get(parts);
                assertEquals("左右对称", left[1], right[1], 1e-4);
                assertEquals(-left[0], right[0], 1e-4);
                assertEquals("中间稳稳停在原处", flat.get(0)[1], top[1], 0.1 * glyph);
                float drop = top[1] - right[1];
                // 挂在头顶时，圆心、眼睛和主句几乎在一条直线上，再弯看上去也是平的。
                assertTrue("越弯两端垂得越低 " + drop, elevation > 45 || drop > last + 0.005f);
                assertEquals("宽度和平面时差不多", 1, right[0] / flat.getLast()[0], 0.14);
                last = drop;
                if (curve == 1 && elevation == ELEVATION) {
                    assertTrue("默认只是微微一弯 " + drop / glyph, drop > 0.2f * glyph && drop < 0.5f * glyph);
                    float[] near = line.get(parts - 1);
                    double lean = Math.toDegrees(Math.atan2(near[1] - right[1], right[0] - near[0]));
                    assertTrue("最外面的字也几乎是正立的 " + lean, lean > 3 && lean < 9);
                }
                assertTrue("最弯时也不像彩虹 " + drop / glyph, drop < 0.9f * glyph);
            }
        }
    }

    @Test
    public void aLargerDomeIsFlatterAndItsWordsLookSmaller() {
        var plane = SkyLayout.plane(YAW, ELEVATION);
        double last = 9;
        for (float radius : new float[] {4, 8, 16, 24}) {
            var dome = SkyLayout.Dome.of(plane, 1, radius, 0.9f, 11);
            float y = SkyMesh.BASE * 0.9f;
            float[] middle = plane.locate(dome.at(0, y, y)), end = plane.locate(dome.at(0.6f, y, y));
            double drop = middle[1] - end[1];
            assertTrue("半径 " + radius + " 时两端垂下 " + drop, drop > 0 && drop < 0.7 * last);
            last = drop;
        }
        assertEquals("默认 24 格远，大小 100%", 1.1f, SkyLayout.seen(1, 24), 1e-6);
        assertEquals("远一倍，小一半", 0.275f, SkyLayout.seen(1, 96), 1e-6);
        assertEquals("再近也排得下一整句", 1.3f, SkyLayout.seen(1.3f, 8), 1e-6);
        for (double fov : new double[] {30, 70, 90, 110}) {
            for (int size = 50; size <= 250; size += 25) for (int radius : new int[] {8, 24, 48, 96}) {
                float seen = SkyLayout.seen(size / 100f, radius);
                int most = SkyLayout.widest(40, seen, fov, 16 / 9.0, 1);
                double half = most * SkyMesh.GLYPH * seen * (1 + TextBlock.SPACING) / 2, edge = Math.atan(Math.tan(Math.toRadians(fov) / 2) * 16 / 9);
                assertTrue("最长的一行不出画面 " + fov + " " + size + " " + radius, most == 8 || half < 0.9 * edge);
                assertTrue(SkyLayout.widest(24, seen, fov, 16 / 9.0, 1) <= 24);
            }
        }
        assertEquals("退到 48 格，一行排得下二十个字", 20, SkyLayout.widest(24, SkyLayout.seen(1, 48), 70, 16 / 9.0, 1));
        assertEquals("视野开阔时按设置来", 24, SkyLayout.widest(24, SkyLayout.seen(1, 48), 90, 16 / 9.0, 1));
    }

    @Test
    public void lineSlidesDownToTheHorizonWhenSeenFromTheSide() {
        for (int side : new int[] {-1, 1}) {
            Plane eye = SkyLayout.plane(YAW + 35 * side, 16);
            var line = baseline(1, ELEVATION, eye);
            assertArched(line);
            var ends = side > 0 ? line : line.reversed();
            int parts = ends.size() - 1;
            float[] middle = ends.get(parts / 2), near = ends.get(parts - 1), end = ends.get(parts);
            var flat = baseline(0, ELEVATION, eye);
            assertTrue("远端落得比平板低", end[1] < (side > 0 ? flat.getLast() : flat.getFirst())[1] - 0.1f * SkyMesh.GLYPH);
            double steep = Math.abs((end[1] - near[1]) / (end[0] - near[0])), whole = Math.abs((end[1] - middle[1]) / (end[0] - middle[0]));
            assertTrue("越往远处滑得越快，不是一条斜线 " + steep + " " + whole, steep > 1.03 * whole);
        }
        // 字立在拱上：竖边和底边垂直，每段一样宽，越往两侧收得越小。
        var points = curved(new Scene(List.of(main("晚风把操场吹成了大海", -1)), 0, 0), 1, ELEVATION, SkyLayout.plane(YAW, ELEVATION));
        // 首尾两格连着留白，不和中间的比。
        int half = points.size() / 12 * 6, last = points.size() - (points.size() / 6 - 8) / 2 * 6;
        double wide = angle(points.get(half), points.get(half + 1)), tall = angle(points.get(half), points.get(half + 5));
        for (int i = half; i < last; i += 6) {
            double w = angle(points.get(i), points.get(i + 1)), h = angle(points.get(i), points.get(i + 5));
            assertTrue("远处的字不比近处大", w <= wide * 1.001 && h <= tall * 1.001);
            assertEquals("字形不走样", w / wide, h / tall, 0.04);
            assertTrue("也不会缩得看不清", h > 0.75 * tall);
        }
    }

    @Test
    public void curvatureIsContinuousAndNeverSinksIntoTheGround() {
        for (float radius : new float[] {4, 8, 24}) for (float size : new float[] {0.5f, 0.9f, 1.3f}) for (float elevation : new float[] {0, 5, 12, 25, 60, 80}) {
            var plane = SkyLayout.plane(YAW, elevation);
            Direction before = null;
            for (int percent = 0; percent <= 150; percent += 5) {
                var dome = SkyLayout.Dome.of(plane, percent / 100f, radius, size, 11);
                assertEquals("主句正中不动", 0, angle(plane.at(0, SkyMesh.BASE * size), dome.at(0, SkyMesh.BASE * size, SkyMesh.BASE * size)), 0.05);
                Direction end = dome.at(0.66f * size, SkyMesh.BASE * size, SkyMesh.BASE * size);
                if (before != null) assertTrue("拖动时不跳", angle(before, end) < 1.5);
                assertTrue("半径 " + radius + "、字号 " + size + "、仰角 " + elevation + "、曲率 " + percent + " 时两端在地平线以上", elevation(end) > (elevation < 5 ? 0 : 1.5));
                before = end;
            }
            var dome = SkyLayout.Dome.of(plane, 1, RADIUS, 1, 11);
            for (float x : new float[] {-0.7f, -0.2f, 0, 0.4f, 0.7f}) {
                float[] back = dome.locate(dome.at(x, 0.05f, 0.05f));
                assertEquals("坐标可逆", x, back[0], 0.005);
                assertEquals(0.05f, back[1], 1e-3);
            }
        }
        // 默认锚点下，两行的小字也不会碰到平坦的地平线。
        var plane = SkyLayout.plane(YAW, ELEVATION);
        var mesh = new SkyMesh();
        mesh.build(new Scene(List.of(next("树影沿着台阶|游上来游上来", 0)), 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 1, RADIUS, 0, YAW, 0.9f, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
        for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE) assertTrue(elevation(new Direction(mesh.data()[i], mesh.data()[i + 1], mesh.data()[i + 2])) > 0);
    }

    @Test
    public void longestLineFitsAtEverySetting() {
        for (float radius : new float[] {8, 24, 48, 96}) for (int percent : new int[] {50, 100, 250}) for (float elevation : new float[] {5, 12, 40, 80}) for (float curve : new float[] {0.5f, 1, 1.5f}) {
            float size = SkyLayout.seen(percent / 100f, radius);
            int widest = SkyLayout.widest(40, size, 110, 16 / 9.0, 1);
            float half = widest * SkyMesh.GLYPH * size * (1 + TextBlock.SPACING) / 2, y = SkyMesh.BASE * size;
            Direction end = SkyLayout.Dome.of(SkyLayout.plane(YAW, elevation), curve, radius, size, widest).at(half, y, y);
            assertTrue("半径 " + radius + "、大小 " + percent + "、仰角 " + elevation + "、曲率 " + curve + "，" + widest + " 个字的句尾在地平线以上 " + elevation(end), elevation(end) > 0.3);
        }
    }

    @Test
    public void echoesKeepOffTheArchedLine() {
        String[] lines = {"晚风把操场吹成了海", "树影沿着台阶游上来", "有人在楼下喊我的名字", "回头时星星都亮了"};
        var lrc = new StringBuilder();
        for (int i = 0; i < 20; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 4 / 60, i * 4 % 60, lines[i % lines.length]));
        float size = 0.9f;
        for (var spread : SongTimeline.Spread.values()) {
            var song = new SongTimeline(Lyrics.parse(lrc.toString()), Show.NONE,
                    new SongTimeline.Options(true, SongTimeline.Below.NEXT, false, 12, size, 0, SongTimeline.Sparkle.GLIMMER, spread, 11));
            for (float curve : new float[] {0, 1, 1.5f}) {
                var plane = SkyLayout.plane(YAW, ELEVATION);
                var dome = SkyLayout.Dome.of(plane, curve, RADIUS, size, 11);
                var mesh = new SkyMesh();
                for (long ms = 6_000; ms < 78_000; ms += 210) {
                    Scene all = song.at(ms);
                    var line = all.cues().stream().filter(c -> c.rise() == 1 && c.leave() == 0).findFirst().orElse(null);
                    if (line == null) continue;
                    float half = line.text().length() * SkyMesh.GLYPH / 2 * size, top = (SkyMesh.BASE + SkyMesh.GLYPH / 2) * size;
                    for (var echo : all.echoes()) {
                        mesh.build(new Scene(List.of(), List.of(echo), List.of(), 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, curve, RADIUS, 0, YAW, size, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, 1));
                        float blank = TextBlock.MARGIN / (echo.text().length() * EM + 2 * TextBlock.MARGIN);
                        for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE * 6) {
                            for (float u : new float[] {blank, mesh.data()[i + 5], 1 - blank}) {
                                Direction ink = ink(mesh.data(), i, u);
                                if (u < blank || u > 1 - blank || ink == null || ink.dot(plane.forward()) < 0.2f) continue;
                                float[] at = curve == 0 ? plane.locate(ink) : dome.locate(ink);
                                assertTrue(spread + " 曲率 " + curve + "，" + ms + " 毫秒，" + echo.text() + "压到主句上，在 " + Arrays.toString(at), Math.abs(at[0]) > half || at[1] > top || at[1] < -0.3f);
                            }
                        }
                    }
                }
            }
        }
    }

    /** 一段字带的笔画底边上，横坐标为 u 的那一点。不在这一段时为 null。字带四周的留白不算。 */
    private static Direction ink(float[] d, int first, float u) {
        int low = first, side = first + SkyMesh.STRIDE, high = first + 5 * SkyMesh.STRIDE;
        float along = (u - d[low + 5]) / (d[side + 5] - d[low + 5]), up = (TextBlock.ROW - TextBlock.FONT) / 2f / TextBlock.ROW;
        if (along < 0 || along > 1) return null;
        float[] p = new float[3];
        for (int k = 0; k < 3; k++) p[k] = d[low + k] + (d[side + k] - d[low + k]) * along + (d[high + k] - d[low + k]) * up;
        return new Direction(p[0], p[1], p[2]);
    }

    @Test
    public void starsKeepClearOfCurvedWordsToo() {
        for (float elevation : new float[] {5, 12, 25, 40, 70}) {
            var plane = SkyLayout.plane(YAW, elevation);
            var dome = SkyLayout.Dome.of(plane, 1, RADIUS, 1, 11);
            var mesh = new SkyMesh();
            mesh.build(Scene.EMPTY, SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 1, RADIUS, 0, YAW, 1, 0.5f, 2 * SkyLayout.STARS, 0, Palette.ROSE, 1.5, 1080, 11, FOCAL, 1));
            for (int i = 0; i < mesh.size(); i += SkyMesh.STRIDE) {
                float[] at = dome.locate(new Direction(mesh.data()[i], mesh.data()[i + 1], mesh.data()[i + 2]));
                assertTrue("仰角 " + elevation, Math.abs(at[0]) > 0.69f || at[1] < -0.2f || at[1] > 0.257f);
            }
        }
    }

    @Test
    public void starsCanBeSwitchedOffOrMultiplied() {
        assertEquals(0, build(new Scene(List.of(), 0, 1), 1, 0).length);
        assertEquals(2 * SkyLayout.STARS, build(Scene.EMPTY, 1, 500).length / SkyMesh.STRIDE / 6);
    }

    /** 四面都挂歌词时，每一份只是转了个方位，回响词不越界，更不会压到别的方向的主句上。 */
    @Test
    public void everyDirectionShowsTheSameWords() {
        var plane = SkyLayout.plane(YAW, 12);
        var line = next("树影沿着台阶", 0);
        for (int sides = 1; sides <= 4; sides++) {
            var mesh = new SkyMesh();
            mesh.build(new Scene(List.of(line), 0, 0), SkyMeshTest::glyphs, new SkyMesh.View(true, plane, plane, 1, RADIUS, 0, YAW, 0.55f, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, sides));
            int each = mesh.size() / sides;
            assertEquals(0, mesh.size() % sides);
            assertEquals("不多出绘制调用", 1, mesh.batches().size());
            for (int side = 1; side < sides; side++) for (int i = 0; i < each; i += SkyMesh.STRIDE) {
                var first = SkyLayout.turn(new SkyLayout.Direction(mesh.data()[i], mesh.data()[i + 1], mesh.data()[i + 2]), 360f * side / sides);
                int at = side * each + i;
                assertEquals(first.x(), mesh.data()[at], 1e-4);
                assertEquals(first.y(), mesh.data()[at + 1], 1e-4);
                assertEquals(first.z(), mesh.data()[at + 2], 1e-4);
            }
            int most = SkyLayout.widest(40, 0.55f, 110, 21 / 9.0, sides);
            assertTrue("相邻两句不相接", Math.toDegrees(most * SkyMesh.GLYPH * 0.55f) < 360.0 / sides - 5);
            for (int bearing = -180; bearing <= 180; bearing += 10) for (int away = 5; away < 150; away += 5) {
                mesh.build(new Scene(List.of(), List.of(new Scene.Echo("晚风", bearing, away, 0.7f, 0, 1, 0)), List.of(), 0, 0), SkyMeshTest::glyphs,
                        new SkyMesh.View(true, plane, plane, 1, RADIUS, 0, YAW, 0.55f, 0, 0, 0, Palette.ROSE, 0, 1080, 11, FOCAL, sides));
                if (sides == 1) assertEquals("只有一份时哪里都能去", 6 * SkyMesh.STRIDE, mesh.size());
                for (int i = 0; i < mesh.size(); i += 6 * SkyMesh.STRIDE) {
                    float x = 0, y = 0, z = 0;
                    for (int v = 0; v < 6; v++) {
                        x += mesh.data()[i + v * SkyMesh.STRIDE];
                        y += mesh.data()[i + v * SkyMesh.STRIDE + 1];
                        z += mesh.data()[i + v * SkyMesh.STRIDE + 2];
                    }
                    // 第几份画的无从得知，只看离最近的主句正中有多远。
                    if (sides > 1 && Math.hypot(x, z) > 0.5 * Math.abs(y)) assertTrue(Math.abs(nearest(Math.toDegrees(Math.atan2(-x, z)) - YAW, 360.0 / sides)) <= 180.0 / sides + 1e-3);
                }
            }
        }
    }

    private static double nearest(double degrees, double apart) { return degrees - apart * Math.round(degrees / apart); }
}
