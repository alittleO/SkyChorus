package dev.skychorus.common.station;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.station.SpeakerBook.Group;
import dev.skychorus.common.station.SpeakerBook.Snapshot;
import java.util.List;
import org.junit.Test;

public class SpeakerBookTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private final SpeakerBook book = new SpeakerBook();

    private int place(String dimension, int x) { return book.register(new Spot(dimension, x, 64, 0)).id(); }

    @Test
    public void placingRegistersAndBreakingForgets() {
        int a = place(OVERWORLD, 0), b = place(NETHER, 0);
        assertNotEquals("同样的坐标，不同维度是两只音响", a, b);
        assertSame("同一格不会登记两次", book.get(a), book.register(new Spot(OVERWORLD, 0, 64, 0)));
        assertEquals(2, book.speakers().size());

        assertEquals(a, book.unregister(new Spot(OVERWORLD, 0, 64, 0)).id());
        assertNull(book.at(new Spot(OVERWORLD, 0, 64, 0)));
        assertNull("没登记过的格子拆了也没事", book.unregister(new Spot(OVERWORLD, 9, 64, 0)));
        assertEquals("另一维度那只还在", b, book.at(new Spot(NETHER, 0, 64, 0)).id());
        assertTrue("编号不重复使用", place(OVERWORLD, 0) > b);
    }

    @Test
    public void fourHornsBecomeOneCampus() {
        var ids = List.of(place(OVERWORLD, 0), place(OVERWORLD, 10), place(OVERWORLD, 20), place(NETHER, 0));
        int lonely = place(OVERWORLD, 99);
        assertTrue(book.assign(ids, " 校园广播 "));
        assertEquals("组不存在时顺手建好，名字去掉两头空白", List.of("校园广播"), List.copyOf(book.groups()));
        assertTrue(ids.stream().allMatch(id -> book.get(id).group().equals("校园广播")));

        assertTrue(book.tune("校园广播", Tuning.DEFAULT.range(120).blend(100).aim(Aim.at(90, 30))));
        assertTrue("组里每只的范围一起改", ids.stream().allMatch(id -> book.get(id).range() == 120));
        assertEquals("组外的不受影响", Tuning.DEFAULT.range(), book.get(lonely).range());

        assertTrue(book.renameGroup("校园广播", "操场"));
        assertTrue(ids.stream().allMatch(id -> book.get(id).group().equals("操场")));
        assertEquals("改名不丢调音", 120, book.tuning("操场").range());

        assertTrue(book.dropGroup("操场"));
        assertEquals("解散后音响还在", 5, book.speakers().size());
        assertTrue(book.speakers().stream().allMatch(s -> s.group().isEmpty()));
    }

    @Test
    public void tuningTheWholeWorldReachesEveryGroup() {
        int a = place(OVERWORLD, 0), b = place(NETHER, 0);
        book.assign(List.of(a), "甲");
        var next = Tuning.DEFAULT.range(77).muffle(10);
        assertTrue(book.tune(SpeakerBook.NONE, next));
        assertEquals(next, book.tuning("甲"));
        assertEquals(77, book.get(a).range());
        assertEquals(77, book.get(b).range());
        assertFalse("再应用一次没有变化", book.tune(SpeakerBook.NONE, next));
        assertFalse(book.tune("不存在", next));
    }

    @Test
    public void namesAndNumbersAreKeptSane() {
        int a = place(OVERWORLD, 0);
        book.rename(a, "  教学楼\n\u00a7c东侧  ");
        assertEquals("教学楼c东侧", book.get(a).name());
        book.rename(a, "长".repeat(99));
        assertEquals(SpeakerBook.LONGEST_NAME, book.get(a).name().length());
        book.reach(List.of(a, 12345), 99_999);
        assertEquals(Tuning.MAX_RANGE, book.get(a).range());
        assertFalse(book.addGroup("  "));
        assertTrue(book.addGroup("甲"));
        assertFalse("不能重名", book.addGroup("甲"));
        assertFalse(book.renameGroup("甲", "甲"));

        int before = book.revision();
        book.rename(a, "长".repeat(99));
        assertEquals("没有真的改变就不会触发同步", before, book.revision());
        book.enable(List.of(a), false);
        assertNotEquals(before, book.revision());
    }

    @Test
    public void theBookSurvivesARoundTrip() {
        int a = place(OVERWORLD, 0), b = place(NETHER, -5);
        book.assign(List.of(b), "甲");
        book.rename(a, "大门");
        book.enable(List.of(a), false);
        book.unregister(new Spot(OVERWORLD, 0, 64, 0));
        place(OVERWORLD, 1);
        var saved = book.snapshot();
        var other = new SpeakerBook();
        other.restore(saved);
        assertEquals(saved, other.snapshot());
        assertEquals("恢复后编号接着往下排", saved.nextId(), other.register(new Spot(OVERWORLD, 2, 0, 0)).id());
    }

    @Test
    public void damagedSavesAreRepaired() {
        var spot = new Spot(OVERWORLD, 0, 64, 0);
        other(new Snapshot(1, Tuning.DEFAULT, List.of(new Group("甲", Tuning.DEFAULT), new Group("", Tuning.DEFAULT)), List.of(
                new Speaker(7, spot, "大门", "不存在的组", 5000, true),
                new Speaker(8, spot, "重复的坐标", "", 48, true),
                new Speaker(7, new Spot(OVERWORLD, 1, 64, 0), "重复的编号", "", 48, true))));
    }

    private void other(Snapshot broken) {
        book.restore(broken);
        assertEquals(1, book.speakers().size());
        assertEquals("", book.get(7).group());
        assertEquals(Tuning.MAX_RANGE, book.get(7).range());
        assertEquals(List.of("甲"), List.copyOf(book.groups()));
        assertEquals("下一个编号绕开已经用过的", 8, place(OVERWORLD, 5));
    }
}
