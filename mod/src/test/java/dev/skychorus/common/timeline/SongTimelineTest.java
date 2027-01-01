package dev.skychorus.common.timeline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.timeline.Scene.Cue;
import dev.skychorus.common.timeline.Scene.Echo;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.util.List;
import org.junit.Test;

public class SongTimelineTest {
    private static final String SONG = """
            [00:08.00]晚风把操场吹成了海
            [00:12.00]树影沿着台阶游上来
            [00:16.00]
            [00:30.00]<00:30.00>回<00:30.50>头<00:31.00>时<00:33.00>
            """;

    private static SongTimeline song(String lrc) { return new SongTimeline(Lyrics.parse(lrc), Show.NONE); }

    private static Cue cue(Scene scene, String text) {
        return scene.cues().stream().filter(c -> c.text().startsWith(text)).findFirst().orElse(null);
    }

    @Test
    public void theChangeIsCentredOnTheStamp() {
        var t = song(SONG);
        assertEquals("提前 100 毫秒还在预告位", 0, cue(t.at(7_900), "晚风").rise(), 0);
        assertEquals("开口时正好走到一半", 0.5f, cue(t.at(8_000), "晚风").rise(), 1e-6);
        assertEquals("再过 100 毫秒就位", 1, cue(t.at(8_100), "晚风").rise(), 0);
        for (long ms = 8_000; ms < 8_050; ms += 5) assertTrue("字还没到，字顶先不亮", t.at(ms).glow() == null || t.at(ms).glow().alpha() < 0.3f);
    }

    @Test
    public void oldLineLeavesWhileTheNextRises() {
        var t = song(SONG);
        for (long ms : new long[] {11_950, 12_000, 12_050}) assertEquals(cue(t.at(ms), "晚风").leave(), cue(t.at(ms), "树影").rise(), 0);
        assertEquals("开口时旧句已经化完", 1, cue(t.at(12_000), "晚风").gone(), 0);
        assertNull(cue(t.at(12_100), "晚风"));
        assertEquals("预告在前一句就位时已经出现", 1, cue(t.at(8_100), "树影").alpha(), 0);
    }

    @Test
    public void clearedSkyStaysEmptyUntilTheLeadIn() {
        var t = song(SONG);
        assertTrue(cue(t.at(16_100), "树影").alpha() < 1);
        assertTrue(t.at(17_000).cues().isEmpty());
        assertTrue("间奏里不提前剧透", t.at(27_400).cues().isEmpty());
        assertEquals("开口前两秒半露出预告", 1, cue(t.at(27_800), "回头").alpha(), 0);
        assertNull(t.at(27_800).caption());
        assertEquals("回头时", t.at(30_000).caption());
        assertTrue("前奏保持天空原样", t.at(3_000).cues().isEmpty());
    }

    @Test
    public void linesWithoutWordTimesAreFollowedByEstimate() {
        var t = song(SONG);
        assertEquals("到点从头开始", 0, cue(t.at(8_000), "晚风").sung(), 0);
        float last = 0;
        for (long ms = 8_000; ms <= 11_900; ms += 50) {
            Cue c = cue(t.at(ms), "晚风");
            assertTrue("只是估计的", c.loose());
            assertTrue("只往前走 " + ms, c.sung() >= last);
            last = c.sung();
        }
        assertEquals("换句前整句都唱过了", "晚风把操场吹成了海".length(), last, 0);
        assertTrue("有逐字时间的不用估计", !cue(t.at(30_250), "回头").loose());
        // 很短的句子和同一刻的两句也不出错。
        for (String lrc : new String[] {"[00:01.00]一\n[00:01.00]二二二\n[00:01.10]三", "[00:01.00]a\n[00:01.01]b"})
            for (long ms = 0; ms < 3_000; ms += 7) for (Cue c : song(lrc).at(ms).cues())
                assertTrue(c.sung() >= 0 && c.sung() <= c.text().length());
    }

    @Test
    public void neighbouringLinesStartFromDifferentColours() {
        var t = song("[00:01.00]一\n[00:03.00]二\n[00:05.00]三\n[00:07.00]四\n[00:09.00]五");
        String all = "一二三四五";
        for (int i = 0; i < 5; i++) for (int j = Math.max(0, i - 2); j < i; j++) {
            float apart = Math.abs(cue(t.at(1_500 + 2_000L * i), all.substring(i, i + 1)).tone() - cue(t.at(1_500 + 2_000L * j), all.substring(j, j + 1)).tone());
            assertTrue("第 " + i + " 句和第 " + j + " 句", Math.min(apart, 1 - apart) > 0.2f);
        }
        Scene s = t.at(5_500);
        for (Scene.Mote m : s.motes()) assertEquals("字顶的光和字一样", cue(s, m.text()).tone(), m.tone(), 0);
        assertEquals(cue(s, "三").tone(), s.glow().tone(), 0);
    }

    @Test
    public void theOldLineIsGoneBeforeTheNextPreviewShows() {
        var t = song("[00:01.00]一一\n[00:03.00]二二\n[00:05.00]三三");
        for (long ms = 2_890; ms <= 3_110; ms++) {
            Scene s = t.at(ms);
            Cue old = cue(s, "一一"), now = cue(s, "二二"), then = cue(s, "三三");
            if (now.rise() < 0.65f) assertNull("预告位上还有字在往上走 " + ms, then);
            if (then != null && old != null) assertEquals("旧句已经化完", 1, old.gone(), 0);
            if (old != null && old.gone() == 1) assertTrue("旧句的微芒一起收走", s.motes().stream().noneMatch(m -> m.text().equals("一一")));
        }
        assertEquals("就位时预告已经在了", 1, cue(t.at(3_100), "三三").alpha(), 1e-6);
        assertEquals(0, Scene.gone(0), 0);
        assertEquals("新句升到一半时已经化完", 1, Scene.gone(0.5f), 0);
    }

    @Test
    public void highlightFollowsTheSungCharacter() {
        var t = song(SONG);
        assertEquals("还没开口时停在起点", 0, cue(t.at(29_900), "回头").sung(), 0);
        assertEquals(0.5f, cue(t.at(30_250), "回头").sung(), 1e-4);
        assertEquals(1.5f, cue(t.at(30_750), "回头").sung(), 1e-4);
        assertEquals("长音停在最后一个字上", 2.5f, cue(t.at(32_000), "回头").sung(), 1e-4);
        assertEquals(3, cue(t.at(34_000), "回头").sung(), 1e-4);
    }

    @Test
    public void quickLinesShortenTheChange() {
        var t = song("[00:01.00]a\n[00:01.10]b\n[00:01.20]c\n[00:03.00]d");
        for (long ms = 0; ms < 4_000; ms += 5) {
            Scene s = t.at(ms);
            assertTrue(s.cues().size() <= 3);
            long settled = s.cues().stream().filter(c -> c.rise() == 1 && c.leave() == 0 && c.alpha() == 1).count();
            assertTrue("同一刻只能有一句站定", settled <= 1);
        }
        assertEquals("挤在一起时换得更快", 1, cue(t.at(1_125), "b").rise(), 0);
        assertEquals(0, cue(t.at(1_125), "b").leave(), 0);
    }

    @Test
    public void sceneDependsOnlyOnTheMoment() {
        var t = song(SONG);
        Scene direct = t.at(30_600);
        for (long ms = 0; ms < 40_000; ms += 37) t.at(ms);
        assertEquals("跳播、回放、中途加入结果相同", direct, t.at(30_600));
    }

    @Test
    public void musicWithoutWordsStillLights() {
        var t = new SongTimeline(Lyrics.NONE, Show.parse(
                "{\"events\":[{\"atMs\":1000,\"type\":\"starBloom\",\"strength\":0.5}]}"));
        assertFalse(t.hasLyrics());
        assertTrue(t.at(1_130).cues().isEmpty());
        assertEquals(0.5f, t.at(1_130).bloom(), 1e-6);
        assertEquals("没有标记就只剩常态星点", new Scene(List.of(), 0, 0), song("").at(1_130));
    }

    @Test
    public void offsetMovesWordsButNotLights() {
        var t = new SongTimeline(Lyrics.parse("[offset:1000]\n" + SONG), Show.parse(
                "{\"events\":[{\"atMs\":8000,\"type\":\"starBloom\",\"strength\":1}]}"));
        assertEquals(1, cue(t.at(7_100), "晚风").rise(), 0);
        assertEquals(0, t.at(7_130).bloom(), 0);
        assertEquals(1, t.at(8_130).bloom(), 1e-6);
    }

    @Test
    public void upcomingLinesArePreparedInOrder() {
        var t = song(SONG);
        assertEquals(List.of("晚风把操场吹成了海", "树影沿着台阶游上来"), t.upcoming(0, 2).stream().map(Scene.Need::text).toList());
        var next = t.upcoming(31_000, 4).stream().map(Scene.Need::text).toList();
        assertEquals("回头时", next.get(0));
        assertTrue("后面跟着飘散时要用的词", next.contains("回头"));
    }

    private static SongTimeline song(String lrc, boolean credits, boolean translation, boolean still, int wings) {
        return new SongTimeline(Lyrics.parse(lrc), Show.NONE, new SongTimeline.Options(credits, translation ? SongTimeline.Below.SMART : SongTimeline.Below.NEXT, still, wings, 0.75f));
    }

    private static SongTimeline below(String lrc, SongTimeline.Below below) {
        return new SongTimeline(Lyrics.parse(lrc), Show.NONE, new SongTimeline.Options(true, below, false, 0, 0.75f));
    }

    @Test
    public void lowerRowShowsWhatWasChosen() {
        // 第三句没有译文。
        String lrc = BOTH + "\n[00:13.00]Last";
        var next = below(lrc, SongTimeline.Below.NEXT);
        assertNotNull(cue(next.at(2_000), "Bell"));
        assertNull(cue(next.at(2_000), "傍晚"));
        var smart = below(lrc, SongTimeline.Below.SMART);
        assertNotNull(cue(smart.at(2_000), "傍晚"));
        assertNotNull("没有译文的句子显示下一句", cue(smart.at(10_000), "Last"));
        var only = below(lrc, SongTimeline.Below.TRANSLATION);
        assertEquals(1, cue(only.at(2_000), "傍晚").alpha(), 0);
        assertEquals("没有译文就空着", 1, only.at(10_000).cues().size());
        var off = below(lrc, SongTimeline.Below.OFF);
        for (long ms = 1_000; ms < 16_000; ms += 7) {
            long now = ms;
            boolean changing = java.util.stream.LongStream.of(1_000, 5_000, 9_000, 13_000).anyMatch(s -> Math.abs(now - s) < SongTimeline.TRANSITION / 2);
            if (!changing) assertTrue("只留主句，" + ms, off.at(ms).cues().stream().allMatch(c -> c.rise() == 1));
            float small = 0;
            for (Cue c : only.at(ms).cues()) if (c.rise() < 0.05f) small += c.alpha();
            assertTrue("译文收走以后下一句才升上来，" + ms, small <= 1.01f);
        }
        for (var t : new SongTimeline[] {next, smart, only, off}) assertEquals("都按时就位", 1, cue(t.at(5_100), "Bell").alpha() * cue(t.at(5_100), "Bell").rise(), 1e-6);
    }

    @Test
    public void glowTravelsWithTheVoice() {
        var t = song(SONG);
        float last = -1;
        for (long ms = 8_300; ms < 10_500; ms += 50) {
            var glow = t.at(ms).glow();
            assertTrue("跟着往前走", glow.at() >= last);
            last = glow.at();
        }
        assertTrue(last > 3);
        assertEquals("逐字时间准确", t.at(32_600).cues().stream().filter(c -> c.rise() == 1).findFirst().orElseThrow().sung(), t.at(32_600).glow().at(), 1e-4);
        assertNull("间奏里没有", t.at(25_000).glow());
        assertNull("减少动态效果时没有", song(SONG, true, true, true, 4).at(8_600).glow());
        assertNull("星尘调到 0 时也没有", new SongTimeline(Lyrics.parse(SONG), Show.NONE, new SongTimeline.Options(true, SongTimeline.Below.NEXT, false, 4, 0.75f, 0, SongTimeline.Sparkle.GLIMMER, Spread.LAYERED, 24)).at(8_600).glow());
    }

    private static final String BOTH = "[00:01.00]Evening\n[00:01.00]傍晚\n[00:05.00]Bell\n[00:05.00]钟声\n[00:09.00]End";

    @Test
    public void translationSharesTheLowerRow() {
        var t = below(BOTH, SongTimeline.Below.SMART);
        Scene s = t.at(2_000);
        assertEquals("译文在下方小字的位置", 0, cue(s, "傍晚").rise(), 0);
        assertEquals(1, cue(s, "傍晚").alpha(), 0);
        assertNull("译文占着位置时没有预告，不叠成三排", cue(s, "Bell"));
        assertEquals("换句前预告回来", 1, cue(t.at(4_750), "Bell").alpha(), 1e-6);
        assertNull(cue(t.at(4_750), "傍晚"));
        for (long ms = 0; ms < 12_000; ms += 7) {
            float below = 0;
            for (Cue c : t.at(ms).cues()) if (c.rise() == 0) below += c.alpha();
            assertTrue("下方任何时候只有一行字，" + ms, below <= 1.01f);
        }
        assertEquals("小字幕仍显示原文", "Evening", s.caption());
        s = song(BOTH, true, false, false, 4).at(2_000);
        assertNull("选了下一句，就不显示译文", cue(s, "傍晚"));
        assertEquals("唱这一句时下方一直是下一句", 1, cue(s, "Bell").alpha(), 0);
        assertEquals(0, cue(s, "Bell").rise(), 0);
    }

    @Test
    public void creditsCanBeSkippedAndNeverEcho() {
        String lrc = "[00:00.00]晚风 - 谁\n[00:02.00]词：某某某\n[00:04.00]操场吹成大海\n[00:09.00]树影爬上台阶\n[00:14.00]";
        assertEquals("晚风 - 谁", song(lrc).at(1_000).caption());
        var t = song(lrc, false, true, false, 4);
        assertNull(t.at(1_000).caption());
        assertEquals("操场吹成大海", t.at(4_000).caption());
        for (long ms = 0; ms < 9_000; ms += 50) assertTrue(song(lrc).at(ms).echoes().isEmpty());
        assertFalse("唱过的词换句后才到两翼", song(lrc).at(10_500).echoes().isEmpty());
    }

    /** 鸣谢和版权声明飘在天上很出戏。 */
    @Test
    public void wordsBesideTheLineAreNeverFromTheCredits() {
        String lrc = "[00:00.00]合声 Backing vocals：某某\n[00:01.00]鸣谢：某某\n[00:02.00]（本作品声明：著作权权利保留，未经许可，不得使用）\n"
                + "[00:03.00]操场吹成大海\n[00:08.00]树影爬上台阶\n[00:13.00]晚风路过窗台\n[00:18.00]";
        var t = song(lrc, true, false, false, 9);
        var seen = new java.util.HashSet<String>();
        for (long ms = 0; ms < 30_000; ms += 50) t.at(ms).echoes().forEach(e -> seen.add(e.text()));
        assertTrue(seen.contains("操场"));
        for (String s : seen) assertFalse(s, "合声 Backing vocals 某某 鸣谢 本作品声明 著作权权利保留 未经许可 不得使用".contains(s));
    }

    @Test
    public void dustFollowsTheSungCharacter() {
        var t = song(SONG);
        var early = t.at(30_250).motes();
        assertFalse(early.isEmpty());
        assertTrue("只在唱到的地方，最多提前一点点", early.stream().allMatch(m -> m.at() <= 0.76f));
        assertTrue("长音里接着冒", t.at(32_600).motes().stream().anyMatch(m -> m.hold() > 0.8f));
        assertTrue("间奏里没有", t.at(25_000).motes().isEmpty());
        // 没有逐字时间的句子按估计匀速走过去。
        float last = -1;
        for (long ms = 8_300; ms < 11_000; ms += 100) {
            float head = (float)t.at(ms).motes().stream().mapToDouble(Scene.Mote::at).max().orElse(-1);
            assertTrue(head >= last - 1e-4);
            last = head;
        }
        assertTrue("走得到句尾", last > 6);
        assertTrue("减少动态效果时没有微芒", song(SONG, true, true, true, 4).at(30_250).motes().isEmpty());
        int[] amount = new int[3];
        for (int i = 0; i < 3; i++) {
            var some = new SongTimeline(Lyrics.parse(SONG), Show.NONE, new SongTimeline.Options(true, SongTimeline.Below.SMART, false, 4, 0.75f, i, SongTimeline.Sparkle.GLIMMER, Spread.LAYERED, 24));
            for (long ms = 30_000; ms < 33_000; ms += 50) amount[i] += some.at(ms).motes().size();
        }
        assertEquals("调到 0 就没有", 0, amount[0]);
        assertTrue("调高就更多 " + amount[1] + " " + amount[2], amount[2] > 1.45 * amount[1]);
        assertTrue("平常几根，看得见又不挤成一团 " + amount[1] / 60, amount[1] > 60 * 3 && amount[1] < 60 * 14);
        var dust = new SongTimeline(Lyrics.parse(SONG), Show.NONE, new SongTimeline.Options(true, SongTimeline.Below.SMART, false, 4, 0.75f, 1, SongTimeline.Sparkle.DUST, Spread.LAYERED, 24));
        int grains = 0;
        for (long ms = 30_000; ms < 33_000; ms += 50) grains += dust.at(ms).motes().size();
        assertTrue("星尘散得快，平常十几粒 " + grains / 60, grains > 60 * 9 && grains < 60 * 22 && dust.at(31_000).motes().stream().noneMatch(Scene.Mote::bar));
        // 横坐标固定，同一根从头到尾停在同一处，只变老。
        for (long ms = 30_000; ms < 31_000; ms += 40) for (var m : t.at(ms).motes()) {
            if (m.age() > 0.9f) continue;
            assertTrue("不横着飘", t.at(ms + 40).motes().stream().anyMatch(n -> n.at() == m.at() && n.seed() == m.seed() && n.age() > m.age()));
        }
    }

    /** 微芒冒出来的地方和早晚都没有规律：有的字上挤着几根，有的字上没有，也不是唱到哪里就准时冒在哪里。 */
    @Test
    public void glimmersComeAtNoRegularBeat() {
        String text = "晚风把操场吹成了一片海";
        var lrc = new StringBuilder();
        for (int i = 0; i < 20; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 5 / 60, i * 5 % 60, text));
        var t = new SongTimeline(Lyrics.parse(lrc + "[01:40.00]"), Show.NONE, new SongTimeline.Options(true, SongTimeline.Below.NEXT, false, 0, 0.75f, 1, SongTimeline.Sparkle.GLIMMER, Spread.LAYERED, 24));
        // 每一根第一次被看见的时刻，按句分开记。
        var born = new java.util.TreeMap<Integer, java.util.TreeMap<Float, Long>>();
        for (long ms = 0; ms < 100_000; ms += 10) for (var m : t.at(ms).motes()) if (m.age() < 0.5f) born.computeIfAbsent((int)(ms / 5_000), k -> new java.util.TreeMap<>()).putIfAbsent(m.at(), ms);
        int[] each = new int[8];
        int total = 0, backwards = 0, close = 0, apart = 0;
        for (var line : born.values()) {
            int[] on = new int[text.length()];
            float last = -1;
            long before = 0;
            for (var m : line.entrySet()) {
                on[(int)(float)m.getKey()]++;
                if (last >= 0) {
                    float gap = m.getKey() - last;
                    assertTrue("再近也不叠着 " + gap, gap > 0.02f);
                    if (gap < 0.1f) close++;
                    if (gap > 0.4f) apart++;
                    if (m.getValue() < before) backwards++;
                    total++;
                }
                last = m.getKey();
                before = m.getValue();
            }
            for (int n : on) each[Math.min(7, n)]++;
        }
        String seen = java.util.Arrays.toString(each) + " " + close + " " + apart + " " + backwards + " / " + total;
        assertTrue("有的字上没有 " + seen, each[0] > 3);
        assertTrue("有的字上挤着好几根 " + seen, each[5] + each[6] > 10);
        assertTrue("挨着的有近有远 " + seen, close > total / 12 && apart > total / 20);
        assertTrue("常有后面的先冒出来 " + seen, backwards > total / 5);
    }

    @Test
    public void wingsSpreadOutAroundTheLine() {
        var lrc = new StringBuilder();
        String[] lines = {"晚风把操场吹成了海", "树影沿着台阶游上来", "有人在楼下喊我的名字", "回头时星星都亮了", "the life you could want"};
        for (int i = 0; i < 40; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 4 / 60, i * 4 % 60, lines[i % lines.length]));
        int[] crowd = new int[15];
        for (int wings : new int[] {1, 4, 8, 12, 14}) {
            var t = song(lrc.toString(), true, true, false, wings);
            int most = 0, both = 0, above = 0, behind = 0;
            float farthest = 0;
            for (long ms = 0; ms < 160_000; ms += 40) {
                Scene s = t.at(ms);
                var front = s.echoes().stream().filter(e -> e.distance() < 115).toList();
                long left = front.stream().filter(e -> e.bearing() < 0).count(), right = front.size() - left;
                // 数还看得清的词。身侧的回声和背后的柔影不占名额。
                var clear = front.stream().filter(e -> e.blur() < 0.5f && e.distance() < 58).toList();
                long near = clear.stream().filter(e -> e.bearing() < 0).count();
                most = (int)Math.max(most, Math.max(near, clear.size() - near));
                crowd[wings] += front.size();
                if (left > 0 && right > 0) both++;
                for (var e : front) {
                    assertTrue("让开主句 " + e, e.distance() > 11 && Math.abs(e.bearing()) <= 88);
                    farthest = Math.max(farthest, e.distance());
                    if (Math.abs(e.bearing()) < 45 && e.distance() > 50) above++;
                }
                for (var e : s.echoes()) if (e.distance() >= 115) {
                    assertTrue("落到地平线之前就散了 " + e, e.distance() < 151 && Math.abs(e.bearing()) < 60);
                    behind++;
                }
                assertEquals("清晰的词不重复", clear.size(), clear.stream().map(e -> e.text()).distinct().count());
                if (wings == 1) assertTrue("最疏时没有另外的回声", Math.max(left, right) <= 1);
            }
            assertTrue("每侧同时最多 " + most, most <= wings && most >= Math.min(wings, 2));
            assertTrue("铺满整片天空，头顶和身侧都有 " + farthest + " " + above, farthest > 90 && (above > 0 || wings == 1));
            assertTrue("转过身也有", behind > 1_000);
            if (wings >= 4) assertTrue("大部分时间两侧都有字", both > 3_000);
        }
        assertTrue("调高就更密 " + crowd[1] + " " + crowd[4] + " " + crowd[8], crowd[8] > 1.2 * crowd[4] && crowd[4] > 2 * crowd[1]);
        assertTrue("词不够时再调高也不会变少 " + crowd[8] + " " + crowd[12], crowd[12] >= crowd[8]);
        assertTrue(song(lrc.toString(), true, true, false, 0).at(30_000).echoes().isEmpty());
        var still = song(lrc.toString(), true, true, true, 4);
        var a = still.at(30_000).echoes().get(0);
        assertEquals("减少动态效果时停在原处", a.distance(), still.at(30_400).echoes().stream()
                .filter(e -> e.text().equals(a.text())).findFirst().orElseThrow().distance(), 0);
        assertEquals(0, still.at(9_000).cues().get(0).phase(), 0);
    }

    private static SongTimeline chorus(float size, int wings, Spread spread) { return chorus(size, wings, spread, 11); }

    private static SongTimeline chorus(float size, int wings, Spread spread, int widest) {
        var lrc = new StringBuilder();
        String[] lines = {"晚风把操场吹成了海", "树影沿着台阶游上来", "有人在楼下喊我的名字", "every window holds a little sunset", "回头时星星都亮了",
                "我们坐在天台等星星亮起来谁也没有先说要回家"};
        for (int i = 0; i < 36; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 4 / 60, i * 4 % 60, lines[i % lines.length]));
        return new SongTimeline(Lyrics.parse(lrc.toString()), Show.NONE, new SongTimeline.Options(true, SongTimeline.Below.SMART, false, wings, size, 1, SongTimeline.Sparkle.GLIMMER, spread, widest));
    }

    private static SongTimeline around(int sides, boolean uneven, boolean faces) {
        String[] lines = {"晚风把操场吹成了海", "树影沿着台阶游上来", "有人在楼下喊我的名字", "every window holds a little sunset", "回头时星星都亮了", "单车穿过梧桐的影子", "广播里放着去年的歌"};
        var lrc = new StringBuilder();
        for (int i = 0; i < 60; i++) lrc.append("[%02d:%02d.00]%s\n".formatted(i * 4 / 60, i * 4 % 60, lines[i % lines.length]));
        return new SongTimeline(Lyrics.parse(lrc.toString()), Show.NONE,
                new SongTimeline.Options(true, true, SongTimeline.Below.NEXT, false, 12, 1.1f, 1, SongTimeline.Sparkle.GLIMMER, Spread.LAYERED, 16, sides, uneven, faces));
    }

    private static List<Echo> clear(Scene s, int side) { return s.echoes().stream().filter(e -> e.side() == side && e.blur() < 0.5f && e.distance() < 60).toList(); }

    @Test
    public void everySideOfTheSkyHasItsOwnWords() {
        var t = around(3, false, true);
        int same = 0, all = 0;
        var used = new java.util.HashSet<Integer>();
        var worn = new java.util.HashMap<String, Integer>();
        for (long ms = 20_000; ms < 200_000; ms += 500) {
            Scene s = t.at(ms);
            for (int side = 1; side < 3; side++) {
                var there = clear(s, side);
                for (var e : clear(s, side - 1)) {
                    all++;
                    if (there.stream().anyMatch(o -> o.text().equals(e.text()) && Math.abs(o.bearing() - e.bearing()) < 12 && Math.abs(o.distance() - e.distance()) < 8)) same++;
                }
            }
            for (var e : s.echoes()) {
                assertTrue(e.side() >= 0 && e.side() < 3 && e.face() >= 0);
                used.add(e.face() % 12);
                // 同一个词从出现到散去，一直是同一款字体。hue 和 bearing 合起来认得出是哪一个。
                assertEquals(e.face(), (int)worn.computeIfAbsent(e.side() + e.text() + e.hue() + e.bearing(), k -> e.face()));
            }
        }
        assertTrue("三面的词很少撞在同一处 " + same + "/" + all, all > 1_000 && same < 0.08 * all);
        assertEquals("十二款都轮得到", 12, used.size());
        assertTrue("关掉以后都用主句的字体", around(2, false, false).at(60_000).echoes().stream().allMatch(e -> e.face() == -1));
        assertEquals("跳播和重新排一遍，看到的都一样", around(3, true, true).at(90_000), around(3, true, true).at(90_000));
        // 第一面和只有一面时相同，调方向数时眼前的词不会全换掉。
        assertEquals(around(1, true, true).at(70_000).echoes(), around(4, true, true).at(70_000).echoes().stream().filter(e -> e.side() == 0).toList());
    }

    @Test
    public void unevenWordsComeAndGo() {
        double[] mean = new double[2], swing = new double[2];
        for (int k = 0; k < 2; k++) {
            var t = around(1, k == 1, false);
            var counts = new java.util.ArrayList<Integer>();
            for (long ms = 20_000; ms < 220_000; ms += 500) counts.add(clear(t.at(ms), 0).size());
            mean[k] = counts.stream().mapToInt(i -> i).average().orElseThrow();
            double middle = mean[k];
            swing[k] = Math.sqrt(counts.stream().mapToDouble(i -> (i - middle) * (i - middle)).average().orElseThrow()) / middle;
        }
        assertTrue("平均比一直很多时少，但不会冷清 " + mean[0] + " " + mean[1], mean[1] < 0.9 * mean[0] && mean[1] > 0.4 * mean[0]);
        assertTrue("时多时少 " + swing[0] + " " + swing[1], swing[1] > 1.2 * swing[0]);
    }

    @Test
    public void echoesPassThroughTheFocalPlane() {
        var t = chorus(0.9f, 8, Spread.APART);
        int sharp = 0, ghosts = 0, layered = 0, faint = 0, overlapped = 0, clashes = 0;
        for (long ms = 0; ms < 140_000; ms += 100) {
            var front = t.at(ms).echoes().stream().filter(e -> e.distance() < 60).toList();
            boolean clear = false, ghost = false;
            for (var e : front) {
                if (e.blur() == 0 && e.alpha() > 0.8f) {
                    assertTrue("清晰时比主句小 " + e, e.scale() < 1.1f);
                    clear = true;
                    sharp++;
                }
                if (e.blur() >= 1) {
                    assertTrue("失焦后半透明 " + e, e.alpha() <= 0.381f && e.scale() < 2.21f);
                    ghost |= e.alpha() > 0.18f && e.scale() > 1.2f;
                    ghosts++;
                }
                if (e.blur() > 0 && e.blur() < 0.33f && e.alpha() < 0.5f && e.scale() < 0.6f) faint++;
            }
            if (clear && ghost) layered++;
            if (front.stream().anyMatch(e -> e.blur() < 0.35f && front.stream().anyMatch(g -> g.blur() > 0.6f && behind(g, e)))) overlapped++;
            var sharpest = front.stream().filter(e -> e.blur() < 0.5f).map(SongTimelineTest::box).toList();
            if (sharpest.stream().anyMatch(a -> sharpest.stream().anyMatch(b -> a != b && touch(a, b)))) clashes++;
            for (int i = 1; i < front.size(); i++) assertTrue("虚影先画，垫在清晰的词背后", front.get(i - 1).blur() >= front.get(i).blur());
        }
        assertTrue("三段都有 " + sharp + " " + ghosts + " " + faint, sharp > 1_000 && ghosts > 1_000 && faint > 100);
        assertTrue("正面大半时间前后两层同时在场 " + layered, layered > 1_100);
        assertTrue("不只是同时在场，虚影真的垫在清晰的词背后 " + overlapped, overlapped > 800);
        assertTrue("避让分散时清晰的词基本不相撞 " + clashes, clashes < 50);
    }

    @Test
    public void spreadDecidesHowCloselyWordsGather() {
        // 默认的字号和行宽。
        final float SIZE = 0.55f;
        float[] crowd = new float[3], crossed = new float[3];
        for (Spread spread : List.of(Spread.APART, Spread.LAYERED, Spread.TIGHT)) {
            var t = chorus(SIZE, 12, spread, 24);
            int frames = 0, seen = 0, grazing = 0, deep = 0;
            for (long ms = 10_000; ms < 140_000; ms += 100, frames++) {
                // 正面 16:9、70 度视野里看得见的词。
                var front = t.at(ms).echoes().stream().filter(e -> e.distance() < 75 && e.alpha() > 0.12f && Math.abs(center(e, SIZE)[0]) < 1.15 && center(e, SIZE)[1] < 0.9).toList();
                seen += front.size();
                var clear = front.stream().filter(e -> e.blur() < 0.5f).map(e -> box(e, SIZE)).toList();
                double most = 0;
                for (int i = 0; i < clear.size(); i++) for (int j = 0; j < i; j++) most = Math.max(most, depth(clear.get(i), clear.get(j)));
                if (most > 0) grazing++;
                if (most > (spread == Spread.TIGHT ? 0.55 : 0.3)) deep++;
            }
            crowd[spread.ordinal()] = seen / (float)frames;
            crossed[spread.ordinal()] = grazing / (float)frames;
            assertTrue(spread + " 只有边缘交错，不会整个压住 " + deep, deep < 0.04 * frames);
        }
        String all = java.util.Arrays.toString(crowd) + " " + java.util.Arrays.toString(crossed);
        assertTrue("默认比以前的九个略多，不堆满 " + all, crowd[1] > 11 && crowd[1] < 13.5f);
        assertTrue("分散、叠影、紧密依次变密 " + all, crowd[0] < crowd[1] && crowd[2] > crowd[1] + 1.5f);
        assertTrue("交错也依次变多 " + all, crossed[0] < 0.05f && crossed[1] > 0.05f && crossed[1] < 0.35f && crossed[2] > 0.6f);
    }

    @Test
    public void faintWordsStayInTheBackground() {
        var faint = chorus(0.55f, 8, Spread.FAINT, 24);
        var usual = chorus(0.55f, 8, Spread.LAYERED, 24);
        int few = 0, many = 0, empty = 0, frames = 0;
        double near = 0, close = 0;
        for (long ms = 20_000; ms < 140_000; ms += 250, frames++) {
            var echoes = faint.at(ms).echoes();
            for (var e : echoes) {
                assertTrue("又淡又虚 " + e, e.alpha() <= 0.2501f && e.blur() >= 0.9f);
                near += e.distance();
            }
            for (var e : usual.at(ms).echoes()) close += e.distance();
            few += echoes.size();
            many += usual.at(ms).echoes().size();
            if (echoes.stream().noneMatch(e -> e.alpha() > 0.15f && e.distance() < 60)) empty++;
        }
        assertTrue("少将近一半 " + few + " " + many, few < 0.6 * many);
        assertTrue("离主句更远 " + near / few + " " + close / many, near / few > close / many);
        assertTrue("正面大多数时候有一两个，不会整片空着 " + empty + "/" + frames, empty < 0.25 * frames);
        assertTrue(chorus(0.55f, 0, Spread.FAINT, 24).at(60_000).echoes().isEmpty());
    }

    /** 正在唱的字最亮，停下来就暗下去，减少动态效果时不闪。 */
    @Test
    public void theVoiceIsBrightOnlyWhileSinging() {
        String lrc = "[00:10.00]<00:10.00>晚<00:10.50>风<00:11.00>来<00:11.50>\n[00:16.00]";
        var t = song(lrc, true, true, false, 0);
        assertEquals("还没开口", 0, t.at(9_900).cues().getFirst().voice(), 0);
        assertEquals(1, t.at(10_700).cues().getFirst().voice(), 1e-3);
        assertTrue("一下子就亮", t.at(10_100).cues().getFirst().voice() > 0.4f);
        assertEquals("唱完就稳下来", 0, t.at(12_400).cues().getFirst().voice(), 1e-3);
        assertEquals(0, song(lrc, true, true, true, 0).at(10_700).cues().getFirst().voice(), 0);
    }

    @Test
    public void backingVocalsCanBeLeftOut() {
        String lrc = "[00:10.00]晚风把操场吹成了海（吹成了海）\n[00:14.00]（啦啦啦啦）\n[00:18.00]树影沿着台阶游上来\n[00:22.00]";
        var all = new SongTimeline(Lyrics.parse(lrc), Show.NONE, new SongTimeline.Options(true, true, SongTimeline.Below.NEXT, false, 8, 0.75f, 1, SongTimeline.Sparkle.DUST, Spread.LAYERED, 24, 1, false, false));
        var lead = new SongTimeline(Lyrics.parse(lrc), Show.NONE, new SongTimeline.Options(true, false, SongTimeline.Below.NEXT, false, 8, 0.75f, 1, SongTimeline.Sparkle.DUST, Spread.LAYERED, 24, 1, false, false));
        assertTrue(all.at(15_000).cues().stream().anyMatch(c -> c.text().contains("啦啦")));
        for (long ms = 9_000; ms < 30_000; ms += 200) {
            assertTrue(lead.at(ms).cues().stream().noneMatch(c -> c.text().contains("（") || c.text().contains("啦")));
            assertTrue(lead.at(ms).echoes().stream().noneMatch(e -> e.text().contains("啦")));
        }
        assertEquals("伴唱那几秒前一句还在", "晚风把操场吹成了海", lead.at(15_000).cues().getFirst().text());
    }

    private static double[] center(Echo e, float size) {
        double[] b = box(e, size);
        return new double[] {(b[0] + b[1]) / 2, (b[2] + b[3]) / 2};
    }

    /** 两个词交错多深，以较小那个的字高为 1。没碰到时为 0。 */
    private static double depth(double[] a, double[] b) {
        double in = Math.min(Math.min(a[1], b[1]) - Math.max(a[0], b[0]), Math.min(a[3], b[3]) - Math.max(a[2], b[2]));
        return Math.max(0, in / Math.min(a[3] - a[2], b[3] - b[2]));
    }

    private static boolean touch(double[] a, double[] b) {
        return Math.min(a[1], b[1]) - Math.max(a[0], b[0]) > 0.01 && Math.min(a[3], b[3]) - Math.max(a[2], b[2]) > 0.01;
    }

    /** 虚影 g 至少盖住清晰词 e 的四分之一宽和四分之一高。 */
    private static boolean behind(Echo g, Echo e) {
        double[] a = box(g), b = box(e);
        return Math.min(a[1], b[1]) - Math.max(a[0], b[0]) > 0.25 * (b[1] - b[0]) && Math.min(a[3], b[3]) - Math.max(a[2], b[2]) > 0.25 * (b[3] - b[2]);
    }

    private static double[] box(Echo e) { return box(e, 0.9f); }

    private static double[] box(Echo e, float size) {
        double d = Math.toRadians(e.distance()), b = Math.toRadians(e.bearing()), half = 0.061 * size * e.scale() / Math.cos(d);
        double x = Math.tan(d) * Math.sin(b), y = Math.tan(d) * Math.cos(b), wide = half * Phrases.width(e.text());
        return new double[] {x - wide, x + wide, y - half, y + half};
    }

    @Test
    public void echoesNeverCoverTheLine() {
        for (float size : new float[] {0.5f, 0.9f, 1.3f}) for (Spread spread : Spread.values()) {
            var t = chorus(size, 12, spread);
            for (long ms = 0; ms < 140_000; ms += 50) {
                Scene s = t.at(ms);
                for (Cue c : s.cues()) {
                    if (c.rise() < 1 || c.alpha() * (1 - c.leave()) < 0.5f) continue;
                    float width = Phrases.width(c.text()), rows = (float)Math.ceil(width / 10.6f);
                    double right = Math.min(10.6f, width) * 0.061 * size, top = (0.044 + 0.061 + (rows - 1) * 0.151) * size;
                    for (var e : s.echoes()) {
                        if (e.distance() > 80) continue;
                        double d = Math.toRadians(e.distance()), b = Math.toRadians(e.bearing());
                        double half = 0.061 * size * e.scale() / Math.cos(d);
                        double x = Math.abs(Math.tan(d) * Math.sin(b)) - half * Phrases.width(e.text()), y = Math.tan(d) * Math.cos(b) - half;
                        assertTrue("%d 毫秒，%s 压到 %s，横向差 %.3f，纵向差 %.3f".formatted(ms, e, c.text(), x - right, y - top), x > right || y > top);
                    }
                }
            }
        }
    }

    @Test
    public void phrasesAreWholeWords() {
        assertEquals(List.of("晚风", "操场"), Phrases.pick("晚风把操场吹成了海", 2));
        assertEquals("位置不够时先让出虚词", List.of("life", "want"), Phrases.pick("the life you want", 2));
        assertEquals(List.of("the", "life", "you", "want"), Phrases.pick("the life you want", 4));
        assertTrue(Phrases.pick("啊 哦", 4).isEmpty());
    }
}
